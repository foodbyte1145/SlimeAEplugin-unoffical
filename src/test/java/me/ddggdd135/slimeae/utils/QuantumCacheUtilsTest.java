package me.ddggdd135.slimeae.utils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.github.sefiraat.networks.network.stackcaches.QuantumCache;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class QuantumCacheUtilsTest {

    private static QuantumCache cache(long amount, long limit) {
        return new QuantumCache(new ItemStack(Material.STONE, 1), amount, limit, false, false);
    }

    @Test
    void handlesAmountsBeyondIntegerMaxValue() {
        long initial = 3_000_000_000L;
        long limit = 10_000_000_000L;
        QuantumCache cache = cache(initial, limit);

        assertEquals(initial, QuantumCacheUtils.getAmount(cache));
        assertEquals(limit, QuantumCacheUtils.getLimit(cache));
        assertEquals(7_000_000_000L, QuantumCacheUtils.remainingSpace(cache));

        assertEquals(1_500_000_000L, QuantumCacheUtils.add(cache, 1_500_000_000L));
        assertEquals(4_500_000_000L, QuantumCacheUtils.getAmount(cache));

        assertEquals(2_500_000_000L, QuantumCacheUtils.take(cache, 2_500_000_000L));
        assertEquals(2_000_000_000L, QuantumCacheUtils.getAmount(cache));
    }

    @Test
    void clampsNegativeAndSaturatesLongExtremes() {
        QuantumCache broken = cache(-2_147_483_648L, 5_000_000_000L);
        assertEquals(0L, QuantumCacheUtils.getAmount(broken));
        assertEquals(5_000_000_000L, QuantumCacheUtils.remainingSpace(broken));
        assertEquals(0L, QuantumCacheUtils.take(broken, 10L));

        QuantumCache huge = cache(3_000_000_000L, Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE - 3_000_000_000L, QuantumCacheUtils.remainingSpace(huge));
        assertEquals(Long.MAX_VALUE - 3_000_000_000L, QuantumCacheUtils.add(huge, Long.MAX_VALUE));
        assertEquals(Long.MAX_VALUE, huge.getAmountLong());
        assertEquals(0L, QuantumCacheUtils.add(huge, 1));
    }

    @Test
    void failedReadbackRestoresBeforeReportingFailure() {
        QuantumCache cache = mock(QuantumCache.class);
        when(cache.getAmountLong()).thenReturn(16L, 0L, 16L);
        assertThrows(IllegalStateException.class, () -> QuantumCacheUtils.setAmount(cache, 3_000_000_000L));
        var order = inOrder(cache);
        order.verify(cache).setAmount(3_000_000_000L);
        order.verify(cache).setAmount(16L);
    }

    @Test
    void setAmountNeverWritesNegative() {
        QuantumCache cache = cache(3_000_000_000L, 5_000_000_000L);
        QuantumCacheUtils.setAmount(cache, -100L);
        assertEquals(0L, cache.getAmountLong());
    }
}
