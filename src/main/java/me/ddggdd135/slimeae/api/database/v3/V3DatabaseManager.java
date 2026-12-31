package me.ddggdd135.slimeae.api.database.v3;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public class V3DatabaseManager {
    private static final Logger logger = Logger.getLogger("SlimeAE-V3DB");
    private final StorageConfig storageConfig;
    private final ConnectionManager connMgr;
    private final SchemaManager schemaManager;
    private final ItemTemplateRegistry templateRegistry;
    private final ItemKeyTplIdBridge bridge;
    private final DirtyTracker dirtyTracker;
    private final WriteConcurrencyStrategy writeStrategy;
    private final JournalWriter journalWriter;
    private final CheckpointTask checkpointTask;
    private final V3StorageCellController storageController;
    private final V3FilterController filterController;
    private final V3ReskinController reskinController;
    private final SwitchOwnerRegistry switchOwnerRegistry;
    private final MigrationV2ToV3 migration;
    private final BackupTask backupTask;
    private ScheduledExecutorService checkpointExecutor;
    private ScheduledExecutorService backupExecutor;
    private final AtomicLong flushCounter = new AtomicLong(0);

    public V3DatabaseManager(StorageConfig storageConfig) {
        this.storageConfig = storageConfig;
        this.connMgr = ConnectionManagerFactory.create(storageConfig);
        this.schemaManager = new SchemaManager(connMgr, storageConfig.isStrictJournalOrdering());
        DDLProvider ddl = schemaManager.getDDL();
        this.templateRegistry = new ItemTemplateRegistry(connMgr, ddl);
        this.bridge = new ItemKeyTplIdBridge(templateRegistry);
        this.dirtyTracker = new DirtyTracker();
        this.writeStrategy = connMgr.isMysql() ? new MysqlWriteStrategy() : new SqliteWriteStrategy();
        this.journalWriter = new JournalWriter(writeStrategy, dirtyTracker, connMgr);
        this.checkpointTask = new CheckpointTask(connMgr, writeStrategy, ddl, storageConfig);
        this.storageController = new V3StorageCellController(connMgr, bridge, dirtyTracker);
        this.filterController = new V3FilterController(connMgr, ddl);
        this.reskinController = new V3ReskinController(connMgr, ddl);
        this.switchOwnerRegistry = new SwitchOwnerRegistry(connMgr);
        this.migration = new MigrationV2ToV3(connMgr, templateRegistry, ddl);
        this.backupTask = new BackupTask(storageConfig, connMgr);
    }

    public void init() {
        schemaManager.initSchema();

        int schemaVersion = querySchemaVersion();
        if (schemaVersion > 3) {
            logger.log(
                    Level.SEVERE,
                    "Database schema_version=" + schemaVersion + " is newer than supported (v3). "
                            + "Please upgrade SlimeAE or rollback the database. Aborting initialization.");
            throw new IllegalStateException(
                    "Unsupported schema_version: " + schemaVersion + " (max supported: 3). Please upgrade SlimeAE.");
        }

        if (migration.needsMigration()) {
            if ("auto".equalsIgnoreCase(storageConfig.getMigrationMode())) {
                migration.migrate();
            } else {
                logger.warning("Migration needed but migration-mode is 'manual'. Use /slimeae migrate");
            }
        }
        schemaManager.markSchemaVersion3();

        // 模板随元件在后台分批预取，启动时不把全服 CUSTOM 数据读入内存。
        reskinController.preloadCache();
        switchOwnerRegistry.init();
        checkpointTask.replayPendingJournal();

        checkpointExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "SlimeAE-Checkpoint");
            t.setDaemon(true);
            return t;
        });
        checkpointExecutor.scheduleWithFixedDelay(
                checkpointTask,
                storageConfig.getCheckpointInterval(),
                storageConfig.getCheckpointInterval(),
                TimeUnit.SECONDS);

        if (storageConfig.isBackupEnabled() && storageConfig.isSqlite()) {
            backupExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "SlimeAE-Backup");
                t.setDaemon(true);
                return t;
            });
            long intervalMs = storageConfig.getBackupIntervalHours() * 3600L;
            backupExecutor.scheduleWithFixedDelay(backupTask, intervalMs, intervalMs, TimeUnit.SECONDS);
        }

        logger.info("V3 database manager initialized");
    }

    private int querySchemaVersion() {
        try (Connection conn = connMgr.getReadConnection()) {
            try (ResultSet rs = conn.createStatement()
                    .executeQuery("SELECT config_value FROM ae_v3_schema_info WHERE config_key = 'schema_version'")) {
                if (rs.next()) {
                    return Integer.parseInt(rs.getString("config_value"));
                }
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed to query schema_version: " + e.getMessage(), e);
        } catch (NumberFormatException e) {
            logger.log(Level.WARNING, "Invalid schema_version format: " + e.getMessage(), e);
        }
        return 0;
    }

    public void saveAllAsync() {
        saveAllAsync(null);
    }

    /** 在后台保存队列串行执行，callback 收到真实落盘结果（true 表示全部阶段成功）。 */
    public void saveAllAsync(@Nullable java.util.function.Consumer<Boolean> callback) {
        submitCheckpointTask(() -> {
            boolean ok = saveAllBlocking();
            if (callback != null) callback.accept(ok);
        });
    }

    private boolean saveAllBlocking() {
        boolean queueOk = storageController.flushPendingDirty() & filterController.flush();
        int flushed = journalWriter.flushAndReport();
        boolean ok = queueOk && flushed >= 0;
        // 空保存不增加检查点计数，避免定时空跑也会频繁触发全量 checkpoint。
        if (flushed > 0) {
            long count = flushCounter.incrementAndGet();
            if (checkpointExecutor != null
                    && !checkpointExecutor.isShutdown()
                    && storageConfig.getCheckpointThreshold() > 0
                    && count % storageConfig.getCheckpointThreshold() == 0) {
                checkpointExecutor.submit(checkpointTask);
            }
        }
        return ok;
    }

    /** 立即落盘 journal 并应用 checkpoint，供管理命令清理后即时生效。 */
    public void forceCheckpoint() {
        boolean queuesFlushed = storageController.flushPendingDirty() & filterController.flush();
        if (journalWriter.flushAndReport() < 0 || !queuesFlushed) {
            throw new IllegalStateException("Failed to flush all cell changes before checkpoint");
        }
        checkpointTask.doCheckpoint();
    }

    /**
     * 提交耗时落盘任务到 checkpoint 单线程执行，与定时 checkpoint 串行，
     * 避免管理命令在主线程执行大量 JDBC 造成卡顿。线程池未就绪时退回同步执行。
     */
    public void submitCheckpointTask(@Nonnull Runnable task) {
        if (checkpointExecutor == null || checkpointExecutor.isShutdown()) {
            task.run();
            return;
        }
        try {
            checkpointExecutor.execute(task);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            task.run();
        }
    }

    /** 异步执行 forceCheckpoint；onComplete 运行于 checkpoint 线程（可为 null）。 */
    public void forceCheckpointAsync(@Nullable Runnable onComplete) {
        submitCheckpointTask(() -> {
            try {
                forceCheckpoint();
            } catch (Exception e) {
                logger.log(Level.WARNING, "Async force checkpoint failed: " + e.getMessage(), e);
            } finally {
                if (onComplete != null) {
                    try {
                        onComplete.run();
                    } catch (Exception e) {
                        logger.log(Level.WARNING, "Async checkpoint callback failed: " + e.getMessage(), e);
                    }
                }
            }
        });
    }

    public void flushCellOnUnload(java.util.UUID cellUUID) {
        if (storageConfig.isFlushOnCellUnload()) {
            journalWriter.flushCell(cellUUID);
        }
    }

    public void shutdown() {
        if (backupExecutor != null) {
            backupExecutor.shutdownNow();
        }
        if (checkpointExecutor != null) {
            checkpointExecutor.shutdownNow();
            try {
                checkpointExecutor.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.log(Level.WARNING, "Interrupted while shutting down checkpoint executor", e);
            }
        }
        // 控制器关闭时还会排空重试队列，最后的 journal 必须在此之后写入。
        storageController.shutdown();
        filterController.shutdown();
        if (journalWriter.flushAndReport() < 0) {
            logger.severe("Failed to flush remaining cell changes during shutdown");
        }
        checkpointTask.doCheckpoint();
        reskinController.shutdown();
        switchOwnerRegistry.shutdown();
        connMgr.shutdown();
        logger.info("V3 database manager shut down");
    }

    public V3StorageCellController getStorageController() {
        return storageController;
    }

    public V3FilterController getFilterController() {
        return filterController;
    }

    public V3ReskinController getReskinController() {
        return reskinController;
    }

    public DirtyTracker getDirtyTracker() {
        return dirtyTracker;
    }

    public JournalWriter getJournalWriter() {
        return journalWriter;
    }

    public ItemKeyTplIdBridge getBridge() {
        return bridge;
    }

    public ItemTemplateRegistry getTemplateRegistry() {
        return templateRegistry;
    }

    public ConnectionManager getConnectionManager() {
        return connMgr;
    }

    public StorageConfig getStorageConfig() {
        return storageConfig;
    }

    public MigrationV2ToV3 getMigration() {
        return migration;
    }

    public SchemaManager getSchemaManager() {
        return schemaManager;
    }

    public CheckpointTask getCheckpointTask() {
        return checkpointTask;
    }

    public SwitchOwnerRegistry getSwitchOwnerRegistry() {
        return switchOwnerRegistry;
    }
}
