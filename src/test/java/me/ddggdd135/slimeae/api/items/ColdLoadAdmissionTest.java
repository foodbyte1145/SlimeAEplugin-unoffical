package me.ddggdd135.slimeae.api.items;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ColdLoadAdmissionTest {
    @Test void duplicateLoadsAndExcessRequestsWaitUntilPublication() {
        var loads = new ColdLoadAdmission(2);
        UUID first = UUID.randomUUID();
        var a = loads.tryStart(first);
        assertNotNull(a);
        assertNull(loads.tryStart(first));
        var b = loads.tryStart(UUID.randomUUID());
        assertNotNull(b);
        UUID waiting = UUID.randomUUID();
        assertNull(loads.tryStart(waiting));
        assertTrue(loads.finish(a));
        assertNotNull(loads.tryStart(waiting));
        assertFalse(loads.finish(a));
        assertNull(loads.tryStart(first));
        assertTrue(loads.finish(b));
        assertNotNull(loads.tryStart(first));
    }

    @Test void clearDuringReadPreventsOldPublicationWithoutCancellingNewRequest() {
        var loads = new ColdLoadAdmission(2);
        UUID cell = UUID.randomUUID();
        var stale = loads.tryStart(cell);
        loads.invalidate(cell);
        var fresh = loads.tryStart(cell);
        assertNotNull(fresh);
        assertNull(loads.tryStart(UUID.randomUUID()));
        assertFalse(loads.finish(stale));
        assertNull(loads.tryStart(cell));
        assertTrue(loads.finish(fresh));
    }

    @Test void schedulerShutdownInvalidatesEvenQueuedPublications() {
        var loads = new ColdLoadAdmission(1);
        UUID cell = UUID.randomUUID();
        var stale = loads.tryStart(cell);
        loads.reset();
        var fresh = loads.tryStart(cell);
        assertNotNull(fresh);
        assertFalse(loads.finish(stale));
        assertNull(loads.tryStart(UUID.randomUUID()));
        assertTrue(loads.finish(fresh));
    }
}
