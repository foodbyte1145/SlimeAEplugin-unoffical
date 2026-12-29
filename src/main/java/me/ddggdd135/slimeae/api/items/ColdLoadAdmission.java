package me.ddggdd135.slimeae.api.items;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;

/** 限制从提交到主线程发布的在途数。同一 UUID 的旧任务失效后不能覆盖新请求。 */
final class ColdLoadAdmission {
    private final int limit;
    private final Map<UUID, Ticket> current = new HashMap<>();
    private final Set<Ticket> inFlight = new HashSet<>();

    ColdLoadAdmission(int limit) {
        this.limit = limit;
    }

    static final class Ticket {
        private final UUID cell;

        private Ticket(UUID cell) {
            this.cell = cell;
        }
    }

    synchronized @Nullable Ticket tryStart(UUID cell) {
        if (inFlight.size() >= limit || current.containsKey(cell)) return null;
        Ticket ticket = new Ticket(cell);
        current.put(cell, ticket);
        inFlight.add(ticket);
        return ticket;
    }

    synchronized void invalidate(UUID cell) {
        // 作废只取消发布资格，仍在执行的查询要继续占用名额。
        current.remove(cell);
    }

    synchronized boolean finish(Ticket ticket) {
        return inFlight.remove(ticket) && current.remove(ticket.cell, ticket);
    }

    synchronized void reset() {
        current.clear();
        inFlight.clear();
    }
}
