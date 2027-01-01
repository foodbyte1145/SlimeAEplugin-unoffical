package me.ddggdd135.slimeae.api.autocraft;

import static me.ddggdd135.slimeae.api.autocraft.CraftPlan.batchAmount;
import static me.ddggdd135.slimeae.api.autocraft.CraftPlanningException.Reason.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo.PlanningSnapshot;

/**
 * 多产物与多样板求解。Run 按批投入和返还，Supply 补齐一种物品。
 * 失败分支只撤销检查点以后的余额变化和步骤，不复制整网库存，也不使用 Java 递归栈。
 */
final class CraftingSimulation {
    private enum Result { OK, MISSING, CYCLE, UNAVAILABLE }

    private final PlanningSnapshot snapshot;
    private final ToLongFunction<ItemKey> base;
    private final PlanningBudget budget;
    private final Map<ItemKey, Long> balances = new HashMap<>();
    private final List<Change> history = new ArrayList<>();
    private final List<CraftStep> steps = new ArrayList<>();
    private final Map<CraftingRecipe, Run> path = new HashMap<>();
    private final ArrayDeque<Frame> stack = new ArrayDeque<>();
    private int retries = 16;

    CraftingSimulation(PlanningSnapshot snapshot, ToLongFunction<ItemKey> base, PlanningBudget budget) {
        this.snapshot = snapshot;
        this.base = base;
        this.budget = budget;
    }

    List<CraftStep> solve(CraftingRecipe root, ItemKey target, long amount, boolean explain) {
        Result result = evaluate(root, target, amount, false);
        if (result == Result.OK) return steps;
        if (!explain) return null;
        // 缺料模式只在叶节点假设补入原料。照常模拟所有输出，最终按执行顺序核算缺口。
        rollback(new Mark(0, 0));
        result = evaluate(root, target, amount, true);
        return switch (result) {
            case OK -> steps;
            case CYCLE -> throw new CraftPlanningException(CYCLE, "样板循环依赖，缺少起始材料或其他生产路径");
            case UNAVAILABLE -> throw CraftPlanner.unavailable();
            case MISSING -> throw new CraftPlanningException(INVALID, "无法计算合成材料缺口");
        };
    }

    private Result evaluate(CraftingRecipe root, ItemKey target, long amount, boolean simulate) {
        if (target == null) stack.push(new Run(root, amount, simulate, null));
        else stack.push(new Supply(target, Math.addExact(stock(target), amount), simulate, root));
        Result result = Result.OK;
        while (!stack.isEmpty()) {
            budget.spend();
            Frame current = stack.peek();
            Result next = current.advance(result);
            if (next == null) {
                // 子帧或新一轮投料不能继承上一次失败分支的返回值。
                result = Result.OK;
            } else {
                stack.pop();
                result = next;
            }
        }
        return result;
    }

    private long stock(ItemKey key) {
        Long changed = balances.get(key);
        return changed == null ? Math.max(0, base.applyAsLong(key)) : changed;
    }

    private void set(ItemKey key, long value) {
        history.add(new Change(key, balances.put(key, value)));
    }

    private record Change(ItemKey key, Long previous) {}
    private record Mark(int changes, int steps) {}

    private Mark mark() {
        return new Mark(history.size(), steps.size());
    }

    private void rollback(Mark mark) {
        while (history.size() > mark.changes) {
            budget.spend();
            Change entry = history.removeLast();
            if (entry.previous == null) balances.remove(entry.key);
            else balances.put(entry.key, entry.previous);
        }
        while (steps.size() > mark.steps) {
            budget.spend();
            steps.removeLast();
        }
    }

    private interface Frame {
        /** 返回 null 保留当前帧，继续处理子帧或下一轮投料。 */
        Result advance(Result child);
    }

    private final class Run implements Frame {
        private final CraftingRecipe recipe;
        private final boolean simulate;
        private final Supply request;
        private final List<ItemKey> inputs;
        private Mark start = mark();
        private long remaining;
        private long batches;
        private ItemKey returnedInput;
        private long seed;
        private int index;
        private boolean retried;

        Run(CraftingRecipe recipe, long batches, boolean simulate, Supply request) {
            this.recipe = recipe;
            this.remaining = batches;
            this.batches = batches;
            this.simulate = simulate;
            this.request = request;
            path.put(recipe, this);
            inputs = new ArrayList<>(recipe.getInputAmounts().sourceKeySet());
            // 优先满足选择少的输入，保留可替代原料给后续分支。
            inputs.sort(Comparator.comparingInt(key -> snapshot.candidates().getOrDefault(key, List.of()).size()));
        }

        public Result advance(Result child) {
            if (child != Result.OK) {
                // 前置工序要用本步骤才返还的物品。仅在闭合该环的步骤拆批，保留已完成的轮次。
                // 一批也无法启动时仍返回循环依赖，绝不在模拟中凭空补入种子。
                if (child == Result.CYCLE && returnedInput != null && batches > 1) {
                    rollback(start);
                    seed = stock(returnedInput);
                    batches /= 2;
                    index = 0;
                } else if (!retried && inputs.size() > 1 && retries > 0 && !simulate
                        && snapshot.candidates().containsKey(inputs.getLast())) {
                    // 兄弟分支争用原料时允许有限次换序，基础原料之间换序没有收益。
                    retries--;
                    retried = true;
                    rollback(start);
                    Collections.reverse(inputs);
                    index = 0;
                } else {
                    path.remove(recipe);
                    return child;
                }
            }
            var in = recipe.getInputAmounts();
            var out = recipe.getOutputAmounts();
            while (index < inputs.size()) {
                budget.spend();
                ItemKey key = inputs.get(index);
                long need = batchAmount(in.getKey(key), out.getOrDefault(key, 0L), batches);
                long available = stock(key);
                if (available < need) {
                    // 保留已有的种子，补足后再一次性扣除，不把 A + X -> 2A 误判成缺 A。
                    stack.push(new Supply(key, need, simulate));
                    return null;
                }
                set(key, available - need);
                index++;
            }
            if (out.isEmpty()) throw new CraftPlanningException(INVALID, "样板没有有效产物");
            for (var output : out.keyEntrySet()) {
                budget.spend();
                ItemKey key = output.getKey();
                long produced = batchAmount(output.getValue(), in.getOrDefault(key, 0L), batches);
                set(key, Math.addExact(stock(key), produced));
            }
            steps.add(new CraftStep(recipe, batches));
            remaining -= batches;
            if (remaining > 0) {
                // 补货不能反复消耗并原样返还目标。按批下单则必须严格执行指定次数。
                if (request != null && stock(request.key) <= request.before) {
                    path.remove(recipe);
                    return Result.CYCLE;
                }
                // 模具数量不变就沿用本轮规模；种子增殖时逐轮翻倍，避免大订单逐件展开。
                long available = stock(returnedInput);
                batches = Math.min(remaining, batches);
                if (available > seed) batches += Math.min(batches, remaining - batches);
                seed = available;
                start = mark();
                index = 0;
                return null;
            }
            path.remove(recipe);
            return Result.OK;
        }
    }

    private enum Attempt { FULL, PROBE, PARTIAL, SIMULATED }

    /** 指定一次试算中某个样板的份额及后续可继续细分的区间。 */
    private record ShareRange(boolean reversed, int option, long min, long max, long batches) {}

    private final class Supply implements Frame {
        private final ItemKey key;
        private final long goal;
        private final boolean simulate;
        private final List<CraftingRecipe> options;
        private final Mark start = mark();
        private boolean splitCommitted;
        private boolean reversed;
        private ArrayDeque<ShareRange> alternatives;
        private ShareRange trial;
        private int next;
        private Result failure = Result.CYCLE;
        private CraftingRecipe candidate;
        private Attempt attempt;
        private Mark checkpoint;
        private long before;
        private long count;
        private long low;
        private long high;
        private boolean highMeetsGoal;

        Supply(ItemKey key, long goal, boolean simulate) {
            this(key, goal, simulate, null);
        }

        Supply(ItemKey key, long goal, boolean simulate, CraftingRecipe lockedRoot) {
            this.key = key;
            this.goal = goal;
            this.simulate = simulate;
            if (lockedRoot != null) {
                options = List.of(lockedRoot);
                return;
            }
            List<CraftingRecipe> choices = snapshot.candidates().getOrDefault(key, List.of());
            if (choices.size() <= 1) {
                options = choices;
                return;
            }
            // 按快照的稳定顺序分组，不依赖 HashMap 遍历顺序。
            options = new ArrayList<>(choices.size());
            List<CraftingRecipe> indirect = new ArrayList<>();
            for (CraftingRecipe choice : choices) {
                budget.spend();
                if (ready(choice)) options.add(choice);
                else indirect.add(choice);
            }
            options.addAll(indirect);
        }

        private boolean ready(CraftingRecipe recipe) {
            long batches = Math.ceilDiv(goal - stock(key), recipe.netOutput(key));
            for (var input : recipe.getInputAmounts().keyEntrySet()) {
                budget.spend();
                long need = batchAmount(input.getValue(),
                        recipe.getOutputAmounts().getOrDefault(input.getKey(), 0L), batches);
                if (stock(input.getKey()) < need) return false;
            }
            return true;
        }

        public Result advance(Result child) {
            if (options.isEmpty()) {
                if (snapshot.unavailableOutputs().contains(key)) return Result.UNAVAILABLE;
                if (!simulate) return Result.MISSING;
                set(key, goal);
                return Result.OK;
            }
            if (candidate != null) {
                if (child == Result.OK && stock(key) <= before) child = Result.CYCLE;
                boolean enough = child == Result.OK && stock(key) >= goal;
                // 前置样板也可能产出目标。若余量至少抵得上一批，试算更少的批次。
                // 仅指定成品数量的 Supply 帧会调整批次，直接下单的 Run 仍严格执行指定次数。
                if (enough && count > 1 && (attempt == Attempt.FULL || attempt == Attempt.SIMULATED)
                        && stock(key) - goal >= candidate.netOutput(key)) {
                    rollback(checkpoint);
                    return probe(true);
                }
                if (child != Result.OK || attempt == Attempt.PROBE) rollback(checkpoint);
                if (child == Result.UNAVAILABLE || child == Result.MISSING) failure = child;
                if (attempt == Attempt.PROBE) {
                    // 找到足量方案前求能执行的最大份额，找到后改求足量的最小批次。
                    if (enough || (!highMeetsGoal && child != Result.OK)) {
                        high = count;
                        highMeetsGoal = enough;
                    } else {
                        low = count;
                    }
                    if (high - low > 1) return tryBatches(low + (high - low) / 2, Attempt.PROBE);
                    if (highMeetsGoal) return tryBatches(high, Attempt.PARTIAL);
                    if (low > 0) return tryBatches(low, Attempt.PARTIAL);
                } else if (child == Result.OK) {
                    if (enough) return Result.OK;
                    splitCommitted = true;
                    failure = Result.CYCLE;
                    // 子配方可能用掉部分目标物品。按实际净增量继续；普通缺料拆单则换下一张样板。
                    if (attempt != Attempt.PARTIAL) {
                        long more = Math.ceilDiv(goal - stock(key), candidate.netOutput(key));
                        return tryBatches(more, allowMissing() ? Attempt.SIMULATED : Attempt.FULL);
                    }
                    // 最大可用份额可能耗尽后续样板的必需原料，两种顺序都要保留缩小份额的机会。
                    if (!simulate && trial == null && next < options.size() && count > 1) {
                        long share = Math.ceilDiv(goal - before, options.size() - next + 1L);
                        offerRange(reversed, next, 1, count - 1, Math.ceilDiv(share, candidate.netOutput(key)));
                    }
                } else if (count > 1 && attempt == Attempt.FULL && snapshot.candidates().get(key).size() > 1) {
                    // 即使锁定了根样板，其他样板仍可在生产中间材料时附带产出目标物品。
                    return probe(false);
                }
            }

            // 缺料模式下先用尽真实可行的组合，再仅对剩余缺口尝试假设补料。
            boolean split = options.size() > 1;
            if (next == options.size() && split && !simulate && retries > 0) retrySplit();
            int attempts = simulate && split ? options.size() * 2 : options.size();
            while (next < attempts) {
                budget.spend();
                candidate = options.get(next++ % options.size());
                Run active = path.get(candidate);
                if (active != null) {
                    active.returnedInput = key;
                    continue;
                }
                long batches = Math.ceilDiv(goal - stock(key), candidate.netOutput(key));
                if (trial != null && next == trial.option && trial.batches < batches) {
                    return tryBatches(trial.batches, Attempt.PARTIAL);
                }
                return tryBatches(batches, allowMissing() ? Attempt.SIMULATED : Attempt.FULL);
            }
            return failure;
        }

        private Result probe(boolean enough) {
            low = 0;
            high = count;
            highMeetsGoal = enough;
            return tryBatches(high / 2, Attempt.PROBE);
        }

        private void offerRange(boolean reverseOrder, int option, long min, long max, long preferred) {
            if (min > max || retries <= 0) return;
            if (alternatives == null) alternatives = new ArrayDeque<>();
            if (alternatives.size() >= retries) return;
            // 首次尽量均分剩余产量，其后按区间中点细分，避免逐批减少份额。
            long batches = preferred >= min && preferred <= max ? preferred : min + (max - min) / 2;
            alternatives.addLast(new ShareRange(reverseOrder, option, min, max, batches));
        }

        /** 先反序贪心，再轮流试探两种顺序下较小的份额。所有重试共享订单的回溯次数和工作预算。 */
        private void retrySplit() {
            boolean reverseOrder;
            if (trial == null && !reversed && splitCommitted) {
                reverseOrder = true;
            } else if (alternatives != null && !alternatives.isEmpty()) {
                trial = alternatives.removeFirst();
                reverseOrder = trial.reversed;
                offerRange(reverseOrder, trial.option, trial.min, trial.batches - 1, 0);
                offerRange(reverseOrder, trial.option, trial.batches + 1, trial.max, 0);
            } else {
                return;
            }
            retries--;
            rollback(start);
            if (reversed != reverseOrder) Collections.reverse(options);
            reversed = reverseOrder;
            splitCommitted = false;
            next = 0;
        }

        // next 在选中样板后已递增。同一个样板的批量试算和正式投入必须使用相同的缺料模式。
        private boolean allowMissing() {
            return simulate && (options.size() == 1 || next > options.size());
        }

        private Result tryBatches(long batches, Attempt kind) {
            before = stock(key);
            checkpoint = mark();
            count = batches;
            attempt = kind;
            stack.push(new Run(candidate, count, allowMissing(), this));
            return null;
        }
    }
}
