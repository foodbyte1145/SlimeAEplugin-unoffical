package me.ddggdd135.slimeae.api.items;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.MEStorageCellFilterData;
import me.ddggdd135.slimeae.api.database.v3.V3StorageCellController;

/** 新请求按到达顺序入队，和已分批读取的元件轮转。锁内只做调度，不执行查询或回调。 */
final class ColdLoadAdmission {
    private static final int QUEUE_LIMIT = 4096;
    private final int limit;
    private final Map<UUID, Ticket> current = new HashMap<>();
    private final Set<Ticket> inFlight = new HashSet<>();
    private final LinkedHashMap<UUID, Ticket> waiting = new LinkedHashMap<>();
    private final ArrayDeque<Ticket> paused = new ArrayDeque<>();
    private boolean preferResume;

    ColdLoadAdmission(int limit) {
        this.limit = limit;
    }

    static final class Ticket {
        final UUID cell;
        final long startedAt = System.currentTimeMillis();
        final int batchSize;
        @Nullable final Runnable onReady;
        long size;
        volatile String stage = "识别元件类型和容量";
        volatile int customCount = -1;
        MEStorageCellFilterData filter;
        volatile V3StorageCellController.CellLoad load;
        // 只计当前批次的执行时间，排队、批间让出和等待主线程发布均不算停滞。
        volatile long readingSince;

        Ticket(UUID cell, int batchSize, @Nullable Runnable onReady) {
            this.cell = cell;
            this.batchSize = batchSize;
            this.onReady = onReady;
        }

        int processedRows() {
            var snapshot = load;
            return snapshot == null ? 0 : snapshot.processedRows();
        }

        int totalRows() {
            var snapshot = load;
            return snapshot == null ? -1 : snapshot.totalRows();
        }

        boolean stalled(long now) {
            long start = readingSince;
            return start != 0 && now - start >= TimeUnit.SECONDS.toNanos(30);
        }
    }

    synchronized @Nullable Ticket current(UUID cell) {
        return current.get(cell);
    }

    synchronized int inFlight() {
        return inFlight.size();
    }

    /** 普通排队不算故障。只有全部读取线程都已停滞时，排队的盘才可以暂缓挂载。 */
    synchronized boolean isStalled(UUID cell, long now) {
        Ticket ticket = current.get(cell);
        if (inFlight.contains(ticket)) return ticket.stalled(now);
        if (inFlight.size() < limit) return false;
        for (Ticket active : inFlight) {
            if (!active.stalled(now)) return false;
        }
        return true;
    }

    int limit() {
        return limit;
    }

    synchronized int queued() {
        return waiting.size() + paused.size();
    }

    synchronized boolean canEnqueue(UUID cell) {
        return waiting.size() < QUEUE_LIMIT && !current.containsKey(cell);
    }

    synchronized boolean enqueue(Ticket ticket) {
        if (!canEnqueue(ticket.cell)) return false;
        ticket.stage = "等待异步名额";
        current.put(ticket.cell, ticket);
        waiting.put(ticket.cell, ticket);
        return true;
    }

    synchronized @Nullable Ticket poll() {
        if (inFlight.size() >= limit) return null;
        // 最多保留两倍并发数的库存快照，排队的其余元件只持有轻量请求。
        boolean canStart = !waiting.isEmpty() && inFlight.size() + paused.size() < 2 * limit;
        Ticket ticket;
        if (canStart && (!preferResume || paused.isEmpty())) {
            ticket = waiting.pollFirstEntry().getValue();
            preferResume = true;
        } else {
            ticket = paused.pollFirst();
            if (ticket == null) return null;
            preferResume = false;
        }
        ticket.stage = "等待异步执行";
        inFlight.add(ticket);
        return ticket;
    }

    synchronized void pause(Ticket ticket) {
        if (inFlight.remove(ticket) && current.get(ticket.cell) == ticket) {
            ticket.stage = "等待下一批";
            paused.addLast(ticket);
        }
    }

    synchronized void invalidate(UUID cell) {
        // 作废只取消发布资格，仍在执行的查询要继续占用名额。
        Ticket stale = current.remove(cell);
        if (stale == null) return;
        waiting.remove(cell);
        paused.remove(stale);
    }

    synchronized boolean finish(Ticket ticket) {
        return inFlight.remove(ticket) && current.remove(ticket.cell, ticket);
    }

    synchronized void reset() {
        current.clear();
        inFlight.clear();
        waiting.clear();
        paused.clear();
        preferResume = false;
    }
}
