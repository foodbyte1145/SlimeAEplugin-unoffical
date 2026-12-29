package me.ddggdd135.slimeae.api.database.v3;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import javax.annotation.Nonnull;

public class DirtyTracker {
    // 这两个批次的读写与切换都持有 flushLock。摘取后的批次只读，可在锁外编码。
    private Map<UUID, Map<Long, DirtyEntry>> dirtyMap = new HashMap<>();
    private Map<UUID, Map<Long, DirtyEntry>> pendingFlush;
    private final AtomicLong fallbackSequence = new AtomicLong();
    private final ReentrantLock flushLock = new ReentrantLock();

    public record DirtyEntry(char op, long newAmount, long timestamp, long sequence) {}

    public void record(@Nonnull UUID cellUUID, long tplId, long newAmount, char op) {
        record(cellUUID, tplId, newAmount, op, fallbackSequence.incrementAndGet());
    }

    public void record(@Nonnull UUID cellUUID, long tplId, long newAmount, char op, long sequence) {
        DirtyEntry entry = new DirtyEntry(op, newAmount, System.currentTimeMillis(), sequence);
        flushLock.lock();
        try {
            dirtyMap.computeIfAbsent(cellUUID, k -> new HashMap<>())
                    .merge(tplId, entry, DirtyTracker::newerEntry);
        } finally {
            flushLock.unlock();
        }
    }

    public void recordDeleteCell(@Nonnull UUID cellUUID) {
        Map<Long, DirtyEntry> cellMap = new HashMap<>();
        cellMap.put(-1L, new DirtyEntry('D', 0, System.currentTimeMillis(), fallbackSequence.incrementAndGet()));
        flushLock.lock();
        try {
            dirtyMap.put(cellUUID, cellMap);
        } finally {
            flushLock.unlock();
        }
    }

    public List<JournalRow> drainPhase1() {
        Map<UUID, Map<Long, DirtyEntry>> snapshot;
        flushLock.lock();
        try {
            if (pendingFlush != null) throw new IllegalStateException("Journal flush already in progress");
            if (dirtyMap.isEmpty()) return Collections.emptyList();
            snapshot = dirtyMap;
            dirtyMap = new HashMap<>();
            pendingFlush = snapshot;
        } finally {
            flushLock.unlock();
        }
        return toJournalRows(snapshot);
    }

    public void commitFlush() {
        flushLock.lock();
        try {
            pendingFlush = null;
        } finally {
            flushLock.unlock();
        }
    }

    public void rollbackFlush() {
        flushLock.lock();
        try {
            if (pendingFlush == null) return;
            for (var cellEntry : pendingFlush.entrySet()) {
                UUID cellUUID = cellEntry.getKey();
                Map<Long, DirtyEntry> cellMap = dirtyMap.computeIfAbsent(cellUUID, k -> new HashMap<>());
                // 写入期间的新清盘已取代整个旧快照。没有新清盘时保留清盘后的新值。
                if (cellMap.containsKey(-1L)) continue;
                for (var itemEntry : cellEntry.getValue().entrySet()) {
                    // 同批序号与时间戳完全相同时，保留摘取之后写入的当前值。
                    cellMap.merge(itemEntry.getKey(), itemEntry.getValue(), (current, old) -> newerEntry(old, current));
                }
            }
            pendingFlush = null;
        } finally {
            flushLock.unlock();
        }
    }

    /** 返回本次冷读需要覆盖到持久化视图上的绝对数量。摘取中的旧批次先于当前批次。 */
    Map<Long, DirtyEntry> pendingSnapshot(UUID uuid) {
        flushLock.lock();
        try {
            var current = dirtyMap.get(uuid);
            var writing = pendingFlush == null ? null : pendingFlush.get(uuid);
            if (current == null && writing == null) return Map.of();
            Map<Long, DirtyEntry> result = new HashMap<>();
            if (writing != null && (current == null || !current.containsKey(-1L))) result.putAll(writing);
            if (current != null) result.putAll(current);
            return result;
        } finally {
            flushLock.unlock();
        }
    }

    public boolean hasPendingChanges(UUID cellUUID) {
        // 与摘取原子化，防止换表和发布 pendingFlush 之间误判为可淘汰。
        flushLock.lock();
        try {
            return dirtyMap.containsKey(cellUUID)
                    || (pendingFlush != null && pendingFlush.containsKey(cellUUID));
        } finally {
            flushLock.unlock();
        }
    }

    public List<JournalRow> drainCell(UUID cellUUID) {
        Map<UUID, Map<Long, DirtyEntry>> snapshot;
        flushLock.lock();
        try {
            if (pendingFlush != null) throw new IllegalStateException("Journal flush already in progress");
            Map<Long, DirtyEntry> cellMap = dirtyMap.remove(cellUUID);
            if (cellMap == null) return Collections.emptyList();
            snapshot = Map.of(cellUUID, cellMap);
            pendingFlush = snapshot;
        } finally {
            flushLock.unlock();
        }
        return toJournalRows(snapshot);
    }

    private static DirtyEntry newerEntry(DirtyEntry a, DirtyEntry b) {
        if (a.sequence() != b.sequence()) return a.sequence() > b.sequence() ? a : b;
        // 同 sequence（同批多次更新同一 key）时保留较新的 b，避免旧中间值覆盖最终数量
        return a.timestamp() > b.timestamp() ? a : b;
    }

    private List<JournalRow> toJournalRows(Map<UUID, Map<Long, DirtyEntry>> data) {
        List<JournalRow> rows = new ArrayList<>();
        for (var cellEntry : data.entrySet()) {
            String cellUuid = cellEntry.getKey().toString();
            // HashMap 无迭代顺序保证，整盘删除必须在同一批重新写入的所有条目之前。
            DirtyEntry deleted = cellEntry.getValue().get(-1L);
            if (deleted != null) {
                rows.add(new JournalRow(cellUuid, 'D', null, null,
                        CRC32Utils.computeJournal(cellUuid, 'D', null, null), deleted.timestamp()));
            }
            for (var itemEntry : cellEntry.getValue().entrySet()) {
                if (itemEntry.getKey() == -1L) continue;
                DirtyEntry de = itemEntry.getValue();
                Long tplId = itemEntry.getKey() == -1L ? null : itemEntry.getKey();
                Long newAmount = (de.op() == 'D' || de.op() == 'R') ? null : de.newAmount();
                int crc = CRC32Utils.computeJournal(cellUuid, de.op(), tplId, newAmount);
                rows.add(new JournalRow(cellUuid, de.op(), tplId, newAmount, crc, de.timestamp()));
            }
        }
        return rows;
    }
}
