package me.ddggdd135.slimeae.api.items;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ColdLoadDiagnosticsTest {
    private final ColdLoadAdmission loads = new ColdLoadAdmission(2);
    private final ColdLoadCircuitBreaker breaker = new ColdLoadCircuitBreaker(3, 300_000);
    private final ColdLoadDiagnostics diagnostics = new ColdLoadDiagnostics(loads, breaker, 1000);
    private final UUID cell = UUID.randomUUID();

    @Test
    void waitingIsNotAFailureAndInvalidatedTicketsCannotDescribeNewLoads() {
        var old = ColdLoadAdmissionTest.start(loads, cell);
        old.stage = "读取旧盘";
        loads.invalidate(cell);
        var fresh = ColdLoadAdmissionTest.start(loads, cell);
        fresh.stage = "读取过滤器";
        fresh.customCount = 17;
        String active = diagnostics.describe(cell, fresh.startedAt + 137);
        assertTrue(active.contains("读取过滤器"));
        assertTrue(active.contains("137ms"));
        assertTrue(active.contains("CUSTOM=17，"));
        assertFalse(active.contains("旧盘"));
        UUID waiting = UUID.randomUUID();
        assertTrue(loads.enqueue(new ColdLoadAdmission.Ticket(waiting, 128, null)));
        String queued = diagnostics.describe(waiting, fresh.startedAt);
        assertTrue(queued.contains("等待异步名额"));
        assertTrue(queued.contains("异步名额=2/2"));
        assertFalse(diagnostics.hasFailed(waiting));
        assertFalse(diagnostics.hasFailed(cell));
        assertFalse(loads.finish(old));
        assertSame(fresh, loads.current(cell));
    }

    @Test
    void repeatedFailuresUpdateBackoffWhileViewAndBackendAreThrottledSeparately() {
        var ticket = ColdLoadAdmissionTest.start(loads, cell);
        loads.finish(ticket);
        assertTrue(diagnostics.recordFailure(cell, ticket, "过滤器读取失败", 1000));
        assertFalse(diagnostics.recordFailure(cell, ticket, "过滤器读取失败", 2000));
        assertTrue(diagnostics.inBackoff(cell, 2999));
        assertFalse(diagnostics.inBackoff(cell, 3000));
        assertTrue(diagnostics.shouldReportView(cell, 2000));
        assertFalse(diagnostics.shouldReportView(cell, 61_999));
        assertTrue(diagnostics.shouldReportView(UUID.randomUUID(), 2001));
        assertTrue(diagnostics.shouldReportView(cell, 62_000));
        assertTrue(diagnostics.recordFailure(cell, ticket, "过滤器读取失败", 61_000));
        assertTrue(diagnostics.recordFailure(cell, ticket, "库存读取失败", 62_000));
        diagnostics.clear(cell);
        assertFalse(diagnostics.hasFailed(cell));
        assertTrue(diagnostics.shouldReportView(cell, 62_001));
    }

    @Test
    void logsCircuitTransitionEvenDuringThrottleAndNeverConsumesAProbe() {
        var ticket = ColdLoadAdmissionTest.start(loads, cell);
        loads.finish(ticket);
        for (int i = 1; i <= 3; i++) {
            breaker.recordTemplateFailure(cell, 437, i * 1000L);
            assertEquals(i != 2, diagnostics.recordFailure(cell, ticket, "模板解析失败", i * 1000L));
        }
        String status = diagnostics.describe(cell, 5000);
        assertTrue(status.contains("tpl_id=437"));
        assertTrue(status.contains("连续失败=3"));
        assertTrue(status.contains("熔断=开启"));
        assertTrue(status.contains("298000ms"));
        diagnostics.describe(cell, 303_000);
        assertTrue(breaker.allowAttempt(cell, 303_000));
        assertFalse(breaker.allowAttempt(cell, 303_001));
    }
}
