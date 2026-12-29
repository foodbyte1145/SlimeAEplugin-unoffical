package me.ddggdd135.slimeae.core.slimefun;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;

class BoundedCacheTest {
    @Test void evictsEldestWhenLimitExceeded() {
        Map<String, String> cache = BoundedCache.create(2);
        cache.put("a", "1");
        cache.put("b", "2");
        cache.put("c", "3");
        assertEquals(2, cache.size());
        assertFalse(cache.containsKey("a"));
        assertTrue(cache.containsKey("b"));
        assertTrue(cache.containsKey("c"));
    }

    @Test void protectedEntriesSurviveEviction() {
        Map<String, String> cache = BoundedCache.create(2, key -> key.equals("active"));
        cache.put("a", "1");
        cache.put("active", "keep");
        cache.put("b", "2");
        cache.put("c", "3");
        assertEquals("keep", cache.get("active"));
        assertFalse(cache.containsKey("a"));
        assertTrue(cache.size() <= 3);
    }

    @Test void protectedEldestDoesNotBlockEvictionOfOtherColdCells() {
        var cache = BoundedCache.<Integer, Integer>create(3, key -> key == 0 || key == 1);
        for (int i = 0; i < 100; i++) cache.put(i, i);
        assertEquals(java.util.Set.of(0, 1, 99), cache.keySet());
    }

    @Test void allExistingCellsProtectedStillAllowsNewCellToBeMounted() {
        var cache = BoundedCache.<Integer, Integer>create(2, key -> key == 0 || key == 1);
        for (int i = 0; i < 100; i++) cache.put(i, i);
        assertEquals(java.util.Set.of(0, 1, 99), cache.keySet());
    }
}
