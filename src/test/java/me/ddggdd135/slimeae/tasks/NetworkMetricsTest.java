package me.ddggdd135.slimeae.tasks;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class NetworkMetricsTest {
    @Test
    void indexMetricsCountInputRowsAndUseTheEffectiveDeadline() {
        NetworkMetrics metrics = new NetworkMetrics();
        metrics.recipeIndexBatch(0, 100, 126, 110);
        metrics.recipeIndexBatch(3, 200, 215, 220);
        metrics.recipeIndexBatch(2, 300, 320, 315);
        assertTrue(metrics.report().contains("&e配方索引处理输入 5，单批最大超出 16 ns"));
        assertEquals("&f配方索引预加载 n=3 P50=20 P95=26 超限=2", metrics.recipeIndex.summary());
    }

    @Test
    void nearestRankUsesRecentSamplesButCountsEveryDeadlineMiss() {
        NetworkMetrics.Timing timing = new NetworkMetrics.Timing("phase");
        assertEquals("&fphase n=0", timing.summary());
        timing.record(0, 5000, 4999);
        for (int n = NetworkMetrics.WINDOW; n > 0; n--) timing.record(100, 100 + n, 100 + n);
        assertEquals("&fphase n=2049 P50=1024 P95=1946 超限=1", timing.summary());
        assertEquals(timing.summary(), timing.summary());
    }

    @Test
    void continuationFramesAreNotNewRounds() {
        NetworkMetrics metrics = new NetworkMetrics();
        metrics.begin(true, 3);
        metrics.queueSize(2);
        metrics.maintain.record(0, 3, 3);
        metrics.begin(false, 1);
        metrics.queueSize(1);
        metrics.maintain.record(3, 5, 4);
        assertTrue(metrics.report().get(0).contains("维护 2 次，启动轮次 1，网络数（当前/峰值/累计）1/3/4"));
        assertTrue(metrics.report().get(1).contains("队长（当前/峰值/累计）1/2/3"));
    }
}
