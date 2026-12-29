package me.ddggdd135.slimeae.api.database.v3;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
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
    private final ScheduledExecutorService templateExecutor;
    /** 按 (元件, 物品键) 合并：高频改写同一物品时只保留最新序列号，避免队列无界增长。 */
    private final Map<UUID, Map<ItemKey, PendingDirty>> pendingDirty = new ConcurrentHashMap<>();
    /** 已提示过本地缺失物品的元件，避免每次冷加载重复刷屏；缺失恢复后移除。 */
    private final Set<UUID> missingLocalWarned = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean drainScheduled = new AtomicBoolean(false);
    // 单线程执行器独占。故障项的退避不占用普通提交的调度位。
    private boolean retryScheduled;

    private record PendingDirty(
            UUID cellUuid,
            ItemKey key,
            @Nullable ItemStack originalItem,
            long finalAmount,
            long sequence,
            int attempts,
            long retryAfterNanos) {
        PendingDirty retry(long backoffMillis) {
            return new PendingDirty(cellUuid, key, originalItem, finalAmount, sequence, attempts + 1,
                    System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(backoffMillis));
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
        this.templateExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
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

        // 从最新一层向下取快照，避免模板登记、journal 提交或 checkpoint 刚好跨越两次读取。
        // 各层均为绝对数量，重叠项由更新的快照覆盖。锁内不查库、不解析模板。
        List<PendingDirty> unresolved;
        Map<Long, DirtyTracker.DirtyEntry> changes;
        synchronized (pendingDirty) {
            var pending = pendingDirty.get(uuid);
            unresolved = pending == null ? List.of() : List.copyOf(pending.values());
            changes = dirtyTracker.pendingSnapshot(uuid);
        }
        Map<Long, Long> rows;
        try {
            rows = changes.containsKey(-1L) ? new HashMap<>() : queryCellItems(cellUUID, false);
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Load cell items error for " + cellUUID + ": " + e.getMessage(), e);
            throw new IllegalStateException("Failed to load cell items for " + cellUUID, e);
        }
        changes.forEach((id, change) -> {
            if (change.op() == 'P' && change.newAmount() != 0) rows.put(id, change.newAmount());
            else rows.remove(id);
        });

        ItemHashMap<Long> storages = data.getStorage();
        long stored = 0;
        long unresolvedKinds = 0;
        long unresolvedAmount = 0;
        List<String> unresolvedSamples = new ArrayList<>();
        for (var row : rows.entrySet()) {
            ItemKey key = bridge.resolveKey(row.getKey());
            if (key == null) {
                if (bridge.isLocallyMissing(row.getKey())) {
                    // 跨服导入等场景本地缺少对应 Slimefun 物品/材质：跳过显示但保留数据库记录，
                    // 并继续占用容量，补装对应附属后重启即可重新解析。
                    unresolvedKinds++;
                    unresolvedAmount += row.getValue();
                    stored += row.getValue();
                    if (unresolvedSamples.size() < 5) {
                        String itemId = bridge.getTemplateItemId(row.getKey());
                        unresolvedSamples.add(itemId != null ? itemId : ("tpl_id=" + row.getKey()));
                    }
                    continue;
                }
                throw new UnresolvableTemplateException(uuid, row.getKey());
            }
            storages.putKey(key, row.getValue());
            stored += row.getValue();
        }
        for (PendingDirty pending : unresolved) {
            stored -= storages.getOrDefault(pending.key(), 0L);
            stored += Math.max(pending.finalAmount(), 0L);
            if (pending.finalAmount() > 0) storages.putKey(pending.key(), pending.finalAmount());
            else storages.removeKey(pending.key());
        }
        data.setStored(stored);
        data.setUnresolved(unresolvedKinds, unresolvedAmount);
        if (unresolvedKinds == 0) {
            missingLocalWarned.remove(uuid);
        } else if (missingLocalWarned.size() < 4096 && missingLocalWarned.add(uuid)) {
            logger.warning("[SlimeAE] 存储元件 " + uuid + " 有 " + unresolvedKinds + " 种物品（共 "
                    + unresolvedAmount + " 个）在本服无法解析，已跳过显示并保留记录（仍占用容量）。示例: "
                    + String.join(", ", unresolvedSamples) + "。安装或升级对应附属后重启即可恢复。");
        }
        return data;
    }

    /**
     * 统计指定元件中 CUSTOM（完整 ItemStack NBT 序列化）模板的物品种类数。
     * 供加载前护栏使用：CUSTOM 模板加载需要逐个 Bukkit 反序列化，数量异常时不可中断地卡死主线程。
     */
    public int countCustomTemplates(@Nonnull String cellUuid) {
        try {
            // 待提交的整盘删除已经取代旧库存，不能让旧模板超限阻止新盘加载。
            if (dirtyTracker.pendingSnapshot(UUID.fromString(cellUuid)).containsKey(-1L)) return 0;
            return queryCellItems(cellUuid, true).size();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to check custom templates for " + cellUuid, e);
        }
    }

    /**
     * 清除指定元件中全部 CUSTOM 模板的存储行，保留 SLIMEFUN_/VANILLA_ 数据不变。
     * 通过 journal 的 'R' 删除操作逐条记录，再由 checkpoint 精确删除对应 (cell_uuid, tpl_id) 行，
     * 与正常写回链路一致，不会误伤同元件其他行或与其他脏数据产生竞争。
     *
     * @return 被清除的 CUSTOM 行数
     */
    public int cleanCustomTemplates(@Nonnull String cellUuid) {
        Set<Long> customTplIds;
        try {
            customTplIds = queryCellItems(cellUuid, true).keySet();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to list custom templates for " + cellUuid, e);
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
        ItemStack copy = cachedTplId == null && originalItem != null ? originalItem.clone() : null;
        synchronized (pendingDirty) {
            var cell = pendingDirty.get(cellUuid);
            PendingDirty previous = cell == null ? null : cell.get(key);
            if (previous != null && previous.sequence() > sequence) return;
            if (cachedTplId != null) {
                dirtyTracker.record(cellUuid, cachedTplId, finalAmount, finalAmount > 0 ? 'P' : 'R', sequence);
                if (previous != null) removePending(cellUuid, key, cell);
                return;
            }
            pendingDirty.computeIfAbsent(cellUuid, ignored -> new ConcurrentHashMap<>())
                    .put(key, new PendingDirty(cellUuid, key, copy, finalAmount, sequence, 0, 0));
        }
        scheduleDrain();
    }

    private void scheduleDrain() {
        if (drainScheduled.compareAndSet(false, true)) {
            try {
                templateExecutor.execute(() -> {
                    // 遍历期间入队的变更可以再排一轮，不依赖弱一致迭代器看到它们。
                    drainScheduled.set(false);
                    drainQueue(false);
                });
            } catch (RejectedExecutionException e) {
                drainScheduled.set(false);
                logger.log(Level.WARNING, "Failed to schedule item template registration", e);
            }
        }
    }

    private void drainQueue(boolean force) {
        for (var cell : pendingDirty.values()) {
            for (PendingDirty pending : cell.values()) {
                if (!force && pending.attempts() > 0 && System.nanoTime() - pending.retryAfterNanos() < 0) {
                    scheduleRetry();
                    continue;
                }
                resolvePending(pending);
            }
        }
    }

    private void scheduleRetry() {
        if (retryScheduled || templateExecutor.isShutdown()) return;
        retryScheduled = true;
        try {
            templateExecutor.schedule(() -> {
                retryScheduled = false;
                drainQueue(false);
            }, 500, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            retryScheduled = false;
            logger.log(Level.WARNING, "Failed to schedule item template retry", e);
        }
    }

    private void resolvePending(@Nonnull PendingDirty pending) {
        try {
            long tplId = pending.originalItem() != null
                    ? bridge.getOrResolve(pending.key(), pending.originalItem())
                    : bridge.getOrResolve(pending.key());
            // 删除或更新会替换请求。仅当前请求可提交，检查与记录之间不能插入清盘。
            synchronized (pendingDirty) {
                var cell = pendingDirty.get(pending.cellUuid());
                if (cell == null || cell.get(pending.key()) != pending) return;
                dirtyTracker.record(
                        pending.cellUuid(), tplId, pending.finalAmount(),
                        pending.finalAmount() > 0 ? 'P' : 'R', pending.sequence());
                removePending(pending.cellUuid(), pending.key(), cell);
            }
        } catch (Exception e) {
            boolean persistent = pending.attempts() >= MAX_TEMPLATE_RETRIES;
            long backoff = persistent ? 60_000L : (1L << Math.min(pending.attempts(), 4)) * 500L;
            synchronized (pendingDirty) {
                var cell = pendingDirty.get(pending.cellUuid());
                if (cell == null || cell.get(pending.key()) != pending) {
                    logger.log(Level.FINE, "Superseded item template request failed for " + pending.cellUuid(), e);
                    return;
                }
                // 重试也不能让已经清除或被新值覆盖的请求复活。持续故障时保留最新值并降低重试频率。
                cell.put(pending.key(), pending.retry(backoff));
            }
            scheduleRetry();
            logger.log(persistent ? Level.SEVERE : Level.WARNING,
                    "Failed to resolve item template for cell " + pending.cellUuid()
                            + ", retaining change for retry in " + backoff + "ms", e);
        }
    }

    private void removePending(UUID uuid, ItemKey key, Map<ItemKey, PendingDirty> cell) {
        cell.remove(key);
        if (cell.isEmpty()) pendingDirty.remove(uuid);
    }

    public boolean hasPendingChanges(@Nonnull UUID uuid) {
        return pendingDirty.containsKey(uuid) || dirtyTracker.hasPendingChanges(uuid);
    }

    /** 在 journal flush / 关闭前等待异步模板注册队列排空，避免已完成的存储变更未进入日志。 */
    public boolean flushPendingDirty() {
        if (pendingDirty.isEmpty() && !drainScheduled.get()) return true;
        try {
            // 直接排空当前队列；失败项会带退避重新入队，由后续重试继续处理。
            Future<?> future = templateExecutor.submit(() -> drainQueue(true));
            future.get(15, TimeUnit.SECONDS);
            return pendingDirty.isEmpty();
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            logger.log(Level.WARNING, "Failed to flush pending template dirty queue: " + e.getMessage(), e);
            return false;
        }
    }

    public void shutdown() {
        if (!flushPendingDirty()) logger.severe("There are unresolved cell templates at shutdown");
        templateExecutor.shutdownNow();
    }

    public void delete(@Nonnull MEStorageCellStorageData data) {
        delete(data.getUuid());
    }

    public void delete(@Nonnull UUID uuid) {
        synchronized (pendingDirty) {
            pendingDirty.remove(uuid);
            dirtyTracker.recordDeleteCell(uuid);
        }
    }

    /** 同一 SQL 语句读到一致的库存和未应用日志，防止 checkpoint 在两次查询之间提交导致漏读。 */
    private Map<Long, Long> queryCellItems(String cellUuid, boolean customOnly) throws SQLException {
        Map<Long, Long> rows = new LinkedHashMap<>();
        // 护栏与清理也要纳入未应用日志。只读取 CUSTOM 行及整盘删除，避免反序列化坏模板。
        String custom = "EXISTS (SELECT 1 FROM ae_v3_item_templates t WHERE t.tpl_id = i.tpl_id AND t.item_id = 'CUSTOM')";
        String sql = "SELECT tpl_id, amount, NULL AS op, NULL AS crc32, 0 AS revision "
                + "FROM ae_v3_cell_items i WHERE cell_uuid = ?"
                + (customOnly ? " AND " + custom : "") + " UNION ALL "
                + "SELECT tpl_id, new_amount, op, crc32, journal_id FROM ae_v3_journal i "
                + "WHERE cell_uuid = ? AND applied = 0"
                + (customOnly ? " AND (op = 'D' OR " + custom + ")" : "") + " ORDER BY revision";
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, cellUuid);
            ps.setString(2, cellUuid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String op = rs.getString(3);
                    if (op == null) {
                        rows.put(rs.getLong(1), rs.getLong(2));
                        continue;
                    }
                    Long tplId = rs.getLong(1);
                    if (rs.wasNull()) tplId = null;
                    Long amount = rs.getLong(2);
                    if (rs.wasNull()) amount = null;
                    if (CRC32Utils.computeJournal(cellUuid, op.charAt(0), tplId, amount) != rs.getInt(4)) {
                        logger.warning("Skipping corrupted journal entry " + rs.getLong(5) + " for " + cellUuid);
                        continue;
                    }
                    switch (op) {
                        case "D" -> rows.clear();
                        case "R" -> rows.remove(tplId);
                        case "P" -> {
                            if (tplId == null || amount == null) continue;
                            if (amount == 0) rows.remove(tplId);
                            else rows.put(tplId, amount);
                        }
                    }
                }
            }
        }
        return rows;
    }
}
