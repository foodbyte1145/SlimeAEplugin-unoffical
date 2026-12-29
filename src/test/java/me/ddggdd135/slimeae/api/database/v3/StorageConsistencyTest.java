package me.ddggdd135.slimeae.api.database.v3;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import me.ddggdd135.slimeae.api.MEStorageCellFilterData;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;
import org.bukkit.Material;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 独立 SQLite 库配合真实写入与检查点，闩锁只控制模板解析和过滤器写入的完成顺序。 */
class StorageConsistencyTest implements ConnectionManager {
    private final String url = "jdbc:sqlite:file:consistency_" + UUID.randomUUID() + "?mode=memory&cache=shared";
    private final UUID uuid = UUID.randomUUID();
    private final DirtyTracker dirty = new DirtyTracker();
    private final SqliteWriteStrategy strategy = new SqliteWriteStrategy();
    private final JournalWriter writer = new JournalWriter(strategy, dirty, this);
    private final DDLProvider ddl = new DDLProvider(false);
    private final CheckpointTask checkpoint = new CheckpointTask(this, strategy, ddl, new StorageConfig(new MemoryConfiguration()));
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final ItemKey key = ItemKey.fromSingle(new ItemStack(Material.STONE, 1) {
        @Override public int hashCode() { return 1; }
    });
    private volatile boolean templateCached;
    private volatile boolean failTemplate;
    private final V3StorageCellController cells = new V3StorageCellController(
            this, new ItemKeyTplIdBridge(new ItemTemplateRegistry(this, ddl)) {
                @Override public ItemKey resolveKey(long id) { return id == 1 ? key : null; }
                @Override public Long getCachedTplId(ItemKey item) { return templateCached ? 1L : null; }
                @Override public long getOrResolve(ItemKey item) {
                    pauseWriter();
                    if (failTemplate) throw new IllegalStateException("template unavailable");
                    return 1;
                }
            }, dirty);
    private final V3FilterController filters = new V3FilterController(this, ddl);
    private Connection anchor;
    private volatile boolean blockFilterWrite;
    private volatile boolean failRead;

    @BeforeEach void setup(@TempDir Path dir) throws Exception {
        GuguLibSupport.loadServerIdentity(dir.resolve("id"));
        anchor = getWriteConnection();
        new SchemaManager(this).initSchema();
        try (Statement st = anchor.createStatement()) {
            st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data_hash,crc32,created_at)"
                    + " VALUES (1,'VANILLA_STONE',0,0,1)");
        }
    }

    @AfterEach void cleanup() throws SQLException {
        release.countDown();
        cells.shutdown();
        filters.shutdown();
        anchor.close();
    }

    @Override public Connection getWriteConnection() throws SQLException {
        if (blockFilterWrite) pauseWriter();
        return DriverManager.getConnection(url);
    }

    @Override public Connection getReadConnection() throws SQLException {
        if (failRead) throw new SQLException("test connection unavailable");
        return DriverManager.getConnection(url);
    }
    @Override public boolean isMysql() { return false; }
    @Override public void shutdown() {}

    private void pauseWriter() {
        started.countDown();
        try {
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test writer not released");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private long reload() {
        return cells.loadDataByUuid(uuid, 1024).getStored();
    }

    @Test void reloadedCellCanSupersedePendingWritesFromPreviousInstance() {
        templateCached = true;
        var first = cells.loadDataByUuid(uuid, 1024);
        cells.markDirty(first, key, 10);
        cells.markDirty(first, key, 9);
        var second = cells.loadDataByUuid(uuid, 1024);
        assertEquals(9, second.getStored());
        cells.markDirty(second, key, 2);
        assertEquals(1, writer.flushAndReport());
        assertEquals(2, reload());
    }

    @Test void customGuardAndCleanupSeeJournalAndDeleteBoundaries() throws SQLException {
        try (Statement st = anchor.createStatement()) {
            st.executeUpdate("UPDATE ae_v3_item_templates SET item_id='CUSTOM' WHERE tpl_id=1");
        }
        String id = uuid.toString();
        dirty.record(uuid, 1, 10, 'P');
        assertEquals(1, writer.flushAndReport());
        assertEquals(1, cells.countCustomTemplates(id));
        cells.delete(uuid);
        assertEquals(0, cells.countCustomTemplates(id));
        assertEquals(1, writer.flushAndReport());
        assertEquals(0, cells.countCustomTemplates(id));
        dirty.record(uuid, 1, 3, 'P');
        assertEquals(1, writer.flushAndReport());
        assertEquals(1, cells.cleanCustomTemplates(id));
        assertEquals(1, writer.flushAndReport());
        assertEquals(0, cells.countCustomTemplates(id));
        assertEquals(0, reload());
    }

    @Test void locallyMissingTemplatesAreSkippedButRetained() throws SQLException {
        String id = uuid.toString();
        try (Statement st = anchor.createStatement()) {
            st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data_hash,crc32,created_at)"
                    + " VALUES (2,'SLIMEFUN_MISSING_LOCAL',0,0,1)");
            st.executeUpdate("INSERT INTO ae_v3_cell_items(cell_uuid,tpl_id,amount,crc32,updated_at)"
                    + " VALUES ('" + id + "',1,10,0,1),('" + id + "',2,5,0,1)");
        }
        var bridge = new ItemKeyTplIdBridge(new ItemTemplateRegistry(this, ddl)) {
            @Override public ItemKey resolveKey(long tplId) {
                return tplId == 1 ? key : null;
            }
            @Override public boolean isLocallyMissing(long tplId) {
                return tplId == 2;
            }
            @Override public String getTemplateItemId(long tplId) {
                return tplId == 2 ? "SLIMEFUN_MISSING_LOCAL" : null;
            }
        };
        var localCells = new V3StorageCellController(this, bridge, dirty);
        try {
            var data = localCells.loadDataByUuid(uuid, 1024);
            assertEquals(15, data.getStored(), "缺失物品仍应占用容量");
            assertEquals(1, data.getStorage().size(), "缺失物品不应进入可见库存");
            assertEquals(1, data.getUnresolvedKinds());
            assertEquals(5, data.getUnresolvedAmount());

            // 缺失条目在保存/检查点后必须保留，补装插件重启后才能恢复
            checkpoint.doCheckpoint();
            try (Statement st = anchor.createStatement();
                    java.sql.ResultSet rs = st.executeQuery(
                            "SELECT amount FROM ae_v3_cell_items WHERE cell_uuid='" + id + "' AND tpl_id=2")) {
                assertTrue(rs.next());
                assertEquals(5, rs.getLong(1));
            }
        } finally {
            localCells.shutdown();
        }
    }

    @Test void unknownTemplateStillThrowsUnresolvable() throws SQLException {
        String id = uuid.toString();
        try (Statement st = anchor.createStatement()) {
            st.executeUpdate("INSERT INTO ae_v3_cell_items(cell_uuid,tpl_id,amount,crc32,updated_at)"
                    + " VALUES ('" + id + "',9999,5,0,1)");
        }
        assertThrows(V3StorageCellController.UnresolvableTemplateException.class,
                () -> cells.loadDataByUuid(uuid, 1024));
    }

    @Test void temporarySqlFailureDoesNotBecomeAMissingTemplate() {
        var bridge = new ItemKeyTplIdBridge(new ItemTemplateRegistry(this, ddl));
        failRead = true;
        assertThrows(IllegalStateException.class, () -> bridge.resolveKey(9876L));
        assertThrows(IllegalStateException.class, () -> bridge.resolveKey(9876L));
        assertThrows(IllegalStateException.class, () -> cells.countCustomTemplates(uuid.toString()));
        failRead = false;
        assertNull(bridge.resolveKey(9876L));
        assertEquals(0, cells.countCustomTemplates(uuid.toString()));
    }

    @Test void reloadMergesChangesBeforeDuringAndAfterJournalFlush() {
        dirty.record(uuid, 1, 10, 'P');
        assertEquals(1, writer.flushAndReport());
        checkpoint.doCheckpoint();
        assertEquals(10, reload());

        dirty.record(uuid, 1, 3, 'P');
        assertEquals(3, reload());
        assertEquals(1, dirty.drainPhase1().size());
        assertEquals(3, reload());
        dirty.rollbackFlush();
        assertEquals(1, writer.flushAndReport());
        assertFalse(cells.hasPendingChanges(uuid));
        assertEquals(3, reload());
        checkpoint.doCheckpoint();
        assertEquals(3, reload());
        dirty.record(uuid, 1, 0, 'R');
        assertEquals(1, writer.flushAndReport());
        assertEquals(0, reload());
    }

    @Test void deleteClearsOlderBatchesWithoutLosingNewWrites() {
        dirty.record(uuid, 1, 12, 'P');
        assertEquals(1, writer.flushAndReport());
        dirty.record(uuid, 1, 8, 'P');
        dirty.drainPhase1();
        cells.delete(uuid);
        assertEquals(0, reload());
        dirty.rollbackFlush();
        dirty.record(uuid, 1, 4, 'P');
        assertEquals(4, reload());
        assertEquals(2, writer.flushAndReport());
        assertEquals(4, reload());
        checkpoint.doCheckpoint();
        assertEquals(4, reload());
    }

    @Test void perCellDrainTracksBothBatchesThroughRollback() {
        dirty.record(uuid, 1, 12, 'P');
        assertEquals(1, dirty.drainCell(uuid).size());
        assertTrue(cells.hasPendingChanges(uuid));
        assertEquals(12, reload());
        dirty.record(uuid, 1, 4, 'P');
        assertEquals(4, reload());
        dirty.rollbackFlush();
        assertEquals(1, writer.flushAndReport());
        assertEquals(4, reload());
        assertFalse(cells.hasPendingChanges(uuid));
    }

    @Test void coldReadAndCheckpointSkipTheSameCorruptedJournalEntry() throws SQLException {
        dirty.record(uuid, 1, 6, 'P');
        assertEquals(1, writer.flushAndReport());
        dirty.record(uuid, 1, 3, 'P');
        assertEquals(1, writer.flushAndReport());
        try (Statement st = anchor.createStatement()) {
            assertEquals(1, st.executeUpdate("UPDATE ae_v3_journal SET crc32 = crc32 + 1 WHERE new_amount = 3"));
        }
        assertEquals(6, reload());
        checkpoint.doCheckpoint();
        assertEquals(6, reload());
    }

    @Test void cachedUpdateSupersedesAnInFlightTemplate() throws Exception {
        var data = cells.loadDataByUuid(uuid, 1024);
        cells.markDirty(data, key, 11);
        assertTrue(started.await(5, TimeUnit.SECONDS));
        templateCached = true;
        cells.markDirty(data, key, 5);
        assertEquals(1, writer.flushAndReport());
        assertEquals(5, reload());
        release.countDown();
        cells.shutdown();
        assertEquals(0, writer.flushAndReport());
        assertEquals(5, reload());
    }

    @Test void templateFailuresRemainVisibleUntilRetrySucceeds() {
        var data = cells.loadDataByUuid(uuid, 1024);
        failTemplate = true;
        release.countDown();
        cells.markDirty(data, key, 9);
        assertFalse(cells.flushPendingDirty());
        assertTrue(cells.hasPendingChanges(uuid));
        assertEquals(9, reload());
        failTemplate = false;
        assertTrue(cells.flushPendingDirty());
        assertEquals(1, writer.flushAndReport());
        assertFalse(cells.hasPendingChanges(uuid));
        assertEquals(9, reload());
    }

    @Test void unresolvedRemovalMasksStoredQuantity() throws Exception {
        dirty.record(uuid, 1, 17, 'P');
        assertEquals(1, writer.flushAndReport());
        var data = cells.loadDataByUuid(uuid, 1024);
        cells.markDirty(data, key, 0);
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertEquals(0, reload());
        release.countDown();
        assertTrue(cells.flushPendingDirty());
        assertEquals(1, writer.flushAndReport());
        assertEquals(0, reload());
    }

    @Test void delayedTemplateCannotRepopulateDeletedCell() throws Exception {
        var data = cells.loadDataByUuid(uuid, 1024);
        cells.markDirty(data, key, 11);
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertTrue(cells.hasPendingChanges(uuid));
        assertEquals(11, reload());
        cells.delete(data);
        release.countDown();
        assertTrue(cells.flushPendingDirty());
        assertEquals(1, writer.flushAndReport());
        checkpoint.doCheckpoint();
        assertEquals(0, reload());
    }

    @Test void sameKeyReinsertedAfterDeleteWinsOverOldResolution() throws Exception {
        var data = cells.loadDataByUuid(uuid, 1024);
        cells.markDirty(data, key, 11);
        assertTrue(started.await(5, TimeUnit.SECONDS));
        cells.delete(uuid);
        cells.markDirty(data, key, 7);
        release.countDown();
        assertTrue(cells.flushPendingDirty());
        assertEquals(2, writer.flushAndReport());
        checkpoint.doCheckpoint();
        assertEquals(7, reload());
    }

    @Test void deleteCannotBeOvertakenByAnInFlightFilterSave() throws Exception {
        var data = new MEStorageCellFilterData();
        data.setUuid(uuid);
        data.setReversed(true);
        blockFilterWrite = true;
        filters.markDirty(data);
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertTrue(filters.hasPendingChanges(uuid));
        assertTrue(filters.loadDataByUuid(uuid).isReversed());
        filters.delete(uuid);
        assertFalse(filters.loadDataByUuid(uuid).isReversed());
        release.countDown();
        assertTrue(filters.flush());
        assertFalse(filters.loadDataByUuid(uuid).isReversed());
        filters.markDirty(data);
        assertTrue(filters.flush());
        assertTrue(filters.loadDataByUuid(uuid).isReversed());
    }

    @Test void newFilterAfterDeleteSurvivesDelayedCheckpoint() throws Exception {
        var data = new MEStorageCellFilterData();
        data.setUuid(uuid);
        data.setReversed(true);
        filters.markDirty(data);
        assertTrue(filters.flush());
        blockFilterWrite = true;
        cells.delete(uuid);
        filters.delete(uuid);
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertFalse(filters.loadDataByUuid(uuid).isReversed());
        data.setReversed(false);
        data.setFuzzy(true);
        filters.markDirty(data);
        assertTrue(filters.loadDataByUuid(uuid).isFuzzy());
        release.countDown();
        assertTrue(filters.flush());
        assertEquals(1, writer.flushAndReport());
        checkpoint.doCheckpoint();
        assertFalse(filters.loadDataByUuid(uuid).isReversed());
        assertTrue(filters.loadDataByUuid(uuid).isFuzzy());
    }
}
