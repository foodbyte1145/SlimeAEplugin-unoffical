package me.ddggdd135.slimeae.api.database.v3;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import me.ddggdd135.slimeae.api.database.v3.CraftTaskPersistence.ControllerKey;
import me.ddggdd135.slimeae.api.database.v3.CraftTaskPersistence.Suspension;
import me.ddggdd135.slimeae.api.database.v3.CraftTaskPersistence.TaskSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CraftTaskSuspensionTest {
    private static final ControllerKey KEY = new ControllerKey("world", 4, 5, 6);
    private static final ControllerKey OTHER = new ControllerKey("world", 9, 5, 6);

    @TempDir Path temp;

    private static TaskSnapshot snapshot(UUID id, long count) {
        return new TaskSnapshot(id, KEY, "{}".getBytes(StandardCharsets.UTF_8), count,
                "[]".getBytes(StandardCharsets.UTF_8), "{}".getBytes(StandardCharsets.UTF_8),
                "", "[{\"amount\":42}]".getBytes(StandardCharsets.UTF_8), 0, 0, 0, 1, null, 0);
    }

    private static final class Db implements ConnectionManager, AutoCloseable {
        final String url = "jdbc:sqlite:file:craft_test_" + UUID.randomUUID() + "?mode=memory&cache=shared";
        final Connection anchor = DriverManager.getConnection(url);
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        volatile boolean gate;
        volatile boolean offline;
        volatile Thread writer;

        Db() throws SQLException {}

        @Override public Connection getWriteConnection() throws SQLException {
            writer = Thread.currentThread();
            if (gate) {
                started.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new SQLException("Timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SQLException(e);
                }
            }
            if (offline) throw new SQLException("Injected craft write failure");
            return DriverManager.getConnection(url);
        }

        @Override public Connection getReadConnection() throws SQLException { return DriverManager.getConnection(url); }
        @Override public boolean isMysql() { return false; }
        @Override public void shutdown() {}
        @Override public void close() throws SQLException { anchor.close(); }
    }

    private CraftTaskPersistence start(Db db) {
        var p = new CraftTaskPersistence(db, temp);
        p.initSchema();
        return p;
    }

    @Test
    void blockedWriterDoesNotBlockSuspensionAndRestoreWaitsForAllPriorWrites() throws Exception {
        try (Db db = new Db()) {
            var p = start(db);
            try {
                db.gate = true;
                assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
                    assertTrue(p.enqueueSuspension(snapshot(UUID.randomUUID(), 1)));
                    assertTrue(db.started.await(2, TimeUnit.SECONDS));
                    assertNotSame(Thread.currentThread(), db.writer);
                    for (int i = 2; i <= 32; i++) assertTrue(p.enqueueSuspension(snapshot(UUID.randomUUID(), i)));
                });
                var restore = p.readSuspended(KEY);
                assertFalse(restore.isDone());
                db.release.countDown();
                assertEquals(32, restore.get(5, TimeUnit.SECONDS).size());
            } finally {
                db.release.countDown();
                p.shutdown();
            }
            assertFalse(p.enqueueSuspension(snapshot(UUID.randomUUID(), 99)));
        }
    }

    @Test
    void failedWriteBlocksOnlyItsControllerAndRetriesWithoutDuplicateRows() throws Exception {
        try (Db db = new Db()) {
            var p = start(db);
            UUID id = UUID.randomUUID();
            try {
                db.offline = true;
                assertTrue(p.enqueueSuspension(snapshot(id, 1)));
                assertThrows(ExecutionException.class, () -> p.readSuspended(KEY).get(5, TimeUnit.SECONDS));
                assertTrue(p.readSuspended(OTHER).get(5, TimeUnit.SECONDS).isEmpty());
                db.offline = false;
                var rows = p.readSuspended(KEY).get(5, TimeUnit.SECONDS);
                assertEquals(1, rows.size());
                assertEquals(id, rows.getFirst().taskId);
                assertEquals(1, rows.getFirst().version);
                p.deleteSuspended(id, rows.getFirst().version);
                assertTrue(p.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());
            } finally {
                p.shutdown();
            }
        }
    }

    @Test
    void cancellationSuppressesRetryButOldConditionalDeleteCannotCancelNewSuspension() throws Exception {
        try (Db db = new Db()) {
            var p = start(db);
            try {
                db.offline = true;
                UUID a = UUID.randomUUID(), b = UUID.randomUUID();
                assertTrue(p.enqueueSuspension(snapshot(a, 1)));
                assertTrue(p.enqueueSuspension(snapshot(b, 2)));
                assertTrue(p.readSuspended(OTHER).get(5, TimeUnit.SECONDS).isEmpty());
                db.offline = false;
                p.delete(a);
                p.deleteSuspended(b, 1);
                var rows = p.readSuspended(KEY).get(5, TimeUnit.SECONDS);
                assertEquals(1, rows.size());
                assertEquals(b, rows.getFirst().taskId);
                assertEquals(2, rows.getFirst().version);
            } finally {
                p.shutdown();
            }
        }
    }

    @Test
    void failedShutdownIsRecoveredOnlyOnceAndOnlyInOriginalDatabase() throws Exception {
        try (Db db = new Db(); Db other = new Db()) {
            UUID id = UUID.randomUUID();
            var p = start(db);
            db.offline = true;
            assertTrue(p.enqueueSuspension(snapshot(id, 7)));
            p.shutdown();
            Path file = CraftTaskRecovery.forDatabase(temp, db.anchor).directory().resolve(id + ".json");
            assertTrue(Files.exists(file));
            var switched = start(other);
            try {
                assertTrue(switched.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());
                assertTrue(Files.exists(file));
            } finally {
                switched.shutdown();
            }
            db.offline = false;
            var restarted = start(db);
            try {
                var rows = restarted.readSuspended(KEY).get(5, TimeUnit.SECONDS);
                assertEquals(1, rows.size());
                var row = rows.getFirst();
                assertEquals(id, row.taskId);
                assertEquals(7, row.taskCount);
                assertEquals(42, row.storage.get(0).getAsJsonObject().get("amount").getAsInt());
                assertFalse(Files.exists(file));
                restarted.deleteSuspended(id, row.version);
            } finally {
                restarted.shutdown();
            }
            var again = start(db);
            try {
                assertTrue(again.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());
            } finally {
                again.shutdown();
            }
        }
    }

    @Test
    void shutdownDrainsQueueAndStaleEmergencyFileCannotOverwriteNewerVersion() throws Exception {
        try (Db db = new Db()) {
            UUID id = UUID.randomUUID();
            var p = start(db);
            assertTrue(p.enqueueSuspension(snapshot(id, 1)));
            assertTrue(p.enqueueSuspension(snapshot(id, 2)));
            p.shutdown();
            var recovery = CraftTaskRecovery.forDatabase(temp, db.anchor);
            assertFalse(Files.exists(recovery.directory()));
            recovery.store(new Suspension(snapshot(id, 99), 1));
            var restarted = start(db);
            try {
                var rows = restarted.readSuspended(KEY).get(5, TimeUnit.SECONDS);
                assertEquals(1, rows.size());
                assertEquals(2, rows.getFirst().taskCount);
                assertEquals(2, rows.getFirst().version);
                assertFalse(Files.exists(recovery.directory().resolve(id + ".json")));
            } finally {
                restarted.shutdown();
            }
        }
    }

    @Test
    void unreadableEmergencyFileQuarantinesOnlyMatchingTaskAndPreservesFile() throws Exception {
        try (Db db = new Db()) {
            UUID invalid = UUID.randomUUID(), valid = UUID.randomUUID();
            var p = start(db);
            assertTrue(p.enqueueSuspension(snapshot(invalid, 1)));
            p.shutdown();
            var recovery = CraftTaskRecovery.forDatabase(temp, db.anchor);
            recovery.store(new Suspension(snapshot(valid, 3), 3));
            Path broken = recovery.directory().resolve(invalid + ".json");
            Files.writeString(broken, "{");
            var restarted = start(db);
            try {
                var rows = restarted.readSuspended(KEY).get(5, TimeUnit.SECONDS);
                assertEquals(1, rows.size());
                assertEquals(valid, rows.getFirst().taskId);
                assertEquals(3, rows.getFirst().version);
                assertEquals("{", Files.readString(broken));
            } finally {
                restarted.shutdown();
            }
        }
    }
}
