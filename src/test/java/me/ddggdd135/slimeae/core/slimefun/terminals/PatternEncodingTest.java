package me.ddggdd135.slimeae.core.slimefun.terminals;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.CraftType;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkData;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.Pattern;
import me.ddggdd135.slimeae.core.slimefun.PatternWorkbench;
import me.ddggdd135.slimeae.utils.PatternAutoLoader;
import me.ddggdd135.slimeae.utils.PatternUtils;
import me.ddggdd135.slimeae.utils.RecipeUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

class PatternEncodingTest {
    private final BlockMenu menu = mock(BlockMenu.class);
    private final ItemStack blank = new ItemStack(Material.PAPER, 3);
    private final ItemStack encoded = new ItemStack(Material.MAP, 5);

    @ParameterizedTest
    @CsvSource({"true,true", "false,true", "true,false"})
    void selectionRefetchesMenuAndFillsBeforeCheckingOutput(boolean shiftClick, boolean connected) {
        Block block = mock(Block.class);
        Location location = new Location(null, 1, 2, 3);
        when(block.getLocation()).thenReturn(location);
        Player player = mock(Player.class);
        var actual = mock(BlockMenu.class);
        when(actual.getItemInSlot(4)).thenReturn(blank);
        when(actual.getItemInSlot(40)).thenReturn(encoded);
        var network = mock(NetworkData.class);
        var storage = mock(StorageCollection.class);
        var recipe = mock(CraftingRecipe.class);
        try (var plugin = mockStatic(SlimeAEPlugin.class);
                var cache = mockStatic(StorageCacheUtils.class);
                var selection = mockStatic(RecipeSelectMenu.class);
                var fetch = mockStatic(NetworkRecipeFetch.class);
                var patterns = mockStatic(PatternUtils.class)) {
            var instance = mock(SlimeAEPlugin.class);
            when(instance.getConfig()).thenReturn(new YamlConfiguration());
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            plugin.when(SlimeAEPlugin::getNetworkData).thenReturn(network);
            var info = mock(NetworkInfo.class);
            when(network.getNetworkInfo(location)).thenReturn(connected ? info : null);
            when(info.getStorage()).thenReturn(storage);
            cache.when(() -> StorageCacheUtils.getMenu(location)).thenReturn(menu, actual);
            patterns.when(() -> PatternUtils.tryAutoFillBlankPattern(actual, 4, block)).thenReturn(true);
            var terminal = mock(MEPatternTerminal.class, CALLS_REAL_METHODS);
            // 只捕获选择菜单回调，避免初始化需要服务端玩家头颅的 CraftType 枚举。
            PatternEncoder.openSelection(terminal, block, player, shiftClick, () -> null);

            var callback = ArgumentCaptor.forClass(RecipeSelectMenu.RecipeSelectCallback.class);
            selection.verify(() -> RecipeSelectMenu.open(
                    eq(player), eq(new ItemStack[9]), isNull(), any(), callback.capture()));
            callback.getValue().onSelect(recipe);
            var order = inOrder(NetworkRecipeFetch.class, PatternUtils.class, actual);
            if (shiftClick && connected) {
                order.verify(fetch, () -> NetworkRecipeFetch.moveRecipeFromNetwork(
                        actual, storage, recipe, new int[] {6, 7, 8, 15, 16, 17, 24, 25, 26}, false));
            } else {
                fetch.verifyNoInteractions();
            }
            order.verify(patterns, () -> PatternUtils.tryAutoFillBlankPattern(actual, 4, block));
            order.verify(actual).getItemInSlot(4);
            order.verify(actual).getItemInSlot(40);
            order.verify(actual).open(player);
            assertEquals(3, blank.getAmount());
            verify(actual, never()).replaceExistingItem(anyInt(), any());
        }
    }

    @Test
    void occupiedOutputPreventsAutoFill() {
        Block block = mock(Block.class);
        Location location = new Location(null, 2, 3, 4);
        when(block.getLocation()).thenReturn(location);
        when(menu.getItemInSlot(43)).thenReturn(encoded);
        try (var cache = mockStatic(StorageCacheUtils.class);
                var patterns = mockStatic(PatternUtils.class)) {
            cache.when(() -> StorageCacheUtils.getMenu(location)).thenReturn(menu);
            PatternEncoder.encodeFromGrid(mock(PatternWorkbench.class, CALLS_REAL_METHODS), block, null);
            patterns.verifyNoInteractions();
            verify(menu).getItemInSlot(43);
            verifyNoMoreInteractions(menu);
        }
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,true", "false,false"})
    void smallGridPreservesHolesAndUsesTheCorrectDestination(boolean workbench, boolean loaded) {
        ItemStack first = new ItemStack(Material.STONE, 4);
        ItemStack last = new ItemStack(Material.DIRT, 2);
        when(menu.getItemInSlot(workbench ? 3 : 6)).thenReturn(first);
        when(menu.getItemInSlot(26)).thenReturn(last);
        Player player = mock(Player.class);
        CraftingRecipe recipe = mock(CraftingRecipe.class);
        try (var recipes = mockStatic(RecipeUtils.class);
                var patterns = mockStatic(Pattern.class);
                var loader = mockStatic(PatternAutoLoader.class)) {
            recipes.when(() -> RecipeUtils.getRecipe(any(ItemStack[].class))).thenAnswer(call -> {
                ItemStack[] grid = call.getArgument(0);
                assertEquals(workbench ? 18 : 9, grid.length);
                assertSame(first, grid[0]);
                assertNull(grid[1]);
                assertSame(last, grid[grid.length - 1]);
                return recipe;
            });
            loader.when(() -> PatternAutoLoader.load(player, null, encoded, recipe)).thenReturn(loaded);
            PatternEncoder.Slots slots = workbench
                    ? mock(PatternWorkbench.class, CALLS_REAL_METHODS)
                    : mock(MEPatternTerminal.class, CALLS_REAL_METHODS);
            PatternEncoder.encodeSlimefun(
                    slots, menu, CraftType.GridSize.SMALL_3x3, blank, encoded, workbench ? null : player);
            if (workbench) loader.verifyNoInteractions();
            else loader.verify(() -> PatternAutoLoader.load(player, null, encoded, recipe));
            patterns.verify(() -> Pattern.setRecipe(encoded, recipe));
            assertEquals(2, blank.getAmount());
            assertEquals(1, encoded.getAmount());
            assertEquals(4, first.getAmount());
            assertEquals(2, last.getAmount());
            verify(menu, times(loaded ? 0 : 1)).replaceExistingItem(workbench ? 43 : 40, encoded);
        }
    }

    @Test
    void smallGridWithExplicitOutputKeepsPositionsAndDoesNotFallBackWhenUnmatched() {
        var terminal = mock(MEPatternTerminal.class, CALLS_REAL_METHODS);
        var input = new ItemStack(Material.STONE);
        var output = new ItemStack(Material.DIAMOND);
        when(menu.getItemInSlot(7)).thenReturn(input);
        when(menu.getItemInSlot(43)).thenReturn(output);
        try (var recipes = mockStatic(RecipeUtils.class);
                var patterns = mockStatic(Pattern.class)) {
            PatternEncoder.encodeSlimefun(
                    terminal, menu, CraftType.GridSize.SMALL_3x3, blank, encoded, mock(Player.class));
            ItemStack[] grid = new ItemStack[9];
            grid[1] = input;
            recipes.verify(() -> RecipeUtils.getRecipe(grid, new ItemStack[] {null, output, null}));
            recipes.verifyNoMoreInteractions();
            assertEquals(3, blank.getAmount());
            patterns.verifyNoInteractions();
            verify(menu, never()).replaceExistingItem(anyInt(), any());
        }
    }

    @Test
    void largeGridLooksUpOnlyFirstNonAirOutputAndKeepsBlankWhenUnmatched() {
        var workbench = mock(PatternWorkbench.class, CALLS_REAL_METHODS);
        var first = new ItemStack(Material.DIAMOND);
        when(menu.getItemInSlot(0)).thenReturn(new ItemStack(Material.AIR));
        when(menu.getItemInSlot(9)).thenReturn(first);
        when(menu.getItemInSlot(10)).thenReturn(new ItemStack(Material.STONE));
        try (var recipes = mockStatic(RecipeUtils.class);
                var patterns = mockStatic(Pattern.class)) {
            PatternEncoder.encodeSlimefun(workbench, menu, CraftType.GridSize.LARGE_6x6, blank, encoded, null);
            recipes.verify(() -> RecipeUtils.getRecipe(same(first), same(RecipeUtils.LARGE_TYPES)));
            recipes.verifyNoMoreInteractions();
            verify(workbench, never()).getCraftSlots();
            assertEquals(3, blank.getAmount());
            patterns.verifyNoInteractions();
            verify(menu, never()).replaceExistingItem(anyInt(), any());
        }
    }

    @Test
    void missingProcessOutputKeepsBlankAndDoesNotEncode() {
        when(menu.getItemInSlot(3)).thenReturn(new ItemStack(Material.STONE));
        when(menu.getItemInSlot(0)).thenReturn(new ItemStack(Material.AIR));
        try (var patterns = mockStatic(Pattern.class)) {
            PatternEncoder.encodeSlimefun(mock(PatternWorkbench.class, CALLS_REAL_METHODS),
                    menu, CraftType.GridSize.PROCESS, blank, encoded, null);
            assertEquals(3, blank.getAmount());
            patterns.verifyNoInteractions();
            verify(menu, never()).replaceExistingItem(anyInt(), any());
        }
    }
}
