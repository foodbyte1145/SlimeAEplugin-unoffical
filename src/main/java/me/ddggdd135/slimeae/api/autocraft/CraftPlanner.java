package me.ddggdd135.slimeae.api.autocraft;

import static me.ddggdd135.slimeae.api.autocraft.CraftPlanningException.Reason.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;
import me.ddggdd135.slimeae.api.exceptions.NoEnoughMaterialsException;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo.PlanningSnapshot;

/** 一次请求只读一份库存和同代的配方、设备快照。所有试算共用一个工作量上限。 */
final class CraftPlanner {
    private final PlanningSnapshot snapshot;
    private final ToLongFunction<ItemKey> base;
    private final PlanningBudget budget;

    CraftPlanner(PlanningSnapshot snapshot, ItemHashMap<Long> base, PlanningBudget budget) {
        this(snapshot, key -> base.getOrDefault(key, 0L), budget);
    }

    CraftPlanner(PlanningSnapshot snapshot, ToLongFunction<ItemKey> base, PlanningBudget budget) {
        this.snapshot = snapshot;
        this.base = base;
        this.budget = budget;
    }

    CraftPlan plan(CraftingRecipe lockedRoot, long batches, boolean suggest) {
        return calculate(lockedRoot, null, batches, suggest);
    }

    CraftPlan planOutput(ItemKey target, long netAmount) {
        return calculate(null, target, netAmount, false);
    }

    /** 手动指定样板，目标按整个计划完成后净增加的成品数计算。 */
    CraftPlan planOutput(CraftingRecipe lockedRoot, ItemKey target, long netAmount, boolean suggest) {
        return calculate(lockedRoot, target, netAmount, suggest);
    }

    private CraftPlan calculate(CraftingRecipe root, ItemKey target, long amount, boolean suggest) {
        try {
            budget.spend();
            if (amount <= 0) throw new CraftPlanningException(INVALID, "合成数量必须为正数");
            if (root == null && target == null) throw new CraftPlanningException(INVALID, "缺少合成目标");
            if (target != null) {
                List<CraftingRecipe> options = snapshot.candidates().getOrDefault(target, List.of());
                if (options.isEmpty() || (root != null && !options.contains(root))) throw unavailable();
                if (root == null && options.size() == 1) root = options.getFirst();
            }
            if (root != null && !snapshot.recipes().contains(root)) throw unavailable();
            if (root != null && target != null && root.netOutput(target) <= 0) throw unavailable();

            List<CraftingRecipe> graph = root == null ? null : simpleGraph(root);
            // 无环单产物链可以直接按批换算。复杂链的中间步骤也可能消耗目标物品，
            // 必须保留成品单位，试算结束后按实际净增量判断是否满足订单。
            long perBatch = target != null && graph != null ? root.netOutput(target) : 1;
            if (graph != null) amount = Math.ceilDiv(amount, perBatch);
            CraftPlan result = compute(graph, root, target, amount, true);
            if (result.missingMaterials().isEmpty()) return result;

            long possible = 0;
            if (suggest && amount > 1) {
                long high = amount;
                while (high - possible > 1) {
                    long mid = possible + (high - possible) / 2;
                    if (canCraft(graph, root, target, mid)) possible = mid;
                    else high = mid;
                }
            }
            throw new NoEnoughMaterialsException(result.missingMaterials(),
                    target == null ? possible : 0, target == null ? 0 : Math.multiplyExact(possible, perBatch));
        } catch (ArithmeticException overflow) {
            throw new CraftPlanningException(OVERFLOW, "合成材料或产物数量超出范围，请减少合成数量");
        }
    }

    static CraftPlanningException unavailable() {
        return new CraftPlanningException(UNAVAILABLE, "缺少可用样板或合成设备，请检查网络");
    }

    private boolean canCraft(List<CraftingRecipe> graph, CraftingRecipe root, ItemKey target, long amount) {
        if (graph != null) return aggregate(graph, amount, null);
        CraftPlan trial = compute(null, root, target, amount, false);
        return trial != null && trial.missingMaterials().isEmpty();
    }

    private CraftPlan compute(List<CraftingRecipe> graph, CraftingRecipe root, ItemKey target,
                              long amount, boolean explain) {
        if (graph != null) {
            // 单一路径没有选择冲突，直接汇总完整缺口，不需要第二次试算。
            List<CraftStep> steps = new ArrayList<>(graph.size());
            aggregate(graph, amount, steps);
            Collections.reverse(steps);
            CraftPlan result = CraftPlan.build(snapshot, steps, base, budget);
            if (explain) {
                for (ItemKey key : result.missingMaterials().sourceKeySet()) {
                    budget.spend();
                    if (snapshot.unavailableOutputs().contains(key)) throw unavailable();
                }
            }
            return result;
        }
        var simulation = new CraftingSimulation(snapshot, base, budget);
        List<CraftStep> steps = simulation.solve(root, target, amount, explain);
        return steps == null ? null : CraftPlan.build(snapshot, steps, base, budget);
    }

    /**
     * Kahn 拓扑排序，边从消费者指向生产者。只有所有父节点都结算后才展开子节点。
     * 根样板最后执行，独立副产物不会改变前置需求。中间多产物、返还、循环或多样板交给显式栈模拟。
     */
    private List<CraftingRecipe> simpleGraph(CraftingRecipe root) {
        Map<CraftingRecipe, Integer> parents = new HashMap<>();
        ArrayDeque<CraftingRecipe> pending = new ArrayDeque<>();
        parents.put(root, 0);
        pending.add(root);
        while (!pending.isEmpty()) {
            budget.spend();
            CraftingRecipe recipe = pending.remove();
            var outputs = recipe.getOutputAmounts();
            if (outputs.isEmpty()) throw new CraftPlanningException(INVALID, "样板没有有效产物");
            if (recipe != root && outputs.size() != 1) return null;
            var inputs = recipe.getInputAmounts();
            for (var output : outputs.keyEntrySet()) {
                budget.spend();
                if (output.getValue() <= 0) throw new CraftPlanningException(INVALID, "样板产出数量无效");
                if (inputs.containsKey(output.getKey())) return null;
            }
            for (ItemKey key : inputs.sourceKeySet()) {
                budget.spend();
                var candidates = snapshot.candidates().get(key);
                if (candidates == null) continue;
                if (candidates.size() != 1) return null;
                CraftingRecipe producer = candidates.getFirst();
                if (parents.merge(producer, 1, Integer::sum) == 1 && !producer.equals(root)) {
                    pending.add(producer);
                }
            }
        }

        if (parents.get(root) != 0) return null;
        List<CraftingRecipe> order = new ArrayList<>(parents.size());
        pending.add(root);
        while (!pending.isEmpty()) {
            budget.spend();
            CraftingRecipe recipe = pending.remove();
            order.add(recipe);
            for (ItemKey key : recipe.getInputAmounts().sourceKeySet()) {
                budget.spend();
                var candidates = snapshot.candidates().get(key);
                if (candidates == null) continue;
                CraftingRecipe producer = candidates.getFirst();
                if (parents.merge(producer, -1, Integer::sum) == 0) pending.add(producer);
            }
        }
        return order.size() == parents.size() ? order : null;
    }

    /** steps 为空引用时只探测可行性。单产物无环图不会返还输入，叶节点缺料即可提前结束。 */
    private boolean aggregate(List<CraftingRecipe> graph, long batches, List<CraftStep> steps) {
        Map<ItemKey, Long> demand = new HashMap<>();
        for (CraftingRecipe recipe : graph) {
            budget.spend();
            if (recipe != graph.getFirst()) {
                var output = recipe.getOutputAmounts().keyEntrySet().iterator().next();
                ItemKey key = output.getKey();
                long need = demand.getOrDefault(key, 0L) - Math.max(0, base.applyAsLong(key));
                if (need <= 0) continue;
                batches = Math.ceilDiv(need, output.getValue());
            }
            if (steps != null) steps.add(new CraftStep(recipe, batches));
            for (var input : recipe.getInputAmounts().keyEntrySet()) {
                budget.spend();
                long count = CraftPlan.batchAmount(input.getValue(), 0, batches);
                ItemKey key = input.getKey();
                long total = demand.merge(key, count, Math::addExact);
                if (steps == null && !snapshot.candidates().containsKey(key)
                        && total > base.applyAsLong(key)) return false;
            }
        }
        return true;
    }
}
