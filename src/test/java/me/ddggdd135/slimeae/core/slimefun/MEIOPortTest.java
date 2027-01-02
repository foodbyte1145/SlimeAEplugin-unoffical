package me.ddggdd135.slimeae.core.slimefun;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Arrays;
import me.ddggdd135.slimeae.api.items.ItemInfo;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class MEIOPortTest {
    @Test
    void skipsBlockedItemsAcrossTicksWithoutSharingCursorsAcrossSlotsOrDirections() {
        var state = new MEIOPort.Rotation();
        var keys = new ItemKey[6];
        Arrays.setAll(keys, i -> ItemKey.fromSingle(mock(ItemStack.class)));
        var visited = new ArrayList<ItemKey>();
        assertFalse(state.advance(10, true, keys, key -> { visited.add(key); return false; }));
        assertEquals(Arrays.asList(keys).subList(0, 4), visited);
        assertTrue(state.blocked(10));
        assertFalse(state.advance(10, true, keys, key -> fail("acceleration cannot reset the failure budget")));
        assertTrue(state.advance(11, true, keys, key -> key == keys[0]));
        state.waiting(1);
        assertFalse(state.blocked(10));
        assertTrue(state.advance(10, false, keys, key -> key == keys[0]));
        assertTrue(state.advance(10, true, keys, key -> key == keys[5]));
        assertTrue(state.advance(10, true, keys, key -> key == keys[0]));
    }

    @Test
    void backoffCountsServerTicksAndResetsAfterProgress() {
        var state = new MEIOPort.Rotation();
        for (int i = 0; i < 80; i++) state.record(100, false);
        assertFalse(state.waiting(101));
        for (int i = 101; i < 120; i++) state.record(i, false);
        assertTrue(state.waiting(158));
        assertFalse(state.waiting(159));
        state.record(160, true);
        state.record(161, false);
        assertFalse(state.waiting(162));
    }

    @Test
    void partialAndRejectedBatchesReturnToSource() {
        var source = new ItemStorage();
        var key = ItemKey.fromSingle(mock(ItemStack.class));
        source.addItem(key, 3_000_000_000L);
        var destination = new ItemStorage() {
            @Override public void pushItem(ItemInfo item) {
                if (getStorageUnsafe().isEmpty()) {
                    addItem(key, 5);
                    item.setAmount(item.getAmount() - 5);
                }
            }
        };
        assertTrue(MEIOPort.moveBatch(source, destination, key, Long.MAX_VALUE, null));
        assertFalse(MEIOPort.moveBatch(source, destination, key, Long.MAX_VALUE, null));
        assertEquals(2_999_999_995L, source.getStorageUnsafe().getKey(key));
        assertEquals(5, destination.getStorageUnsafe().getKey(key));
    }
}
