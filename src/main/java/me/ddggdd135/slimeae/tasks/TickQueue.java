package me.ddggdd135.slimeae.tasks;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.LongSupplier;

/** 单线程、一轮一次入队。大网络用完切片回到队尾，下一帧继续，不重新执行已完成的节点。 */
final class TickQueue {
    @FunctionalInterface
    interface Work {
        /** 返回 true 表示本轮完成。只能在一次完整物品操作之后让出。 */
        boolean advance(long deadline);
    }

    private static final long SLICE_NANOS = 1_000_000L;
    private final Deque<Work> work = new ArrayDeque<>();
    private final LongSupplier clock;

    TickQueue(LongSupplier clock) {
        this.clock = clock;
    }

    void add(Work next) {
        work.addLast(next);
    }

    boolean isEmpty() {
        return work.isEmpty();
    }

    void advance(long deadline) {
        while (!work.isEmpty()) {
            long now = clock.getAsLong();
            if (now >= deadline) break;
            Work next = work.removeFirst();
            if (!next.advance(Math.min(deadline, now + SLICE_NANOS))) work.addLast(next);
        }
    }
}
