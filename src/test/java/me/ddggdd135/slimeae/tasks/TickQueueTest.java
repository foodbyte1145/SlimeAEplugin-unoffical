package me.ddggdd135.slimeae.tasks;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class TickQueueTest {
    @Test
    void sharesLoadReadingWithinOneServerTickButKeepsSeparateBudgets() {
        NetworkTickLoop.TickBudget budget = new NetworkTickLoop.TickBudget();
        assertEquals(8_000_000L, budget.forTick(0, 8_000_000L, () -> 44.99));
        assertEquals(4_000_000L, budget.forTick(0, 4_000_000L, () -> fail("duplicate MSPT read")));
        assertEquals(2_000_000L, budget.forTick(1, 4_000_000L, () -> 45.0));
        assertEquals(1_000_000L, budget.forTick(1, 2_000_000L, () -> fail("duplicate MSPT read")));
        assertEquals(2_000_000L, budget.forTick(25, 2_000_000L, () -> 10.0));
    }

    @Test
    void yieldsToOtherNetworksAndDoesNotRepeatFinishedNodes() {
        AtomicLong clock = new AtomicLong();
        TickQueue queue = new TickQueue(clock::get);
        List<String> order = new ArrayList<>();
        for (int count : new int[] {5, 2, 1}) {
            queue.add(new TickQueue.Work() {
                int cursor;

                @Override
                public boolean advance(long deadline) {
                    while (cursor < count && clock.get() < deadline) {
                        order.add(count + "-" + cursor++);
                        clock.addAndGet(500_000L);
                    }
                    return cursor == count;
                }
            });
        }
        queue.advance(0);
        assertTrue(order.isEmpty());
        queue.advance(1_500_000L);
        assertEquals(List.of("5-0", "5-1", "2-0"), order);
        assertFalse(queue.isEmpty());
        queue.advance(2_000_000L);
        assertEquals("1-0", order.get(3));
        queue.advance(5_000_000L);
        assertEquals(List.of("5-0", "5-1", "2-0", "1-0", "5-2", "5-3", "2-1", "5-4"), order);
        assertTrue(queue.isEmpty());
    }

    @Test
    void overrunOfAtomicOperationDefersRemainingWork() {
        AtomicLong clock = new AtomicLong();
        TickQueue queue = new TickQueue(clock::get);
        queue.add(deadline -> {
            clock.set(deadline + 20);
            return true;
        });
        queue.add(deadline -> {
            assertEquals(150L, deadline);
            return true;
        });
        queue.advance(100L);
        assertFalse(queue.isEmpty());
        queue.advance(150L);
        assertTrue(queue.isEmpty());
    }
}
