package me.ddggdd135.slimeae.api.autocraft;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.exceptions.NoEnoughMaterialsException;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.core.NetworkInfo;

/**
 * 旧 API 的兼容入口。仅做一次有总工作量上限的规划，任务执行使用逐步骤依赖。
 * @deprecated 新订单使用 {@link AutoCraftingTask#createAsync}，避免在主线程进行规划。
 */
@Deprecated
public class IterativeCraftCalculator {
    public enum State { RUNNING, COMPLETED, FAILED }

    private final NetworkInfo.PlanningSnapshot snapshot;
    private final CraftingRecipe recipe;
    private final long count;
    private final ItemStorage storage;
    private State state = State.RUNNING;
    private NoEnoughMaterialsException failure;
    private CraftPlan result;

    public IterativeCraftCalculator(
            @Nonnull NetworkInfo info, @Nonnull CraftingRecipe recipe, long count, @Nonnull ItemStorage storage) {
        this(info.getPlanningSnapshot(), recipe, count, storage);
    }

    IterativeCraftCalculator(
            NetworkInfo.PlanningSnapshot snapshot, CraftingRecipe recipe, long count, ItemStorage storage) {
        this.snapshot = snapshot;
        this.recipe = recipe;
        this.count = count;
        this.storage = storage;
    }

    public State getState() {
        return state;
    }

    @Nullable public NoEnoughMaterialsException getFailureException() {
        return failure;
    }

    @Nonnull
    public List<CraftStep> getResult() {
        if (result == null) throw new IllegalStateException("Calculation not completed");
        return result.steps();
    }

    @Nonnull
    public Map<CraftingRecipe, Set<CraftingRecipe>> getDependencyMap() {
        Map<CraftingRecipe, Set<CraftingRecipe>> dependencies = new LinkedHashMap<>();
        for (CraftStep step : getResult()) {
            for (CraftStep source : result.dependencies().get(step)) {
                if (!step.getRecipe().equals(source.getRecipe())) {
                    dependencies.computeIfAbsent(step.getRecipe(), k -> new LinkedHashSet<>()).add(source.getRecipe());
                }
            }
        }
        return Map.copyOf(dependencies);
    }

    public void processAll() {
        if (state != State.RUNNING) return;
        try {
            result = new CraftPlanner(snapshot, storage.getStorageUnsafe(), new PlanningBudget())
                    .plan(recipe, count, false);
            state = State.COMPLETED;
        } catch (NoEnoughMaterialsException e) {
            failure = e;
            state = State.FAILED;
        } catch (CraftPlanningException e) {
            // 旧接口只支持返回缺料明细，其他预期的规划失败以 FAILED 表示。
            state = State.FAILED;
        }
    }

    /** 仅保留二进制兼容。一次执行完整的有界规划。 */
    public boolean processSlice() {
        processAll();
        return true;
    }

    /** 旧的纳秒时间片已由统一工作量预算替代。 */
    public boolean processSlice(long budgetNs) {
        if (state == State.RUNNING && budgetNs <= 0) return false;
        return processSlice();
    }
}
