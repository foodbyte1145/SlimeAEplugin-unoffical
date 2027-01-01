package me.ddggdd135.slimeae.api.autocraft;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo.PlanningSnapshot;

/** 有序步骤及其材料流。步骤用实例标识，同一配方在不同分支可能有不同的前驱。 */
record CraftPlan(
        long revision,
        List<CraftStep> steps,
        long finalRecipeBatches,
        Map<CraftStep, Set<CraftStep>> dependencies,
        ItemHashMap<Long> requiredMaterials,
        ItemHashMap<Long> requestedMaterials,
        ItemHashMap<Long> missingMaterials,
        ItemHashMap<Long> remainingItems) {

    /**
     * 等价于逐批先扣输入再加输出。除第一批外，只须补上每批净消耗。
     * 交换参数即得到末批结束后的产物量。先检查总吞吐量，避免执行或显示时溢出。
     */
    static long batchAmount(long amount, long returned, long count) {
        if (amount <= 0 || returned < 0 || count <= 0) {
            throw new CraftPlanningException(CraftPlanningException.Reason.INVALID, "配方或合成数量无效");
        }
        long total = Math.multiplyExact(amount, count);
        return total - Math.multiplyExact(Math.min(amount, returned), count - 1);
    }

    /** 按实际执行顺序分配来源。优先使用已生产的物品，剩余缺口就是历史最大预扣量。 */
    static CraftPlan build(PlanningSnapshot snapshot, List<CraftStep> steps, ToLongFunction<ItemKey> base, PlanningBudget budget) {
        Map<ItemKey, ArrayDeque<Lot>> produced = new HashMap<>();
        Map<CraftStep, Set<CraftStep>> dependencies = new HashMap<>();
        ItemHashMap<Long> required = new ItemHashMap<>();
        ItemHashMap<Long> missing = new ItemHashMap<>();
        ItemHashMap<Long> remaining = new ItemHashMap<>();
        Map<ItemKey, Long> spareTools = new HashMap<>();
        // 锁定根样板的成品订单可能要用多轮产物作种子，预览需合并这些批次。
        CraftingRecipe last = steps.getLast().getRecipe();
        long batches = 0;
        for (CraftStep step : steps) {
            budget.spend();
            if (last.equals(step.getRecipe())) batches = Math.addExact(batches, step.getAmount());
            Set<CraftStep> sources = new HashSet<>();
            var inputs = step.getRecipe().getInputAmounts();
            var outputs = step.getRecipe().getOutputAmounts();
            for (var input : inputs.keyEntrySet()) {
                budget.spend();
                ItemKey key = input.getKey();
                long returned = outputs.getOrDefault(key, 0L);
                long need = batchAmount(input.getValue(), returned, step.getAmount());
                if (returned == input.getValue() && step.getAmount() > 1) {
                    // 等量返还的工具可以多借以并行投料。同一工具跨步骤复用，取最大值即可。
                    long parallel = Math.min(step.getAmount(), snapshot.parallelBatches(step.getRecipe()));
                    if (parallel > 1) spareTools.merge(key, Math.multiplyExact(returned, parallel - 1), Math::max);
                }
                var queue = produced.get(key);
                while (need > 0 && queue != null && !queue.isEmpty()) {
                    budget.spend();
                    Lot lot = queue.getFirst();
                    long used = Math.min(need, lot.amount);
                    sources.add(lot.source);
                    need -= used;
                    lot.amount -= used;
                    if (lot.amount == 0) queue.removeFirst();
                    long left = remaining.getKey(key) - used;
                    if (left == 0) remaining.removeKey(key);
                    else remaining.putKey(key, left);
                }
                if (need > 0) {
                    long total = Math.addExact(required.getOrDefault(key, 0L), need);
                    required.putKey(key, total);
                    long available = Math.max(0L, base.applyAsLong(key));
                    if (total > available) missing.putKey(key, total - available);
                }
            }
            dependencies.put(step, Set.copyOf(sources));
            for (var output : outputs.keyEntrySet()) {
                budget.spend();
                ItemKey key = output.getKey();
                long amount = batchAmount(output.getValue(), inputs.getOrDefault(key, 0L), step.getAmount());
                produced.computeIfAbsent(key, ignored -> new ArrayDeque<>()).addLast(new Lot(step, amount));
                remaining.putKey(key, Math.addExact(remaining.getOrDefault(key, 0L), amount));
            }
        }
        // 可选借用不改变最低开工量、净产量或缺料提示，库存变化时仍按实收量开工。
        ItemHashMap<Long> requested = required;
        if (missing.isEmpty()) {
            for (var entry : spareTools.entrySet()) {
                budget.spend();
                ItemKey key = entry.getKey();
                long minimum = required.getOrDefault(key, 0L);
                long extra = Math.min(entry.getValue(), Math.max(0, base.applyAsLong(key)) - minimum);
                extra = Math.min(extra, Long.MAX_VALUE - remaining.getOrDefault(key, 0L));
                if (extra <= 0) continue;
                if (requested == required) requested = new ItemHashMap<>(required);
                requested.putKey(key, Math.addExact(minimum, extra));
            }
        }
        return new CraftPlan(snapshot.revision(), List.copyOf(steps), batches, Map.copyOf(dependencies),
                required, requested, missing, remaining);
    }

    private static final class Lot {
        final CraftStep source;
        long amount;

        Lot(CraftStep source, long amount) {
            this.source = source;
            this.amount = amount;
        }
    }
}
