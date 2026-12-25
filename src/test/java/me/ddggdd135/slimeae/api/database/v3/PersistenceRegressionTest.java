package me.ddggdd135.slimeae.api.database.v3;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;
import org.bukkit.configuration.MemoryConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 对应审查报告 1.23 的存档一致性回归：T1、D1、D2、D6。 */
class PersistenceRegressionTest {

    private static final class InMemoryDb implements ConnectionManager, AutoCloseable {
        private final String url = "jdbc:sqlite:file:ae_test_" + UUID.randomUUID() + "?mode=memory&cache=shared";
        private final Connection anchor;
        private volatile Thread reader;

        InMemoryDb() throws SQLException {
            anchor = DriverManager.getConnection(url);
            new SchemaManager(this).initSchema();
            try (Statement s = anchor.createStatement()) {
                s.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data_hash,crc32,created_at)"
                        + " VALUES (1,'STONE',0,0,1)");
            }
        }

        @Override public Connection getWriteConnection() throws SQLException {
            Connection c = DriverManager.getConnection(url);
            try (Statement s = c.createStatement()) {
                s.execute("PRAGMA foreign_keys=ON");
            }
            return c;
        }

        @Override public Connection getReadConnection() throws SQLException {
            reader = Thread.currentThread();
            return getWriteConnection();
        }
        @Override public boolean isMysql() { return false; }
        @Override public void shutdown() {}

        @Override public void close() throws SQLException { anchor.close(); }

        long scalar(String sql) throws SQLException {
            try (Statement s = anchor.createStatement(); ResultSet r = s.executeQuery(sql)) {
                assertTrue(r.next(), "missing query result");
                return r.getLong(1);
            }
        }

        long amount() throws SQLException {
            return scalar("SELECT COALESCE(SUM(amount),0) FROM ae_v3_cell_items WHERE tpl_id=1");
        }

        void checkpoint(SqliteWriteStrategy lock, int expectedRows) throws SQLException {
            assertEquals(expectedRows, scalar("SELECT COUNT(*) FROM ae_v3_journal WHERE applied=0"));
            new CheckpointTask(this, lock, new DDLProvider(false), new StorageConfig(new MemoryConfiguration()))
                    .doCheckpoint();
            assertEquals(0, scalar("SELECT COUNT(*) FROM ae_v3_journal WHERE applied=0"));
        }
    }

    /** T1：A 已摘取 10 但尚未入库时，B 记录 3 并完成保存；旧值不能后写覆盖新值。 */
    @Test
    void concurrentFlushesAreSerialized() throws Exception {
        try (InMemoryDb db = new InMemoryDb()) {
            GatedTracker tracker = new GatedTracker();
            SqliteWriteStrategy lock = new SqliteWriteStrategy();
            JournalWriter writer = new JournalWriter(lock, tracker, db);
            UUID cell = UUID.randomUUID();
            tracker.record(cell, 1L, 10, 'P', 1);
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<?> slow = executor.submit(writer::flush);
                assertTrue(tracker.drained.await(10, TimeUnit.SECONDS));
                tracker.record(cell, 1L, 3, 'P', 2);
                Future<?> fast = executor.submit(writer::flush);
                tracker.resume.countDown();
                slow.get(10, TimeUnit.SECONDS);
                fast.get(10, TimeUnit.SECONDS);
            } finally {
                tracker.resume.countDown();
                executor.shutdownNow();
            }
            db.checkpoint(lock, 2);
            assertEquals(3L, db.amount());
        }
    }

    private static final class GatedTracker extends DirtyTracker {
        private final AtomicBoolean first = new AtomicBoolean(true);
        final CountDownLatch drained = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);

        @Override public List<JournalRow> drainPhase1() {
            List<JournalRow> rows = super.drainPhase1();
            if (first.getAndSet(false)) {
                drained.countDown();
                try {
                    assertTrue(resume.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
            return rows;
        }
    }

    /** D2：整盘删除与随后的重新写入在同一批 checkpoint 中不能把新值删掉。 */
    @Test
    void deleteThenPutInSameCheckpointKeepsNewAmount() throws Exception {
        for (boolean split : new boolean[] {true, false}) {
            try (InMemoryDb db = new InMemoryDb()) {
                DirtyTracker tracker = new DirtyTracker();
                SqliteWriteStrategy lock = new SqliteWriteStrategy();
                JournalWriter writer = new JournalWriter(lock, tracker, db);
                UUID cell = UUID.randomUUID();
                tracker.record(cell, 1L, 10, 'P', 1);
                writer.flush();
                if (split) db.checkpoint(lock, 1);
                tracker.recordDeleteCell(cell);
                writer.flush();
                if (split) db.checkpoint(lock, 1);
                tracker.record(cell, 1L, 3, 'P', 2);
                writer.flush();
                db.checkpoint(lock, split ? 1 : 3);
                assertEquals(3L, db.amount(), "split=" + split);
            }
        }
    }

    /** D6：坏日志不得截断启动回放分页。 */
    @Test
    void corruptFirstJournalRowDoesNotTruncateReplay() throws Exception {
        try (InMemoryDb db = new InMemoryDb()) {
            String cell = UUID.randomUUID().toString();
            String sql = "INSERT INTO ae_v3_journal(cell_uuid,op,tpl_id,new_amount,crc32,timestamp)"
                    + " VALUES(?,'P',1,?,?,?)";
            try (PreparedStatement s = db.anchor.prepareStatement(sql)) {
                for (long i = 1; i <= 501; i++) {
                    s.setString(1, cell);
                    s.setLong(2, i);
                    int crc = CRC32Utils.computeJournal(cell, 'P', 1L, i);
                    s.setInt(3, i == 1 ? crc + 1 : crc);
                    s.setLong(4, i);
                    s.addBatch();
                }
                s.executeBatch();
            }
            SqliteWriteStrategy lock = new SqliteWriteStrategy();
            new CheckpointTask(db, lock, new DDLProvider(false), new StorageConfig(new MemoryConfiguration()))
                    .replayPendingJournal();
            assertEquals(501L, db.amount());
            assertEquals(0, db.scalar("SELECT COUNT(*) FROM ae_v3_journal WHERE applied=0"));
        }
    }

    /** D1：首次创建与后续读取必须派生同一 UUID，且新旧标识都能通过校验。 */
    @Test
    void firstBootAndReloadShareDerivedServerIdentity(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("server-uuid");
        GuguLibSupport.loadServerIdentity(file);
        UUID first = GuguLibSupport.getServerUUID();
        byte[] seed = Files.readAllBytes(file);
        assertEquals(UUID.nameUUIDFromBytes(seed), first);
        assertEquals(16, seed.length);
        GuguLibSupport.loadServerIdentity(file);
        assertEquals(first, GuguLibSupport.getServerUUID());

        java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(seed);
        UUID legacy = new UUID(buffer.getLong(), buffer.getLong());
        assertEquals(legacy, GuguLibSupport.getLegacyServerUUID());
        assertTrue(GuguLibSupport.isServerUUID(legacy));
        assertTrue(GuguLibSupport.isServerUUID(first));

        try (InMemoryDb db = new InMemoryDb()) {
            try (PreparedStatement s = db.anchor.prepareStatement(
                    "INSERT INTO ae_v3_cell_meta(cell_uuid,server_uuid,size,updated_at,created_at)"
                            + " VALUES(?,?,64,1,1)")) {
                s.setString(1, UUID.randomUUID().toString());
                s.setString(2, legacy.toString());
                s.executeUpdate();
            }
            DirtyTracker changes = new DirtyTracker();
            changes.record(UUID.randomUUID(), 1L, 4, 'P', 1);
            JournalWriter writer = new JournalWriter(new SqliteWriteStrategy(), changes, db);
            assertEquals(1, writer.flushRows(null));
            assertEquals(1, db.scalar("SELECT COUNT(*) FROM ae_v3_journal"));
        }
    }

    @Test
    void failedRestoreQueryDoesNotBlockWriterOrNextRead() throws Exception {
        try (InMemoryDb db = new InMemoryDb()) {
            CraftTaskPersistence persistence = new CraftTaskPersistence(db);
            try {
                var key = new CraftTaskPersistence.ControllerKey("world", 1, 2, 3);
                // 首次查询时故意还没有合成任务表，失败不能被解释为空结果。
                org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.ExecutionException.class,
                        () -> persistence.readSuspended(key).get(5, TimeUnit.SECONDS));
                persistence.initSchema();
                assertTrue(persistence.readSuspended(key).get(5, TimeUnit.SECONDS).isEmpty());
            } finally {
                persistence.shutdown();
            }
        }
    }

    @Test
    void restoreReadsOnlySuspendedRowsOffThreadAndDeletesOnlyTheReadVersion() throws Exception {
        try (InMemoryDb db = new InMemoryDb()) {
            CraftTaskPersistence persistence = new CraftTaskPersistence(db);
            try {
                persistence.initSchema();
                UUID id = UUID.randomUUID();
                var key = new CraftTaskPersistence.ControllerKey("world", 1, 2, 3);
                try (PreparedStatement insert = db.anchor.prepareStatement(
                        "INSERT INTO ae_v3_craft_tasks(task_id,controller_world,controller_x,controller_y,controller_z,"
                                + "recipe_data,task_count,steps_data,deps_data,completed_idx,storage_data,"
                                + "global_fail,cancel_fail,is_cancelling,is_suspended,created_at,suspended_at,"
                                + "player_uuid,submitted_at,state_version)"
                                + " VALUES(?,'world',1,2,3,?,1,'[]','{}','3,1','[]',0,0,0,?,?,1,NULL,0,17)")) {
                    for (int i = 0; i < 3; i++) {
                        insert.setString(1, i == 1 ? id.toString() : UUID.randomUUID().toString());
                        insert.setString(2, i == 2 ? "REFUND" : "{}");
                        insert.setInt(3, i == 0 ? 0 : 1);
                        insert.setInt(4, i);
                        insert.executeUpdate();
                    }
                }

                var rows = persistence.readSuspended(key).get(5, TimeUnit.SECONDS);
                assertNotSame(Thread.currentThread(), db.reader);
                assertEquals(2, rows.size());
                var first = rows.removeFirst();
                assertEquals(id, first.taskId);
                assertEquals(17, first.version);
                assertFalse(first.refund);
                assertEquals(java.util.Set.of(1, 3), first.completedIndices);
                assertTrue(first.steps.isEmpty());
                assertTrue(rows.getFirst().refund);
                assertTrue(rows.getFirst().storage.isEmpty());

                try (Statement st = db.anchor.createStatement()) {
                    st.executeUpdate("UPDATE ae_v3_craft_tasks SET state_version=18 WHERE task_id='" + id + "'");
                }
                persistence.deleteSuspended(id, first.version);
                persistence.deleteSuspended(rows.getFirst().taskId, 17);
                var remaining = persistence.readSuspended(key).get(5, TimeUnit.SECONDS);
                assertEquals(1, remaining.size());
                assertEquals(18, remaining.getFirst().version);
                assertEquals(id, remaining.getFirst().taskId);
                persistence.delete(id);
                assertTrue(persistence.readSuspended(key).get(5, TimeUnit.SECONDS).isEmpty());
                assertEquals(1, db.scalar("SELECT COUNT(*) FROM ae_v3_craft_tasks"));
            } finally {
                persistence.shutdown();
            }
        }
    }

    /** 区块卸载/重启后 state_version 必须从数据库最大值续接，否则挂起写入会静默失败并吞掉材料。 */
    @Test
    void craftTaskStateVersionContinuesAfterRestart() throws Exception {
        try (InMemoryDb db = new InMemoryDb()) {
            CraftTaskPersistence first = new CraftTaskPersistence(db);
            first.initSchema();
            try (PreparedStatement s = db.anchor.prepareStatement(
                    "INSERT INTO ae_v3_craft_tasks(task_id,controller_world,controller_x,controller_y,controller_z,"
                            + "recipe_data,task_count,steps_data,deps_data,completed_idx,storage_data,"
                            + "global_fail,cancel_fail,is_cancelling,is_suspended,created_at,suspended_at,"
                            + "player_uuid,submitted_at,state_version)"
                            + " VALUES('t1','world',0,0,0,X'00',1,X'00',X'00','',X'00',0,0,0,1,1,1,NULL,0,5000)")) {
                s.executeUpdate();
            }
            first.shutdown();

            CraftTaskPersistence restarted = new CraftTaskPersistence(db);
            restarted.initSchema();
            java.lang.reflect.Field field = CraftTaskPersistence.class.getDeclaredField("persistenceVersion");
            field.setAccessible(true);
            long version = ((java.util.concurrent.atomic.AtomicLong) field.get(restarted)).get();
            assertTrue(version >= 5000, "state_version must resume from DB max, got " + version);
            restarted.shutdown();
        }
    }

    /** 网络交换机放置者需跨重启保留，并在方块被破坏后清除。 */
    @Test
    void switchOwnerRegistryPersistsAndClears() throws Exception {
        try (InMemoryDb db = new InMemoryDb()) {
            org.bukkit.World world = (org.bukkit.World) java.lang.reflect.Proxy.newProxyInstance(
                    org.bukkit.World.class.getClassLoader(),
                    new Class<?>[] {org.bukkit.World.class},
                    (proxy, method, args) -> "getName".equals(method.getName()) ? "world" : null);
            org.bukkit.Location loc = new org.bukkit.Location(world, 12, 64, -8);
            UUID owner = UUID.randomUUID();
            SwitchOwnerRegistry first = new SwitchOwnerRegistry(db);
            first.init();
            first.record(loc, owner);
            assertEquals(owner, first.getOwner(loc));
            first.shutdown();

            SwitchOwnerRegistry reloaded = new SwitchOwnerRegistry(db);
            reloaded.init();
            assertEquals(owner, reloaded.getOwner(loc));
            reloaded.remove(loc);
            assertNull(reloaded.getOwner(loc));
            reloaded.shutdown();
        }
    }
}
