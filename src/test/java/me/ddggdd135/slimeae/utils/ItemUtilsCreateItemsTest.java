package me.ddggdd135.slimeae.utils;

import static org.junit.jupiter.api.Assertions.*;

import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class ItemUtilsCreateItemsTest {
    private static final ItemStack STONE = new ItemStack(Material.STONE) {
        @Override public int hashCode() { return 42; }
    };

    @Test
    void rejectsHugeBatchesWithoutTruncatingOrMutatingStock() {
        assertThrows(IllegalArgumentException.class, () -> ItemUtils.createItems(STONE, Long.MAX_VALUE));
        var storage = new ItemHashMap<Long>();
        var key = ItemKey.fromSingle(STONE);
        storage.putKey(key, 3_000_000_000L);
        assertThrows(IllegalArgumentException.class, () -> ItemUtils.createItems(storage));
        assertEquals(3_000_000_000L, storage.getKey(key));
        storage.putKey(key, 129L);
        var stacks = ItemUtils.createItems(storage);
        assertEquals(3, stacks.length);
        assertEquals(64, stacks[0].getAmount());
        assertEquals(64, stacks[1].getAmount());
        assertEquals(1, stacks[2].getAmount());
    }

    @Test
    void virtualSlotsNeverTakeFromOrReturnItemsToCursor() {
        var cursor = STONE.asQuantity(43);
        assertEquals(1, ItemUtils.settingCopy(cursor, true).getAmount());
        var copy = ItemUtils.settingCopy(cursor, false);
        assertEquals(43, copy.getAmount());
        copy.setAmount(2);
        assertEquals(43, cursor.getAmount());
        assertNull(ItemUtils.settingCopy(null, false));
        assertNull(ItemUtils.settingCopy(new ItemStack(Material.AIR), true));
    }
}
