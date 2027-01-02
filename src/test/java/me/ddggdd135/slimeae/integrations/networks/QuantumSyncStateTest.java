package me.ddggdd135.slimeae.integrations.networks;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import io.github.sefiraat.networks.network.stackcaches.QuantumCache;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class QuantumSyncStateTest {
    @Test
    void onlyConfirmedBlockValuesCanSuppressSync() {
        var data = mock(SlimefunBlockData.class);
        var cache = new QuantumCache(null, 3_000_000_000L, 10_000_000_000L, false, true);
        assertFalse(QuantumSyncState.matches(data, cache));
        when(data.getData("stored_amount")).thenReturn("3000000000");
        when(data.getData("void_excess")).thenReturn("false");
        when(data.getData("custom_max_amount")).thenReturn("10000000000");
        assertTrue(QuantumSyncState.matches(data, cache));
        cache.setAmount(2_999_999_999L);
        assertFalse(QuantumSyncState.matches(data, cache));
        cache.setAmount(3_000_000_000L);
        when(data.getData("void_excess")).thenReturn("true");
        assertFalse(QuantumSyncState.matches(data, cache));
        when(data.getData("void_excess")).thenReturn("false");
        when(data.getData("custom_max_amount")).thenReturn("100");
        assertFalse(QuantumSyncState.matches(data, cache));
        assertFalse(QuantumSyncState.matches(mock(SlimefunBlockData.class), cache));
    }

    @Test
    void scanContinuesAcrossFramesAndWaitsTwentyServerTicksEvenAtWraparound() {
        var state = new QuantumSyncState();
        List<Location> all = IntStream.range(0, 140).mapToObj(x -> new Location(null, x, 1, 2)).toList();
        List<Location> seen = new ArrayList<>();
        state.advance(Integer.MAX_VALUE, Long.MIN_VALUE, all::iterator, seen::add);
        assertTrue(seen.isEmpty());
        state.advance(Integer.MIN_VALUE, Long.MAX_VALUE, all::iterator, seen::add);
        assertEquals(128, seen.size());
        state.advance(Integer.MIN_VALUE + 1, Long.MAX_VALUE, all::iterator, seen::add);
        assertEquals(all, seen);
        state.advance(Integer.MIN_VALUE + 18, Long.MAX_VALUE, all::iterator, seen::add);
        assertEquals(all, seen);
        state.advance(Integer.MIN_VALUE + 19, Long.MAX_VALUE, all::iterator, seen::add);
        assertEquals(268, seen.size());
    }

    @Test
    void smallAndRepeatedWithdrawalsDoNotTruncateLargeOrOverLimitStock() {
        ItemStack stored = new ItemStack(Material.STONE) {
            @Override public int hashCode() { return 42; }
            @Override public boolean isSimilar(ItemStack other) { return other.getType() == Material.STONE; }
        };
        var key = new ItemKey(stored);
        var cache = new QuantumCache(stored, 3_000_000_000L, 2_000_000_000L, false, false);
        for (int requested : new int[] {1, 64}) {
            var result = QuantumStorage.withdraw(cache, new ItemRequest[] {new ItemRequest(key, requested)});
            assertEquals(requested, result.toItemStacks()[0].getAmount());
        }
        assertEquals(2_999_999_935L, cache.getAmountLong());
        var wrong = ItemKey.fromSingle(mock(ItemStack.class));
        var last = QuantumStorage.withdraw(cache, new ItemRequest[] {new ItemRequest(wrong, 500),
                new ItemRequest(key, -1), new ItemRequest(key, 5), new ItemRequest(key, Long.MAX_VALUE)});
        assertEquals(2_999_999_935L, last.getStorageUnsafe().getKey(key));
        assertEquals(0, cache.getAmountLong());
    }
}
