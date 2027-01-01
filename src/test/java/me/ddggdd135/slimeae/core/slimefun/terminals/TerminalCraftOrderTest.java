package me.ddggdd135.slimeae.core.slimefun.terminals;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.AutoCraftingTask;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.exceptions.NoEnoughMaterialsException;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.terminals.TerminalCraftOrder.Quantity;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TerminalCraftOrderTest {
    @Test
    void bothTerminalsOfferEveryNetProductAndSkipReturnedTools() {
        var recipe = mock(CraftingRecipe.class);
        var inputs = new ItemHashMap<Long>();
        var outputs = new ItemHashMap<Long>();
        var mold = ItemKey.fromSingle(mock(ItemStack.class));
        var first = ItemKey.fromSingle(mock(ItemStack.class));
        var second = ItemKey.fromSingle(mock(ItemStack.class));
        inputs.putKey(mold, 1L);
        outputs.putKey(mold, 1L);
        outputs.putKey(first, 4L);
        outputs.putKey(second, 3L);
        when(recipe.getInputAmounts()).thenReturn(inputs);
        when(recipe.getOutputAmounts()).thenReturn(outputs);
        when(recipe.netOutput(any())).thenCallRealMethod();
        var index = TerminalSearchIndex.instance();
        try (var plugin = mockStatic(SlimeAEPlugin.class)) {
            var instance = mock(SlimeAEPlugin.class);
            when(instance.getConfig()).thenReturn(new YamlConfiguration());
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            var network = mock(NetworkInfo.class);
            when(network.getRecipes()).thenReturn(Set.of(recipe));
            var viewer = new METerminal.ViewerState(UUID.randomUUID(), List.of());
            var page = new METerminal.PageKey("stock", 1, "", 1, viewer);
            for (var key : outputs.sourceKeySet()) {
                when(key.getItemStack().getType()).thenReturn(Material.PAPER);
                index.indexText(key, new TerminalSearchIndex.SearchText("paper", "paper", null, "", ""));
            }
            for (var mode : List.of(TerminalQuery.Mode.PLANNING, TerminalQuery.Mode.COMBINED)) {
                var capture = new TerminalSnapshot(mode, network, page, new ItemHashMap<>(), null);
                assertTrue(capture.advance());
                var rows = capture.freeze().execute().rows();
                assertEquals(2, rows.size());
                assertTrue(rows.stream().allMatch(TerminalQuery.Row::craftable));
                assertEquals(Set.of(first, second), rows.stream()
                        .map(row -> capture.templates.get(row.index()).key()).collect(Collectors.toSet()));
            }
        } finally {
            index.clear();
        }
    }

    @Test
    void searchingForAByproductPreservesBothPatternsButListsCombinedStockOnlyOnce() {
        var product = ItemKey.fromSingle(mock(ItemStack.class));
        var other = ItemKey.fromSingle(mock(ItemStack.class));
        var first = mock(CraftingRecipe.class);
        var second = mock(CraftingRecipe.class);
        var stock = new ItemHashMap<Long>();
        stock.putKey(product, 17L);
        for (var recipe : List.of(first, second)) {
            var outputs = new ItemHashMap<Long>();
            outputs.putKey(product, recipe == first ? 4L : 2L);
            outputs.putKey(other, 1L);
            when(recipe.getInputAmounts()).thenReturn(new ItemHashMap<>());
            when(recipe.getOutputAmounts()).thenReturn(outputs);
            when(recipe.netOutput(any())).thenCallRealMethod();
        }
        var index = TerminalSearchIndex.instance();
        try (var plugin = mockStatic(SlimeAEPlugin.class)) {
            var instance = mock(SlimeAEPlugin.class);
            when(instance.getConfig()).thenReturn(new YamlConfiguration());
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            var network = mock(NetworkInfo.class);
            when(network.getRecipes()).thenReturn(Set.of(first, second));
            var viewer = new METerminal.ViewerState(UUID.randomUUID(), List.of());
            var page = new METerminal.PageKey("stock", 1, "gear", 1, viewer);
            when(product.getItemStack().getType()).thenReturn(Material.PAPER);
            when(other.getItemStack().getType()).thenReturn(Material.PAPER);
            index.indexText(product, new TerminalSearchIndex.SearchText("paper", "gear", null, "", ""));
            index.indexText(other, new TerminalSearchIndex.SearchText("paper", "plate", null, "", ""));
            for (var mode : List.of(TerminalQuery.Mode.PLANNING, TerminalQuery.Mode.COMBINED)) {
                var capture = new TerminalSnapshot(mode, network, page, stock, null);
                while (capture.advance()) {
                    // 采集所有样板与已有库存，再执行搜索。
                }
                var rows = capture.freeze().execute().rows();
                assertEquals(mode == TerminalQuery.Mode.PLANNING ? 2 : 1, rows.size());
                for (var row : rows) {
                    assertTrue(row.craftable());
                    assertEquals(17L, row.amount());
                    assertEquals(product, capture.templates.get(row.index()).key());
                }
                if (mode == TerminalQuery.Mode.PLANNING) {
                    assertEquals(Set.of(first, second), rows.stream()
                            .map(row -> capture.templates.get(row.index()).recipe()).collect(Collectors.toSet()));
                }
            }
        } finally {
            index.clear();
        }
    }

    @Test
    void combinedTerminalLocksTheSelectedRecipeAndPreservesTheOrderMode() {
        var player = mock(Player.class);
        var menu = mock(BlockMenu.class);
        var target = mock(ItemKey.class);
        var first = mock(CraftingRecipe.class);
        var second = mock(CraftingRecipe.class);
        var recipes = List.of(first, second);
        try (var plugin = mockStatic(SlimeAEPlugin.class);
                var selection = mockStatic(RecipeSelectMenu.class);
                var orders = mockStatic(TerminalCraftOrder.class)) {
            var instance = mock(SlimeAEPlugin.class);
            when(instance.getConfig()).thenReturn(new YamlConfiguration());
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            var network = mock(NetworkInfo.class);
            var snapshot = mock(NetworkInfo.PlanningSnapshot.class);
            when(network.getPlanningSnapshot()).thenReturn(snapshot);
            when(snapshot.candidates()).thenReturn(Map.of(target, recipes));
            orders.when(() -> TerminalCraftOrder.chooseRecipe(eq(player), eq(menu), eq(network), eq(target), anyBoolean()))
                    .thenCallRealMethod();
            TerminalCraftOrder.chooseRecipe(player, menu, network, target, true);
            var callback = ArgumentCaptor.forClass(RecipeSelectMenu.RecipeSelectCallback.class);
            selection.verify(() -> RecipeSelectMenu.openOrder(eq(player), eq(recipes), eq(target), any(), callback.capture()));
            orders.verify(() -> TerminalCraftOrder.prompt(any(), any(), any(), any(), any(), anyBoolean()), never());
            callback.getValue().onSelect(second);
            orders.verify(() -> TerminalCraftOrder.prompt(player, menu, network, second, target, true));

            when(snapshot.candidates()).thenReturn(Map.of(target, List.of(first)));
            TerminalCraftOrder.chooseRecipe(player, menu, network, target, false);
            selection.verifyNoMoreInteractions();
            orders.verify(() -> TerminalCraftOrder.prompt(player, menu, network, first, target, false));
        }
    }

    @Test
    void normalClickKeepsBatchSemanticsAndShiftRequestsTheFullNetAmountFromTheSameRecipe() {
        var recipe = mock(CraftingRecipe.class);
        var target = mock(ItemKey.class);
        when(recipe.netOutput(target)).thenReturn(4L);
        try (var plugin = mockStatic(SlimeAEPlugin.class);
                var tasks = mockStatic(AutoCraftingTask.class)) {
            var instance = mock(SlimeAEPlugin.class);
            when(instance.getConfig()).thenReturn(new YamlConfiguration());
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            var network = mock(NetworkInfo.class);
            new Quantity(101, false).calculate(network, recipe, target, task -> {}, error -> {});
            tasks.verify(() -> AutoCraftingTask.createAsync(eq(network), eq(recipe), eq(101L), any(), any()));
            new Quantity(101, true).calculate(network, recipe, target, task -> {}, error -> {});
            tasks.verify(() -> AutoCraftingTask.createForOutputAsync(
                    eq(network), eq(recipe), eq(target), eq(101L), any(), any()));
            tasks.verifyNoMoreInteractions();
        }
    }

    @Test
    void previewShowsNetStockAfterAllIntermediateStepsAndBatchRounding() {
        var task = mock(AutoCraftingTask.class);
        var target = mock(ItemKey.class);
        when(task.getCount()).thenReturn(26L);
        when(task.getPlannedNetOutput(target)).thenReturn(104L, 26L, 0L, -1L);
        assertEquals("目标净增 101 个，26 批，预计净增 104 个", new Quantity(101, true).previewLabel(task, target));
        var batches = new Quantity(26, false);
        assertEquals("26 批，预计净增 26 个", batches.previewLabel(task, target));
        assertEquals("26 批，预计库存不变", batches.previewLabel(task, target));
        assertEquals("26 批，预计净减 1 个", batches.previewLabel(task, target));
    }

    @Test
    void shortageOfferIsOptionalAndPreservesOriginalRequest() {
        var shortage = mock(NoEnoughMaterialsException.class);
        when(shortage.getCraftableBatches()).thenReturn(25L);
        when(shortage.getCraftableProducts()).thenReturn(0L, 101L, 102L, 100L, 547L, 500L);
        Quantity original = new Quantity(101, true);
        assertTrue(original.partial(shortage).isEmpty());
        assertTrue(original.partial(shortage).isEmpty());
        assertTrue(original.partial(shortage).isEmpty());
        assertEquals(new Quantity(100, true), original.partial(shortage).orElseThrow());
        assertEquals(new Quantity(25, false), new Quantity(26, false).partial(shortage).orElseThrow());
        Quantity requested = new Quantity(1_000, true);
        Quantity firstOffer = requested.partial(shortage).orElseThrow();
        assertEquals("目标净增 547 个", firstOffer.label());
        assertEquals(new Quantity(500, true), firstOffer.partial(shortage).orElseThrow());
        assertEquals(new Quantity(1_000, true), requested);
    }

    @Test
    void nonPositiveQuantitiesCannotBecomeOrders() {
        assertThrows(IllegalArgumentException.class, () -> new Quantity(0, false));
        assertThrows(IllegalArgumentException.class, () -> new Quantity(-1, true));
    }
}
