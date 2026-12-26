package me.ddggdd135.slimeae.integrations.networks;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class QuantumSyncStateTest {
    @Test
    void onlyConfirmedWritesCanSuppressSync() {
        QuantumSyncState state = new QuantumSyncState();
        assertTrue(state.changed(0, false, Long.MIN_VALUE));
        state.confirm(100, 0, false, Long.MIN_VALUE);
        assertFalse(state.changed(0, false, Long.MIN_VALUE));
        assertFalse(state.recheckDue(119));
        assertTrue(state.recheckDue(120));
        assertTrue(state.changed(1, false, Long.MIN_VALUE));
        assertTrue(state.changed(0, true, Long.MIN_VALUE));
        assertTrue(state.changed(0, false, 100));
        assertTrue(state.changed(1, false, Long.MIN_VALUE), "未确认的写入必须重试");
        state.confirm(Integer.MAX_VALUE, 1, false, 100);
        assertFalse(state.recheckDue(Integer.MIN_VALUE));
        assertTrue(state.recheckDue(Integer.MIN_VALUE + 19));
    }
}
