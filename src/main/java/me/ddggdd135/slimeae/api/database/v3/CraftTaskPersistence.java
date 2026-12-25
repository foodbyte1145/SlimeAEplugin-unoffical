package me.ddggdd135.slimeae.api.database.v3;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.Callable;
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
            try {
                return write.call();
            } catch (Exception fallbackError) {
                logger.log(Level.WARNING, "Craft task persistence fallback write failed", fallbackError);
                return false;
            }
        } catch (Exception e) {
            logger.log(Level.WARNING, "Craft task persistence write failed", e);
            return false;
        }
    }

    public void shutdown() {
        writeExecutor.shutdown();
        try {
            writeExecutor.awaitTermination(10, TimeUnit.SECONDS);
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
            Location controller,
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
                        task.getNetworkInfo().getController(),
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
        // 快照同样在调用线程捕获，保证后台写线程永不等待 task 监视器。
        TaskSnapshot snap;
        try {
            snap = TaskSnapshot.capture(task);
        } catch (Exception e) {
            logger.log(Level.WARNING, "Failed to capture craft task " + task.getTaskId(), e);
            return;
        }
        writeExecutor.execute(() -> {
            try {
                writeTask(snap, false, persistenceVersion.incrementAndGet());
            } catch (Exception e) {
                logger.log(Level.WARNING, "Failed to save craft task " + task.getTaskId(), e);
            }
        });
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
        Location ctrl = snap.controller();
        ps.setString(1, ctrl.getWorld().getName());
        ps.setInt(2, ctrl.getBlockX());
        ps.setInt(3, ctrl.getBlockY());
        ps.setInt(4, ctrl.getBlockZ());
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
        byte[] storageData = CraftTaskSerializer.serializeStorage(new ItemStorage(new ItemHashMap<>(remainder)));
        writeExecutor.execute(() -> {
            long version = persistenceVersion.incrementAndGet();
            String insertSql = (mysql ? "INSERT IGNORE INTO " : "INSERT OR IGNORE INTO ")
                    + "ae_v3_craft_tasks " + TASK_COLUMNS + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
            try (Connection conn = connMgr.getWriteConnection();
                    PreparedStatement ps = conn.prepareStatement(insertSql)) {
                ps.setString(1, UUID.randomUUID().toString());
                ps.setString(2, controller.getWorld().getName());
                ps.setInt(3, controller.getBlockX());
                ps.setInt(4, controller.getBlockY());
                ps.setInt(5, controller.getBlockZ());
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
                logger.log(Level.SEVERE, "Failed to save pending craft refund at " + controller, e);
            }
        });
    }

    public void saveAllSync(Collection<AutoCraftingTask> tasks) {
        for (AutoCraftingTask task : tasks) {
            save(task);
        }
    }

    public void delete(UUID taskId) {
        submitWrite(() -> {
            try (Connection conn = connMgr.getWriteConnection();
                    PreparedStatement ps = conn.prepareStatement("DELETE FROM ae_v3_craft_tasks WHERE task_id = ?")) {
                ps.setString(1, taskId.toString());
                ps.executeUpdate();
                return true;
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Failed to delete craft task " + taskId, e);
                return false;
            }
        });
    }

    public int tryRestore(NetworkInfo info) {
        Location ctrl = info.getController();
        String worldName = ctrl.getWorld().getName();
        int restored = 0;

        Set<UUID> activeTaskIds = new HashSet<>();
        for (AutoCraftingTask t : info.getAutoCraftingSessions()) {
            activeTaskIds.add(t.getTaskId());
        }

        List<TaskRecord> records = new ArrayList<>();
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT * FROM ae_v3_craft_tasks WHERE controller_world = ? AND controller_x = ? AND controller_y = ? AND controller_z = ? AND is_suspended = 1 ORDER BY created_at ASC")) {
            ps.setString(1, worldName);
            ps.setInt(2, ctrl.getBlockX());
            ps.setInt(3, ctrl.getBlockY());
            ps.setInt(4, ctrl.getBlockZ());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    TaskRecord rec = new TaskRecord();
                    rec.taskId = UUID.fromString(rs.getString("task_id"));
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
                    String playerUuid = rs.getString("player_uuid");
                    rec.playerUuid = playerUuid != null && !playerUuid.isEmpty() ? UUID.fromString(playerUuid) : null;
                    rec.submittedAt = rs.getLong("submitted_at");
                    records.add(rec);
                }
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to query suspended tasks for " + worldName + " " + ctrl, e);
            return -1;
        }

        for (TaskRecord rec : records) {
            if (activeTaskIds.contains(rec.taskId)) {
                delete(rec.taskId);
                continue;
            }

            // 待领取余量记录：不需要配方或步骤，直接把保存的物品回填网络。
            if (Arrays.equals(rec.recipeData, PENDING_REFUND_MARKER)) {
                if (returnMaterialsFromRecord(rec, info)) {
                    delete(rec.taskId);
                    restored++;
                } else {
                    logger.severe("Quarantined pending refund record " + rec.taskId
                            + ": stored materials could not be returned");
                }
                continue;
            }

            try {
                CraftingRecipe recipe = CraftTaskSerializer.deserializeRecipe(rec.recipeData);
                if (recipe == null) {
                    logger.warning("Cannot restore task " + rec.taskId
                            + ": recipe deserialization failed; returning stored materials");
                    if (returnMaterialsFromRecord(rec, info)) delete(rec.taskId);
                    else logger.severe("Quarantined task " + rec.taskId + ": recipe and storage both unreadable");
                    continue;
                }

                List<CraftStep> steps = CraftTaskSerializer.deserializeSteps(rec.stepsData);
                if (steps == null || steps.isEmpty()) {
                    // 最后一步已完成、产物暂存于 storage 等待交付：先读取并归还，再删除记录。
                    logger.info("Restoring completed-but-undelivered task " + rec.taskId + " via stored materials");
                    if (returnMaterialsFromRecord(rec, info)) {
                        delete(rec.taskId);
                        restored++;
                    } else {
                        logger.severe("Quarantined task " + rec.taskId + ": empty steps and unreadable storage");
                    }
                    continue;
                }

                Map<CraftStep, Set<CraftStep>> deps = CraftTaskSerializer.deserializeDeps(rec.depsData, steps);
                Set<Integer> completedIndices = CraftTaskSerializer.deserializeCompletedIndices(rec.completedIdx);
                Set<CraftStep> completedSteps = new HashSet<>();
                for (int idx : completedIndices) {
                    if (idx >= 0 && idx < steps.size()) {
                        completedSteps.add(steps.get(idx));
                    }
                }
                ItemStorage storage = CraftTaskSerializer.deserializeStorage(rec.storageData);
                if (storage == null) {
                    logger.severe("Quarantined task " + rec.taskId + ": storage deserialization failed");
                    continue;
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
                    delete(rec.taskId);
                    restored++;
                    logger.info("Restored craft task " + rec.taskId);
                } else if (returnMaterialsFromRecord(rec, info)) {
                    // 网络已销毁或不属于当前网络：先把记录中的任务私有原料退还存储，
                    // 再删除挂起记录。否则记录会被 cleanupExpired 直接清理，原料永久丢失。
                    delete(rec.taskId);
                    logger.warning("Cannot restore craft task " + rec.taskId
                            + " because its network is unavailable; materials returned");
                } else {
                    logger.severe("Quarantined task " + rec.taskId + ": network unavailable and materials unreadable");
                }
            } catch (Exception e) {
                logger.log(Level.WARNING, "Failed to restore task " + rec.taskId + ", returning materials", e);
                if (returnMaterialsFromRecord(rec, info)) delete(rec.taskId);
                else logger.severe("Quarantined task " + rec.taskId + ": restore failed and storage unreadable");
            }
        }
        return restored;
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
        try {
            ItemStorage storage = CraftTaskSerializer.deserializeStorage(rec.storageData);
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

    private static class TaskRecord {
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
