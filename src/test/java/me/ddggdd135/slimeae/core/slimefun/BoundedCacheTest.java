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
}
