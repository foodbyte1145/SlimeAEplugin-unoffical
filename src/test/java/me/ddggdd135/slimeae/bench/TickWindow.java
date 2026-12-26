package me.ddggdd135.slimeae.bench;

import java.util.Arrays;
import java.util.Locale;

/** 采样期间只填充固定数组，结束后一次性排序，按最近秩计算分位数。 */
final class TickWindow {
    private final double[] millis = new double[24_000];
    private int size, over50, over100;

    boolean record(double duration) {
        millis[size++] = duration;
        if (duration > 50) over50++;
        if (duration > 100) over100++;
        return size == millis.length;
    }

    String summary() {
        if (size == 0) return "无完整 tick";
        Arrays.sort(millis, 0, size);
        return String.format(Locale.ROOT,
                "ticks=%d MSPT P50=%.3f P95=%.3f P99=%.3f max=%.3f >50ms=%d >100ms=%d",
                size, millis[(size - 1) / 2], millis[(95 * size - 1) / 100], millis[(99 * size - 1) / 100],
                millis[size - 1], over50, over100);
    }
}
