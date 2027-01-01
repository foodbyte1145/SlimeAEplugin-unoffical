package me.ddggdd135.slimeae.core.slimefun;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class MECraftingTriggerTest {
    @Test
    void limitsOrdersToTheRemainingDeficitEvenForVeryLargeTargets() {
        assertEquals(0, MECraftingTrigger.orderAmount(10, 10));
        assertEquals(0, MECraftingTrigger.orderAmount(10, 11));
        assertEquals(3, MECraftingTrigger.orderAmount(10, 7));
        assertEquals(64, MECraftingTrigger.orderAmount(Long.MAX_VALUE, Long.MAX_VALUE - 64));
        long order = MECraftingTrigger.orderAmount(Long.MAX_VALUE, 0);
        assertTrue(order > Long.MAX_VALUE / 100 && order < Long.MAX_VALUE);
    }
}
