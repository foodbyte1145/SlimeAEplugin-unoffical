package me.ddggdd135.slimeae.api.items;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ColdLoadCircuitBreakerTest {
    private static final UUID CELL = UUID.fromString("0c4b899e-9fd8-4a6d-9486-ba9127d60158");
    private static final long TPL_ID = 41015L;

    @Test void tripsAfterThresholdAndBlocksRetries() {
        ColdLoadCircuitBreaker breaker = new ColdLoadCircuitBreaker(3, 300_000L);
        long now = 1_000_000L;

        assertTrue(breaker.allowAttempt(CELL, now));
        var first = breaker.recordTemplateFailure(CELL, TPL_ID, now);
        assertTrue(first.firstReport());
        assertFalse(first.newlyOpened());
        assertFalse(breaker.isOpen(CELL));
        assertEquals(TPL_ID, breaker.getFailedTplId(CELL));

        var second = breaker.recordTemplateFailure(CELL, TPL_ID, now + 1_000L);
        assertFalse(second.firstReport());
        assertFalse(second.newlyOpened());
        assertFalse(breaker.isOpen(CELL));

        var third = breaker.recordTemplateFailure(CELL, TPL_ID, now + 2_000L);
        assertFalse(third.firstReport());
        assertTrue(third.newlyOpened());
        assertTrue(breaker.isOpen(CELL));
        assertEquals(3, breaker.getFailureCount(CELL));
        assertTrue(breaker.getOpenCells().contains(CELL));

        // 熔断期间不再重复重试，避免后台刷屏
        assertFalse(breaker.allowAttempt(CELL, now + 3_000L));
        assertFalse(breaker.allowAttempt(CELL, now + 299_999L));
    }

    @Test void halfOpenProbeRecoversOnSuccess() {
        ColdLoadCircuitBreaker breaker = new ColdLoadCircuitBreaker(2, 300_000L);
        long now = 1_000_000L;
        breaker.recordTemplateFailure(CELL, TPL_ID, now);
        assertTrue(breaker.recordTemplateFailure(CELL, TPL_ID, now + 1_000L).newlyOpened());
        assertFalse(breaker.allowAttempt(CELL, now + 100_000L));

        // 探测间隔到期后放行一次探测（熔断打开于 now + 1_000L）
        assertTrue(breaker.allowAttempt(CELL, now + 301_000L));
        assertFalse(breaker.allowAttempt(CELL, now + 301_001L));
        breaker.recordSuccess(CELL);
        assertFalse(breaker.isOpen(CELL));
        assertEquals(0, breaker.getFailureCount(CELL));
        assertNull(breaker.getFailedTplId(CELL));
        assertTrue(breaker.allowAttempt(CELL, now + 301_002L));
    }

    @Test void manualResetClearsOpenCircuit() {
        ColdLoadCircuitBreaker breaker = new ColdLoadCircuitBreaker(1, Long.MAX_VALUE);
        long now = 1_000_000L;
        assertTrue(breaker.recordTemplateFailure(CELL, TPL_ID, now).newlyOpened());
        assertFalse(breaker.allowAttempt(CELL, now + 1_000L));

        breaker.reset(CELL);
        assertFalse(breaker.isOpen(CELL));
        assertTrue(breaker.allowAttempt(CELL, now + 2_000L));
    }
}
