package me.ddggdd135.slimeae.api.database.v3;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;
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
    private final ConnectionManager connMgr;
    private final boolean mysql;

    public CraftTaskPersistence(V3DatabaseManager dbManager) {
        this.connMgr = dbManager.getConnectionManager();
        this.mysql = connMgr.isMysql();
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
                        + "submitted_at BIGINT NOT NULL DEFAULT 0"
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
                        + "submitted_at INTEGER NOT NULL DEFAULT 0)";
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
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to create ae_v3_craft_tasks table", e);
        }
    }

    public void save(AutoCraftingTask task) {
        String upsert;
        if (mysql) {
            upsert = "INSERT INTO ae_v3_craft_tasks "
                    + "(task_id, controller_world, controller_x, controller_y, controller_z, "
                    + "recipe_data, task_count, steps_data, deps_data, completed_idx, "
                    + "storage_data, global_fail, cancel_fail, is_cancelling, is_suspended, created_at, suspended_at, player_uuid, submitted_at) "
                    + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,0,?,?,?,?) "
                    + "ON DUPLICATE KEY UPDATE "
                    + "recipe_data=VALUES(recipe_data), task_count=VALUES(task_count), "
                    + "steps_data=VALUES(steps_data), deps_data=VALUES(deps_data), "
                    + "completed_idx=VALUES(completed_idx), storage_data=VALUES(storage_data), "
                    + "global_fail=VALUES(global_fail), cancel_fail=VALUES(cancel_fail), "
                    + "is_cancelling=VALUES(is_cancelling), is_suspended=0, suspended_at=VALUES(suspended_at), "
                    + "player_uuid=VALUES(player_uuid), submitted_at=VALUES(submitted_at)";
        } else {
            upsert = "INSERT INTO ae_v3_craft_tasks "
                    + "(task_id, controller_world, controller_x, controller_y, controller_z, "
                    + "recipe_data, task_count, steps_data, deps_data, completed_idx, "
                    + "storage_data, global_fail, cancel_fail, is_cancelling, is_suspended, created_at, suspended_at, player_uuid, submitted_at) "
                    + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,0,?,?,?,?) "
                    + "ON CONFLICT(task_id) DO UPDATE SET "
                    + "recipe_data=excluded.recipe_data, task_count=excluded.task_count, "
                    + "steps_data=excluded.steps_data, deps_data=excluded.deps_data, "
                    + "completed_idx=excluded.completed_idx, storage_data=excluded.storage_data, "
                    + "global_fail=excluded.global_fail, cancel_fail=excluded.cancel_fail, "
                    + "is_cancelling=excluded.is_cancelling, is_suspended=0, suspended_at=excluded.suspended_at, "
                    + "player_uuid=excluded.player_uuid, submitted_at=excluded.submitted_at";
        }
        executeTaskSave(task, upsert);
    }

    public void saveSuspended(AutoCraftingTask task) {
        String upsert;
        if (mysql) {
            upsert = "INSERT INTO ae_v3_craft_tasks "
                    + "(task_id, controller_world, controller_x, controller_y, controller_z, "
                    + "recipe_data, task_count, steps_data, deps_data, completed_idx, "
                    + "storage_data, global_fail, cancel_fail, is_cancelling, is_suspended, created_at, suspended_at, player_uuid, submitted_at) "
                    + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,1,?,?,?,?) "
                    + "ON DUPLICATE KEY UPDATE "
                    + "recipe_data=VALUES(recipe_data), task_count=VALUES(task_count), "
                    + "steps_data=VALUES(steps_data), deps_data=VALUES(deps_data), "
                    + "completed_idx=VALUES(completed_idx), storage_data=VALUES(storage_data), "
                    + "global_fail=VALUES(global_fail), cancel_fail=VALUES(cancel_fail), "
                    + "is_cancelling=VALUES(is_cancelling), is_suspended=1, suspended_at=VALUES(suspended_at), "
                    + "player_uuid=VALUES(player_uuid), submitted_at=VALUES(submitted_at)";
        } else {
            upsert = "INSERT INTO ae_v3_craft_tasks "
                    + "(task_id, controller_world, controller_x, controller_y, controller_z, "
                    + "recipe_data, task_count, steps_data, deps_data, completed_idx, "
                    + "storage_data, global_fail, cancel_fail, is_cancelling, is_suspended, created_at, suspended_at, player_uuid, submitted_at) "
                    + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,1,?,?,?,?) "
                    + "ON CONFLICT(task_id) DO UPDATE SET "
                    + "recipe_data=excluded.recipe_data, task_count=excluded.task_count, "
                    + "steps_data=excluded.steps_data, deps_data=excluded.deps_data, "
                    + "completed_idx=excluded.completed_idx, storage_data=excluded.storage_data, "
                    + "global_fail=excluded.global_fail, cancel_fail=excluded.cancel_fail, "
                    + "is_cancelling=excluded.is_cancelling, is_suspended=1, suspended_at=excluded.suspended_at, "
                    + "player_uuid=excluded.player_uuid, submitted_at=excluded.submitted_at";
        }
        executeTaskSave(task, upsert);
    }

    private void executeTaskSave(AutoCraftingTask task, String sql) {
        Location ctrl = task.getNetworkInfo().getController();
        byte[] recipeData;
        long count;
        byte[] stepsData;
        byte[] depsData;
        String completedIdx;
        byte[] storageData;
        int globalFail;
        int cancelFail;
        int cancelling;
        long createdAt;
        String playerUuid;
        long submittedAt;
        // 在任务锁内做一致快照，避免与异步 ticker 的 moveNext 修改步骤/存储交错导致存档撕裂；
        // 实际 JDBC 写入留在锁外，避免阻塞 ticker。
        synchronized (task) {
            List<CraftStep> steps = task.getCraftingSteps();
            recipeData = CraftTaskSerializer.serializeRecipe(task.getRecipe());
            count = task.getCount();
            stepsData = CraftTaskSerializer.serializeSteps(steps);
            depsData = CraftTaskSerializer.serializeDeps(task.getStepDependencies(), steps);
            completedIdx = CraftTaskSerializer.serializeCompletedSteps(task.getCompletedSteps(), steps);
            storageData = CraftTaskSerializer.serializeStorage(task.getStorage());
            globalFail = task.getGlobalFailTimes();
            cancelFail = task.getCancelFailTimes();
            cancelling = task.isCancelling() ? 1 : 0;
            createdAt = task.getCreatedAt();
            UUID owner = task.getOwnerPlayer();
            playerUuid = owner != null ? owner.toString() : null;
            submittedAt = task.getSubmittedAt();
        }

        try (Connection conn = connMgr.getWriteConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, task.getTaskId().toString());
            ps.setString(2, ctrl.getWorld().getName());
            ps.setInt(3, ctrl.getBlockX());
            ps.setInt(4, ctrl.getBlockY());
            ps.setInt(5, ctrl.getBlockZ());
            ps.setBytes(6, recipeData);
            ps.setLong(7, count);
            ps.setBytes(8, stepsData);
            ps.setBytes(9, depsData);
            ps.setString(10, completedIdx);
            ps.setBytes(11, storageData);
            ps.setInt(12, globalFail);
            ps.setInt(13, cancelFail);
            ps.setInt(14, cancelling);
            ps.setLong(15, createdAt);
            ps.setLong(16, System.currentTimeMillis());
            ps.setString(17, playerUuid);
            ps.setLong(18, submittedAt);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to save craft task " + task.getTaskId(), e);
        }
    }

    public void saveAllSync(Collection<AutoCraftingTask> tasks) {
        for (AutoCraftingTask task : tasks) {
            save(task);
        }
    }

    public void delete(UUID taskId) {
        try (Connection conn = connMgr.getWriteConnection();
                PreparedStatement ps = conn.prepareStatement("DELETE FROM ae_v3_craft_tasks WHERE task_id = ?")) {
            ps.setString(1, taskId.toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to delete craft task " + taskId, e);
        }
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
            return 0;
        }

        for (TaskRecord rec : records) {
            if (activeTaskIds.contains(rec.taskId)) {
                delete(rec.taskId);
                continue;
            }

            try {
                CraftingRecipe recipe = CraftTaskSerializer.deserializeRecipe(rec.recipeData);
                if (recipe == null) {
                    logger.warning("Cannot restore task " + rec.taskId + ": recipe deserialization failed");
                    delete(rec.taskId);
                    continue;
                }

                List<CraftStep> steps = CraftTaskSerializer.deserializeSteps(rec.stepsData);
                if (steps == null || steps.isEmpty()) {
                    logger.warning("Cannot restore task " + rec.taskId + ": steps deserialization failed");
                    delete(rec.taskId);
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

                    Set<Location> toRemove = new HashSet<>();
                    for (Location deviceLoc : step.getRunningDevices()) {
                        if (!deviceLoc.isChunkLoaded()) {
                            // 目标机器所在区块未加载，原料仍在机器容器内；此时退还网络会与机器内原料形成复制，
                            // 仅解除任务对未加载设备的跟踪并告警，物品保留在目标机器中。
                            logger.warning("Restored task " + rec.taskId
                                    + " stopped tracking unloaded device at " + deviceLoc + " without refund");
                            toRemove.add(deviceLoc);
                        }
                    }
                    for (Location loc : toRemove) {
                        step.removeRunningDevice(loc);
                    }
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
                } else {
                    // 网络已销毁或不属于当前网络：先把记录中的任务私有原料退还存储，
                    // 再删除挂起记录。否则记录会被 cleanupExpired 直接清理，原料永久丢失。
                    returnMaterialsFromRecord(rec, info);
                    delete(rec.taskId);
                    logger.warning("Cannot restore craft task " + rec.taskId
                            + " because its network is unavailable; materials returned");
                }
            } catch (Exception e) {
                logger.log(Level.WARNING, "Failed to restore task " + rec.taskId + ", returning materials", e);
                returnMaterialsFromRecord(rec, info);
                delete(rec.taskId);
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
