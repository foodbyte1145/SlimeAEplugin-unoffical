package me.ddggdd135.slimeae.api.autocraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class AutoCraftingTaskProgressTest {

    @Test
    void waitingResultDoesNotCountAsGlobalFailure() {
        assertFalse(AutoCraftingTask.shouldIncrementGlobalFail(List.of(AutoCraftingTask.StepProcessResult.WAITING)));
    }

    @Test
    void blockedOnlyResultsCountAsGlobalFailure() {
        assertTrue(AutoCraftingTask.shouldIncrementGlobalFail(List.of(AutoCraftingTask.StepProcessResult.BLOCKED)));
    }

    @Test
    void ordinaryProcessorsKeepTheirOriginalCap() {
        assertEquals(1, AutoCraftingTask.resolveParallelism(0, 16, false));
        assertEquals(4, AutoCraftingTask.resolveParallelism(3, 16, false));
        assertEquals(16, AutoCraftingTask.resolveParallelism(40, 16, false));
    }

    @Test
    void infiniteProcessorOnlyLiftsTheConfiguredCap() {
        assertEquals(Integer.MAX_VALUE, AutoCraftingTask.resolveParallelism(0, 16, true));
        assertEquals(Integer.MAX_VALUE, AutoCraftingTask.resolveParallelism(40, 16, true));
    }
}
