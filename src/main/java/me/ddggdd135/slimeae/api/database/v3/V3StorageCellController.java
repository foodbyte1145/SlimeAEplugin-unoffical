package me.ddggdd135.slimeae.api.database.v3;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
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
    private final java.util.concurrent.ScheduledExecutorService templateExecutor;
    /** 按 (元件, 物品键) 合并：高频改写同一物品时只保留最新序列号，避免队列无界增长。 */
    private final Map<PendingDirtyKey, PendingDirty> pendingDirty = new ConcurrentHashMap<>();
    private final AtomicBoolean drainScheduled = new AtomicBoolean(false);
    private volatile long retryAfterNanos = 0L;

    private record PendingDirtyKey(UUID cellUuid, ItemKey key) {}

    private record PendingDirty(
            UUID cellUuid,
            ItemKey key,
            @Nullable ItemStack originalItem,
            long finalAmount,
            long sequence,
            int attempts) {
        PendingDirty retry() {
            return new PendingDirty(cellUuid, key, originalItem, finalAmount, sequence, attempts + 1);
        }
    }

    private static final int MAX_TEMPLATE_RETRIES = 6;

    /**
     * 永久性模板解析失败：ae_v3_cell_items 引用了 ae_v3_item_templates 中不存在或无法反序列化的 tplId。
     * 此类故障不会随重试自愈，上层冷加载必须熔断而不是无限重入。
     */
    public static class UnresolvableTemplateException extends IllegalStateException {
        private final UUID cellUuid;
        private final long tplId;

        public UnresolvableTemplateException(@Nonnull UUID cellUuid, long tplId) {
            super("Cannot resolve tpl_id=" + tplId + " for cell " + cellUuid);
            this.cellUuid = cellUuid;
            this.tplId = tplId;
        }

        @Nonnull public UUID getCellUuid() {
            return cellUuid;
        }

        public long getTplId() {
            return tplId;
        }
    }

    public V3StorageCellController(ConnectionManager connMgr, ItemKeyTplIdBridge bridge, DirtyTracker dirtyTracker) {
        this.connMgr = connMgr;
        this.bridge = bridge;
        this.dirtyTracker = dirtyTracker;
        this.templateExecutor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "SlimeAE-TemplateResolver");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * 冷加载元件库存。查询失败或模板无法解析时抛出异常，禁止把残缺的空库存发布到缓存中，
     * 避免后续绝对数量写入覆盖原有物品。
     */
    public MEStorageCellStorageData loadData(@Nonnull ItemStack itemStack) {
        MEStorageCellStorageData data = new MEStorageCellStorageData(itemStack);
        return loadDataByUuid(data.getUuid(), data);
    }

    /** 仅按 UUID 查询并反序列化模板，不触碰 ItemStack NBT，可供后台线程调用。 */
    @Nonnull public MEStorageCellStorageData loadDataByUuid(@Nonnull UUID uuid, long size) {
        MEStorageCellStorageData data = new MEStorageCellStorageData();
        data.setUuid(uuid);
        data.setSize(size);
        data.setStorages(new ItemHashMap<>());
        return loadDataByUuid(uuid, data);
    }

    @Nonnull private MEStorageCellStorageData loadDataByUuid(@Nonnull UUID uuid, @Nonnull MEStorageCellStorageData data) {
        String cellUUID = uuid.toString();

        List<CellItemRow> rows;
        try {
            rows = queryCellItems(cellUUID);
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Load cell items error for " + cellUUID + ": " + e.getMessage(), e);
            throw new IllegalStateException("Failed to load cell items for " + cellUUID, e);
        }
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
                // 不在此处逐次打印告警：由上层熔断器一次性报告问题元件 UUID 与 tplId。
                throw new UnresolvableTemplateException(uuid, row.tplId);
            }
            storages.putKey(key, row.amount);
            stored += row.amount;
        }
        data.setStored(stored);
        return data;
    }

    /**
     * 统计指定元件中 CUSTOM（完整 ItemStack NBT 序列化）模板的物品种类数。
     * 供加载前护栏使用：CUSTOM 模板加载需要逐个 Bukkit 反序列化，数量异常时不可中断地卡死主线程。
     */
    public int countCustomTemplates(@Nonnull String cellUuid) {
        String sql = "SELECT COUNT(*) FROM ae_v3_cell_items ci "
                + "JOIN ae_v3_item_templates t ON ci.tpl_id = t.tpl_id "
                + "WHERE ci.cell_uuid = ? AND t.item_id = 'CUSTOM'";
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, cellUuid);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getInt(1);
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Count custom templates error: " + e.getMessage(), e);
        }
        return 0;
    }

    /**
     * 清除指定元件中全部 CUSTOM 模板的存储行，保留 SLIMEFUN_/VANILLA_ 数据不变。
     * 通过 journal 的 'R' 删除操作逐条记录，再由 checkpoint 精确删除对应 (cell_uuid, tpl_id) 行，
     * 与正常写回链路一致，不会误伤同元件其他行或与其他脏数据产生竞争。
     *
     * @return 被清除的 CUSTOM 行数
     */
    public int cleanCustomTemplates(@Nonnull String cellUuid) {
        List<Long> customTplIds = new ArrayList<>();
        String sql = "SELECT ci.tpl_id FROM ae_v3_cell_items ci "
                + "JOIN ae_v3_item_templates t ON ci.tpl_id = t.tpl_id "
                + "WHERE ci.cell_uuid = ? AND t.item_id = 'CUSTOM'";
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, cellUuid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) customTplIds.add(rs.getLong("tpl_id"));
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Query custom templates error: " + e.getMessage(), e);
            return 0;
        }
        UUID uuid;
        try {
            uuid = UUID.fromString(cellUuid);
        } catch (IllegalArgumentException e) {
            logger.log(Level.WARNING, "Invalid cell uuid: " + cellUuid);
            return 0;
        }
        // 使用高 sequence 确保 'R' 一定胜过该元件可能尚未落盘的旧 'P' 记录
        long sequence = Long.MAX_VALUE / 2;
        for (Long tplId : customTplIds) {
            dirtyTracker.record(uuid, tplId, 0, 'R', sequence++);
        }
        return customTplIds.size();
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
                sequence,
                0);
        PendingDirtyKey id = new PendingDirtyKey(cellUuid, key);
        pendingDirty.merge(id, pending, (current, next) -> next.sequence() >= current.sequence() ? next : current);
        scheduleDrain(0);
    }

    private void scheduleDrain(long delayMillis) {
        if (drainScheduled.compareAndSet(false, true)) {
            try {
                if (delayMillis <= 0) templateExecutor.execute(this::drainQueue);
                else templateExecutor.schedule(this::drainQueue, delayMillis, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException e) {
                drainScheduled.set(false);
            }
        }
    }

    private void drainQueue() {
        retryAfterNanos = 0L;
        try {
            for (Map.Entry<PendingDirtyKey, PendingDirty> entry : pendingDirty.entrySet()) {
                PendingDirty pending = entry.getValue();
                if (pendingDirty.remove(entry.getKey(), pending)) {
                    resolvePending(pending);
                }
            }
        } finally {
            drainScheduled.set(false);
            if (!pendingDirty.isEmpty()) {
                long delay = Math.max(0L, (retryAfterNanos - System.nanoTime()) / 1_000_000L);
                scheduleDrain(delay);
            }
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
            long backoff = (1L << Math.min(pending.attempts(), 4)) * 500L;
            if (pending.attempts() < MAX_TEMPLATE_RETRIES) {
                logger.log(Level.WARNING, "Failed to resolve item template for cell " + pending.cellUuid()
                        + ", retry " + (pending.attempts() + 1) + "/" + MAX_TEMPLATE_RETRIES
                        + " in " + backoff + "ms: " + e.getMessage(), e);
                PendingDirty retry = pending.retry();
                pendingDirty.merge(new PendingDirtyKey(pending.cellUuid(), pending.key()), retry,
                        (current, next) -> next.sequence() >= current.sequence() ? next : current);
                retryAfterNanos = Math.max(retryAfterNanos, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(backoff));
                scheduleDrain(backoff);
            } else {
                // 持续失败：限流报警并保留待写变更，避免下一次保存静默丢失这条记录。
                logger.log(Level.SEVERE, "Giving up template resolution for cell " + pending.cellUuid()
                        + " after " + MAX_TEMPLATE_RETRIES
                        + " attempts; storage change is NOT journaled. Check item templates or run /ae savedata after repair", e);
            }
        }
    }

    /** 在 journal flush / 关闭前等待异步模板注册队列排空，避免已完成的存储变更未进入日志。 */
    public boolean flushPendingDirty() {
        if (pendingDirty.isEmpty() && !drainScheduled.get()) return true;
        try {
            // 直接排空当前队列；失败项会带退避重新入队，由后续重试继续处理。
            Future<?> future = templateExecutor.submit(this::drainQueue);
            future.get(15, TimeUnit.SECONDS);
            return pendingDirty.isEmpty();
        } catch (Exception e) {
            logger.log(Level.WARNING, "Failed to flush pending template dirty queue: " + e.getMessage(), e);
            return false;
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
        // 丢弃排队中的旧模板变更，防止删盘后被延迟写回。
        pendingDirty.keySet().removeIf(id -> id.cellUuid().equals(uuid));
        dirtyTracker.recordDeleteCell(uuid);
    }

    private List<CellItemRow> queryCellItems(String cellUuid) throws SQLException {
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
        }
        return rows;
    }

    private record CellItemRow(long tplId, long amount) {}
}
