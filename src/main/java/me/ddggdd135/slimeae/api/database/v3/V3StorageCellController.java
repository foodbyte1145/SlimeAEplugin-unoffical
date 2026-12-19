package me.ddggdd135.slimeae.api.database.v3;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.MEStorageCellStorageData;
import org.bukkit.inventory.ItemStack;

public class V3StorageCellController {
    private static final Logger logger = Logger.getLogger("SlimeAE-V3Storage");
    private final ConnectionManager connMgr;
    private final ItemKeyTplIdBridge bridge;
    private final DirtyTracker dirtyTracker;
    private final ExecutorService templateExecutor;
    private final ConcurrentLinkedQueue<PendingDirty> pendingDirty = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean drainScheduled = new AtomicBoolean(false);

    private record PendingDirty(
            UUID cellUuid,
            ItemKey key,
            @Nullable ItemStack originalItem,
            long finalAmount,
            long sequence) {}

    public V3StorageCellController(ConnectionManager connMgr, ItemKeyTplIdBridge bridge, DirtyTracker dirtyTracker) {
        this.connMgr = connMgr;
        this.bridge = bridge;
        this.dirtyTracker = dirtyTracker;
        this.templateExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "SlimeAE-TemplateResolver");
            t.setDaemon(true);
            return t;
        });
    }

    public MEStorageCellStorageData loadData(@Nonnull ItemStack itemStack) {
        MEStorageCellStorageData data = new MEStorageCellStorageData(itemStack);
        String cellUUID = data.getUuid().toString();

        List<CellItemRow> rows = queryCellItems(cellUUID);
        if (!rows.isEmpty()) {
            List<Long> tplIds = new ArrayList<>();
            for (CellItemRow row : rows) {
                tplIds.add(row.tplId);
            }
            bridge.preload(tplIds);
        }

        ItemHashMap<Long> storages = data.getStorage();
        long stored = 0;
        for (CellItemRow row : rows) {
            ItemKey key = bridge.resolveKey(row.tplId);
            if (key == null) {
                logger.warning("Cannot resolve tpl_id=" + row.tplId + " for cell " + cellUUID);
                continue;
            }
            storages.putKey(key, row.amount);
            stored += row.amount;
        }
        data.setStored(stored);
        return data;
    }

    public void markDirty(@Nonnull MEStorageCellStorageData data, @Nonnull ItemKey key, long finalAmount) {
        markDirty(data, key, finalAmount, data.nextDirtySequence());
    }

    public void markDirty(
            @Nonnull MEStorageCellStorageData data, @Nonnull ItemKey key, long finalAmount, long sequence) {
        recordOrEnqueue(data.getUuid(), key, null, finalAmount, sequence);
    }

    /**
     * 带原始 ItemStack 的重载：注册模板时直接用未规范化的物品，确保自定义 NBT 完整保留。
     */
    public void markDirty(
            @Nonnull MEStorageCellStorageData data,
            @Nonnull ItemKey key,
            @Nonnull org.bukkit.inventory.ItemStack originalItem,
            long finalAmount,
            long sequence) {
        recordOrEnqueue(data.getUuid(), key, originalItem, finalAmount, sequence);
    }

    public void markDirtyBatch(
            @Nonnull MEStorageCellStorageData data, @Nonnull List<Map.Entry<ItemKey, Long>> entries) {
        markDirtyBatch(data, entries, data.nextDirtySequence());
    }

    public void markDirtyBatch(
            @Nonnull MEStorageCellStorageData data, @Nonnull List<Map.Entry<ItemKey, Long>> entries, long sequence) {
        UUID cellUUID = data.getUuid();
        for (Map.Entry<ItemKey, Long> entry : entries) {
            recordOrEnqueue(cellUUID, entry.getKey(), null, entry.getValue(), sequence);
        }
    }

    public void markDirtyAll(@Nonnull MEStorageCellStorageData data) {
        ItemHashMap<Long> storages = data.getStorage();
        UUID cellUUID = data.getUuid();
        for (Map.Entry<ItemKey, Long> entry : storages.keyEntrySet()) {
            recordOrEnqueue(cellUUID, entry.getKey(), null, entry.getValue(), data.nextDirtySequence());
        }
    }

    /**
     * 模板 tplId 已在内存缓存中时立即记录脏数据；未命中时把 registry 查库/注册放入单线程异步队列，
     * 避免在存储元件读写锁与主线程 GUI 路径上同步执行 JDBC。
     */
    private void recordOrEnqueue(
            @Nonnull UUID cellUuid,
            @Nonnull ItemKey key,
            @Nullable ItemStack originalItem,
            long finalAmount,
            long sequence) {
        Long cachedTplId = bridge.getCachedTplId(key);
        if (cachedTplId != null) {
            dirtyTracker.record(cellUuid, cachedTplId, finalAmount, finalAmount > 0 ? 'P' : 'R', sequence);
            return;
        }
        PendingDirty pending = new PendingDirty(
                cellUuid,
                key,
                originalItem != null ? originalItem.clone() : null,
                finalAmount,
                sequence);
        pendingDirty.add(pending);
        scheduleDrain();
    }

    private void scheduleDrain() {
        if (drainScheduled.compareAndSet(false, true)) {
            try {
                templateExecutor.execute(this::drainQueue);
            } catch (RejectedExecutionException e) {
                drainScheduled.set(false);
            }
        }
    }

    private void drainQueue() {
        try {
            PendingDirty pending;
            while ((pending = pendingDirty.poll()) != null) {
                resolvePending(pending);
            }
        } finally {
            drainScheduled.set(false);
            if (!pendingDirty.isEmpty()) scheduleDrain();
        }
    }

    private void resolvePending(@Nonnull PendingDirty pending) {
        try {
            long tplId = pending.originalItem() != null
                    ? bridge.getOrResolve(pending.key(), pending.originalItem())
                    : bridge.getOrResolve(pending.key());
            dirtyTracker.record(
                    pending.cellUuid(),
                    tplId,
                    pending.finalAmount(),
                    pending.finalAmount() > 0 ? 'P' : 'R',
                    pending.sequence());
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Failed to resolve item template for dirty journal entry", e);
        }
    }

    /** 在 journal flush / 关闭前等待异步模板注册队列排空，避免已完成的存储变更未进入日志。 */
    public void flushPendingDirty() {
        if (pendingDirty.isEmpty() && !drainScheduled.get()) return;
        try {
            Future<?> future = templateExecutor.submit(this::drainQueue);
            future.get(15, TimeUnit.SECONDS);
        } catch (Exception e) {
            logger.log(Level.WARNING, "Failed to flush pending template dirty queue: " + e.getMessage(), e);
        }
    }

    public void shutdown() {
        flushPendingDirty();
        templateExecutor.shutdownNow();
    }

    public void delete(@Nonnull MEStorageCellStorageData data) {
        dirtyTracker.recordDeleteCell(data.getUuid());
    }

    public void delete(@Nonnull UUID uuid) {
        dirtyTracker.recordDeleteCell(uuid);
    }

    private List<CellItemRow> queryCellItems(String cellUuid) {
        List<CellItemRow> rows = new ArrayList<>();
        String sql = "SELECT tpl_id, amount FROM ae_v3_cell_items WHERE cell_uuid = ?";
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, cellUuid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new CellItemRow(rs.getLong("tpl_id"), rs.getLong("amount")));
                }
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Load cell items error: " + e.getMessage(), e);
        }
        return rows;
    }

    private record CellItemRow(long tplId, long amount) {}
}
