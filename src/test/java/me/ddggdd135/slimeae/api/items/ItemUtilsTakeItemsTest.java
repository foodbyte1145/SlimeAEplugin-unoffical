package me.ddggdd135.slimeae.api.items;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import me.ddggdd135.slimeae.utils.ItemUtils;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

class ItemUtilsTakeItemsTest {
    // 使用真实的 Slimefun 无元数据比较，精确查表不应触发服务端 NBT 读取。
    private static final class Stone extends ItemStack {
        Stone() { super(Material.STONE, 1); }

        @Override public boolean hasItemMeta() { return false; }
        @Override public ItemMeta getItemMeta() { return null; }
    }

    private static Inventory inventory(ItemStack[] contents) {
        return (Inventory) Proxy.newProxyInstance(
                Inventory.class.getClassLoader(), new Class<?>[] {Inventory.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getItem")) return contents[(int) args[0]];
                    throw new AssertionError(method);
                });
    }

    @Test void matchingChecksAmountsOnlyWhenRequestedAndHandlesTrailingEmptySlots() {
        ItemStack[] left = {new Stone(), null, new ItemStack(Material.AIR)};
        ItemStack[] right = {new Stone().asQuantity(2)};
        assertTrue(ItemUtils.matchesAll(left, right, false));
        assertTrue(ItemUtils.matchesAll(right, left, false));
        assertFalse(ItemUtils.matchesAll(right, left, true));
        assertTrue(ItemUtils.matchesAll(left, new ItemStack[] {new Stone()}, true));
        assertEquals(2, right[0].getAmount());
    }

    @Test void overflowingDuplicateRequestsFailBeforeAnyInventoryChange() {
        ItemKey key = new ItemKey(new Stone());
        ItemStack[] contents = {new Stone()};
        ItemRequest[] requests = {new ItemRequest(key, Long.MAX_VALUE), new ItemRequest(key, 1)};
        assertThrows(ArithmeticException.class, () -> ItemUtils.takeItems(inventory(contents), new int[] {0}, requests));
        assertEquals(1, contents[0].getAmount());
    }

    @Test void duplicateRequestsTakeAcrossSelectedSlotsAndStopAtAvailableAmount() {
        ItemKey key = ItemKey.fromSingle(new Stone());
        ItemStack template = key.getItemStack();
        ItemStack[] contents = {template.asQuantity(2), null, new ItemStack(Material.AIR),
                new ItemStack(Material.DIRT), template.asQuantity(5), template.asQuantity(8)};
        Inventory inventory = inventory(contents);
        int[] slots = {0, 1, 2, 3, 4};
        ItemRequest[] requests = {new ItemRequest(key, 3), new ItemRequest(ItemKey.fromSingle(new Stone()), 1)};

        assertTrue(ItemUtils.contains(inventory, slots, new ItemStack[] {template.asQuantity(3), template.asQuantity(4)}));
        assertFalse(ItemUtils.contains(inventory, slots, new ItemStack[] {template.asQuantity(8)}));
        ItemStack[] first = ItemUtils.takeItems(inventory, slots, requests);
        assertEquals(1, first.length);
        assertEquals(Material.STONE, first[0].getType());
        assertEquals(4, first[0].getAmount());
        assertEquals(0, contents[0].getAmount());
        assertEquals(3, contents[4].getAmount());

        ItemStack[] second = ItemUtils.takeItems(inventory, slots, requests);
        assertEquals(1, second.length);
        assertEquals(3, second[0].getAmount());
        assertEquals(0, contents[4].getAmount());
        assertEquals(1, contents[3].getAmount());
        assertEquals(8, contents[5].getAmount());
        assertEquals(1, template.getAmount());
        assertEquals(3, requests[0].getAmount());
        assertEquals(1, requests[1].getAmount());
    }
}
