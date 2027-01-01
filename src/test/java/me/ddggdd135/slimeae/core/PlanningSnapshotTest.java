package me.ddggdd135.slimeae.core;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.ddggdd135.slimeae.api.autocraft.CraftType;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.interfaces.IMERealCraftDevice;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo.PlanningSnapshot;
import me.ddggdd135.slimeae.core.NetworkInfo.RecipeRefreshState;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.junit.jupiter.api.Test;

class PlanningSnapshotTest {
    private final ItemKey target = mock(ItemKey.class);
    private final ItemKey mould = mock(ItemKey.class);

    private CraftingRecipe pattern(long amount) {
        CraftingRecipe recipe = mock(CraftingRecipe.class);
        ItemHashMap<Long> outputs = new ItemHashMap<>();
        outputs.putKey(target, amount);
        outputs.putKey(mould, 1L);
        when(recipe.getOutputAmounts()).thenReturn(outputs);
        when(recipe.netOutput(target)).thenReturn(amount);
        when(recipe.netOutput(mould)).thenReturn(0L);
        return recipe;
    }

    @Test
    void indexesPatternsInHolderAndSlotOrderWithoutDuplicatingProvidersOrReturnedTools() {
        var first = pattern(1);
        var second = pattern(2);
        var third = pattern(3);
        Location left = new Location(null, -2, 0, 0);
        Location right = new Location(null, 6, 0, 0);
        var state = new RecipeRefreshState(List.of(right, left));
        state.holders.addAll(state.children);
        state.newSpeeds.put(null, 1); // 测试样板不初始化需要服务器图标的 CraftType
        while (!state.holders.isEmpty()) {
            Location holder = state.holders.remove();
            state.newRecipeMap.put(holder, new LinkedHashSet<>());
            if (holder.equals(left)) {
                state.index(holder, first);
                state.index(holder, second);
            } else {
                state.index(holder, third);
                state.index(holder, first);
            }
        }
        Block device = mock(Block.class);
        Block[] devices = {device};
        var snapshot = new PlanningSnapshot(42, state.recipeHolders.keySet(), Map.of(), Map.of(),
                state.recipeHolders, Map.of(left, devices), 0, state.candidates, Set.of(target));
        state.candidates.get(target).clear();
        state.recipeHolders.get(first).clear();
        devices[0] = null;
        assertEquals(List.of(first, second, third), snapshot.candidates().get(target));
        assertEquals(List.of(left, right), snapshot.recipeToHolders().get(first));
        assertTrue(snapshot.unavailableOutputs().isEmpty());
        assertEquals(Map.of(target, first), snapshot.byOutput());
        assertFalse(snapshot.candidates().containsKey(mould));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.candidates().get(target).clear());
        snapshot.devicesCache().get(left)[0] = null;
        assertSame(device, snapshot.devicesCache().get(left)[0]);
    }

    @Test
    void countsOnlyDistinctCompatibleMachinesForReturnedTools() {
        var recipe = pattern(1);
        var inputs = new ItemHashMap<Long>();
        inputs.putKey(mould, 1L);
        when(recipe.getCraftType()).thenReturn(CraftType.COOKING);
        when(recipe.getInputAmounts()).thenReturn(inputs);
        var first = new Location(null, 1, 0, 0);
        var second = new Location(null, 3, 0, 0);
        var state = new RecipeRefreshState(List.of(first, second));
        var shared = mock(Block.class);
        var other = mock(Block.class);
        var allocator = mock(IMERealCraftDevice.class);
        when(allocator.isSupport(shared, recipe)).thenReturn(true);
        when(allocator.isSupport(other, recipe)).thenReturn(true);
        state.realDevices.put(shared, allocator);
        state.realDevices.put(mock(Block.class), allocator);
        state.newRecipeMap.put(first, new LinkedHashSet<>());
        state.index(first, recipe);
        assertEquals(1, state.realDeviceCounts.get(recipe));
        state.realDevices.put(other, allocator);
        state.newRecipeMap.put(second, new LinkedHashSet<>());
        state.index(second, recipe);
        assertEquals(2, state.realDeviceCounts.get(recipe));
        var snapshot = new PlanningSnapshot(1, Set.of(recipe), Map.of(), Map.of(),
                state.recipeHolders, Map.of(), 0, state.candidates, Set.of(), state.realDeviceCounts, 1);
        state.realDeviceCounts.clear();
        assertEquals(2, snapshot.realDeviceCounts().get(recipe));
        assertEquals(1, snapshot.parallelBatches(recipe));
    }

    @Test
    void legacyPreferredPatternCannotHideAlternativesOrAddAnUnavailablePattern() {
        CraftingRecipe first = pattern(1);
        CraftingRecipe second = pattern(2);
        var recipes = new LinkedHashSet<>(List.of(first, second));
        var preferred = new PlanningSnapshot(1, recipes, Map.of(target, second), Map.of());
        var removed = new PlanningSnapshot(2, recipes, Map.of(target, pattern(3)), Map.of());
        assertEquals(List.of(second, first), preferred.candidates().get(target));
        assertEquals(List.of(first, second), removed.candidates().get(target));
    }
}
