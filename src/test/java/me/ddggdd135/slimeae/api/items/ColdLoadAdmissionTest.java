package me.ddggdd135.slimeae.api.items;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ColdLoadAdmissionTest {
    private static ColdLoadAdmission.Ticket request(UUID cell) {
        return new ColdLoadAdmission.Ticket(cell, 128, null);
    }

    static ColdLoadAdmission.Ticket start(ColdLoadAdmission loads, UUID cell) {
        var ticket = request(cell);
        assertTrue(loads.enqueue(ticket));
        assertSame(ticket, loads.poll());
        return ticket;
    }

    @Test void duplicateLoadsAndExcessRequestsWaitUntilPublication() {
        var loads = new ColdLoadAdmission(2);
        UUID first = UUID.randomUUID();
        var a = start(loads, first);
        assertFalse(loads.enqueue(request(first)));
        var b = start(loads, UUID.randomUUID());
        var waiting = request(UUID.randomUUID());
        assertTrue(loads.enqueue(waiting));
        assertFalse(loads.enqueue(request(waiting.cell)));
        assertNull(loads.poll());
        assertTrue(loads.finish(a));
        assertSame(waiting, loads.poll());
        assertFalse(loads.finish(a));
        assertTrue(loads.enqueue(request(first)));
        assertNull(loads.poll());
        assertTrue(loads.finish(b));
        assertEquals(first, loads.poll().cell);
    }

    @Test void clearDuringReadPreventsOldPublicationWithoutCancellingNewRequest() {
        var loads = new ColdLoadAdmission(2);
        UUID cell = UUID.randomUUID();
        var stale = start(loads, cell);
        loads.invalidate(cell);
        var fresh = start(loads, cell);
        assertEquals(2, loads.inFlight());
        assertFalse(loads.finish(stale));
        assertFalse(loads.enqueue(request(cell)));
        assertTrue(loads.finish(fresh));
    }

    @Test void schedulerShutdownInvalidatesEvenQueuedPublications() {
        var loads = new ColdLoadAdmission(1);
        UUID cell = UUID.randomUUID();
        var stale = start(loads, cell);
        loads.reset();
        var fresh = start(loads, cell);
        assertFalse(loads.finish(stale));
        assertEquals(1, loads.inFlight());
        assertTrue(loads.finish(fresh));
    }

    @Test void onlyAnExecutingBatchCanStall() {
        var ticket = request(UUID.randomUUID());
        long limit = TimeUnit.SECONDS.toNanos(30);
        assertFalse(ticket.stalled(limit * 2));
        ticket.readingSince = 1;
        assertFalse(ticket.stalled(limit));
        assertTrue(ticket.stalled(limit + 1));
        ticket.readingSince = 0;
        assertFalse(ticket.stalled(limit * 3));
    }

    @Test void onlyACompleteStallCanDeferCellsStillInTheQueue() {
        var loads = new ColdLoadAdmission(2);
        var first = start(loads, UUID.randomUUID());
        var second = start(loads, UUID.randomUUID());
        var waiting = request(UUID.randomUUID());
        assertTrue(loads.enqueue(waiting));
        long now = TimeUnit.SECONDS.toNanos(31);
        first.readingSince = 1;
        second.readingSince = now;
        assertTrue(loads.isStalled(first.cell, now));
        assertFalse(loads.isStalled(waiting.cell, now));
        second.readingSince = 1;
        assertTrue(loads.isStalled(waiting.cell, now));
        assertNull(loads.poll());
        assertTrue(loads.finish(first));
        assertFalse(loads.isStalled(waiting.cell, now));
        assertSame(waiting, loads.poll());
    }

    @Test void largeCellsRotateWithNewRequestsWithoutKeepingUnboundedSnapshots() {
        var loads = new ColdLoadAdmission(1);
        var first = start(loads, UUID.randomUUID());
        var second = request(UUID.randomUUID());
        var third = request(UUID.randomUUID());
        assertTrue(loads.enqueue(second));
        assertTrue(loads.enqueue(third));
        loads.pause(first);
        assertSame(first, loads.poll());
        loads.pause(first);
        assertSame(second, loads.poll());
        loads.pause(second);
        assertSame(first, loads.poll());
        loads.pause(first);
        assertSame(second, loads.poll(), "两个未完成的快照已达上限");
        assertTrue(loads.finish(second));
        assertSame(third, loads.poll());
        loads.invalidate(first.cell);
        loads.invalidate(third.cell);
        loads.pause(third);
        assertNull(loads.poll());
        assertEquals(0, loads.queued());
        assertEquals(0, loads.inFlight());
    }
}
