package me.ddggdd135.slimeae.api.database.v3;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;
import me.ddggdd135.slimeae.utils.SerializeUtils;
import org.bukkit.Material;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

/** 使用真实 SQLite、模板预取与桥接缓存，仅替代依赖 Bukkit 服务端的 ItemStack 反序列化。 */
class CellLoadBatchTest implements ConnectionManager {
    private final String url = "jdbc:sqlite:file:batch_" + UUID.randomUUID() + "?mode=memory&cache=shared";
    private final UUID uuid = UUID.randomUUID();
    private final DirtyTracker dirty = new DirtyTracker();
    private final ItemKeyTplIdBridge bridge = new ItemKeyTplIdBridge(new ItemTemplateRegistry(this, new DDLProvider(false)));
    private final V3StorageCellController cells = new V3StorageCellController(this, bridge, dirty);
    private Connection anchor;
    private Connection lastRead;
    private int reads;
    private MockedStatic<SerializeUtils> decoder;

    @BeforeEach void setup() throws SQLException {
        anchor = getWriteConnection();
        new SchemaManager(this).initSchema();
        decoder = mockStatic(SerializeUtils.class);
        decoder.when(() -> SerializeUtils.string2Object(anyString(), any()))
                .thenAnswer(call -> new TestItem(Integer.parseInt(call.getArgument(0, String.class))));
    }

    private static final class TestItem extends ItemStack {
        private final int id;

        TestItem(int id) {
            super(Material.STONE);
            this.id = id;
        }

        @Override public ItemStack asOne() { return this; }
        @Override public int hashCode() { return id; }
        @Override public boolean isSimilar(ItemStack other) { return other instanceof TestItem item && item.id == id; }
    }

    @AfterEach void cleanup() throws SQLException {
        if (decoder != null) decoder.close();
        cells.shutdown();
        anchor.close();
    }

    @Override public Connection getWriteConnection() throws SQLException { return DriverManager.getConnection(url); }
    @Override public Connection getReadConnection() throws SQLException {
        if (lastRead != null) assertTrue(lastRead.isClosed(), "预取模板时应已释放上一次查询连接");
        reads++;
        lastRead = DriverManager.getConnection(url);
        return lastRead;
    }
    @Override public boolean isMysql() { return false; }
    @Override public void shutdown() {}

    private void insertCustomRows(int count) throws SQLException {
        try (var st = anchor.createStatement()) {
            st.executeUpdate("WITH RECURSIVE ids(n) AS (VALUES (1) UNION ALL SELECT n+1 FROM ids WHERE n < " + count + ")"
                    + " INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data,item_data_hash,crc32,created_at)"
                    + " SELECT n,'CUSTOM',n,n,0,1 FROM ids");
            st.executeUpdate("INSERT INTO ae_v3_cell_items(cell_uuid,tpl_id,amount,crc32,updated_at)"
                    + " SELECT '" + uuid + "',tpl_id,tpl_id,0,1 FROM ae_v3_item_templates");
        }
    }

    @Test void largeCellUsesBoundedBatchesAndPublishesOnlyAtTheEnd() throws SQLException {
        int count = 2049;
        insertCustomRows(count);
        var load = cells.beginLoad(uuid, 10_000_000);
        assertEquals(1, reads);
        assertTrue(lastRead.isClosed());
        assertEquals(count, load.totalRows());
        assertFalse(load.advance(128, 0));
        assertEquals(1, load.processedRows(), "时间预算耗尽时仍应推进一行");
        while (load.processedRows() < count) {
            assertTrue(lastRead.isClosed());
            assertThrows(IllegalStateException.class, load::result);
            int next = Math.min(count, load.processedRows() + 128);
            assertEquals(next == count, load.advance(128, Long.MAX_VALUE));
            assertEquals(next, load.processedRows());
        }
        assertTrue(load.advance(1, 0));
        assertTrue(lastRead.isClosed());
        assertTrue(reads <= 20, "模板必须批量预取，实际查询次数为 " + reads);
        var data = load.result();
        assertEquals(uuid, data.getUuid());
        assertEquals(count, data.getStorage().size());
        assertEquals((long) count * (count + 1) / 2, data.getStored());
        assertEquals((long) count, data.getStorage().getKey(bridge.resolveKey(count)));
        assertFalse(cells.hasPendingChanges(uuid));
    }

    @Test void equalItemsInDifferentCellsKeepTheirOriginalRowsAfterBridgeEviction(@TempDir Path dir) throws Exception {
        GuguLibSupport.loadServerIdentity(dir.resolve("server-uuid"));
        var strategy = new SqliteWriteStrategy();
        var writer = new JournalWriter(strategy, dirty, this);
        var ddl = new DDLProvider(false);
        var checkpoint = new CheckpointTask(this, strategy, ddl, new StorageConfig(new MemoryConfiguration()));
        var other = UUID.randomUUID();
        insertCustomRows(2);
        try (var st = anchor.createStatement()) {
            st.executeUpdate("UPDATE ae_v3_cell_items SET cell_uuid='" + other + "' WHERE tpl_id=2");
            st.executeUpdate("UPDATE ae_v3_item_templates SET item_data='1' WHERE tpl_id=2");
        }
        var first = cells.loadDataByUuid(uuid, 1024);
        var second = cells.loadDataByUuid(other, 1024);
        var key = bridge.resolveKey(2);
        assertEquals(2L, bridge.getCachedTplId(key));
        cells.markDirty(first, key, 9);
        assertEquals(9, cells.loadDataByUuid(uuid, 1024).getStored());
        bridge.clear();
        cells.markDirtyAll(second);
        assertEquals(2, dirty.pendingSnapshot(other).get(2L).newAmount());
        assertEquals(2, writer.flushAndReport());
        checkpoint.doCheckpoint();
        assertPersistedRows(other, 9, 2);

        cells.markDirtyBatch(first, List.of(Map.entry(key, 0L)));
        assertEquals(0, cells.loadDataByUuid(uuid, 1024).getStored());
        assertNull(first.getTemplateRef(key));
        assertEquals(2, cells.loadDataByUuid(other, 1024).getStored());
        assertEquals(1, dirty.pendingSnapshot(uuid).size());
        assertEquals('R', dirty.pendingSnapshot(uuid).get(1L).op());
        assertEquals(1, writer.flushAndReport());
        checkpoint.doCheckpoint();
        assertPersistedRows(other, 0, 2);
    }

    private void assertPersistedRows(UUID other, long expectedFirst, long expectedSecond) throws SQLException {
        try (var st = anchor.createStatement(); var rs = st.executeQuery(
                "SELECT COUNT(*) FROM ae_v3_journal WHERE applied=0")) {
            assertTrue(rs.next());
            assertEquals(0, rs.getInt(1));
        }
        var freshBridge = new ItemKeyTplIdBridge(new ItemTemplateRegistry(this, new DDLProvider(false)));
        var fresh = new V3StorageCellController(this, freshBridge, new DirtyTracker());
        try {
            var left = fresh.loadDataByUuid(uuid, 1024);
            var right = fresh.loadDataByUuid(other, 1024);
            assertEquals(expectedFirst, left.getStored());
            assertEquals(expectedSecond, right.getStored());
            var key = freshBridge.resolveKey(2);
            if (expectedFirst > 0) assertEquals(1L, left.getTemplateRef(key).id());
            else assertTrue(left.getStorage().isEmpty());
            assertEquals(2L, right.getTemplateRef(key).id());
        } finally {
            fresh.shutdown();
        }
    }

    @Test void batchBoundariesDoNotMixNewRowsWithTheInitialSnapshot() throws SQLException {
        insertCustomRows(3);
        dirty.record(uuid, 1, 8, 'P');
        dirty.record(uuid, 2, 0, 'R');
        var load = cells.beginLoad(uuid, 1024);
        assertEquals(2, load.totalRows());
        assertFalse(load.advance(1, Long.MAX_VALUE));
        try (var st = anchor.createStatement()) {
            st.executeUpdate("UPDATE ae_v3_cell_items SET amount=12 WHERE tpl_id=3");
        }
        dirty.record(uuid, 1, 9, 'P');
        assertTrue(load.advance(1, Long.MAX_VALUE));
        assertEquals(11, load.result().getStored());
        assertEquals(21, cells.loadDataByUuid(uuid, 1024).getStored());
    }

    @Test void failedLaterBatchCannotBeResumedButARepairedCellCanReload() throws SQLException {
        insertCustomRows(3);
        var load = cells.beginLoad(uuid, 1024);
        assertFalse(load.advance(1, Long.MAX_VALUE));
        try (var st = anchor.createStatement()) {
            st.executeUpdate("UPDATE ae_v3_item_templates SET item_data=''");
            var failure = assertThrows(V3StorageCellController.UnresolvableTemplateException.class,
                    () -> load.advance(2, Long.MAX_VALUE));
            assertEquals("CUSTOM 模板数据为空", failure.getReason());
            assertEquals(1, load.processedRows());
            assertThrows(IllegalStateException.class, load::result);
            assertThrows(IllegalStateException.class, () -> load.advance(2, Long.MAX_VALUE));
            assertFalse(cells.hasPendingChanges(uuid));
            st.executeUpdate("UPDATE ae_v3_item_templates SET item_data=tpl_id");
        }
        assertEquals(6, cells.loadDataByUuid(uuid, 1024).getStored());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE ae_v3_item_templates SET item_data='9'",
            "UPDATE ae_v3_cell_items SET amount=-1",
            "UPDATE ae_v3_cell_items SET amount=9223372036854775807"
    })
    void duplicateItemKeysAndInvalidAmountsCannotBecomeWritableInventory(String damage) throws SQLException {
        insertCustomRows(2);
        try (var st = anchor.createStatement()) {
            st.executeUpdate(damage);
        }
        var load = cells.beginLoad(uuid, 1024);
        assertThrows(V3StorageCellController.UnresolvableTemplateException.class,
                () -> load.advance(2, Long.MAX_VALUE));
        assertThrows(IllegalStateException.class, load::result);
        assertFalse(cells.hasPendingChanges(uuid));
        assertEquals(2, cells.countCustomTemplates(uuid.toString()));

        try (var st = anchor.createStatement()) {
            st.executeUpdate("UPDATE ae_v3_cell_items SET amount=tpl_id");
            st.executeUpdate("UPDATE ae_v3_item_templates SET item_data=tpl_id");
        }
        var repaired = cells.loadDataByUuid(uuid, 1024);
        assertEquals(3, repaired.getStored());
        assertEquals(1L, repaired.getStorage().get(new TestItem(1)));
        assertEquals(2L, repaired.getStorage().get(new TestItem(2)));
    }
}
