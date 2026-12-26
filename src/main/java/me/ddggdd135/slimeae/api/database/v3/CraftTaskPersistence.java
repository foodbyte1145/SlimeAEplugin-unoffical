package me.ddggdd135.slimeae.api.database.v3;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.*;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.utils.ItemUtils;
import org.bukkit.Location;

public class CraftTaskPersistence {
    private static final Logger logger = Logger.getLogger("SlimeAE-CraftTask");
    /** 待领取余量的占位配方标记，区别于普通合成任务。 */
    private static final byte[] PENDING_REFUND_MARKER = new byte[] {'R', 'E', 'F', 'U', 'N', 'D'};
    private final ConnectionManager connMgr;
    private final boolean mysql;
    private final ExecutorService writeExecutor;
    private final ExecutorService readExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SlimeAE-CraftTaskRestore");
        t.setDaemon(true);
        return t;
    });
    private final AtomicLong persistenceVersion = new AtomicLong();

    public CraftTaskPersistence(V3DatabaseManager dbManager) {
        this(dbManager.getConnectionManager());
    }

    public CraftTaskPersistence(ConnectionManager connMgr) {
        this.connMgr = connMgr;
        this.mysql = connMgr.isMysql();
        this.writeExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "SlimeAE-CraftTaskSave");
            t.setDaemon(true);
            return t;
        });
    }

    private boolean submitWrite(Callable<Boolean> write) {
        // 主线程最长等待 5 秒，低于 Paper 10 秒 watchdog；超时返回 false 由调用方保留内存任务。
        try {
            return writeExecutor.submit(write).get(5, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) {
            logger.log(Level.WARNING, "Craft task writer already stopped", e);
            return false;
        } catch (Exception e) {
            logger.log(Level.WARNING, "Craft task persistence write failed", e);
            return false;
        }
    }

    public void shutdown() {
        readExecutor.shutdownNow();
        writeExecutor.shutdown();
        try {
            writeExecutor.awaitTermination(10, TimeUnit.SECONDS);
            readExecutor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void initSchema() {
        try (Connection conn = connMgr.getWriteConnection()) {
            String ddl;
            if (mysql) {
                ddl = "CREATE TABLE IF NOT EXISTS ae_v3_craft_tasks ("
                        + "task_id VARCHAR(36) PRIMARY KEY, "
                        + "controller_world VARCHAR(128) NOT NULL, "
                        + "controller_x INT NOT NULL, "
                        + "controller_y INT NOT NULL, "
                        + "controller_z INT NOT NULL, "
                        + "recipe_data MEDIUMBLOB NOT NULL, "
                        + "task_count BIGINT NOT NULL, "
                        + "steps_data MEDIUMBLOB NOT NULL, "
                        + "deps_data MEDIUMBLOB NOT NULL, "
                        + "completed_idx TEXT NOT NULL, "
                        + "storage_data MEDIUMBLOB NOT NULL, "
                        + "global_fail INT NOT NULL DEFAULT 0, "
                        + "cancel_fail INT NOT NULL DEFAULT 0, "
                        + "is_cancelling TINYINT NOT NULL DEFAULT 0, "
                        + "is_suspended TINYINT NOT NULL DEFAULT 0, "
                        + "created_at BIGINT NOT NULL, "
                        + "suspended_at BIGINT NOT NULL, "
                        + "player_uuid VARCHAR(36) DEFAULT NULL, "
                        + "submitted_at BIGINT NOT NULL DEFAULT 0, "
                        + "state_version BIGINT NOT NULL DEFAULT 0"
                        + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";
            } else {
                ddl = "CREATE TABLE IF NOT EXISTS ae_v3_craft_tasks ("
                        + "task_id TEXT PRIMARY KEY, "
                        + "controller_world TEXT NOT NULL, "
                        + "controller_x INTEGER NOT NULL, "
                        + "controller_y INTEGER NOT NULL, "
                        + "controller_z INTEGER NOT NULL, "
                        + "recipe_data BLOB NOT NULL, "
                        + "task_count INTEGER NOT NULL, "
                        + "steps_data BLOB NOT NULL, "
                        + "deps_data BLOB NOT NULL, "
                        + "completed_idx TEXT NOT NULL, "
                        + "storage_data BLOB NOT NULL, "
                        + "global_fail INTEGER NOT NULL DEFAULT 0, "
                        + "cancel_fail INTEGER NOT NULL DEFAULT 0, "
                        + "is_cancelling INTEGER NOT NULL DEFAULT 0, "
                        + "is_suspended INTEGER NOT NULL DEFAULT 0, "
                        + "created_at INTEGER NOT NULL, "
                        + "suspended_at INTEGER NOT NULL, "
                        + "player_uuid TEXT, "
                        + "submitted_at INTEGER NOT NULL DEFAULT 0, "
                        + "state_version INTEGER NOT NULL DEFAULT 0)";
            }
            conn.createStatement().execute(ddl);

            String idx;
            if (mysql) {
                idx =
                        "CREATE INDEX idx_craft_tasks_ctrl ON ae_v3_craft_tasks(controller_world, controller_x, controller_y, controller_z)";
                try {
                    conn.createStatement().execute(idx);
                } catch (SQLException ignored) {
                }
            } else {
                idx =
                        "CREATE INDEX IF NOT EXISTS idx_craft_tasks_ctrl ON ae_v3_craft_tasks(controller_world, controller_x, controller_y, controller_z)";
                conn.createStatement().execute(idx);
            }

            try {
                String alter;
                if (mysql) {
                    alter = "ALTER TABLE ae_v3_craft_tasks ADD COLUMN is_suspended TINYINT NOT NULL DEFAULT 0";
                } else {
                    alter = "ALTER TABLE ae_v3_craft_tasks ADD COLUMN is_suspended INTEGER NOT NULL DEFAULT 0";
                }
                conn.createStatement().execute(alter);
            } catch (SQLException ignored) {
            }

            // 提交玩家 UUID 与提交时间（旧库平滑升级；已存在列时忽略）
            try {
                String alterPlayer;
                if (mysql) {
                    alterPlayer = "ALTER TABLE ae_v3_craft_tasks ADD COLUMN player_uuid VARCHAR(36) DEFAULT NULL";
                } else {
                    alterPlayer = "ALTER TABLE ae_v3_craft_tasks ADD COLUMN player_uuid TEXT";
                }
                conn.createStatement().execute(alterPlayer);
            } catch (SQLException ignored) {
            }
            try {
                String alterSubmitted;
                if (mysql) {
                    alterSubmitted = "ALTER TABLE ae_v3_craft_tasks ADD COLUMN submitted_at BIGINT NOT NULL DEFAULT 0";
                } else {
                    alterSubmitted = "ALTER TABLE ae_v3_craft_tasks ADD COLUMN submitted_at INTEGER NOT NULL DEFAULT 0";
                }
                conn.createStatement().execute(alterSubmitted);
            } catch (SQLException ignored) {
            }
            try {
                String alterVersion;
                if (mysql) {
                    alterVersion = "ALTER TABLE ae_v3_craft_tasks ADD COLUMN state_version BIGINT NOT NULL DEFAULT 0";
                } else {
                    alterVersion = "ALTER TABLE ae_v3_craft_tasks ADD COLUMN state_version INTEGER NOT NULL DEFAULT 0";
                }
                conn.createStatement().execute(alterVersion);
            } catch (SQLException ignored) {
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to create ae_v3_craft_tasks table", e);
        }

        // state_version 是跨重启持久化的单调版本号；若启动时从 0 重新计数，
        // 所有 UPDATE ... WHERE state_version < ? 都会被旧记录挡住且 INSERT OR IGNORE 静默失败，
        // 导致挂起存档未写入却返回成功，区块卸载/关服时直接吞掉任务材料。
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT COALESCE(MAX(state_version), 0) FROM ae_v3_craft_tasks");
                ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                persistenceVersion.set(Math.max(0L, rs.getLong(1)));
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed to initialize craft task state version", e);
        }
    }

    private static final String TASK_COLUMNS =
            "(task_id, controller_world, controller_x, controller_y, controller_z, "
                    + "recipe_data, task_count, steps_data, deps_data, completed_idx, "
                    + "storage_data, global_fail, cancel_fail, is_cancelling, is_suspended, "
                    + "created_at, suspended_at, player_uuid, submitted_at, state_version)";

    private record TaskSnapshot(
            UUID taskId,
            ControllerKey controller,
            byte[] recipeData,
            long count,
            byte[] stepsData,
            byte[] depsData,
            String completedIdx,
            byte[] storageData,
            int globalFail,
            int cancelFail,
            int cancelling,
            long createdAt,
            String playerUuid,
            long submittedAt) {
        static TaskSnapshot capture(AutoCraftingTask task) {
            synchronized (task) {
                List<CraftStep> steps = task.getCraftingSteps();
                UUID owner = task.getOwnerPlayer();
                return new TaskSnapshot(
                        task.getTaskId(),
                        ControllerKey.of(task.getNetworkInfo().getController()),
                        CraftTaskSerializer.serializeRecipe(task.getRecipe()),
                        task.getCount(),
                        CraftTaskSerializer.serializeSteps(steps),
                        CraftTaskSerializer.serializeDeps(task.getStepDependencies(), steps),
                        CraftTaskSerializer.serializeCompletedSteps(task.getCompletedSteps(), steps),
                        CraftTaskSerializer.serializeStorage(task.getStorage()),
                        task.getGlobalFailTimes(),
                        task.getCancelFailTimes(),
                        task.isCancelling() ? 1 : 0,
                        task.getCreatedAt(),
                        owner != null ? owner.toString() : null,
                        task.getSubmittedAt());
            }
        }
    }

    /** 普通定期备份：与挂起写入共用单线程顺序队列和单调递增版本号，旧备份不能覆盖挂起状态。 */
    public void save(AutoCraftingTask task) {
        // 状态检查、捕获和入队与 suspend/dispose 互斥，防止旧备份晚于挂起或删除入队。
        synchronized (task) {
            if (task.getTaskState() != TaskState.RUNNING) return;
            try {
                TaskSnapshot snap = TaskSnapshot.capture(task);
                writeExecutor.execute(() -> {
                    try {
                        writeTask(snap, false, persistenceVersion.incrementAndGet());
                    } catch (Exception e) {
                        logger.log(Level.WARNING, "Failed to save craft task " + snap.taskId(), e);
                    }
                });
            } catch (Exception e) {
                logger.log(Level.WARNING, "Failed to enqueue craft task " + task.getTaskId(), e);
            }
        }
    }

    /** 挂起必须得到数据库确认；失败时返回 false，调用方保留内存任务。 */
    public boolean saveSuspended(AutoCraftingTask task) {
        // 调用方（suspend）已持有 task 监视器：快照必须在调用线程捕获，
        // 否则后台写线程执行 TaskSnapshot.capture 的 synchronized(task) 会与主线程 future.get() 死锁。
        TaskSnapshot snap;
        try {
            snap = TaskSnapshot.capture(task);
        } catch (Exception e) {
            logger.log(Level.WARNING, "Failed to capture suspended craft task " + task.getTaskId(), e);
            return false;
        }
        return submitWrite(() -> writeTask(snap, true, persistenceVersion.incrementAndGet()));
    }

    private boolean writeTask(TaskSnapshot snap, boolean suspended, long version) {
        long now = System.currentTimeMillis();
        String updateSql = "UPDATE ae_v3_craft_tasks SET "
                + "controller_world=?, controller_x=?, controller_y=?, controller_z=?, "
                + "recipe_data=?, task_count=?, steps_data=?, deps_data=?, completed_idx=?, "
                + "storage_data=?, global_fail=?, cancel_fail=?, is_cancelling=?, is_suspended=?, "
                + "created_at=?, suspended_at=?, player_uuid=?, submitted_at=?, state_version=? "
                + "WHERE task_id=? AND state_version < ?";
        String insertSql = (mysql ? "INSERT IGNORE INTO " : "INSERT OR IGNORE INTO ")
                + "ae_v3_craft_tasks " + TASK_COLUMNS + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (Connection conn = connMgr.getWriteConnection()) {
            int updated;
            try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                bindTask(ps, snap, suspended, now, version);
                ps.setString(20, snap.taskId().toString());
                ps.setLong(21, version);
                updated = ps.executeUpdate();
            }
            if (updated > 0) return true;
            try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                bindTask(ps, snap, suspended, now, version);
                return ps.executeUpdate() > 0;
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to save craft task " + snap.taskId(), e);
            return false;
        }
    }

    private static void bindTask(
            PreparedStatement ps, TaskSnapshot snap, boolean suspended, long now, long version) throws SQLException {
        ControllerKey ctrl = snap.controller();
        ps.setString(1, ctrl.world());
        ps.setInt(2, ctrl.x());
        ps.setInt(3, ctrl.y());
        ps.setInt(4, ctrl.z());
        ps.setBytes(5, snap.recipeData());
        ps.setLong(6, snap.count());
        ps.setBytes(7, snap.stepsData());
        ps.setBytes(8, snap.depsData());
        ps.setString(9, snap.completedIdx());
        ps.setBytes(10, snap.storageData());
        ps.setInt(11, snap.globalFail());
        ps.setInt(12, snap.cancelFail());
        ps.setInt(13, snap.cancelling());
        ps.setInt(14, suspended ? 1 : 0);
        ps.setLong(15, snap.createdAt());
        ps.setLong(16, now);
        ps.setString(17, snap.playerUuid());
        ps.setLong(18, snap.submittedAt());
        ps.setLong(19, version);
    }

    /** 网络销毁后仍有放不回网络的余量时，持久化为待领取记录，重启后自动回填。 */
    public void savePendingRefund(@Nonnull Location controller, @Nonnull ItemHashMap<Long> remainder) {
        if (remainder.isEmpty()) return;
        ControllerKey key = ControllerKey.of(controller);
        byte[] storageData = CraftTaskSerializer.serializeStorage(new ItemStorage(new ItemHashMap<>(remainder)));
        writeExecutor.execute(() -> {
            long version = persistenceVersion.incrementAndGet();
            String insertSql = (mysql ? "INSERT IGNORE INTO " : "INSERT OR IGNORE INTO ")
                    + "ae_v3_craft_tasks " + TASK_COLUMNS + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
            try (Connection conn = connMgr.getWriteConnection();
                    PreparedStatement ps = conn.prepareStatement(insertSql)) {
                ps.setString(1, UUID.randomUUID().toString());
                ps.setString(2, key.world());
                ps.setInt(3, key.x());
                ps.setInt(4, key.y());
                ps.setInt(5, key.z());
                ps.setBytes(6, PENDING_REFUND_MARKER);
                ps.setLong(7, 0);
                ps.setBytes(8, new byte[0]);
                ps.setBytes(9, new byte[0]);
                ps.setString(10, "");
                ps.setBytes(11, storageData);
                ps.setInt(12, 0);
                ps.setInt(13, 0);
                ps.setInt(14, 0);
                ps.setInt(15, 1);
                ps.setLong(16, System.currentTimeMillis());
                ps.setLong(17, System.currentTimeMillis());
                ps.setString(18, null);
                ps.setLong(19, 0);
                ps.setLong(20, version);
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Failed to save pending craft refund at " + key, e);
            }
        });
    }

    public void saveAllSync(Collection<AutoCraftingTask> tasks) {
        for (AutoCraftingTask task : tasks) {
            save(task);
        }
    }

    /** 与保存、挂起共用 FIFO。已恢复记录只允许删除查询时的同一挂起版本。 */
    public void delete(UUID taskId) {
        enqueueDelete(taskId, null);
    }

    void deleteSuspended(UUID taskId, long version) {
        enqueueDelete(taskId, version);
        appliedRestores++;
    }

    private void enqueueDelete(UUID taskId, @Nullable Long version) {
        writeExecutor.execute(() -> {
            String sql = "DELETE FROM ae_v3_craft_tasks WHERE task_id = ?"
                    + (version == null ? "" : " AND is_suspended = 1 AND state_version = ?");
            try (Connection conn = connMgr.getWriteConnection();
                    PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, taskId.toString());
                if (version != null) ps.setLong(2, version);
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Failed to delete craft task " + taskId, e);
            }
        });
    }

    record ControllerKey(String world, int x, int y, int z) {
        static ControllerKey of(Location loc) {
            return new ControllerKey(loc.getWorld().getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
        }
    }

    // 只在主线程维护恢复队列。按对象身份去重，原址重建不能复用旧网络的结果。
    private static final int MAX_RESTORE_READS = 4;
    private final Set<NetworkInfo> pending = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Deque<NetworkInfo> waiting = new ArrayDeque<>();
    private final Deque<RestoreRead> reads = new ArrayDeque<>();
    private long appliedRestores;

    public boolean hasPendingRestores() {
        return !pending.isEmpty();
    }

    /** 主线程已完成恢复、去重或退款的记录数，不代表后台删除已提交。 */
    public long appliedRestores() {
        return appliedRestores;
    }

    private record RestoreRead(NetworkInfo info, CompletableFuture<Deque<TaskRecord>> result) {}

    public void requestRestore(NetworkInfo info) {
        if (!info.isRestoreAttempted() && pending.add(info)) waiting.addLast(info);
    }

    /** 每帧轮询，不等待 JDBC。单条记录的 Bukkit 反序列化和入网/退款不可拆分。 */
    public void advanceRestores(long deadline) {
        while (!pending.isEmpty() && System.nanoTime() < deadline) {
            if (!waiting.isEmpty() && reads.size() < MAX_RESTORE_READS) {
                NetworkInfo info = waiting.removeFirst();
                if (!info.isCurrentNetwork() || !info.getController().isChunkLoaded()) {
                    pending.remove(info);
                    continue;
                }
                try {
                    reads.addLast(new RestoreRead(info, readSuspended(ControllerKey.of(info.getController()))));
                } catch (RuntimeException e) {
                    pending.remove(info);
                    logger.log(Level.WARNING, "Failed to schedule craft task query", e);
                }
                continue;
            }

            if (reads.isEmpty()) return;
            RestoreRead read = reads.getFirst();
            if (!read.result().isDone()) return;
            NetworkInfo info = read.info();
            try {
                if (info.isCurrentNetwork() && info.getController().isChunkLoaded()) {
                    Deque<TaskRecord> records = read.result().getNow(null);
                    if (!records.isEmpty()) {
                        if (info.needsChildrenUpdate()) {
                            // 不阻塞队列中其它网络，等下一轮从库中重新读取尚未处理的行。
                            reads.removeFirst();
                            pending.remove(info);
                            continue;
                        }
                        restoreRecord(info, records.removeFirst());
                        if (!records.isEmpty()) continue;
                    }
                    info.setRestoreAttempted(true);
                }
            } catch (RuntimeException | LinkageError e) {
                // 查询失败或网络被替换时保留未应用的行，下一轮重新查询。
                logger.log(Level.WARNING, "Failed to restore tasks for " + info.getController(), e);
            }
            reads.removeFirst();
            pending.remove(info);
        }
    }

    CompletableFuture<Deque<TaskRecord>> readSuspended(ControllerKey ctrl) {
        // 在写队列中插入屏障，确保先前挂起/退款/删除已提交。慢查询本身不占用写线程。
        return CompletableFuture.supplyAsync(() -> ctrl, writeExecutor)
                .thenApplyAsync(this::loadSuspended, readExecutor);
    }

    private Deque<TaskRecord> loadSuspended(ControllerKey ctrl) {
        Deque<TaskRecord> records = new ArrayDeque<>();
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT * FROM ae_v3_craft_tasks WHERE controller_world = ? AND controller_x = ? AND controller_y = ? AND controller_z = ? AND is_suspended = 1 ORDER BY created_at ASC")) {
            ps.setString(1, ctrl.world());
            ps.setInt(2, ctrl.x());
            ps.setInt(3, ctrl.y());
            ps.setInt(4, ctrl.z());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    TaskRecord rec = new TaskRecord();
                    try {
                        rec.taskId = UUID.fromString(rs.getString("task_id"));
                        String playerUuid = rs.getString("player_uuid");
                        rec.playerUuid = playerUuid != null && !playerUuid.isEmpty() ? UUID.fromString(playerUuid) : null;
                    } catch (IllegalArgumentException e) {
                        logger.log(Level.WARNING, "Quarantined invalid task identity at " + ctrl, e);
                        continue;
                    }
                    rec.version = rs.getLong("state_version");
                    rec.recipeData = rs.getBytes("recipe_data");
                    rec.taskCount = rs.getLong("task_count");
                    rec.stepsData = rs.getBytes("steps_data");
                    rec.depsData = rs.getBytes("deps_data");
                    rec.completedIdx = rs.getString("completed_idx");
                    rec.storageData = rs.getBytes("storage_data");
                    rec.globalFail = rs.getInt("global_fail");
                    rec.cancelFail = rs.getInt("cancel_fail");
                    rec.isCancelling = rs.getInt("is_cancelling") != 0;
                    rec.createdAt = rs.getLong("created_at");
                    rec.submittedAt = rs.getLong("submitted_at");
                    records.add(rec);
                }
            }
        } catch (SQLException e) {
            throw new CompletionException(e);
        }
        // 释放数据库连接后再做纯 JSON 解析。此处不接触世界、菜单、配方注册表或 ItemStack。
        for (TaskRecord rec : records) {
            try {
                rec.refund = Arrays.equals(rec.recipeData, PENDING_REFUND_MARKER);
                rec.storage = JsonParser.parseString(new String(rec.storageData, StandardCharsets.UTF_8)).getAsJsonArray();
                if (rec.refund) continue;
                rec.recipe = JsonParser.parseString(new String(rec.recipeData, StandardCharsets.UTF_8)).getAsJsonObject();
                rec.steps = JsonParser.parseString(new String(rec.stepsData, StandardCharsets.UTF_8)).getAsJsonArray();
                rec.deps = JsonParser.parseString(new String(rec.depsData, StandardCharsets.UTF_8)).getAsJsonObject();
                rec.completedIndices = CraftTaskSerializer.deserializeCompletedIndices(rec.completedIdx);
            } catch (RuntimeException e) {
                logger.log(Level.WARNING, "Cannot parse suspended craft task " + rec.taskId, e);
                rec.recipe = null;
            } finally {
                rec.recipeData = rec.stepsData = rec.depsData = rec.storageData = null;
                rec.completedIdx = null;
            }
        }
        return records;
    }

    private void restoreRecord(NetworkInfo info, TaskRecord rec) {
        for (AutoCraftingTask active : info.getAutoCraftingSessions()) {
            if (active.getTaskId().equals(rec.taskId)) {
                deleteSuspended(rec.taskId, rec.version);
                return;
            }
        }

        // 待领取余量记录：不需要配方或步骤，直接把保存的物品回填网络。
        if (rec.refund) {
            if (returnMaterialsFromRecord(rec, info)) {
                deleteSuspended(rec.taskId, rec.version);
            } else {
                logger.severe("Quarantined pending refund record " + rec.taskId
                        + ": stored materials could not be returned");
            }
            return;
        }

        try {
            CraftingRecipe recipe = rec.recipe == null ? null : CraftTaskSerializer.deserializeRecipe(rec.recipe);
            if (recipe == null) {
                logger.warning("Cannot restore task " + rec.taskId
                        + ": recipe deserialization failed; returning stored materials");
                if (returnMaterialsFromRecord(rec, info)) deleteSuspended(rec.taskId, rec.version);
                else logger.severe("Quarantined task " + rec.taskId + ": recipe and storage both unreadable");
                return;
            }

            List<CraftStep> steps = CraftTaskSerializer.deserializeSteps(rec.steps);
            if (steps == null || steps.isEmpty()) {
                // 最后一步已完成、产物暂存于 storage 等待交付：先读取并归还，再删除记录。
                logger.info("Restoring completed-but-undelivered task " + rec.taskId + " via stored materials");
                if (returnMaterialsFromRecord(rec, info)) {
                    deleteSuspended(rec.taskId, rec.version);
                } else {
                    logger.severe("Quarantined task " + rec.taskId + ": empty steps and unreadable storage");
                }
                return;
            }

            Map<CraftStep, Set<CraftStep>> deps = CraftTaskSerializer.deserializeDeps(rec.deps, steps);
            Set<Integer> completedIndices = rec.completedIndices;
            Set<CraftStep> completedSteps = new HashSet<>();
            for (int idx : completedIndices) {
                if (idx >= 0 && idx < steps.size()) {
                    completedSteps.add(steps.get(idx));
                }
            }
            ItemStorage storage = CraftTaskSerializer.deserializeStorage(rec.storage);
            if (storage == null) {
                logger.severe("Quarantined task " + rec.taskId + ": storage deserialization failed");
                return;
            }

            for (CraftStep step : steps) {
                if (step.getVirtualRunning() > 0) {
                    ItemHashMap<Long> refund = new ItemHashMap<>();
                    for (Map.Entry<ItemKey, Long> entry :
                            step.getRecipe().getInputAmounts().keyEntrySet()) {
                        refund.putKey(entry.getKey(), entry.getValue() * step.getVirtualRunning());
                    }
                    storage.addItem(refund);
                    step.setAmount(step.getAmount() + step.getVirtualRunning());
                    step.setVirtualRunning(0);
                    step.setVirtualProcess(0);
                }

                // 未加载区块中的在制设备必须保留跟踪：Slimefun 会在区块重载后恢复机器容器，
                // 届时任务才能继续收取产物；提前解除跟踪会永久吞掉在制原料。
            }

            AutoCraftingTask task = AutoCraftingTask.restore(
                    rec.taskId,
                    info,
                    recipe,
                    rec.taskCount,
                    steps,
                    deps,
                    completedSteps,
                    storage,
                    rec.globalFail,
                    rec.cancelFail,
                    rec.isCancelling,
                    rec.createdAt,
                    rec.playerUuid,
                    rec.submittedAt);

            if (task.start()) {
                deleteSuspended(rec.taskId, rec.version);
                logger.info("Restored craft task " + rec.taskId);
            } else if (returnMaterialsFromRecord(rec, info)) {
                // 网络已销毁或不属于当前网络：先把记录中的任务私有原料退还存储，
                // 再删除挂起记录。否则记录会被 cleanupExpired 直接清理，原料永久丢失。
                deleteSuspended(rec.taskId, rec.version);
                logger.warning("Cannot restore craft task " + rec.taskId
                        + " because its network is unavailable; materials returned");
            } else {
                logger.severe("Quarantined task " + rec.taskId + ": network unavailable and materials unreadable");
            }
        } catch (Exception e) {
            for (AutoCraftingTask active : info.getAutoCraftingSessions()) {
                if (active.getTaskId().equals(rec.taskId)) {
                    logger.log(Level.WARNING, "Task already started, skipping duplicate refund " + rec.taskId, e);
                    return;
                }
            }
            logger.log(Level.WARNING, "Failed to restore task " + rec.taskId + ", returning materials", e);
            if (returnMaterialsFromRecord(rec, info)) deleteSuspended(rec.taskId, rec.version);
            else logger.severe("Quarantined task " + rec.taskId + ": restore failed and storage unreadable");
        }
    }

    public void backupAll() {
        Set<NetworkInfo> allNetworks = new HashSet<>(SlimeAEPlugin.getNetworkData().AllNetworkData);
        for (NetworkInfo info : allNetworks) {
            if (info.isDisposed()) continue;
            for (AutoCraftingTask task : info.getAutoCraftingSessions()) {
                if (task.getTaskState() == TaskState.RUNNING) {
                    try {
                        save(task);
                    } catch (Exception e) {
                        logger.log(Level.WARNING, "Failed to backup task " + task.getTaskId(), e);
                    }
                }
            }
        }
    }

    public void cleanupExpired(long maxAgeMs) {
        long cutoff = System.currentTimeMillis() - maxAgeMs;
        List<TaskRecord> expired = new ArrayList<>();
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT task_id, controller_world, controller_x, controller_y, controller_z, storage_data "
                                + "FROM ae_v3_craft_tasks WHERE suspended_at < ? AND suspended_at > 0")) {
            ps.setLong(1, cutoff);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    TaskRecord rec = new TaskRecord();
                    rec.taskId = UUID.fromString(rs.getString("task_id"));
                    rec.controllerWorld = rs.getString("controller_world");
                    rec.controllerX = rs.getInt("controller_x");
                    rec.controllerY = rs.getInt("controller_y");
                    rec.controllerZ = rs.getInt("controller_z");
                    rec.storageData = rs.getBytes("storage_data");
                    expired.add(rec);
                }
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed to query expired craft tasks", e);
            return;
        }

        int deleted = 0;
        for (TaskRecord rec : expired) {
            NetworkInfo info = findNetworkForRecord(rec);
            if (info == null) {
                logger.warning("Keeping expired craft task " + rec.taskId
                        + " because its controller network is unavailable; materials remain in suspended record");
                continue;
            }
            if (!returnMaterialsFromRecord(rec, info)) {
                logger.warning("Keeping expired craft task " + rec.taskId
                        + " because materials could not be returned safely");
                continue;
            }
            delete(rec.taskId);
            deleted++;
        }
        if (deleted > 0) {
            logger.info("Cleaned up " + deleted + " expired suspended craft tasks with material refund");
        }
    }

    @Nullable private NetworkInfo findNetworkForRecord(TaskRecord rec) {
        if (rec.controllerWorld == null) return null;
        for (NetworkInfo info : SlimeAEPlugin.getNetworkData().AllNetworkData) {
            if (info.isDisposed()) continue;
            Location ctrl = info.getController();
            if (ctrl.getWorld() == null || ctrl.getWorld().getName() == null) continue;
            if (ctrl.getWorld().getName().equals(rec.controllerWorld)
                    && ctrl.getBlockX() == rec.controllerX
                    && ctrl.getBlockY() == rec.controllerY
                    && ctrl.getBlockZ() == rec.controllerZ) {
                return info;
            }
        }
        return null;
    }

    private boolean returnMaterialsFromRecord(TaskRecord rec, NetworkInfo info) {
        if (!info.isCurrentNetwork() || (rec.storage == null && rec.storageData == null)) return false;
        try {
            ItemStorage storage = rec.storage == null
                    ? CraftTaskSerializer.deserializeStorage(rec.storageData)
                    : CraftTaskSerializer.deserializeStorage(rec.storage);
            if (storage == null) return false;
            ItemHashMap<Long> toReturn = new ItemHashMap<>(storage.getStorageUnsafe());
            StorageCollection currentStorage = info.getStorage();
            currentStorage.clearNotIncluded();
            currentStorage.clearTakeAndPushCache();
            currentStorage.pushItem(toReturn);
            ItemUtils.trim(toReturn);
            if (!toReturn.isEmpty()) {
                synchronized (info) {
                    info.getTempStorage().addItem(toReturn, true);
                }
            }
            currentStorage.invalidateStorageCache();
            return true;
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Failed to return materials for task " + rec.taskId, e);
            return false;
        }
    }

    static final class TaskRecord {
        long version;
        boolean refund;
        JsonObject recipe;
        JsonArray steps;
        JsonObject deps;
        Set<Integer> completedIndices;
        JsonArray storage;
        UUID taskId;
        String controllerWorld;
        int controllerX;
        int controllerY;
        int controllerZ;
        byte[] recipeData;
        long taskCount;
        byte[] stepsData;
        byte[] depsData;
        String completedIdx;
        byte[] storageData;
        int globalFail;
        int cancelFail;
        boolean isCancelling;
        long createdAt;
        UUID playerUuid;
        long submittedAt;
    }
}
