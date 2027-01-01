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
import me.ddggdd135.slimeae.api.MEStorageCellStorageData;
import me.ddggdd135.slimeae.api.MEStorageCellStorageData.TemplateRef;
import me.ddggdd135.slimeae.api.items.CreativeItemMap;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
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
            TemplateRef template,
            @Nullable ItemStack originalItem,
            long finalAmount,
            long sequence,
            int attempts,
            long retryAfterNanos) {
        PendingDirty retry(long backoffMillis) {
            return new PendingDirty(cellUuid, key, template, originalItem, finalAmount, sequence, attempts + 1,
                    System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(backoffMillis));
        }
    }

    private static final int MAX_TEMPLATE_RETRIES = 6;

    /** 查询或解析过程意外中断，保留模板号和原始异常，仍按临时故障重试。 */
    public static final class TemplateReadException extends IllegalStateException {
        private final long tplId;

        private TemplateReadException(UUID uuid, long tplId, Throwable cause) {
            super("Failed to read tpl_id=" + tplId + " for cell " + uuid, cause);
            this.tplId = tplId;
        }

        public long getTplId() {
            return tplId;
        }
    }

    /**
     * 模板缺失、无法反序列化或库存行无法安全映射到该模板。上层熔断后定期探测修复结果。
     */
    public static class UnresolvableTemplateException extends IllegalStateException {
        private final UUID cellUuid;
        private final long tplId;
        private final Long conflictTplId;
        private final String reason;

        public UnresolvableTemplateException(@Nonnull UUID cellUuid, long tplId) {
            this(cellUuid, tplId, "模板解析失败");
        }

        UnresolvableTemplateException(@Nonnull UUID cellUuid, long tplId, @Nullable Long conflictTplId, String reason) {
            super("Cannot resolve tpl_id=" + tplId + " for cell " + cellUuid + " (" + reason + ")");
            this.cellUuid = cellUuid;
            this.tplId = tplId;
            this.conflictTplId = conflictTplId;
            this.reason = reason;
        }

        private UnresolvableTemplateException(UUID cellUuid, long tplId, String reason) {
            this(cellUuid, tplId, null, reason);
        }

        @Nullable public Long getConflictTplId() {
            return conflictTplId;
        }

        public String getReason() {
            return reason;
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
        return beginLoad(data).readAll();
    }

    /** 仅按 UUID 查询并反序列化模板，不触碰 ItemStack NBT，可供后台线程调用。 */
    @Nonnull public MEStorageCellStorageData loadDataByUuid(@Nonnull UUID uuid, long size) {
        return beginLoad(uuid, size).readAll();
    }

    /** 后台取得一次完整的行快照。返回时已归还查询连接，后续批次不重新读库存。 */
    @Nonnull public CellLoad beginLoad(@Nonnull UUID uuid, long size) {
        MEStorageCellStorageData data = new MEStorageCellStorageData();
        data.setUuid(uuid);
        data.setSize(size);
        data.setStorages(new ItemHashMap<>());
        return beginLoad(data);
    }

    @Nonnull private CellLoad beginLoad(@Nonnull MEStorageCellStorageData data) {
        UUID uuid = data.getUuid();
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
            // 保留原始堆栈，由冷加载入口按元件限频报告。
            throw new IllegalStateException("Failed to load cell items for " + cellUUID, e);
        }
        changes.forEach((id, change) -> {
            if (change.op() == 'P' && change.newAmount() != 0) rows.put(id, change.newAmount());
            else rows.remove(id);
        });

        return new CellLoad(data, rows, unresolved);
    }

    /** 单次冷加载的私有库存。只在后台串行推进，失效时直接丢弃，不持有 JDBC 资源。 */
    public final class CellLoad {
        private static final int PREFETCH_SIZE = 128;
        private final MEStorageCellStorageData data;
        private final Iterator<Map.Entry<Long, Long>> remaining;
        private final List<Long> prefetched = new ArrayList<>();
        private final long[] amounts;
        private int nextRow;
        private final Iterator<PendingDirty> overrides;
        private final List<String> unresolvedSamples = new ArrayList<>();
        private final int totalRows;
        private volatile int processedRows;
        private volatile boolean complete;
        private boolean failed;
        private long stored;
        private long unresolvedKinds;
        private long unresolvedAmount;

        private CellLoad(MEStorageCellStorageData data, Map<Long, Long> rows, List<PendingDirty> pending) {
            this.data = data;
            remaining = rows.entrySet().iterator();
            amounts = new long[Math.min(PREFETCH_SIZE, rows.size())];
            overrides = pending.iterator();
            totalRows = Math.addExact(rows.size(), pending.size());
        }

        public int processedRows() {
            return processedRows;
        }

        /** 包含最后覆盖库存的待登记变更。 */
        public int totalRows() {
            return totalRows;
        }

        /** 每批至多处理 maxRows 行。时间预算以纳秒计，行间检查，非空批次至少推进一行。 */
        public synchronized boolean advance(int maxRows, long budgetNanos) {
            if (maxRows <= 0 || budgetNanos < 0) throw new IllegalArgumentException("Invalid cell load budget");
            if (failed) throw new IllegalStateException("Cannot resume failed cell load " + data.getUuid());
            if (complete) return true;
            long started = System.nanoTime();
            try {
                for (int i = 0; i < maxRows && processedRows < totalRows; i++) {
                    if (i > 0 && System.nanoTime() - started >= budgetNanos) return false;
                    if (nextRow == prefetched.size() && remaining.hasNext()) prefetch(maxRows - i);
                    if (nextRow == prefetched.size()) {
                        applyOverride(overrides.next());
                    } else {
                        resolveRow(prefetched.get(nextRow), amounts[nextRow]);
                        nextRow++;
                    }
                    processedRows++;
                }
                if (processedRows < totalRows) return false;
                finish();
                complete = true;
                return true;
            } catch (RuntimeException | Error e) {
                // 迭代器可能已越过失败行，禁止继续推进后发布缺少该行的库存。
                failed = true;
                throw e;
            }
        }

        @Nonnull public MEStorageCellStorageData result() {
            if (!complete) throw new IllegalStateException("Cell load incomplete for " + data.getUuid());
            return data;
        }

        private MEStorageCellStorageData readAll() {
            advance(Integer.MAX_VALUE, Long.MAX_VALUE);
            return result();
        }

        private void prefetch(int maxRows) {
            prefetched.clear();
            nextRow = 0;
            int limit = Math.min(PREFETCH_SIZE, maxRows);
            while (prefetched.size() < limit && remaining.hasNext()) {
                var row = remaining.next();
                amounts[prefetched.size()] = row.getValue();
                prefetched.add(row.getKey());
                // 随解析进度释放快照中的行，避免大盘在完成前一直保留两份完整库存。
                remaining.remove();
            }
            bridge.prefetchTemplates(prefetched);
        }

        private void resolveRow(long tplId, long amount) {
            if (amount < 0 || amount > Long.MAX_VALUE - stored) {
                throw new UnresolvableTemplateException(data.getUuid(), tplId, "物品数量为负或库存总量溢出");
            }
            ItemKey key = resolveCellTemplate(data.getUuid(), tplId);
            if (key == null) {
                // 本服缺少对应物品或材质：保留数据库记录和容量，补装附属后重启即可重新解析。
                unresolvedKinds++;
                unresolvedAmount += amount;
                if (unresolvedSamples.size() < 5) {
                    String itemId = bridge.getTemplateItemId(tplId);
                    unresolvedSamples.add(itemId != null ? itemId : ("tpl_id=" + tplId));
                }
            } else {
                var items = data.getStorage();
                if (items.putKey(key, amount) != null && !(items instanceof CreativeItemMap)) {
                    // 合并后也无法安全写回：一次绝对数量更新只会覆盖其中一个 tpl_id。
                    TemplateRef previous = data.getTemplateRef(key);
                    Long conflictTplId = previous == null ? null : previous.id();
                    bridge.invalidateConflicts(key);
                    String reason = conflictTplId == null ? "同一元件的多个模板解析为相同物品"
                            : "同一元件的多个模板解析为相同物品，冲突 tpl_id=" + conflictTplId + " 运行/ae repair --level=5 --cell=" + data.getUuid() + " 以进行修复！";
                    throw new UnresolvableTemplateException(data.getUuid(), tplId, conflictTplId, reason);
                }
                data.setTemplateRef(key, new TemplateRef(tplId));
            }
            stored += amount;
        }

        private void applyOverride(PendingDirty pending) {
            ItemHashMap<Long> storages = data.getStorage();
            stored -= storages.getOrDefault(pending.key(), 0L);
            stored = Math.addExact(stored, Math.max(pending.finalAmount(), 0L));
            if (pending.finalAmount() > 0) storages.putKey(pending.key(), pending.finalAmount());
            else storages.removeKey(pending.key());
            data.setTemplateRef(pending.key(), pending.finalAmount() > 0 ? pending.template() : null);
        }

        private void finish() {
            UUID uuid = data.getUuid();
            data.setStored(stored);
            data.setUnresolved(unresolvedKinds, unresolvedAmount);
            if (unresolvedKinds == 0) {
                missingLocalWarned.remove(uuid);
            } else if (missingLocalWarned.size() < 4096 && missingLocalWarned.add(uuid)) {
                logger.warning("[SlimeAE] 存储元件 " + uuid + " 有 " + unresolvedKinds + " 种物品（共 "
                        + unresolvedAmount + " 个）在本服无法解析，已跳过显示并保留记录（仍占用容量）。示例: "
                        + String.join(", ", unresolvedSamples) + "。安装或升级对应附属后重启即可恢复。");
            }
        }
    }

    /** 只有已确认本地缺少物品时才允许返回 null。 */
    @Nullable private ItemKey resolveCellTemplate(UUID uuid, long tplId) {
        try {
            ItemKey key = bridge.resolveKey(tplId);
            if (key != null || bridge.isLocallyMissing(tplId)) return key;
        } catch (RuntimeException | LinkageError e) {
            throw new TemplateReadException(uuid, tplId, e);
        }
        throw new UnresolvableTemplateException(uuid, tplId, bridge.describeUnresolved(tplId));
    }

    /**
     * 后台统计持久化库存中的 CUSTOM 种类数，仅供管理和诊断。正常冷读不再按模板数量拒绝加载。
     */
    public int countCustomTemplates(@Nonnull String cellUuid) {
        try {
            // 待提交的整盘删除已经取代旧库存。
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
        recordOrEnqueue(data, key, null, finalAmount, sequence);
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
        recordOrEnqueue(data, key, originalItem, finalAmount, sequence);
    }

    public void markDirtyBatch(
            @Nonnull MEStorageCellStorageData data, @Nonnull List<Map.Entry<ItemKey, Long>> entries) {
        markDirtyBatch(data, entries, data.nextDirtySequence());
    }

    public void markDirtyBatch(
            @Nonnull MEStorageCellStorageData data, @Nonnull List<Map.Entry<ItemKey, Long>> entries, long sequence) {
        for (Map.Entry<ItemKey, Long> entry : entries) {
            recordOrEnqueue(data, entry.getKey(), null, entry.getValue(), sequence);
        }
    }

    public void markDirtyAll(@Nonnull MEStorageCellStorageData data) {
        ItemHashMap<Long> storages = data.getStorage();
        for (Map.Entry<ItemKey, Long> entry : storages.keyEntrySet()) {
            recordOrEnqueue(data, entry.getKey(), null, entry.getValue(), data.nextDirtySequence());
        }
    }

    /**
     * 模板 tplId 已在内存缓存中时立即记录脏数据；未命中时把 registry 查库/注册放入单线程异步队列，
     * 避免在存储元件读写锁与主线程 GUI 路径上同步执行 JDBC。
     */
    private void recordOrEnqueue(
            @Nonnull MEStorageCellStorageData data,
            @Nonnull ItemKey key,
            @Nullable ItemStack originalItem,
            long finalAmount,
            long sequence) {
        UUID cellUuid = data.getUuid();
        TemplateRef ref = data.getTemplateRef(key);
        Long cachedTplId = ref == null || ref.id() == null ? bridge.getCachedTplId(key) : ref.id();
        ItemStack copy = cachedTplId == null && originalItem != null ? originalItem.clone() : null;
        synchronized (pendingDirty) {
            var cell = pendingDirty.get(cellUuid);
            PendingDirty previous = cell == null ? null : cell.get(key);
            if (previous != null && previous.sequence() > sequence) return;
            if (ref == null) ref = previous == null ? new TemplateRef(cachedTplId) : previous.template();
            // 队列可能刚刚完成登记。原行优先于其他元件刷新过的全局反向索引。
            if (ref.id() != null) cachedTplId = ref.id();
            if (finalAmount <= 0) data.setTemplateRef(key, null);
            else if (ref != data.getTemplateRef(key)) data.setTemplateRef(key, ref);
            if (cachedTplId != null) {
                if (ref.id() == null) ref.resolve(cachedTplId);
                dirtyTracker.record(cellUuid, cachedTplId, finalAmount, finalAmount > 0 ? 'P' : 'R', sequence);
                if (previous != null) removePending(cellUuid, key, cell);
                return;
            }
            pendingDirty.computeIfAbsent(cellUuid, ignored -> new ConcurrentHashMap<>())
                    .put(key, new PendingDirty(cellUuid, key, ref, copy, finalAmount, sequence, 0, 0));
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
                pending.template().resolve(tplId);
                dirtyTracker.record(
                        pending.cellUuid(), tplId, pending.finalAmount(),
                        pending.finalAmount() > 0 ? 'P' : 'R', pending.sequence());
                removePending(pending.cellUuid(), pending.key(), cell);
            }
        } catch (Exception | LinkageError | AssertionError | StackOverflowError e) {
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
        // 诊断与清理也要纳入未应用日志。只读取 CUSTOM 行及整盘删除，避免反序列化坏模板。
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
