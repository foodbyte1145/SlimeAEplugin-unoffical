package me.ddggdd135.slimeae.api.autocraft;

import static me.ddggdd135.slimeae.api.autocraft.CraftPlanningException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.ddggdd135.slimeae.api.exceptions.NoEnoughMaterialsException;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo.PlanningSnapshot;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CraftPlannerTest {
    // 用 isSimilar 模拟同材质的不同元数据。负编号与对应的正编号故意制造哈希碰撞。
    private static final class TaggedStack extends ItemStack {
        final int tag;

        TaggedStack(int tag) {
            super(Material.STONE, 1);
            this.tag = tag;
        }

        @Override public int hashCode() { return Math.abs(tag); }
        @Override public boolean isSimilar(ItemStack other) {
            return other instanceof TaggedStack stack && tag == stack.tag;
        }
        @Override public String toString() { return "stone#" + tag; }
    }

    private static ItemKey key(int tag) {
        return new ItemKey(new TaggedStack(tag));
    }

    private static final ItemKey X = key(1), Y = key(2), A = key(3), B = key(4), C = key(5), END = key(6);
    private final LinkedHashSet<CraftingRecipe> recipes = new LinkedHashSet<>();
    private int inputReads;

    private static ItemHashMap<Long> items(ItemKey key, long amount) {
        var result = new ItemHashMap<Long>();
        result.putKey(key, amount);
        return result;
    }

    private static ItemHashMap<Long> items(ItemKey first, long n, ItemKey second, long m) {
        var result = items(first, n);
        result.putKey(second, m);
        return result;
    }

    private static ItemStack[] stacks(ItemHashMap<Long> amounts) {
        return amounts.keyEntrySet().stream()
                .map(e -> e.getKey().getItemStack().asQuantity(Math.toIntExact(e.getValue())))
                .toArray(ItemStack[]::new);
    }

    private CraftingRecipe recipe(ItemKey input, ItemKey output) {
        return recipe(items(input, 1), items(output, 1));
    }

    private CraftingRecipe recipe(ItemHashMap<Long> inputs, ItemHashMap<Long> outputs) {
        // CraftType 的图标和 Bukkit 物品元数据转换需要服务端，规划器只读取已发布的数量表。
        var recipe = new CraftingRecipe(null, stacks(inputs), stacks(outputs)) {
            @Override public ItemHashMap<Long> getInputAmounts() {
                inputReads++;
                return inputs;
            }
            @Override public ItemHashMap<Long> getOutputAmounts() { return outputs; }
        };
        assertTrue(recipes.add(recipe), "重复注册测试样板");
        return recipe;
    }

    private CraftPlanner planner(ItemHashMap<Long> base) {
        return planner(base, new PlanningBudget());
    }

    private CraftPlanner planner(ItemHashMap<Long> base, PlanningBudget budget) {
        return new CraftPlanner(new PlanningSnapshot(17L, recipes, Map.of(), Map.of()), base, budget);
    }

    private static void assertItems(ItemHashMap<Long> expected, ItemHashMap<Long> actual) {
        assertEquals(expected.keyEntrySet(), actual.keyEntrySet());
    }

    private static CraftStep step(CraftPlan plan, CraftingRecipe recipe) {
        return plan.steps().stream().filter(s -> s.getRecipe().equals(recipe)).findFirst().orElseThrow();
    }

    @Test
    void consumesStoredIntermediatesBeforeRoundingBatchesAndKeepsTheExcess() {
        var parts = recipe(items(X, 2), items(A, 4));
        var root = recipe(A, END);
        var base = items(X, 5, A, 4);
        var plan = planner(base).plan(root, 7, false);
        assertEquals(17L, plan.revision());
        assertEquals(1, step(plan, parts).getAmount());
        assertItems(items(X, 2, A, 3), plan.requiredMaterials());
        assertItems(items(END, 7), plan.remainingItems());
        assertItems(items(X, 5, A, 4), base);
        assertTrue(plan.missingMaterials().isEmpty());

        var rounded = planner(items(X, 4)).plan(root, 7, false);
        assertEquals(2, step(rounded, parts).getAmount());
        assertItems(items(X, 4), rounded.requiredMaterials());
        assertItems(items(A, 1, END, 7), rounded.remainingItems());
    }

    @Test
    void combinesTwoPatternsButNeverSubstitutesAManuallySelectedRoot() {
        var first = recipe(X, A);
        var second = recipe(Y, A);
        var root = recipe(A, END);
        var base = items(X, 5, Y, 3);
        var plan = planner(base).plan(root, 8, false);
        assertItems(base, plan.requiredMaterials());
        assertEquals(5, step(plan, first).getAmount());
        assertEquals(3, step(plan, second).getAmount());
        assertEquals(Set.of(step(plan, first), step(plan, second)), plan.dependencies().get(step(plan, root)));
        assertItems(items(A, 8), planner(base).planOutput(A, 8).remainingItems());
        var failure = assertThrows(NoEnoughMaterialsException.class, () -> planner(base).plan(first, 8, true));
        assertItems(items(X, 3), failure.getMissingMaterials());
        assertEquals(5, failure.getCraftableBatches());
    }

    @Test
    void mixedOrderOnlyReportsTheUncoveredRemainderAndOffersARecheckedQuantity() {
        recipe(X, A);
        recipe(Y, A);
        var root = recipe(A, END);
        var base = items(X, 5, Y, 3);
        var failure = assertThrows(NoEnoughMaterialsException.class, () -> planner(base).plan(root, 10, true));
        assertItems(items(X, 2), failure.getMissingMaterials());
        assertEquals(8, failure.getCraftableBatches());
        assertItems(base, planner(base).plan(root, failure.getCraftableBatches(), false).requiredMaterials());
    }

    @Test
    void reversesAGreedySplitThatConsumesAllOfTheSharedIngredient() {
        var expensive = recipe(items(X, 2), items(A, 1));
        var cheaper = recipe(items(X, 1, Y, 1), items(A, 1));
        var base = items(X, 6, Y, 2);
        base.putKey(A, 30L);
        var plan = planner(base).planOutput(A, 4);
        assertEquals(2, step(plan, expensive).getAmount());
        assertEquals(2, step(plan, cheaper).getAmount());
        assertItems(items(X, 6, Y, 2), plan.requiredMaterials());
        assertItems(items(A, 4), plan.remainingItems());
        assertEquals(30L, base.getKey(A));
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 100_000})
    void backsOffTheMaximumShareWhenNeitherGreedyOrderCanFinish(int amount) {
        var first = recipe(items(X, 2, Y, 1), items(A, 1));
        var second = recipe(items(X, 1, Y, 2), items(A, 1));
        var base = items(X, amount * 3 / 2, Y, amount * 3 / 2);
        // 任一样板做最大批次都会耗尽另一张样板所需的材料。各做一半刚好用完。
        var plan = planner(base, new PlanningBudget(5000)).planOutput(A, amount);
        assertEquals(2, plan.steps().size());
        assertEquals(amount / 2, step(plan, first).getAmount());
        assertEquals(amount / 2, step(plan, second).getAmount());
        assertItems(base, plan.requiredMaterials());
        assertItems(items(A, amount), plan.remainingItems());
    }

    @Test
    void splitsLargeOrdersWithoutOneProbePerBatch() {
        recipe(X, A);
        recipe(Y, A);
        var base = items(X, 63_000, Y, 37_000);
        var plan = planner(base, new PlanningBudget(1000)).planOutput(A, 100_000);
        assertEquals(2, plan.steps().size());
        assertItems(base, plan.requiredMaterials());
        assertItems(items(A, 100_000), plan.remainingItems());
    }

    @Test
    void abandonsTheWholeFailedBranchIncludingItsIntermediateProduction() {
        recipe(X, B);
        recipe(items(B, 1, Y, 1), items(A, 1));
        var fallbackInput = recipe(X, C);
        var fallback = recipe(C, A);
        var root = recipe(A, END);
        var plan = planner(items(X, 1)).plan(root, 1, false);
        assertEquals(3, plan.steps().size());
        assertSame(fallbackInput, plan.steps().getFirst().getRecipe());
        assertSame(fallback, plan.steps().get(1).getRecipe());
        assertItems(items(X, 1), plan.requiredMaterials());
        assertItems(items(END, 1), plan.remainingItems());
    }

    @Test
    void reservesAScarceIngredientForTheSiblingThatHasNoAlternative() {
        recipe(X, A);
        recipe(Y, A);
        recipe(X, B);
        var root = recipe(items(A, 1, B, 1), items(END, 1));
        var plan = planner(items(X, 1, Y, 1)).plan(root, 1, false);
        assertItems(items(X, 1, Y, 1), plan.requiredMaterials());
        assertItems(items(END, 1), plan.remainingItems());
    }

    @Test
    void missingInputIsCountedOnceForTwoProductsOfTheSameBatch() {
        var split = recipe(items(X, 1), items(A, 1, B, 1));
        var root = recipe(items(A, 1, B, 1), items(END, 1));
        var plan = planner(items(X, 1)).plan(root, 1, false);
        assertEquals(Set.of(step(plan, split)), plan.dependencies().get(step(plan, root)));
        var missing = assertThrows(NoEnoughMaterialsException.class,
                () -> planner(new ItemHashMap<>()).plan(root, 1, false));
        assertItems(items(X, 1), missing.getMissingMaterials());
    }

    @Test
    void everyConsumerDependsOnTheProducerOfTheSharedSurplus() {
        var split = recipe(items(X, 1), items(A, 2));
        var left = recipe(A, B);
        var right = recipe(A, C);
        var root = recipe(items(B, 1, C, 1), items(END, 1));
        var plan = planner(items(X, 1)).plan(root, 1, false);
        assertEquals(4, plan.steps().size());
        assertEquals(Set.of(step(plan, split)), plan.dependencies().get(step(plan, left)));
        assertEquals(Set.of(step(plan, split)), plan.dependencies().get(step(plan, right)));
        assertEquals(Set.of(step(plan, left), step(plan, right)), plan.dependencies().get(step(plan, root)));
        assertSame(root, plan.steps().getLast().getRecipe());
    }

    @Test
    void borrowsOneMouldAndReusesItInAllEightBatches() {
        var moulding = recipe(items(X, 1, Y, 1), items(A, 1, Y, 1));
        var root = recipe(A, END);
        var plan = planner(items(X, 8, Y, 1)).plan(root, 8, false);
        assertItems(items(X, 8, Y, 1), plan.requiredMaterials());
        assertItems(items(END, 8, Y, 1), plan.remainingItems());
        assertEquals(8, step(plan, moulding).getAmount());
        var failure = assertThrows(NoEnoughMaterialsException.class, () -> planner(items(X, 8)).plan(root, 8, true));
        assertItems(items(Y, 1), failure.getMissingMaterials());
        assertEquals(0, failure.getCraftableBatches());
    }

    @Test
    void reusesTheMouldReturnedByALaterStepForEveryOrderMode() {
        var press = recipe(items(X, 1, Y, 1), items(A, 1));
        var process = recipe(A, B);
        var release = recipe(items(B, 1), items(END, 1, Y, 1));
        var base = items(X, 8, Y, 1);
        for (var plan : List.of(planner(base).plan(release, 8, true),
                planner(base).planOutput(release, END, 8, true), planner(base).planOutput(END, 8))) {
            assertEquals(8, plan.finalRecipeBatches());
            assertItems(base, plan.requiredMaterials());
            assertItems(items(END, 8, Y, 1), plan.remainingItems());
            assertEquals(24, plan.steps().size());
            for (int i = 0; i < plan.steps().size(); i++) {
                var step = plan.steps().get(i);
                assertSame(List.of(press, process, release).get(i % 3), step.getRecipe());
                assertEquals(1, step.getAmount());
                assertEquals(i == 0 ? Set.of() : Set.of(plan.steps().get(i - 1)), plan.dependencies().get(step));
            }
        }
    }

    @Test
    void nestedMouldCycleReportsOnlyTheMissingConsumablesAndCanBeReduced() {
        recipe(items(X, 1, Y, 1), items(A, 1));
        recipe(items(A, 1), items(B, 1, Y, 1));
        var root = recipe(B, END);
        var base = items(X, 5, Y, 1);
        var shortage = assertThrows(NoEnoughMaterialsException.class, () -> planner(base).plan(root, 8, true));
        assertItems(items(X, 3), shortage.getMissingMaterials());
        assertEquals(5, shortage.getCraftableBatches());
        var reduced = planner(base).plan(root, shortage.getCraftableBatches(), false);
        assertItems(base, reduced.requiredMaterials());
        assertItems(items(END, 5, Y, 1), reduced.remainingItems());
    }

    @Test
    void fixedBatchesCanUseIncreasingSeedStockWithoutChangingTheOrderSize() {
        recipe(items(A, 1, X, 1), items(B, 1));
        var root = recipe(items(B, 1), items(A, 2));
        var base = items(A, 1, X, 100_000);
        var plan = planner(base, new PlanningBudget(30_000)).plan(root, 100_000, true);
        assertEquals(100_000, plan.finalRecipeBatches());
        assertItems(base, plan.requiredMaterials());
        assertItems(items(A, 100_001), plan.remainingItems());
        assertTrue(plan.steps().size() < 100);
    }

    @Test
    void partiallyReturnedInputUsesThePeakDeficitBeforeTheLastReturn() {
        var root = recipe(items(X, 3), items(X, 2, END, 1));
        var plan = planner(items(X, 10)).plan(root, 8, false);
        assertItems(items(X, 10), plan.requiredMaterials());
        assertItems(items(X, 2, END, 8), plan.remainingItems());
    }

    @Test
    void replenishmentAddsTheRequestedNetAmountAndRetainsItsSeed() {
        var grow = recipe(items(A, 1, X, 1), items(A, 2));
        var plan = planner(items(A, 1, X, 8)).planOutput(A, 8);
        assertEquals(8, step(plan, grow).getAmount());
        assertItems(items(A, 1, X, 8), plan.requiredMaterials());
        assertItems(items(A, 9), plan.remainingItems());
        var root = recipe(items(A, 9), items(END, 1));
        var nested = planner(items(A, 1, X, 8)).plan(root, 1, false);
        assertItems(items(A, 1, X, 8), nested.requiredMaterials());
        assertItems(items(END, 1), nested.remainingItems());
    }

    @Test
    void replenishmentCountsTheTargetSpentByAnIntermediateRecipe() {
        // A + X -> B, B -> 2A。每轮最多能用已有 A 的数量作为种子，净增量只有 1。
        var convert = recipe(items(A, 1, X, 1), items(B, 1));
        var grow = recipe(items(B, 1), items(A, 2));
        var base = items(A, 1, X, 100_000);
        var plan = planner(base, new PlanningBudget(30_000)).planOutput(A, 100_000);
        assertItems(base, plan.requiredMaterials());
        assertItems(items(A, 100_001), plan.remainingItems());
        assertTrue(plan.steps().size() < 100);
        assertEquals(100_000, plan.finalRecipeBatches());
        // 末尾的小批次可能只消耗更早轮次的余量。按先进先出逐个核对种子来源，
        // 既不能漏掉实际供料的步骤，也不要求无关批次串行等待。
        var seeds = new ArrayDeque<CraftStep>();
        for (int i = 0; i < plan.steps().size(); i += 2) {
            CraftStep input = plan.steps().get(i);
            CraftStep output = plan.steps().get(i + 1);
            assertSame(convert, input.getRecipe());
            assertSame(grow, output.getRecipe());
            assertEquals(input.getAmount(), output.getAmount());
            assertEquals(Set.of(input), plan.dependencies().get(output));
            var sources = new HashSet<CraftStep>();
            for (long n = i == 0 ? 1 : 0; n < input.getAmount(); n++) sources.add(seeds.remove());
            assertEquals(sources, plan.dependencies().get(input));
            for (long n = 0; n < 2 * output.getAmount(); n++) seeds.add(output);
        }
        assertEquals(100_001, seeds.size());
        var missing = assertThrows(NoEnoughMaterialsException.class,
                () -> planner(items(A, 1, X, 2)).planOutput(A, 4));
        assertItems(items(X, 2), missing.getMissingMaterials());
        assertItems(items(A, 1, X, 100_000), base);
    }

    @Test
    void productOrdersRoundUpAndOfferOnlyWholeBatchesOfTheChosenPattern() {
        var root = recipe(items(X, 1), items(END, 4));
        recipe(Y, END);
        var plan = planner(items(X, 26, Y, 101)).planOutput(root, END, 101, true);
        assertEquals(26, plan.finalRecipeBatches());
        assertItems(items(X, 26), plan.requiredMaterials());
        assertItems(items(END, 104), plan.remainingItems());
        var shortage = assertThrows(NoEnoughMaterialsException.class,
                () -> planner(items(X, 25, Y, 101)).planOutput(root, END, 101, true));
        assertItems(items(X, 1), shortage.getMissingMaterials());
        assertEquals(100, shortage.getCraftableProducts());
        assertEquals(0, shortage.getCraftableBatches());
    }

    @Test
    void complexLockedRootUsesNetProductAmountOnce() {
        // 返还模具时必须走库存模拟，成品数只能换算一次。
        var root = recipe(items(X, 1, C, 1), items(END, 4, C, 1));
        var plan = planner(items(X, 26, C, 1)).planOutput(root, END, 101, true);
        assertEquals(26, plan.finalRecipeBatches());
        assertEquals(26, step(plan, root).getAmount());
        assertItems(items(X, 26, C, 1), plan.requiredMaterials());
        assertItems(items(END, 104, C, 1), plan.remainingItems());
    }

    @Test
    void countsIntermediateByproductsWhenChoosingHowManyLockedBatchesToRun() {
        var split = recipe(items(X, 1), items(B, 1, A, 1));
        var root = recipe(B, A);
        for (long available : new long[] {1, 2}) {
            var plan = planner(items(X, available)).planOutput(root, A, 2, true);
            assertEquals(1, plan.finalRecipeBatches());
            assertEquals(1, step(plan, split).getAmount());
            assertEquals(Set.of(step(plan, split)), plan.dependencies().get(step(plan, root)));
            assertItems(items(X, 1), plan.requiredMaterials());
            assertItems(items(A, 2), plan.remainingItems());
        }
        var batchOrder = planner(items(X, 2)).plan(root, 2, false);
        assertEquals(2, batchOrder.finalRecipeBatches());
        assertItems(items(A, 4), batchOrder.remainingItems());
        var missing = assertThrows(NoEnoughMaterialsException.class,
                () -> planner(items(X, 1)).planOutput(root, A, 4, true));
        assertItems(items(X, 1), missing.getMissingMaterials());
        assertEquals(2, missing.getCraftableProducts());
    }

    @Test
    void coProductsUseStoredIntermediatesBeforeProbingAdditionalBatches() {
        var root = recipe(items(B, 1), items(A, 2));
        var split = recipe(items(X, 1), items(B, 3, A, 2));
        // 已有的两份 B 不附带 A，补做一批可再供应三份 B 和两份 A。
        var base = items(B, 2, X, 1);
        var plan = planner(base).planOutput(root, A, 11, true);
        assertEquals(5, plan.finalRecipeBatches());
        assertEquals(1, step(plan, split).getAmount());
        assertItems(base, plan.requiredMaterials());
        assertItems(items(A, 12), plan.remainingItems());
        var restock = planner(base).planOutput(A, 11);
        assertItems(base, restock.requiredMaterials());
        assertItems(items(A, 12), restock.remainingItems());
    }

    @Test
    void productOrderWithCoProductsUsesLogarithmicProbes() {
        recipe(items(X, 1), items(B, 1, A, 2));
        var root = recipe(B, A);
        var plan = planner(items(X, 100_000), new PlanningBudget(1000)).planOutput(root, A, 100_000, true);
        assertEquals(33_334, plan.finalRecipeBatches());
        assertItems(items(X, 33_334), plan.requiredMaterials());
        assertItems(items(A, 100_002), plan.remainingItems());
    }

    @Test
    void productOrderAndShortageSuggestionBothAccountForSpentSeeds() {
        recipe(items(A, 1, X, 1), items(B, 1));
        var root = recipe(items(B, 1), items(A, 2));
        var base = items(A, 1, X, 5);
        var failure = assertThrows(NoEnoughMaterialsException.class,
                () -> planner(base).planOutput(root, A, 8, true));
        assertItems(items(X, 3), failure.getMissingMaterials());
        assertEquals(5, failure.getCraftableProducts());
        var plan = planner(base).planOutput(root, A, failure.getCraftableProducts(), true);
        assertEquals(5, plan.finalRecipeBatches());
        assertItems(base, plan.requiredMaterials());
        assertItems(items(A, 6), plan.remainingItems());
    }

    @Test
    void rejectsAnUnseededCycleButCanTakeAnIndependentAlternative() {
        recipe(B, A);
        recipe(A, B);
        var root = recipe(A, END);
        var failure = assertThrows(CraftPlanningException.class,
                () -> planner(new ItemHashMap<>()).plan(root, 1, false));
        assertEquals(CYCLE, failure.getReason());
        recipe(X, C);
        recipe(C, A);
        var plan = planner(items(X, 1)).plan(root, 1, false);
        assertItems(items(X, 1), plan.requiredMaterials());
        assertItems(items(END, 1), plan.remainingItems());
    }

    @Test
    void restockingCannotSpendTheExistingTargetOnlyToReturnIt() {
        recipe(A, B);
        recipe(B, A);
        var base = items(A, 1);
        var failure = assertThrows(CraftPlanningException.class, () -> planner(base).planOutput(A, 1));
        assertEquals(CYCLE, failure.getReason());
        assertItems(items(A, 1), base);
    }

    @Test
    void aReturnedToolCannotRestockItself() {
        recipe(items(X, 1, Y, 1), items(END, 1, Y, 1));
        var failure = assertThrows(CraftPlanningException.class,
                () -> planner(items(X, 1, Y, 1)).planOutput(Y, 1));
        assertEquals(UNAVAILABLE, failure.getReason());
    }

    @Test
    void sameMaterialAndHashButDifferentMetadataStayDistinct() {
        ItemKey other = key(-1);
        assertEquals(X.hashCode(), other.hashCode());
        assertNotEquals(X, other);
        var root = recipe(X, END);
        var failure = assertThrows(NoEnoughMaterialsException.class, () -> planner(items(other, 8)).plan(root, 8, false));
        assertItems(items(X, 8), failure.getMissingMaterials());
        assertItems(items(X, 8), planner(items(key(1), 8)).plan(root, 8, false).requiredMaterials());
        recipe(other, END);
        assertItems(items(other, 8), planner(items(other, 8)).planOutput(END, 8).requiredMaterials());
    }

    @Test
    void onlyOffersTheLargestSuccessfulOrderWhenRequested() {
        var root = recipe(X, END);
        var base = items(X, 547);
        var failure = assertThrows(NoEnoughMaterialsException.class, () -> planner(base).plan(root, 1000, true));
        assertItems(items(X, 453), failure.getMissingMaterials());
        assertEquals(547, failure.getCraftableBatches());
        assertItems(items(X, 547), base);
        var silent = assertThrows(NoEnoughMaterialsException.class, () -> planner(base).plan(root, 1000, false));
        assertEquals(0, silent.getCraftableBatches());
    }

    @Test
    void distinguishesUnavailableDevicesFromMissingIngredients() {
        var root = recipe(A, END);
        var snapshot = new PlanningSnapshot(1, recipes, Map.of(), Map.of(), Map.of(), Map.of(), 0,
                Map.of(END, List.of(root)), Set.of(A));
        var planner = new CraftPlanner(snapshot, new ItemHashMap<>(), new PlanningBudget());
        assertEquals(UNAVAILABLE, assertThrows(CraftPlanningException.class,
                () -> planner.plan(root, 1, false)).getReason());
    }

    @Test
    void roundsUpExactlyAboveTheDoublePrecisionBoundary() {
        long target = (1L << 53) + 1;
        long batches = (1L << 52) + 1;
        recipe(items(X, 1), items(END, 2));
        var plan = planner(items(X, batches)).planOutput(END, target);
        assertItems(items(X, batches), plan.requiredMaterials());
        assertItems(items(END, target + 1), plan.remainingItems());
    }

    @Test
    void elevenLevelsOfCompressionCannotWrapToZero() {
        for (int i = 0; i < 10; i++) recipe(items(key(i), 64), items(key(i + 1), 1));
        var root = recipe(items(key(10), 64), items(key(11), 1));
        var failure = assertThrows(CraftPlanningException.class,
                () -> planner(new ItemHashMap<>()).plan(root, 1, false));
        assertEquals(OVERFLOW, failure.getReason());
    }

    @Test
    void mergedRequirementsCannotOverflowEvenIfEachBranchFits() {
        recipe(X, A);
        recipe(X, B);
        var root = recipe(items(A, 1, B, 1), items(END, 1));
        var failure = assertThrows(CraftPlanningException.class,
                () -> planner(new ItemHashMap<>()).plan(root, Long.MAX_VALUE / 2 + 1, false));
        assertEquals(OVERFLOW, failure.getReason());
    }

    @Test
    void budgetAndInterruptStopPlanningWithoutChangingTheSnapshot() {
        var root = recipe(X, END);
        var base = items(X, 1);
        assertEquals(BUDGET, assertThrows(CraftPlanningException.class,
                () -> planner(base, new PlanningBudget(0)).plan(root, 1, true)).getReason());
        Thread.currentThread().interrupt();
        try {
            assertEquals(INTERRUPTED, assertThrows(CraftPlanningException.class,
                    () -> planner(base).plan(root, 1, true)).getReason());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        assertItems(items(X, 1), base);
    }

    @Test
    void hundredThousandBatchesArePlannedInBulk() {
        var root = recipe(items(X, 2), items(END, 4));
        var plan = planner(items(X, 200_000), new PlanningBudget(100)).plan(root, 100_000, false);
        assertEquals(1, plan.steps().size());
        assertEquals(100_000, plan.steps().getFirst().getAmount());
        assertItems(items(X, 200_000), plan.requiredMaterials());
        assertItems(items(END, 400_000), plan.remainingItems());
    }

    @Test
    void longAcyclicChainNeedsNoJavaRecursion() {
        for (int i = 0; i < 4095; i++) recipe(key(i), key(i + 1));
        var root = recipe(key(4095), key(4096));
        var plan = planner(items(key(0), 1)).plan(root, 1, false);
        assertEquals(4096, plan.steps().size());
        assertItems(items(key(0), 1), plan.requiredMaterials());
        assertItems(items(key(4096), 1), plan.remainingItems());

        // 缺料二分时只需判断汇总到叶节点的需求，不要每轮重建 4096 步的依赖和预扣表。
        var missing = assertThrows(NoEnoughMaterialsException.class,
                () -> planner(items(key(0), 54_321), new PlanningBudget(220_000)).plan(root, 100_000, true));
        assertItems(items(key(0), 45_679), missing.getMissingMaterials());
        assertEquals(54_321, missing.getCraftableBatches());
    }

    @Test
    void aLongChainWithByproductsAlsoUsesAnExplicitStack() {
        ItemKey spare = key(9000);
        recipe(items(key(0), 1), items(key(1), 1, spare, 2));
        for (int i = 1; i < 4095; i++) recipe(key(i), key(i + 1));
        var root = recipe(key(4095), key(4096));
        var plan = planner(items(key(0), 1)).plan(root, 1, false);
        assertEquals(4096, plan.steps().size());
        assertItems(items(key(0), 1), plan.requiredMaterials());
        assertItems(items(key(4096), 1, spare, 2), plan.remainingItems());
    }

    @Test
    void independentRootByproductDoesNotForceRepeatedExpansionOfSharedInputs() {
        var subassembly = sharedDiamonds(16);
        var root = recipe(items(key(48), 1), items(key(49), 2, key(50), 1));
        var required = items(key(0), 1L << 16);
        var plan = planner(required, new PlanningBudget(5000)).plan(root, 1, false);
        assertEquals(49, plan.steps().size());
        assertEquals(Set.of(step(plan, subassembly)), plan.dependencies().get(step(plan, root)));
        assertItems(required, plan.requiredMaterials());
        assertItems(items(key(49), 2, key(50), 1), plan.remainingItems());
        var automatic = planner(required, new PlanningBudget(5000)).planOutput(key(49), 2);
        assertItems(required, automatic.requiredMaterials());
        assertItems(plan.remainingItems(), automatic.remainingItems());
    }

    private CraftingRecipe sharedDiamonds(int levels) {
        for (int i = 0; i < levels * 3; i += 3) {
            recipe(key(i), key(i + 1));
            recipe(key(i), key(i + 2));
            recipe(items(key(i + 1), 1, key(i + 2), 1), items(key(i + 3), 1));
        }
        return recipes.getLast();
    }

    @ParameterizedTest
    @ValueSource(ints = {8, 12, 16})
    void sharedDiamondsExpandInProportionToGraphSizeEvenWhenMissing(int levels) {
        var root = sharedDiamonds(levels);
        var required = items(key(0), 1L << levels);
        var successful = planner(required, new PlanningBudget(5000));
        inputReads = 0;
        var plan = successful.plan(root, 1, false);
        assertEquals(levels * 3, plan.steps().size());
        assertItems(required, plan.requiredMaterials());
        assertTrue(inputReads <= recipes.size() * 4, () -> "输入表读取次数 " + inputReads);
        var empty = planner(new ItemHashMap<>(), new PlanningBudget(5000));
        inputReads = 0;
        var failure = assertThrows(NoEnoughMaterialsException.class, () -> empty.plan(root, 1, false));
        assertItems(required, failure.getMissingMaterials());
        assertTrue(inputReads <= recipes.size() * 4, () -> "缺料时输入表读取次数 " + inputReads);
    }
}
