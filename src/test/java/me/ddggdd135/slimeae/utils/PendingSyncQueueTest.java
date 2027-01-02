package me.ddggdd135.slimeae.utils;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;
import org.bukkit.Location;
import org.junit.jupiter.api.Test;

class PendingSyncQueueTest {
    @Test
    void repeatedAndNewLocationsDuringDrainBelongToNextTick() {
        var queue = new PendingSyncQueue();
        var first = new Location(null, 1, 2, 3);
        var second = new Location(null, 4, 5, 6);
        assertTrue(queue.enqueue(first));
        assertFalse(queue.enqueue(first.clone()));
        var batch = queue.takeBatch();
        assertTrue(queue.enqueue(first.clone()));
        assertFalse(queue.enqueue(second));
        assertEquals(Set.of(first), batch);
        assertEquals(Set.of(first, second), queue.takeBatch());
        assertTrue(queue.takeBatch().isEmpty());
    }
}
