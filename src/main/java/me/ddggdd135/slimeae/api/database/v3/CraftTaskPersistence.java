package me.ddggdd135.slimeae.api.database.v3;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.*;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;
import org.bukkit.Location;

public class CraftTaskPersistence {
    private static final Logger logger = Logger.getLogger("SlimeAE-CraftTask");
    /** 待领取余量的占位配方标记，区别于普通合成任务。 */
    private static final byte[] PENDING_REFUND_MARKER = new byte[] {'R', 'E', 'F', 'U', 'N', 'D'};
    private final ConnectionManager connMgr;
    private final boolean mysql;
    private final ScheduledExecutorService writeExecutor;
    // 从接收入队起到写入确认止持有快照。关机超时时也能找回排队中及正在写入的任务。
    private final Map<UUID, Suspension> outstanding = new ConcurrentHashMap<>();
    // 只由单写线程访问。恢复不会越过同一控制器尚未提交的记录。
    private final Map<UUID, Suspension> failed = new LinkedHashMap<>();
    private final Set<UUID> recovering = new HashSet<>();
    private final Set<UUID> quarantined = new HashSet<>();
    // 已经交付的版本不能因 DELETE 暂时失败而再次恢复。后续同 UUID 的新挂起独立处理。
    private record Applied(UUID id, long version) {
        String marker() { return id + "." + version + ".applied"; }
    }
    private final Set<Applied> pendingDeletes = ConcurrentHashMap.newKeySet();
    private final Set<Applied> recoveredDeletes = new HashSet<>();
    private final Path recoveryRoot;
    private volatile CraftTaskRecovery recovery;
    private boolean recoveryUnavailable;
    private final ExecutorService readExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SlimeAE-CraftTaskRestore");
        t.setDaemon(true);
        return t;
    });
    private final AtomicLong persistenceVersion = new AtomicLong();

    public CraftTaskPersistence(V3DatabaseManager dbManager) {
        this(dbManager.getConnectionManager(), SlimeAEPlugin.getInstance().getDataFolder().toPath()
                .resolve("pending-crafts").resolve(GuguLibSupport.getServerUUID().toString()));
    }

    public CraftTaskPersistence(ConnectionManager connMgr) {
        this(connMgr, null);
    }

    CraftTaskPersistence(ConnectionManager connMgr, @Nullable Path recoveryRoot) {
        this.recoveryRoot = recoveryRoot;
        this.connMgr = connMgr;
        this.mysql = connMgr.isMysql();
        this.writeExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "SlimeAE-CraftTaskSave");
            t.setDaemon(true);
            return t;
        });
        writeExecutor.scheduleWithFixedDelay(() -> retryFailed(null), 10, 10, TimeUnit.SECONDS);
    }

    public void shutdown() {
        readExecutor.shutdownNow();
        if (writeExecutor.isShutdown()) return;
        writeExecutor.execute(() -> retryFailed(null));
        writeExecutor.shutdown();
        try {
            if (!writeExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                logger.severe("Timed out draining craft task writes");
            }
            readExecutor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.log(Level.WARNING, "Interrupted while draining craft task writes", e);
        } finally {
            // 仅在停服且写库失败或超时时做应急保存。此时不再有恢复/退款，迟到写入按版本去重。
            for (Suspension item : List.copyOf(outstanding.values())) {
                try {
                    if (recovery == null) throw new IOException("No recovery directory available");
                    recovery.store(item);
                    logger.warning("Saved unconfirmed craft task " + item.snapshot().taskId()
                            + " for recovery in " + recovery.directory());
                } catch (IOException | RuntimeException e) {
                    logger.log(Level.SEVERE, "Cannot preserve unconfirmed craft task " + item.snapshot().taskId(), e);
                }
            }
            for (Applied applied : List.copyOf(pendingDeletes)) {
                try {
                    if (recovery == null) throw new IOException("No recovery directory available");
                    Files.createDirectories(recovery.directory());
                    // 只用文件名记录版本。新挂起快照仍用原始 .json 文件，两者不能互相覆盖。
                    Files.write(recovery.directory().resolve(applied.marker()), new byte[0]);
                } catch (IOException | RuntimeException e) {
                    logger.log(Level.SEVERE, "Cannot preserve applied craft task " + applied, e);
                }
            }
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
            if (recoveryRoot != null) writeExecutor.execute(this::recoverSuspensions);
        } catch (SQLException e) {
            recoveryUnavailable = recoveryRoot != null;
            logger.log(Level.SEVERE, "Failed to initialize craft task state version or recovery directory", e);
        }
    }

    // INSERT 和 UPDATE 复用 bindTask，task_id 在两条语句中均为第 20 个参数。
    private static final String TASK_COLUMNS =
            "(controller_world, controller_x, controller_y, controller_z, "
                    + "recipe_data, task_count, steps_data, deps_data, completed_idx, "
                    + "storage_data, global_fail, cancel_fail, is_cancelling, is_suspended, "
                    + "created_at, suspended_at, player_uuid, submitted_at, state_version, task_id)";

    record TaskSnapshot(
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
                        CraftTaskSerializer.serializeRecipe(
                                task.getRecipe(), task.getTarget(), task.getCancellationReason()),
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
                long version = persistenceVersion.incrementAndGet();
                writeExecutor.execute(() -> {
                    try {
                        writeTask(snap, false, version);
                    } catch (Exception e) {
                        logger.log(Level.WARNING, "Failed to save craft task " + snap.taskId(), e);
                    }
                });
            } catch (Exception e) {
                logger.log(Level.WARNING, "Failed to enqueue craft task " + task.getTaskId(), e);
            }
        }
    }

    /** true 表示快照已交给写队列。提交后由队列保留并重试，调用者不可再退款或修改任务。 */
    public boolean saveSuspended(AutoCraftingTask task) {
        // 调用线程持有 task 监视器，写线程只接收序列化后的数据，不再访问任务或 Bukkit。
        try {
            return enqueueSuspension(TaskSnapshot.capture(task));
        } catch (Exception e) {
            logger.log(Level.WARNING, "Failed to capture suspended craft task " + task.getTaskId(), e);
            return false;
        }
    }

    record Suspension(TaskSnapshot snapshot, long version) {}

    boolean enqueueSuspension(TaskSnapshot snap) {
        Suspension entry = new Suspension(snap, persistenceVersion.incrementAndGet());
        outstanding.put(snap.taskId(), entry);
        try {
            writeExecutor.execute(() -> persistSuspension(entry));
            return true;
        } catch (RejectedExecutionException e) {
            outstanding.remove(snap.taskId(), entry);
            logger.log(Level.WARNING, "Craft task writer already stopped", e);
            return false;
        }
    }

    private void recoverSuspensions() {
        try {
            try (Connection conn = connMgr.getReadConnection()) {
                recovery = CraftTaskRecovery.forDatabase(recoveryRoot, conn);
            }
            recovery.load(entry -> {
                UUID id = entry.snapshot().taskId();
                persistenceVersion.accumulateAndGet(entry.version(), Math::max);
                recovering.add(id);
                outstanding.putIfAbsent(id, entry);
                persistSuspension(entry);
            }, (id, error) -> {
                quarantined.add(id);
                logger.log(Level.SEVERE, "Quarantined unreadable craft recovery file for " + id, error);
            });
            // 先重放挂起快照，最后才清理已交付的版本，避免同版本的旧快照复活。
            if (Files.notExists(recovery.directory())) return;
            try (var markers = Files.newDirectoryStream(recovery.directory(), "*.applied")) {
                for (Path file : markers) {
                    String name = file.getFileName().toString();
                    String[] fields = name.split("\\.");
                    if (fields.length != 3) throw new IOException("Invalid craft marker " + name);
                    Applied applied = new Applied(UUID.fromString(fields[0]), Long.parseLong(fields[1]));
                    if (!name.equals(applied.marker())) throw new IOException("Invalid craft marker " + name);
                    persistenceVersion.accumulateAndGet(applied.version(), Math::max);
                    recoveredDeletes.add(applied);
                    pendingDeletes.add(applied);
                    deleteApplied(applied);
                }
            }
        } catch (IOException | SQLException | RuntimeException e) {
            // 无法枚举应急目录时不能让网络误用数据库中的旧行。
            recoveryUnavailable = true;
            logger.log(Level.SEVERE, "Cannot read pending craft tasks under " + recoveryRoot, e);
        }
    }

    private void retryFailed(@Nullable ControllerKey controller) {
        for (Applied applied : List.copyOf(pendingDeletes)) deleteApplied(applied);
        for (Suspension entry : List.copyOf(failed.values())) {
            if (controller == null || controller.equals(entry.snapshot().controller())) persistSuspension(entry);
        }
    }

    private void persistSuspension(Suspension entry) {
        UUID id = entry.snapshot().taskId();
        try {
            if (writeTask(entry.snapshot(), true, entry.version())) {
                // 必须先移除应急文件，再开放恢复。否则已取走材料的任务可能在下次启动时被重新插入。
                confirmSuspension(entry);
                return;
            }
        } catch (IOException | RuntimeException e) {
            logger.log(Level.SEVERE, "Failed to commit suspended craft task " + id, e);
        }
        failed.put(id, entry);
    }

    private void confirmSuspension(Suspension entry) throws IOException {
        UUID id = entry.snapshot().taskId();
        if (recovering.contains(id)) {
            recovery.remove(id);
            recovering.remove(id);
        }
        failed.remove(id);
        outstanding.remove(id, entry);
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
                ps.setLong(21, version);
                updated = ps.executeUpdate();
            }
            if (updated > 0) return true;
            try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                bindTask(ps, snap, suspended, now, version);
                if (ps.executeUpdate() > 0) return true;
            }
            // 连接在提交后中断，或重放停服超时留下的快照时，数据库可能已有同一版本或更新版本。
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT state_version FROM ae_v3_craft_tasks WHERE task_id = ?")) {
                ps.setString(1, snap.taskId().toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() && rs.getLong(1) >= version;
                }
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
        ps.setString(20, snap.taskId().toString());
    }

    /** 关服和网络销毁都要移交满仓余量。只有写队列接管后才清空，失败时保留原物品。 */
    public void saveTemporaryItems(@Nonnull NetworkInfo info) {
        synchronized (info) {
            ItemHashMap<Long> remainder = info.getTempStorage().getStorageUnsafe();
            if (remainder.isEmpty()) return;
            savePendingRefund(info.getController(), remainder);
            remainder.clear();
            info.getStorage().invalidateStorageCache();
        }
    }

    /** 网络销毁后仍有放不回网络的余量时，持久化为待领取记录，重启后自动回填。 */
    public void savePendingRefund(@Nonnull Location controller, @Nonnull ItemHashMap<Long> remainder) {
        if (remainder.isEmpty()) return;
        ControllerKey key = ControllerKey.of(controller);
        byte[] storageData = CraftTaskSerializer.serializeStorage(new ItemStorage(remainder));
        // 退款和普通挂起共享重试、关机保护和恢复屏障。同一次重试必须复用同一个 UUID。
        TaskSnapshot refund = new TaskSnapshot(UUID.randomUUID(), key, PENDING_REFUND_MARKER, 0,
                new byte[0], new byte[0], "", storageData, 0, 0, 0, System.currentTimeMillis(), null, 0);
        if (!enqueueSuspension(refund)) {
            throw new RejectedExecutionException("Cannot queue pending craft refund at " + key);
        }
    }

    public void saveAllSync(Collection<AutoCraftingTask> tasks) {
        for (AutoCraftingTask task : tasks) {
            save(task);
        }
    }

    /** 与保存、挂起共用 FIFO。已恢复记录只允许删除查询时的同一挂起版本。 */
    public void delete(UUID taskId) {
        writeExecutor.execute(() -> deleteTask(taskId, null));
    }

    void deleteSuspended(UUID taskId, long version) {
        Applied applied = new Applied(taskId, version);
        // 写线程可能在前一条 SQL 阻塞，关服超时也必须能找到已交付的记录。
        pendingDeletes.add(applied);
        writeExecutor.execute(() -> deleteApplied(applied));
        appliedRestores++;
    }

    private void deleteApplied(Applied applied) {
        if (!deleteTask(applied.id(), applied.version())) {
            pendingDeletes.add(applied);
            return;
        }
        if (recoveredDeletes.contains(applied)) {
            try {
                Files.deleteIfExists(recovery.directory().resolve(applied.marker()));
            } catch (IOException e) {
                logger.log(Level.SEVERE, "Failed to clear applied craft task " + applied, e);
                return;
            }
            recoveredDeletes.remove(applied);
        }
        pendingDeletes.remove(applied);
    }

    private boolean deleteTask(UUID taskId, @Nullable Long version) {
        // 取消同一条失败写入的后续重试，旧版本的条件删除不能取消新的挂起。
        Suspension previous = failed.get(taskId);
        if (previous != null && (version == null || previous.version() == version)) {
            try {
                confirmSuspension(previous);
            } catch (IOException e) {
                logger.log(Level.SEVERE, "Failed to clear pending craft file for " + taskId, e);
                return false;
            }
        }
        String sql = "DELETE FROM ae_v3_craft_tasks WHERE task_id = ?"
                + (version == null ? "" : " AND is_suspended = 1 AND state_version = ?");
        try (Connection conn = connMgr.getWriteConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, taskId.toString());
            if (version != null) ps.setLong(2, version);
            ps.executeUpdate();
            return true;
        } catch (SQLException | RuntimeException e) {
            logger.log(Level.SEVERE, "Failed to delete craft task " + taskId, e);
            return false;
        }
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

    private static final class RestoreRead {
        final NetworkInfo info;
        final CompletableFuture<Deque<TaskRecord>> result;
        boolean retry;

        RestoreRead(NetworkInfo info, CompletableFuture<Deque<TaskRecord>> result) {
            this.info = info;
            this.result = result;
        }
    }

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
            if (!read.result.isDone()) return;
            NetworkInfo info = read.info;
            try {
                if (info.isCurrentNetwork() && info.getController().isChunkLoaded()) {
                    Deque<TaskRecord> records = read.result.getNow(null);
                    if (!records.isEmpty()) {
                        if (info.needsChildrenUpdate()) {
                            // 不阻塞队列中其它网络，等下一轮从库中重新读取尚未处理的行。
                            reads.removeFirst();
                            pending.remove(info);
                            continue;
                        }
                        // 某条任务的真实设备可能在另一个尚未加载的世界，继续处理同网络其余任务。
                        TaskRecord rec = records.removeFirst();
                        try {
                            restoreRecord(info, rec);
                        } catch (CraftTaskSerializer.DeviceWorldUnavailable e) {
                            logger.log(Level.FINE, "Deferring craft task " + rec.taskId, e);
                            read.retry = true;
                        }
                        if (!records.isEmpty()) continue;
                    }
                    if (!read.retry) info.setRestoreAttempted(true);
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
        return CompletableFuture.supplyAsync(() -> {
            if (recoveryUnavailable) throw new IllegalStateException("Pending craft recovery unavailable");
            retryFailed(ctrl);
            for (Suspension entry : failed.values()) {
                if (ctrl.equals(entry.snapshot().controller())) {
                    throw new IllegalStateException("Uncommitted craft task " + entry.snapshot().taskId());
                }
            }
            // 将屏障时尚未删除的版本传给读线程，防止慢查询看到重试前的旧行。
            return Set.copyOf(pendingDeletes);
        }, writeExecutor).thenApplyAsync(skip -> loadSuspended(ctrl, skip), readExecutor);
    }

    private Deque<TaskRecord> loadSuspended(ControllerKey ctrl, Set<Applied> skip) {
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
                        if (quarantined.contains(rec.taskId)) continue;
                        String playerUuid = rs.getString("player_uuid");
                        rec.playerUuid = playerUuid != null && !playerUuid.isEmpty() ? UUID.fromString(playerUuid) : null;
                    } catch (IllegalArgumentException e) {
                        logger.log(Level.WARNING, "Quarantined invalid task identity at " + ctrl, e);
                        continue;
                    }
                    rec.version = rs.getLong("state_version");
                    if (skip.contains(new Applied(rec.taskId, rec.version))) continue;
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
                rec.steps = JsonParser.parseString(new String(rec.stepsData, StandardCharsets.UTF_8)).getAsJsonArray();
                rec.recipe = JsonParser.parseString(new String(rec.recipeData, StandardCharsets.UTF_8)).getAsJsonObject();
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

        CraftInterruption cancellation = CraftTaskSerializer.deserializeCancellation(rec.recipe, rec.isCancelling);
        if (rec.steps != null && rec.steps.isEmpty()) {
            // 最后一步已完成、仅待交付时不报中断。取消中的任务仍需通知原下单者。
            if (returnMaterialsFromRecord(rec, info)) {
                deleteSuspended(rec.taskId, rec.version);
                if (cancellation != null) cancellation.notifyOwner(rec.taskId, rec.playerUuid, null);
            } else {
                logger.severe("Quarantined task " + rec.taskId + ": empty steps and unreadable storage");
            }
            return;
        }
        CraftInterruption failure;
        try {
            failure = restartTask(info, rec, cancellation);
        } catch (CraftTaskSerializer.DeviceWorldUnavailable e) {
            throw e;
        } catch (Exception e) {
            for (AutoCraftingTask active : info.getAutoCraftingSessions()) {
                if (active.getTaskId().equals(rec.taskId)) {
                    logger.log(Level.WARNING, "Task already started, skipping duplicate refund " + rec.taskId, e);
                    return;
                }
            }
            logger.log(Level.WARNING, "Failed to restore task " + rec.taskId + ", returning materials", e);
            failure = CraftInterruption.RESTORE_FAILED;
        }
        // 退款和通知在恢复异常处理之外，避免删除或提示失败触发第二次退款。
        if (failure != null) {
            if (!returnMaterialsFromRecord(rec, info)) {
                logger.severe("Quarantined task " + rec.taskId + ": restore failed and storage unreadable");
                return;
            }
            deleteSuspended(rec.taskId, rec.version);
            notifyAfterRefund(rec, failure);
        }
    }

    private static void notifyAfterRefund(TaskRecord rec, CraftInterruption reason) {
        if (rec.refund || rec.playerUuid == null) return;
        if (rec.isCancelling || CraftTaskSerializer.hasUnfinishedSteps(rec.steps)) {
            reason.notifyOwner(rec.taskId, rec.playerUuid, null);
        }
    }

    /** 返回需要退款的终止原因。正常启动或隔离的记录不退款。 */
    @Nullable private CraftInterruption restartTask(
            NetworkInfo info, TaskRecord rec, @Nullable CraftInterruption cancellation) {
        CraftingRecipe recipe = rec.recipe == null ? null : CraftTaskSerializer.deserializeRecipe(rec.recipe);
        List<CraftStep> steps = recipe == null ? null : CraftTaskSerializer.deserializeSteps(rec.steps);
        if (steps == null) {
            logger.warning("Cannot restore task " + rec.taskId
                    + ": recipe deserialization failed; returning stored materials");
            return CraftInterruption.INVALID_RECIPE;
        }

        Map<CraftStep, Set<CraftStep>> deps = CraftTaskSerializer.deserializeDeps(rec.deps, steps);
        Set<Integer> completedIndices = rec.completedIndices;
        Set<CraftStep> completedSteps = new HashSet<>();
        for (int idx : completedIndices) {
            if (idx < 0 || idx >= steps.size() || !steps.get(idx).isCompleted()) {
                throw new IllegalArgumentException("已完成步骤与剩余批次或在制设备冲突");
            }
            completedSteps.add(steps.get(idx));
        }
        ItemStorage storage = CraftTaskSerializer.deserializeStorage(rec.storage);
        if (storage == null) {
            logger.severe("Quarantined task " + rec.taskId + ": storage deserialization failed");
            return null;
        }

        // 仅撤销虚拟在途投料。真实设备与未加载区块仍持有自己的原料，保留跟踪。
        for (CraftStep step : steps) step.rewindVirtual(storage);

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
                cancellation,
                rec.createdAt,
                rec.playerUuid,
                rec.submittedAt,
                CraftTaskSerializer.deserializeTarget(rec.recipe));

        if (!task.start()) {
            logger.warning("Cannot restart craft task " + rec.taskId + "; returning stored materials");
            return CraftInterruption.RESTORE_FAILED;
        }
        deleteSuspended(rec.taskId, rec.version);
        logger.info("Restored craft task " + rec.taskId);
        return null;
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
                        "SELECT task_id, controller_world, controller_x, controller_y, controller_z, storage_data, "
                                + "steps_data, recipe_data, state_version, player_uuid, is_cancelling "
                                + "FROM ae_v3_craft_tasks "
                                + "WHERE is_suspended = 1 AND suspended_at < ? AND suspended_at > 0")) {
            ps.setLong(1, cutoff);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    TaskRecord rec = new TaskRecord();
                    try {
                        rec.taskId = UUID.fromString(rs.getString("task_id"));
                        String playerUuid = rs.getString("player_uuid");
                        if (playerUuid != null && !playerUuid.isEmpty()) rec.playerUuid = UUID.fromString(playerUuid);
                    } catch (IllegalArgumentException e) {
                        logger.log(Level.WARNING, "Invalid expired task identity", e);
                        continue;
                    }
                    rec.isCancelling = rs.getInt("is_cancelling") != 0;
                    rec.controllerWorld = rs.getString("controller_world");
                    rec.controllerX = rs.getInt("controller_x");
                    rec.controllerY = rs.getInt("controller_y");
                    rec.controllerZ = rs.getInt("controller_z");
                    rec.storageData = rs.getBytes("storage_data");
                    rec.stepsData = rs.getBytes("steps_data");
                    rec.refund = Arrays.equals(rs.getBytes("recipe_data"), PENDING_REFUND_MARKER);
                    rec.version = rs.getLong("state_version");
                    if (pendingDeletes.contains(new Applied(rec.taskId, rec.version))) continue;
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
            deleteSuspended(rec.taskId, rec.version);
            notifyAfterRefund(rec, CraftInterruption.EXPIRED);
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
            if (!rec.refund) {
                if (rec.steps == null && rec.stepsData == null) return false;
                if (rec.steps == null) {
                    rec.steps = JsonParser.parseString(new String(rec.stepsData, StandardCharsets.UTF_8))
                            .getAsJsonArray();
                }
                CraftTaskSerializer.refundVirtualInputs(rec.steps, storage);
            }
            // 网络写入可能在部分物品已入库后抛错。逐项结清并只暂存余量，避免重读整条记录再退一次。
            AutoCraftingTask.returnHeldItems(info, storage);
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
