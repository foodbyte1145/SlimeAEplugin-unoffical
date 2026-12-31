package me.ddggdd135.slimeae.core.slimefun.assembler;

import static org.mockito.Mockito.*;

import java.util.function.IntSupplier;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class AssemblerDisplayTest {
    @Test
    void clearsEverySlotThenKeepsGapsTruncatesInputsAndShowsOnlyFirstOutput() {
        var menu = mock(BlockMenu.class);
        var inventory = mock(Inventory.class);
        when(menu.getInventory()).thenReturn(inventory);
        var empty = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        var input = new ItemStack(Material.STONE, 3);
        var output = new ItemStack(Material.DIAMOND, 2);
        var recipe = mock(CraftingRecipe.class);
        when(recipe.getInput()).thenReturn(new ItemStack[] {null, new ItemStack(Material.AIR), input, output});
        when(recipe.getOutput()).thenReturn(new ItemStack[] {output, input});
        var outputSlot = mock(IntSupplier.class);
        when(outputSlot.getAsInt()).thenReturn(24, 25);
        try (var items = mockStatic(ItemUtils.class)) {
            AssemblerDisplay.render(menu, recipe, new int[] {11, 12, 20}, outputSlot, empty);
            var order = inOrder(ItemUtils.class);
            for (int slot : new int[] {11, 12, 20, 24}) {
                order.verify(items, () -> ItemUtils.replaceMenuItem(menu, slot, empty));
            }
            order.verify(items, () -> ItemUtils.setSettingItem(inventory, 20, input));
            order.verify(items, () -> ItemUtils.setSettingItem(inventory, 25, output));
            verify(outputSlot, times(2)).getAsInt();
            items.verifyNoMoreInteractions();
        }
    }

    @Test
    void noRecipeClearsInputsAndOutputWithoutWritingItems() {
        var menu = mock(BlockMenu.class);
        var empty = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        try (var items = mockStatic(ItemUtils.class)) {
            AssemblerDisplay.render(menu, null, new int[] {1, 2}, () -> 8, empty);
            for (int slot : new int[] {1, 2, 8}) {
                items.verify(() -> ItemUtils.replaceMenuItem(menu, slot, empty));
            }
            items.verifyNoMoreInteractions();
        }
    }
}
