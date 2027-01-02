package me.ddggdd135.slimeae.core.slimefun.terminals;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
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
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkData;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.terminals.TerminalCraftOrder.Quantity;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

class TerminalCraftOrderTest {
    @Test
    void calculationsUseChatAndDiscardSupersededOrAbandonedResults() {
        var player = mock(Player.class);
        var view = mock(InventoryView.class);
        var inventory = mock(Inventory.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.isOnline()).thenReturn(true);
        when(player.getOpenInventory()).thenReturn(view);
        when(view.getTopInventory()).thenReturn(inventory);
        var first = TerminalCraftOrder.Calculation.begin(player);
        var latest = TerminalCraftOrder.Calculation.begin(player);
        assertFalse(first.claim(player));
        assertTrue(latest.claim(player));
        assertFalse(latest.claim(player));
        latest.report(player);
        verify(player, times(2)).sendMessage(ColorService.component("&a&l计算中..."));
        verify(player).sendMessage(argThat((Component message) ->
                LegacyComponentSerializer.legacySection().serialize(message).matches("§a计算完成！耗时[0-9]+ms")));
        var abandoned = TerminalCraftOrder.Calculation.begin(player);
        when(view.getTopInventory()).thenReturn(mock(Inventory.class));
        assertFalse(abandoned.claim(player));
        var offline = TerminalCraftOrder.Calculation.begin(player);
        when(player.isOnline()).thenReturn(false);
        assertFalse(offline.claim(player));
    }

    @Test
    void shortageListsEachMaterialAndItsFullQuantityInChat() {
        var player = mock(Player.class);
        var iron = mock(ItemStack.class);
        var chip = mock(ItemStack.class);
        var missing = new ItemHashMap<Long>();
        missing.putKey(ItemKey.fromSingle(iron), 12L);
        missing.putKey(ItemKey.fromSingle(chip), 3_000_000_000L);
        try (var names = mockStatic(ItemUtils.class)) {
            names.when(() -> ItemUtils.getItemName(iron)).thenReturn("铁锭");
            names.when(() -> ItemUtils.getItemName(chip)).thenReturn("处理器");
            TerminalCraftOrder.sendMissingMaterials(player, new NoEnoughMaterialsException(missing));
        }
        verify(player).sendMessage(ColorService.component("&c&l没有足够的材料:"));
        verify(player).sendMessage(ColorService.component("  &e- &f铁锭 &cx 12"));
        verify(player).sendMessage(ColorService.component("  &e- &f处理器 &cx 3000000000"));
        verifyNoMoreInteractions(player);
    }

    @Test
    void singleProductHintIgnoresReturnedToolsButRejectsExtraProducts() {
        var target = ItemKey.fromSingle(mock(ItemStack.class));
        var returnedTool = ItemKey.fromSingle(mock(ItemStack.class));
        var byproduct = ItemKey.fromSingle(mock(ItemStack.class));

        var inputs = new ItemHashMap<Long>();
        inputs.putKey(returnedTool, 1L);
        var outputs = new ItemHashMap<Long>();
        outputs.putKey(target, 1L);
        outputs.putKey(returnedTool, 1L);

        var recipe = mock(CraftingRecipe.class);
        when(recipe.getInputAmounts()).thenReturn(inputs);
        when(recipe.getOutputAmounts()).thenReturn(outputs);
        when(recipe.netOutput(any())).thenCallRealMethod();
        assertTrue(TerminalCraftOrder.singleProduct(recipe, target));

        outputs.putKey(byproduct, 1L);
        assertFalse(TerminalCraftOrder.singleProduct(recipe, target));

        outputs.putKey(byproduct, 0L);
        outputs.putKey(target, 2L);
        assertFalse(TerminalCraftOrder.singleProduct(recipe, target));

        inputs.putKey(target, 1L);
        assertTrue(TerminalCraftOrder.singleProduct(recipe, target));
    }

    private static CraftingRecipe produces(ItemKey target, long amount) {
        var recipe = mock(CraftingRecipe.class);
        var outputs = new ItemHashMap<Long>();
        outputs.putKey(target, amount);
        when(recipe.getOutputAmounts()).thenReturn(outputs);
        when(recipe.getInputAmounts()).thenReturn(new ItemHashMap<>());
        when(recipe.netOutput(any())).thenCallRealMethod();
        return recipe;
    }

    @Test
    void combinedHintKeepsQuantityControlsWhenAnyPatternHasMultipleNetProducts() {
        var target = ItemKey.fromSingle(mock(ItemStack.class));
        var single = produces(target, 1);
        var multi = produces(target, 2);
        var snapshot = mock(NetworkInfo.PlanningSnapshot.class);
        when(snapshot.candidates()).thenReturn(Map.of(target, List.of(single, multi)));
        assertEquals("&b右键按批次下单 &7| &bShift 右键按成品数量下单",
                TerminalCraftOrder.combinedHint(snapshot, target));

        var anotherSingle = produces(target, 1);
        when(snapshot.candidates()).thenReturn(Map.of(target, List.of(single, anotherSingle)));
        assertEquals("&b右键下单", TerminalCraftOrder.combinedHint(snapshot, target));

        when(snapshot.candidates()).thenReturn(Map.of());
        assertNull(TerminalCraftOrder.combinedHint(snapshot, target));
    }

    @ParameterizedTest(name = "同库存换样板，是否换网 = {0}")
    @ValueSource(booleans = {false, true})
    void combinedHintRefreshesWithUnchangedStockAfterRecipeOrNetworkChange(boolean switchNetwork) {
        var location = new Location(null, 1, 2, 3);
        var block = mock(Block.class);
        var menu = mock(BlockMenu.class);
        var inventory = mock(Inventory.class);
        var player = mock(Player.class);
        when(block.getLocation()).thenReturn(location);
        when(menu.hasViewer()).thenReturn(true);
        when(menu.getInventory()).thenReturn(inventory);
        when(inventory.getViewers()).thenReturn(List.of(player));
        var terminal = mock(MEAllInOneTerminal.class);
        when(terminal.queryMode()).thenCallRealMethod();
        when(terminal.getFilter(block)).thenReturn("paper");
        when(terminal.getDisplaySlots()).thenReturn(new int[] {0});
        doCallRealMethod().when(terminal).updateGui(block);
        doCallRealMethod().when(terminal).renderSlot(
                any(), any(), any(), any(), anyInt(), any(), any(), anyLong(), anyBoolean());

        var stack = mock(ItemStack.class, RETURNS_SELF);
        var meta = mock(ItemMeta.class);
        when(stack.getType()).thenReturn(Material.PAPER);
        when(stack.getMaxStackSize()).thenReturn(64);
        when(stack.getItemMeta()).thenReturn(meta);
        when(meta.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
        var target = ItemKey.fromSingle(stack);
        var stock = new ItemHashMap<Long>();
        stock.putKey(target, 7L);
        var storage = mock(StorageCollection.class);
        when(storage.getStorageUnsafe()).thenReturn(stock);
        var viewer = new METerminal.ViewerState(UUID.randomUUID(), List.of());
        var templates = List.of(new TerminalSnapshot.Template(target, stack, null));
        var rows = new TerminalQuery.Result(List.of(new TerminalQuery.Row(0, 7L, true, null)), 0);
        var oldPage = new TerminalViews.Page(new METerminal.PageKey("stock", 1, "paper", 0, viewer), templates, rows);
        long revision = switchNetwork ? 1 : 2;
        var newPage = new TerminalViews.Page(
                new METerminal.PageKey("stock", revision, "paper", 0, viewer), templates, rows);
        try (var plugin = mockStatic(SlimeAEPlugin.class);
                var cache = mockStatic(StorageCacheUtils.class);
                var views = mockStatic(TerminalViews.class)) {
            var instance = mock(SlimeAEPlugin.class);
            when(instance.getConfig()).thenReturn(new YamlConfiguration());
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            var networks = mock(NetworkData.class);
            plugin.when(SlimeAEPlugin::getNetworkData).thenReturn(networks);
            cache.when(() -> StorageCacheUtils.getMenu(location)).thenReturn(menu);
            var network = mock(NetworkInfo.class);
            var current = switchNetwork ? mock(NetworkInfo.class) : network;
            when(networks.getNetworkInfo(location)).thenReturn(network, current);
            var initial = new NetworkInfo.PlanningSnapshot(1, Set.of(produces(target, 1)), Map.of(), Map.of());
            var updated = new NetworkInfo.PlanningSnapshot(revision, Set.of(produces(target, 2)), Map.of(), Map.of());
            when(network.isPowered()).thenReturn(true);
            when(network.getStorage()).thenReturn(storage);
            when(network.getRecipeRevision()).thenReturn(initial.revision());
            when(network.getPlanningSnapshot()).thenReturn(initial);
            // 换网时没有可复用的页面，换样板时查询队列会暂时返回旧页。
            views.when(() -> TerminalViews.request(eq(terminal), eq(menu), any(), any(), eq(player), eq(stock)))
                    .thenReturn(oldPage, switchNetwork ? null : oldPage, newPage);
            terminal.updateGui(block);
            verify(meta).setLore(ColorService.asLegacyString(List.of("", "&e物品数量 7", "&b右键下单")));

            when(current.isPowered()).thenReturn(true);
            when(current.getStorage()).thenReturn(storage);
            when(current.getRecipeRevision()).thenReturn(updated.revision());
            when(current.getPlanningSnapshot()).thenReturn(updated);
            terminal.updateGui(block);
            verify(menu, times(1)).replaceExistingItem(eq(0), any());
            terminal.updateGui(block);
            verify(meta).setLore(ColorService.asLegacyString(List.of(
                    "", "&e物品数量 7", "&b右键按批次下单 &7| &bShift 右键按成品数量下单")));
            terminal.updateGui(block);
            verify(menu, times(2)).replaceExistingItem(eq(0), any());
        } finally {
            METerminal.clearAllSortedItemsCache();
        }
    }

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
