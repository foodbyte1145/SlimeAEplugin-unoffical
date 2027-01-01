package me.ddggdd135.slimeae.api.database.v3;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.*;
import me.ddggdd135.slimeae.api.database.v3.CraftTaskPersistence.ControllerKey;
import me.ddggdd135.slimeae.api.database.v3.CraftTaskPersistence.Suspension;
import me.ddggdd135.slimeae.api.database.v3.CraftTaskPersistence.TaskSnapshot;
import me.ddggdd135.slimeae.api.items.ItemInfo;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkData;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.libs.gugulib.api.AEMenu;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.ToastUtils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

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

    /** 在真实 SQLite 上走序列化、后台读写、主线程恢复和任务登记，仅替代服务端 API。 */
    @Nested
    class Restore {
        final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final MockedStatic<SlimeAEPlugin> plugin = mockStatic(SlimeAEPlugin.class);
        final MockedStatic<ItemUtils> items = mockStatic(ItemUtils.class, CALLS_REAL_METHODS);
        final MockedStatic<ToastUtils> toasts = mockStatic(ToastUtils.class);
        final MockedConstruction<AEMenu> menus = mockConstruction(AEMenu.class);
        final UUID ownerId = UUID.randomUUID();
        final Player owner = mock(Player.class);
        // Bukkit 的 Location 仅弱引用 World。测试期间控制器世界始终加载，只有设备世界会卸载。
        final World world = mock(World.class);
        final ItemStorage cell = new ItemStorage();
        NetworkInfo info;
        CraftingRecipe recipe;
        ItemKey stone;
        ItemKey product;
        Db db;
        CraftTaskPersistence persistence;

        @BeforeEach
        void setup() throws Exception {
            var factory = mock(ItemFactory.class);
            when(factory.equals(null, null)).thenReturn(true);
            bukkit.when(Bukkit::getItemFactory).thenReturn(factory);
            bukkit.when(Bukkit::getPluginManager).thenReturn(mock(PluginManager.class));
            bukkit.when(Bukkit::getScheduler).thenReturn(mock(BukkitScheduler.class));
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            bukkit.when(() -> Bukkit.getPlayer(ownerId)).thenReturn(owner);
            when(owner.isOnline()).thenReturn(true);
            items.when(() -> ItemUtils.getSlimefunId(any())).thenReturn(null);
            var networks = new NetworkData();
            plugin.when(SlimeAEPlugin::getNetworkData).thenReturn(networks);
            var instance = mock(SlimeAEPlugin.class);
            when(instance.getLogger()).thenReturn(mock(Logger.class));
            when(instance.getConfig()).thenReturn(new YamlConfiguration());
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            when(world.getName()).thenReturn(KEY.world());
            when(world.isChunkLoaded(0, 0)).thenReturn(true);
            when(owner.getLocation()).thenReturn(new Location(world, 10, 20, 30));
            info = new NetworkInfo(new Location(world, KEY.x(), KEY.y(), KEY.z()));
            networks.locationToNetwork.put(info.getController(), info);
            info.setStorage(new StorageCollection(cell));
            stone = new ItemKey(new ItemStack(Material.STONE));
            product = new ItemKey(new ItemStack(Material.BRICK));
            recipe = new CraftingRecipe(CraftType.CRAFTING_TABLE,
                    new ItemStack[] {stone.getItemStack(), null, stone.getItemStack(), null}, product.getItemStack());
            db = new Db();
            persistence = start(db);
        }

        @AfterEach
        void teardown() throws Exception {
            if (persistence != null) persistence.shutdown();
            if (db != null) db.close();
            menus.close();
            toasts.close();
            items.close();
            plugin.close();
            bukkit.close();
        }

        void restoreAll() throws Exception {
            persistence.requestRestore(info);
            long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (persistence.hasPendingRestores() && System.nanoTime() < limit) {
                persistence.advanceRestores(limit);
                if (persistence.hasPendingRestores()) Thread.sleep(1);
            }
            assertFalse(persistence.hasPendingRestores());
        }

        void assertNoInterruption() {
            toasts.verifyNoInteractions();
            verify(owner, never()).playSound(any(Location.class), eq("block.anvil.land"), anyFloat(), anyFloat());
        }

        void assertInterruptedOnce(String reason) {
            toasts.verify(() -> ToastUtils.sendToast(
                    same(owner), any(ItemStack.class), eq("&c任务中断！原因：" + reason)));
            toasts.verifyNoMoreInteractions();
            Location location = owner.getLocation();
            verify(owner).playSound(location, "block.anvil.land", 1.0f, 1.0f);
        }

        @Test
        void restartPreservesSlotsAndDistinctStepsOfSameRecipeAndRewindsOnlyInFlightBatches() throws Exception {
            var done = new CraftStep(recipe, 0);
            var running = new CraftStep(recipe, 1);
            running.setVirtualRunning(2);
            running.setVirtualProcess(5);
            var next = new CraftStep(recipe, 2);
            var held = new ItemStorage();
            held.addItem(stone, 6);
            held.addItem(product, 1);
            var task = AutoCraftingTask.restore(UUID.randomUUID(), info, recipe, 6, List.of(done, running, next),
                    Map.of(done, Set.of(), running, Set.of(done), next, Set.of(running)), Set.of(done),
                    held, 0, 0, false, 1, null, 2, product);
            assertTrue(persistence.saveSuspended(task));
            persistence.shutdown();
            persistence = start(db);
            restoreAll();

            var restored = info.getOrderedAutoCraftingTasks().getFirst();
            assertEquals(task.getTaskId(), restored.getTaskId());
            assertEquals(product, restored.getTarget());
            assertEquals(recipe, restored.getRecipe());
            assertEquals(recipe.hashCode(), restored.getRecipe().hashCode());
            assertTrue(cell.getStorageUnsafe().isEmpty());
            var steps = restored.getCraftingSteps();
            assertEquals(3, steps.size());
            assertEquals(Set.of(steps.getFirst()), restored.getCompletedSteps());
            assertEquals(Map.of(steps.get(0), Set.of(), steps.get(1), Set.of(steps.get(0)),
                    steps.get(2), Set.of(steps.get(1))), restored.getStepDependencies());
            assertEquals(3, steps.get(1).getAmount());
            assertEquals(0, steps.get(1).getVirtualRunning());
            assertEquals(0, steps.get(1).getVirtualProcess());
            assertEquals(10L, restored.getStorage().getStorageUnsafe().getKey(stone));
            assertEquals(1L, restored.getStorage().getStorageUnsafe().getKey(product));
            assertTrue(persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());
        }

        @Test
        void suspensionStillHandsOffStockAndInFlightStepsIfDevicePollingFails() throws Exception {
            plugin.when(SlimeAEPlugin::getCraftTaskPersistence).thenReturn(persistence);
            var factory = mock(World.class);
            when(factory.getName()).thenReturn("factory");
            when(factory.isChunkLoaded(0, 0)).thenThrow(new IllegalStateException("world unloading"));
            var location = new Location(factory, 12, 5, 9);
            var process = new CraftingRecipe(CraftType.COOKING, recipe.getInput(), recipe.getOutput());
            var running = new CraftStep(process, 0);
            running.addRunningDevice(location);
            var virtual = new CraftStep(recipe, 1);
            virtual.setVirtualRunning(2);
            var held = new ItemStorage();
            held.addItem(stone, 2);
            var task = AutoCraftingTask.restore(UUID.randomUUID(), info, recipe, 3,
                    List.of(running, virtual), Map.of(), Set.of(), held, 0, 0, false, 1, ownerId, 2);
            assertTrue(task.start());
            assertTrue(task.suspend());
            assertTrue(info.getAutoCraftingSessions().isEmpty());
            persistence.shutdown();

            bukkit.when(() -> Bukkit.getWorld("factory")).thenReturn(factory);
            persistence = start(db);
            restoreAll();
            var restored = info.getOrderedAutoCraftingTasks().getFirst();
            assertEquals(task.getTaskId(), restored.getTaskId());
            assertEquals(Set.of(location), restored.getCraftingSteps().getFirst().getRunningDevices());
            assertEquals(3, restored.getCraftingSteps().getLast().getAmount());
            assertEquals(6L, restored.getStorage().getStorageUnsafe().getKey(stone));
            assertTrue(cell.getStorageUnsafe().isEmpty());
            assertTrue(persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());
            assertEquals(ownerId, restored.getOwnerPlayer());
            assertNoInterruption();
        }

        @Test
        void defersUnloadedDeviceWorldWithoutBlockingOtherRefundsOrRepeatingThem() throws Exception {
            var other = mock(World.class);
            when(other.getName()).thenReturn("factory");
            var location = new Location(other, 12, 5, 9);
            var process = new CraftingRecipe(CraftType.COOKING, recipe.getInput(), recipe.getOutput());
            var step = new CraftStep(process, 0);
            step.addRunningDevice(location);
            var held = new ItemStorage();
            held.addItem(stone, 3);
            var task = AutoCraftingTask.restore(UUID.randomUUID(), info, process, 1, List.of(step), Map.of(),
                    Set.of(), held, 0, 0, false, 1, ownerId, 2);
            assertTrue(persistence.saveSuspended(task));
            persistence.savePendingRefund(info.getController(), new ItemStorage(product.getItemStack()).getStorageUnsafe());
            restoreAll();
            assertFalse(info.isRestoreAttempted());
            assertTrue(info.getAutoCraftingSessions().isEmpty());
            assertEquals(1, persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).size());
            assertNull(cell.getStorageUnsafe().getKey(stone));
            assertEquals(1L, cell.getStorageUnsafe().getKey(product));

            bukkit.when(() -> Bukkit.getWorld("factory")).thenReturn(other);
            restoreAll();
            assertTrue(info.isRestoreAttempted());
            var restored = info.getOrderedAutoCraftingTasks().getFirst();
            assertNull(restored.getTarget());
            assertTrue(restored.getStepDependencies().isEmpty());
            assertEquals(Set.of(location), restored.getCraftingSteps().getFirst().getRunningDevices());
            assertEquals(3L, restored.getStorage().getStorageUnsafe().getKey(stone));
            assertEquals(1L, cell.getStorageUnsafe().getKey(product));
            assertTrue(persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());
            assertNoInterruption();
        }

        @Test
        void failedShutdownSuspensionHandsOffOneRefundAndNotifiesOnlyOnce() throws Exception {
            var held = new ItemStorage();
            held.addItem(stone, 2);
            // 模拟根配方无法序列化，待退物品仍走同一套真实 SQLite 读写。
            var broken = mock(CraftingRecipe.class);
            when(broken.getCraftType()).thenReturn(CraftType.CRAFTING_TABLE);
            when(broken.getInput()).thenThrow(new IllegalStateException("unreadable recipe"));
            var task = AutoCraftingTask.restore(UUID.randomUUID(), info, broken, 1,
                    List.of(new CraftStep(recipe, 1)), Map.of(), Set.of(), held, 0, 0, false, 1, ownerId, 2);
            assertTrue(task.start());
            task.suspendForShutdown(persistence);
            task.suspendForShutdown(persistence);
            task.dispose();
            verify(broken).getInput();
            assertTrue(info.getAutoCraftingSessions().isEmpty());
            assertTrue(held.getStorageUnsafe().isEmpty());
            assertTrue(cell.getStorageUnsafe().isEmpty());
            restoreAll();
            assertEquals(2L, cell.getStorageUnsafe().getKey(stone));
            assertInterruptedOnce("任务挂起失败");
        }

        @Test
        void completedOrderAwaitingDeliveryDoesNotReportInterruption() throws Exception {
            var task = AutoCraftingTask.restore(UUID.randomUUID(), info, recipe, 1, List.of(), Map.of(),
                    Set.of(), new ItemStorage(product.getItemStack()), 0, 0, false, 1, ownerId, 2);
            assertTrue(persistence.saveSuspended(task));
            restoreAll();
            assertEquals(1L, cell.getStorageUnsafe().getKey(product));
            assertTrue(info.getAutoCraftingSessions().isEmpty());
            assertNoInterruption();
        }

        @Test
        void finishedDeviceOutputDoesNotRequireTheOldRecipeToBeDelivered() throws Exception {
            // 挂起时刚收走最后一批成品，步骤尚未从列表移除。重启后原配方已失效。
            byte[] unknown = "{\"craftType\":\"OLD_TYPE\"}".getBytes(StandardCharsets.UTF_8);
            var snap = new TaskSnapshot(UUID.randomUUID(), KEY, unknown, 1,
                    CraftTaskSerializer.serializeSteps(List.of(new CraftStep(recipe, 0))),
                    "{}".getBytes(StandardCharsets.UTF_8), "",
                    CraftTaskSerializer.serializeStorage(new ItemStorage(product.getItemStack())),
                    0, 0, 0, 1, ownerId.toString(), 2);
            assertTrue(persistence.enqueueSuspension(snap));
            restoreAll();
            assertEquals(1L, cell.getStorageUnsafe().getKey(product));
            assertTrue(persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());
            assertNoInterruption();
        }

        @Test
        void expiryNotifiesOnlyForAnUnfinishedOrderAfterItsRefund() throws Exception {
            var order = AutoCraftingTask.restore(UUID.randomUUID(), info, recipe, 1,
                    List.of(new CraftStep(recipe, 1)), Map.of(), Set.of(), new ItemStorage(stone.getItemStack()),
                    0, 0, false, 1, ownerId, 2);
            var done = AutoCraftingTask.restore(UUID.randomUUID(), info, recipe, 1,
                    List.of(new CraftStep(recipe, 0)), Map.of(), Set.of(),
                    new ItemStorage(product.getItemStack()), 0, 0, false, 1, ownerId, 2);
            assertTrue(persistence.saveSuspended(order));
            assertTrue(persistence.saveSuspended(done));
            assertEquals(2, persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).size());
            try (var statement = db.anchor.createStatement()) {
                statement.executeUpdate("UPDATE ae_v3_craft_tasks SET suspended_at=1");
            }
            persistence.cleanupExpired(1000);
            assertNoInterruption();
            SlimeAEPlugin.getNetworkData().AllNetworkData.add(info);
            persistence.cleanupExpired(1000);
            assertTrue(persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());
            assertEquals(1L, cell.getStorageUnsafe().getKey(stone));
            assertEquals(1L, cell.getStorageUnsafe().getKey(product));
            assertInterruptedOnce("挂起超时");
        }

        @Test
        void pendingInterruptionKeepsItsOriginalCauseThroughSuspension() throws Exception {
            var task = AutoCraftingTask.restore(UUID.randomUUID(), info, recipe, 1,
                    List.of(new CraftStep(recipe, 1)), Map.of(), Set.of(), new ItemStorage(),
                    0, 0, CraftInterruption.DEVICE_LOST, 1, ownerId, 2, null);
            assertTrue(persistence.saveSuspended(task));
            restoreAll();
            var restored = info.getOrderedAutoCraftingTasks().getFirst();
            assertEquals(CraftInterruption.DEVICE_LOST, restored.getCancellationReason());
            assertNoInterruption();
            restored.dispose();
            assertInterruptedOnce("设备占用丢失");
        }

        @Test
        void legacyCancellationNotifiesOnlyAfterTheRestoredTaskStops() throws Exception {
            var held = new ItemStorage();
            held.addItem(stone, 2);
            // 旧记录只有 is_cancelling 标志，没有具体原因。
            var snap = new TaskSnapshot(UUID.randomUUID(), KEY, CraftTaskSerializer.serializeRecipe(recipe), 1,
                    CraftTaskSerializer.serializeSteps(List.of(new CraftStep(recipe, 1))),
                    "{}".getBytes(StandardCharsets.UTF_8), "", CraftTaskSerializer.serializeStorage(held),
                    0, 0, 1, 1, ownerId.toString(), 2);
            assertTrue(persistence.enqueueSuspension(snap));
            restoreAll();
            var restored = info.getOrderedAutoCraftingTasks().getFirst();
            assertTrue(restored.isCancelling());
            assertNoInterruption();
            when(restored.getMenu().getInventory()).thenReturn(mock(Inventory.class));
            restored.moveNext(1);
            assertEquals(TaskState.DISPOSED, restored.getTaskState());
            assertTrue(info.getAutoCraftingSessions().isEmpty());
            assertEquals(2L, cell.getStorageUnsafe().getKey(stone));
            restored.dispose();
            assertInterruptedOnce("任务已取消");
        }

        @Test
        void failedRefundDeleteCannotPayAgainDuringRetryOrAfterRestart() throws Exception {
            persistence.savePendingRefund(info.getController(), new ItemStorage(product.getItemStack()).getStorageUnsafe());
            var row = persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).getFirst();
            db.offline = true; // SELECT 仍可读，但退款后 DELETE 失败。
            restoreAll();
            assertEquals(1L, cell.getStorageUnsafe().getKey(product));
            info.setRestoreAttempted(false);
            restoreAll();
            assertEquals(1L, cell.getStorageUnsafe().getKey(product));
            persistence.shutdown();
            var marker = CraftTaskRecovery.forDatabase(temp, db.anchor).directory()
                    .resolve(row.taskId + "." + row.version + ".applied");
            assertTrue(Files.exists(marker));

            db.offline = false;
            persistence = start(db);
            info.setRestoreAttempted(false);
            restoreAll();
            assertEquals(1L, cell.getStorageUnsafe().getKey(product));
            assertTrue(persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());
            assertFalse(Files.exists(marker));
        }

        @Test
        void fullNetworkKeepsExactlyOneRefundWhenBothDeleteAndReplacementWriteFailAtShutdown() throws Exception {
            persistence.savePendingRefund(info.getController(), new ItemStorage(product.getItemStack()).getStorageUnsafe());
            assertEquals(1, persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).size());
            info.setStorage(new StorageCollection());
            db.offline = true;
            restoreAll();
            assertEquals(1L, info.getTempStorage().getStorageUnsafe().getKey(product));
            persistence.saveTemporaryItems(info);
            persistence.saveTemporaryItems(info);
            assertTrue(info.getTempStorage().getStorageUnsafe().isEmpty());
            persistence.shutdown();

            db.offline = false;
            persistence = start(db);
            info.setStorage(new StorageCollection(cell));
            info.setRestoreAttempted(false);
            restoreAll();
            assertEquals(1L, cell.getStorageUnsafe().getKey(product));
            assertTrue(info.getTempStorage().getStorageUnsafe().isEmpty());
            assertTrue(persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());
        }

        @Test
        void rejectedTemporaryRefundLeavesItemsWithNetwork() {
            info.getTempStorage().addItem(stone, 3, true);
            persistence.shutdown();
            assertThrows(RejectedExecutionException.class, () -> persistence.saveTemporaryItems(info));
            assertEquals(3L, info.getTempStorage().getStorageUnsafe().getKey(stone));
        }

        @Test
        void cancelledRestoredTaskDoesNotReplayAfterBothDeletesFail() throws Exception {
            plugin.when(SlimeAEPlugin::getCraftTaskPersistence).thenReturn(persistence);
            var held = new ItemStorage();
            held.addItem(stone, 2);
            var task = AutoCraftingTask.restore(UUID.randomUUID(), info, recipe, 1,
                    List.of(new CraftStep(recipe, 1)), Map.of(), Set.of(), held, 0, 0, false, 1, null, 2);
            assertTrue(persistence.saveSuspended(task));
            assertEquals(1, persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).size());

            db.offline = true;
            restoreAll();
            info.getOrderedAutoCraftingTasks().getFirst().dispose();
            assertEquals(2L, cell.getStorageUnsafe().getKey(stone));
            persistence.shutdown();

            db.offline = false;
            persistence = start(db);
            info.setRestoreAttempted(false);
            restoreAll();
            assertTrue(info.getAutoCraftingSessions().isEmpty());
            assertEquals(2L, cell.getStorageUnsafe().getKey(stone));
            assertTrue(persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());
        }

        @Test
        void missingLegacyRecipeRefundsVirtualInputsAndOnlyUnacceptedRemainderAfterStorageThrows() throws Exception {
            info.setStorage(new StorageCollection() {
                @Override public void pushItem(ItemInfo item) {
                    cell.addItem(item.getItemKey(), 2);
                    item.setAmount(item.getAmount() - 2);
                    throw new IllegalStateException("Injected partial write");
                }
            });
            var step = new CraftStep(recipe, 4);
            step.setVirtualRunning(2);
            var held = new ItemStorage();
            held.addItem(stone, 5);
            byte[] unknown = "{\"craftType\":\"OLD_TYPE\"}".getBytes(StandardCharsets.UTF_8);
            var snap = new TaskSnapshot(UUID.randomUUID(), KEY, unknown, 6,
                    CraftTaskSerializer.serializeSteps(List.of(step)), "{}".getBytes(StandardCharsets.UTF_8),
                    "", CraftTaskSerializer.serializeStorage(held), 0, 0, 0, 1, ownerId.toString(), 0);
            assertTrue(persistence.enqueueSuspension(snap));
            restoreAll();
            assertEquals(2L, cell.getStorageUnsafe().getKey(stone));
            assertEquals(7L, info.getTempStorage().getStorageUnsafe().getKey(stone));
            assertTrue(persistence.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());
            assertInterruptedOnce("配方失效");
        }

        @Test
        void corruptCountsCannotWrapOrIssuePartialRefunds() {
            var duplicate = JsonParser.parseString("""
                    [{"item":"VANILLA_STONE","amount":9223372036854775807},{"item":"VANILLA_STONE","amount":1}]
                    """).getAsJsonArray();
            assertThrows(ArithmeticException.class, () -> CraftTaskSerializer.deserializeStorage(duplicate));
            var steps = List.of(new CraftStep(recipe, 1));
            var deps = JsonParser.parseString("{\"0\":[4294967296]}").getAsJsonObject();
            assertThrows(ArithmeticException.class, () -> CraftTaskSerializer.deserializeDeps(deps, steps));
        }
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
    void retryingAppliedVersionCannotDeleteNewSuspensionOfSameTask() throws Exception {
        try (Db db = new Db()) {
            var p = start(db);
            try {
                UUID id = UUID.randomUUID();
                assertTrue(p.enqueueSuspension(snapshot(id, 1)));
                long version = p.readSuspended(KEY).get(5, TimeUnit.SECONDS).getFirst().version;
                db.offline = true;
                p.deleteSuspended(id, version);
                assertTrue(p.readSuspended(KEY).get(5, TimeUnit.SECONDS).isEmpty());

                db.offline = false;
                assertTrue(p.enqueueSuspension(snapshot(id, 2)));
                var rows = p.readSuspended(KEY).get(5, TimeUnit.SECONDS);
                assertEquals(1, rows.size());
                assertTrue(rows.getFirst().version > version);
                assertEquals(2, rows.getFirst().taskCount);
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
