package me.ddggdd135.slimeae.utils;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ChestMenu;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class MovedInventoryTest {
    @Test
    void onlyTheNewMenuWrappingAnExistingInventoryNeedsTheSafeWritePath() {
        ChestMenu original = new ChestMenu("original");
        ChestMenu moved = new ChestMenu("moved");
        ItemStack[] contents = new ItemStack[54];
        ItemStack card = contents[45] = new ItemStack(Material.PAPER, 2);
        Inventory inventory = (Inventory) Proxy.newProxyInstance(
                Inventory.class.getClassLoader(), new Class<?>[] {Inventory.class}, (proxy, method, args) -> {
                    return switch (method.getName()) {
                        case "getHolder" -> original;
                        case "getItem" -> contents[(int) args[0]];
                        case "setItem" -> {
                            contents[(int) args[0]] = (ItemStack) args[1];
                            yield null;
                        }
                        default -> throw new AssertionError(method);
                    };
                });
        original.setInventory(inventory);
        assertFalse(ItemUtils.usesMovedInventory(original));
        assertFalse(ItemUtils.usesMovedInventory(moved));
        // BlockMenu(preset, target, inventory) 只复用库存，不复制 ChestMenu 的初始槽位表。
        moved.setInventory(inventory);
        assertTrue(ItemUtils.usesMovedInventory(moved));
        assertSame(card, moved.getInventory().getItem(45));
        // DirtyChestMenu.replaceExistingItem(slot, item, false) 委托给 ChestMenu 直接写槽。
        ItemStack display = new ItemStack(Material.STONE);
        moved.replaceExistingItem(11, display);
        assertSame(inventory, moved.getInventory());
        assertSame(display, original.getInventory().getItem(11));
        assertSame(card, original.getInventory().getItem(45));
    }
}
