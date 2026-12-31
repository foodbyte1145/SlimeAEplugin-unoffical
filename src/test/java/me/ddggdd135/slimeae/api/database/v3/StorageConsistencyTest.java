package me.ddggdd135.slimeae.api.database.v3;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;

import java.io.IOException;
import java.io.StreamCorruptedException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import me.ddggdd135.slimeae.api.MEStorageCellFilterData;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;
import me.ddggdd135.slimeae.utils.SerializeUtils;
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
    private volatile boolean failWrite;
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
        if (failWrite) throw new SQLException("test write unavailable");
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

    @Test void emptyCustomTemplateIsDiagnosedFromTheCachedRecord() throws SQLException {
        try (Statement st = anchor.createStatement()) {
            st.executeUpdate("UPDATE ae_v3_item_templates SET item_id='CUSTOM',item_data='' WHERE tpl_id=1");
            st.executeUpdate("INSERT INTO ae_v3_cell_items(cell_uuid,tpl_id,amount,crc32,updated_at)"
                    + " VALUES ('" + uuid + "',1,7,0,1)");
        }
        var bridge = new ItemKeyTplIdBridge(new ItemTemplateRegistry(this, ddl));
        var reader = new V3StorageCellController(this, bridge, dirty);
        try {
            var failure = assertThrows(V3StorageCellController.UnresolvableTemplateException.class,
                    () -> reader.loadDataByUuid(uuid, 1024));
            assertEquals("CUSTOM 模板数据为空", failure.getReason());
            failRead = true;
            assertEquals(failure.getReason(), bridge.describeUnresolved(1));
        } finally {
            failRead = false;
            reader.shutdown();
        }
    }

    @Test void corruptCustomTemplateLogsOriginalFailureOnceAndPreservesInventory() throws SQLException {
        // Base64 合法，但解码后的四个字节不是 Java 对象流头。
        try (Statement st = anchor.createStatement()) {
            st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data,item_data_hash,crc32,created_at)"
                    + " VALUES (42,'CUSTOM','AQIDBA==',0,0,1)");
            st.executeUpdate("INSERT INTO ae_v3_cell_items(cell_uuid,tpl_id,amount,crc32,updated_at)"
                    + " VALUES ('" + uuid + "',42,7,0,1)");
        }
        var bridge = new ItemKeyTplIdBridge(new ItemTemplateRegistry(this, ddl));
        var reader = new V3StorageCellController(this, bridge, dirty);
        var records = new ArrayList<LogRecord>();
        var logger = Logger.getLogger("SlimeAE-Templates");
        var handler = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        logger.addHandler(handler);
        try {
            for (int attempt = 0; attempt < 2; attempt++) {
                var failure = assertThrows(V3StorageCellController.UnresolvableTemplateException.class,
                        () -> reader.loadDataByUuid(uuid, 1024));
                assertEquals(uuid, failure.getCellUuid());
                assertEquals(42, failure.getTplId());
                assertEquals("CUSTOM 模板无法还原物品", failure.getReason());
            }
            assertEquals(1, records.size());
            var record = records.getFirst();
            assertTrue(record.getMessage().contains("tpl_id=42"));
            assertFalse(record.getMessage().contains("AQIDBA=="));
            var cause = assertInstanceOf(StreamCorruptedException.class, record.getThrown());
            assertTrue(cause.getStackTrace().length > 0);
            assertFalse(reader.hasPendingChanges(uuid));
            assertEquals(0, writer.flushAndReport());
            checkpoint.doCheckpoint();
            try (Statement st = anchor.createStatement();
                    var rs = st.executeQuery("SELECT amount FROM ae_v3_cell_items WHERE cell_uuid='"
                            + uuid + "' AND tpl_id=42")) {
                assertTrue(rs.next());
                assertEquals(7, rs.getLong(1));
            }
        } finally {
            logger.removeHandler(handler);
            reader.shutdown();
        }
    }

    @Test void failedRegistrationLeavesNoTemplateOrCachedIdAndCanRetry() throws SQLException {
        var bridge = new ItemKeyTplIdBridge(new ItemTemplateRegistry(this, ddl));
        ItemStack item = key.getItemStack();
        var cause = new UncheckedIOException(new IOException("serialization failed"));
        try (var serializer = mockStatic(SerializeUtils.class); Statement st = anchor.createStatement()) {
            serializer.when(() -> SerializeUtils.object2StringFull(item))
                    .thenThrow(cause).thenReturn(null, "", "  ", "restored");
            assertSame(cause, assertThrows(UncheckedIOException.class, () -> bridge.getOrResolve(key)));
            for (int i = 0; i < 3; i++) {
                assertThrows(IllegalStateException.class, () -> bridge.getOrResolve(key, item));
            }
            assertNull(bridge.getCachedTplId(key));
            try (var rs = st.executeQuery("SELECT COUNT(*) FROM ae_v3_item_templates WHERE item_id='CUSTOM'")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
            long id = bridge.getOrResolve(key);
            assertEquals(id, bridge.getCachedTplId(key));
            try (var rs = st.executeQuery("SELECT item_data FROM ae_v3_item_templates WHERE tpl_id=" + id)) {
                assertTrue(rs.next());
                assertEquals("restored", rs.getString(1));
            }
        }
    }

    @Test void fullSerializationPropagatesTheOriginalIoFailure() {
        var error = assertThrows(UncheckedIOException.class, () -> SerializeUtils.object2StringFull(new Object()));
        assertInstanceOf(java.io.NotSerializableException.class, error.getCause());
    }

    @Test void registrationRejectsStaleMatchingHashUntilTemplateIsRepaired() throws SQLException {
        var registry = new ItemTemplateRegistry(this, ddl);
        var stack = new ItemStack(Material.STONE, 32);
        long hash = ItemTemplateRegistry.computeItemDataHash("CUSTOM", "stack-1");
        try (var serializer = mockStatic(SerializeUtils.class); var st = anchor.createStatement()) {
            serializer.when(() -> SerializeUtils.object2StringFull(any(ItemStack.class)))
                    .thenAnswer(call -> "stack-" + call.getArgument(0, ItemStack.class).getAmount());
            st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data,item_data_hash,crc32,created_at)"
                    + " VALUES (2,'CUSTOM',''," + hash + ",0,1)");
            var error = assertThrows(IllegalStateException.class, () -> registry.getOrRegister(stack));
            assertTrue(error.getMessage().contains("tpl_id=2"));
            assertEquals(32, stack.getAmount(), "模板归一化不得修改调用方的物品");
            st.executeUpdate("UPDATE ae_v3_item_templates SET item_data='stack-1' WHERE tpl_id=2");
            assertEquals(2L, registry.getOrRegister(stack));
            assertEquals(2L, registry.getOrRegister(key.getItemStack()));
        }
    }

    @Test void brokenV2TemplatePreservesSourceAndRetryCombinesNormalizedRows() throws SQLException {
        var migration = new MigrationV2ToV3(this, new ItemTemplateRegistry(this, ddl), ddl);
        try (var serializer = mockStatic(SerializeUtils.class); var st = anchor.createStatement()) {
            st.executeUpdate("CREATE TABLE ae_storagecell_data(uuid TEXT,item_hash INTEGER,item_base64 TEXT,amount INTEGER)");
            st.executeUpdate("INSERT INTO ae_storagecell_data VALUES ('" + uuid + "',1,'one',7),('"
                    + uuid + "',2,'many',5)");
            serializer.when(() -> SerializeUtils.string2Object(eq("one"), any())).thenReturn(key.getItemStack());
            serializer.when(() -> SerializeUtils.object2StringFull(any(ItemStack.class)))
                    .thenAnswer(call -> "stack-" + call.getArgument(0, ItemStack.class).getAmount());
            assertThrows(IllegalStateException.class, migration::migrate);
            assertTrue(migration.needsMigration());
            try (var rs = st.executeQuery("SELECT (SELECT COUNT(*) FROM ae_v3_cell_items),SUM(amount) FROM ae_storagecell_data")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
                assertEquals(12, rs.getLong(2));
            }
            serializer.when(() -> SerializeUtils.string2Object(eq("many"), any())).thenReturn(new ItemStack(Material.STONE, 32));
            migration.migrate();
            assertFalse(migration.needsMigration());
            try (var rs = st.executeQuery("SELECT amount,stored,item_data FROM ae_v3_cell_meta"
                    + " JOIN ae_v3_cell_items USING(cell_uuid) JOIN ae_v3_item_templates USING(tpl_id)")) {
                assertTrue(rs.next());
                assertEquals(12, rs.getLong(1));
                assertEquals(12, rs.getLong(2));
                assertEquals("stack-1", rs.getString(3));
                assertFalse(rs.next());
            }
        }
    }

    @Test void mysqlTextGuardUsesBytesAndDoesNotLimitSqlite() throws SQLException {
        assertFalse(ItemTemplateRegistry.exceedsMysqlText("a".repeat(65535)));
        assertFalse(ItemTemplateRegistry.exceedsMysqlText("中".repeat(21845)));
        assertTrue(ItemTemplateRegistry.exceedsMysqlText("中".repeat(21846)));
        String large = "a".repeat(65536);
        assertTrue(ItemTemplateRegistry.exceedsMysqlText(large));
        var items = new com.google.gson.JsonArray();
        items.add(large);
        assertThrows(IllegalStateException.class, () -> V3FilterController.encodeFilterJson(items, false, false, true));
        assertTrue(V3FilterController.encodeFilterJson(items, false, false, false).contains(large));
        var registry = new ItemTemplateRegistry(this, ddl);
        try (var serializer = mockStatic(SerializeUtils.class); Statement st = anchor.createStatement()) {
            serializer.when(() -> SerializeUtils.object2StringFull(key.getItemStack())).thenReturn(large);
            long id = registry.getOrRegister(key.getItemStack());
            try (var rs = st.executeQuery("SELECT length(item_data) FROM ae_v3_item_templates WHERE tpl_id=" + id)) {
                assertTrue(rs.next());
                assertEquals(large.length(), rs.getInt(1));
            }
        }
    }

    @Test void correctedOrNewlyCreatedTemplateIsVisibleWithoutManualInvalidation() throws SQLException {
        var registry = new ItemTemplateRegistry(this, ddl);
        var bridge = new ItemKeyTplIdBridge(registry);
        try (Statement st = anchor.createStatement()) {
            assertNull(bridge.resolveKey(3));
            st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data,item_data_hash,crc32,created_at)"
                    + " VALUES (3,'CUSTOM','',3,0,1)");
            assertNull(bridge.resolveKey(3));
            assertEquals("CUSTOM 模板数据为空", bridge.describeUnresolved(3));
            assertNull(registry.getTemplate(3));
            st.executeUpdate("UPDATE ae_v3_item_templates SET item_data='restored' WHERE tpl_id=3");
            try (var decoder = mockStatic(SerializeUtils.class)) {
                decoder.when(() -> SerializeUtils.string2Object(eq("restored"), any()))
                        .thenReturn(key.getItemStack());
                var recovered = bridge.resolveKey(3);
                assertNotNull(recovered);
                assertEquals(3L, bridge.getCachedTplId(recovered));
                failRead = true;
                assertSame(recovered, bridge.resolveKey(3));
            }
        } finally {
            failRead = false;
        }
    }

    @Test void unexpectedTemplateFailureRetainsItsIdAndCanBeRetried() throws SQLException {
        try (Statement st = anchor.createStatement()) {
            st.executeUpdate("INSERT INTO ae_v3_cell_items(cell_uuid,tpl_id,amount,crc32,updated_at)"
                    + " VALUES ('" + uuid + "',1,7,0,1)");
        }
        var cause = new NoClassDefFoundError("missing addon");
        var bridge = new ItemKeyTplIdBridge(new ItemTemplateRegistry(this, ddl)) {
            private boolean first = true;

            @Override public ItemKey resolveKey(long tplId) {
                if (!first) return key;
                first = false;
                throw cause;
            }
        };
        var reader = new V3StorageCellController(this, bridge, dirty);
        try {
            var failure = assertThrows(V3StorageCellController.TemplateReadException.class,
                    () -> reader.loadDataByUuid(uuid, 1024));
            assertEquals(1, failure.getTplId());
            assertTrue(failure.getMessage().contains(uuid.toString()));
            assertSame(cause, failure.getCause());
            assertFalse(reader.hasPendingChanges(uuid));
            assertEquals(7, reader.loadDataByUuid(uuid, 1024).getStored());
        } finally {
            reader.shutdown();
        }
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
        // 从未绑定模板的实例发起删除，模拟该行刚在其他批次落盘。
        var data = cells.loadDataByUuid(uuid, 1024);
        dirty.record(uuid, 1, 17, 'P');
        assertEquals(1, writer.flushAndReport());
        cells.markDirty(data, key, 0);
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertEquals(0, reload());
        release.countDown();
        assertTrue(cells.flushPendingDirty());
        assertEquals(1, writer.flushAndReport());
        assertEquals(0, reload());
    }

    @Test void pendingRegistrationBindsBothTheActiveCellAndItsReloadedSnapshot() throws Exception {
        var data = cells.loadDataByUuid(uuid, 1024);
        cells.markDirty(data, key, 11);
        assertTrue(started.await(5, TimeUnit.SECONDS));
        var reloaded = cells.loadDataByUuid(uuid, 1024);
        assertEquals(11, reloaded.getStored());
        release.countDown();
        assertTrue(cells.flushPendingDirty());
        failTemplate = true;
        cells.markDirty(data, key, 7);
        assertTrue(cells.flushPendingDirty());
        cells.markDirty(reloaded, key, 5);
        assertTrue(cells.flushPendingDirty());
        assertEquals(1, writer.flushAndReport());
        assertEquals(5, reload());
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

    @Test void v2FilterFailureRollsBackTheCellAndCanRetry() throws SQLException {
        var migration = new MigrationV2ToV3(this, new ItemTemplateRegistry(this, ddl), ddl);
        try (var serializer = mockStatic(SerializeUtils.class); var st = anchor.createStatement()) {
            st.executeUpdate("CREATE TABLE ae_storagecell_data(uuid TEXT,item_hash INTEGER,item_base64 TEXT,amount INTEGER)");
            st.executeUpdate("INSERT INTO ae_storagecell_data VALUES ('" + uuid + "',1,'one',7)");
            st.executeUpdate("CREATE TABLE ae_storagecell_filter_data(uuid TEXT,field_name TEXT,data TEXT)");
            st.executeUpdate("INSERT INTO ae_storagecell_filter_data VALUES ('" + uuid + "','reversed','true')");
            serializer.when(() -> SerializeUtils.string2Object(eq("one"), any())).thenReturn(key.getItemStack());
            serializer.when(() -> SerializeUtils.object2StringFull(any(ItemStack.class))).thenReturn("stone");
            st.executeUpdate("CREATE TRIGGER failFilter BEFORE UPDATE OF filter_json ON ae_v3_cell_meta "
                    + "BEGIN SELECT RAISE(ABORT,'test filter failure'); END");
            assertThrows(IllegalStateException.class, migration::migrate);
            assertTrue(migration.needsMigration());
            try (var rs = st.executeQuery("SELECT COUNT(*) FROM ae_v3_cell_items")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
            st.executeUpdate("DROP TRIGGER failFilter");
            migration.migrate();
            assertTrue(filters.loadDataByUuid(uuid).isReversed());
            try (var rs = st.executeQuery("SELECT amount,stored FROM ae_v3_cell_items JOIN ae_v3_cell_meta USING(cell_uuid)")) {
                assertTrue(rs.next());
                assertEquals(7, rs.getLong(1));
                assertEquals(7, rs.getLong(2));
            }
        }
    }

    @Test void malformedFilterJsonCannotSilentlyChangeTheFilterMode() throws SQLException {
        try (var st = anchor.createStatement();
                var update = anchor.prepareStatement("UPDATE ae_v3_cell_meta SET filter_json=?")) {
            st.executeUpdate("INSERT INTO ae_v3_cell_meta(cell_uuid,server_uuid,size,stored,schema_ver,updated_at,created_at)"
                    + " VALUES ('" + uuid + "','srv',1024,1,3,1,1)");
            for (String invalid : new String[] {
                    "{\"filters\":[],\"reversed\":tr", "{\"other\":[]}", "{\"filters\":[null]}",
                    "{\"filters\":[4]}", "{\"filters\":[],\"fuzzy\":\"true\"}"}) {
                update.setString(1, invalid);
                update.executeUpdate();
                assertThrows(IllegalStateException.class, () -> filters.loadDataByUuid(uuid), invalid);
                assertFalse(filters.hasPendingChanges(uuid));
            }
            update.setString(1, "{\"reversed\": true, \"filters\": []}");
            update.executeUpdate();
            var repaired = filters.loadDataByUuid(uuid);
            assertTrue(repaired.isReversed());
            assertFalse(repaired.isFuzzy());
        }
    }

    @Test void brokenFilterReadFailsUntilTheRecordIsCorrected() throws SQLException {
        try (Statement st = anchor.createStatement()) {
            st.executeUpdate("INSERT INTO ae_v3_cell_meta(cell_uuid,server_uuid,size,stored,filter_json,schema_ver,updated_at,created_at)"
                    + " VALUES ('" + uuid + "','srv',1024,1,'{\"filters\":[\"AQIDBA==\"],\"reversed\":true}',3,1,1)");
            var failure = assertThrows(IllegalStateException.class, () -> filters.loadDataByUuid(uuid));
            assertInstanceOf(StreamCorruptedException.class, failure.getCause());
            assertFalse(filters.hasPendingChanges(uuid));
            st.executeUpdate("UPDATE ae_v3_cell_meta SET filter_json='{\"filters\":[],\"reversed\":true}'");
            assertTrue(filters.loadDataByUuid(uuid).isReversed());
        }
    }

    @Test void failedFilterSerializationCannotOverwriteAnExistingFilter() {
        var data = new MEStorageCellFilterData();
        data.setUuid(uuid);
        data.setReversed(true);
        filters.markDirty(data);
        assertTrue(filters.flush());
        data.setReversed(false);
        data.getFilters().add(key);
        try (var serializer = mockStatic(SerializeUtils.class)) {
            serializer.when(() -> SerializeUtils.object2StringFull(key.getItemStack())).thenReturn("");
            assertThrows(IllegalStateException.class, () -> filters.ensureMeta(uuid.toString(), "srv", 1024, data));
        }
        assertTrue(filters.loadDataByUuid(uuid).isReversed());
    }

    @Test void failedFilterSaveRetainsItsSnapshotForRetry() throws SQLException {
        var data = new MEStorageCellFilterData();
        data.setUuid(uuid);
        data.setReversed(true);
        filters.markDirty(data);
        assertTrue(filters.flush());
        data.setReversed(false);
        data.setFuzzy(true);
        failWrite = true;
        try {
            filters.markDirty(data);
            assertFalse(filters.flush());
            assertTrue(filters.hasPendingChanges(uuid));
            assertTrue(filters.loadDataByUuid(uuid).isFuzzy());
            try (var st = anchor.createStatement(); var rs = st.executeQuery("SELECT filter_json FROM ae_v3_cell_meta")) {
                assertTrue(rs.next());
                assertTrue(rs.getString(1).contains("\"reversed\":true"));
            }
        } finally {
            failWrite = false;
        }
        assertTrue(filters.flush());
        assertFalse(filters.hasPendingChanges(uuid));
        assertTrue(filters.loadDataByUuid(uuid).isFuzzy());
        assertFalse(filters.loadDataByUuid(uuid).isReversed());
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
