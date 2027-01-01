package me.ddggdd135.slimeae.api.autocraft;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.events.AutoCraftingTaskStartingEvent;
import me.ddggdd135.slimeae.api.exceptions.NoEnoughMaterialsException;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemInfo;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStackCache;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkData;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.libs.gugulib.api.AEMenu;
import me.ddggdd135.slimeae.utils.NetworkUtils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

/** 不启动服务端，使用真实网络、规划器、存储路由和任务队列。每批消耗一个原料并返还模具。 */
class AutoCraftingTaskReservationTest {
    private final ItemKey raw = mock(ItemKey.class);
    private final ItemKey mould = mock(ItemKey.class);
    private final ItemKey product = mock(ItemKey.class);
    private final CraftingRecipe recipe = mock(CraftingRecipe.class);
    private final ItemStorage cell = new ItemStorage();
    private final NetworkData networks = new NetworkData();
    private final SlimeAEPlugin instance = mock(SlimeAEPlugin.class);
    private final Logger logger = mock(Logger.class);
    private final PluginManager events = mock(PluginManager.class);
    private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
    private final MockedStatic<SlimeAEPlugin> plugin = mockStatic(SlimeAEPlugin.class);
    private final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
    private final MockedConstruction<AEMenu> menus = mockConstruction(AEMenu.class, (menu, context) -> {
        var inventory = mock(Inventory.class);
        when(menu.getInventory()).thenReturn(inventory);
    });
    private NetworkInfo info;

    @BeforeEach
    void setUp() {
        when(instance.getConfig()).thenReturn(new YamlConfiguration());
        when(instance.getLogger()).thenReturn(logger);
        plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
        plugin.when(SlimeAEPlugin::getNetworkData).thenReturn(networks);
        bukkit.when(Bukkit::getPluginManager).thenReturn(events);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);

        var inputs = new ItemHashMap<Long>();
        inputs.putKey(raw, 1L);
        inputs.putKey(mould, 1L);
        var outputs = new ItemHashMap<Long>();
        outputs.putKey(product, 1L);
        outputs.putKey(mould, 1L);
        when(recipe.getInputAmounts()).thenReturn(inputs);
        when(recipe.getOutputAmounts()).thenReturn(outputs);
        when(recipe.netOutput(any())).thenCallRealMethod();
        when(recipe.getCraftType()).thenReturn(CraftType.CRAFTING_TABLE);

        cell.addItem(raw, 6);
        cell.addItem(mould, 1);
        info = new NetworkInfo(new Location(null, 2, 3, 4));
        networks.locationToNetwork.put(info.getController(), info);
        info.setStorage(new StorageCollection(cell));
        info.setRecipeCache(Set.of(recipe));
        info.replaceVirtualCraftingDeviceSpeeds(Map.of(CraftType.CRAFTING_TABLE, 16));
        info.publishPlanningSnapshot();
    }

    @AfterEach
    void tearDown() {
        menus.close();
        bukkit.close();
        plugin.close();
    }

    private void assertNetwork(long materials, long tools, long finished) {
        var contents = info.getStorage().getStorageUnsafe();
        assertEquals(materials, contents.getOrDefault(raw, 0L));
        assertEquals(tools, contents.getOrDefault(mould, 0L));
        assertEquals(finished, contents.getOrDefault(product, 0L));
    }

    @Test
    void closingAnUnsubmittedPreviewCannotRefundTheoreticalInputs() {
        var preview = new AutoCraftingTask(info, recipe, 4);
        assertTrue(preview.getStorage().getStorageUnsafe().isEmpty());
        assertNetwork(6, 1, 0);
        preview.dispose();
        assertFalse(preview.start());
        assertNetwork(6, 1, 0);
        assertTrue(info.getOrderedAutoCraftingTasks().isEmpty());
        verifyNoInteractions(events);
    }

    @Test
    void commitsOnceAndCancelsOnlyUnfinishedWork() {
        var task = new AutoCraftingTask(info, recipe, 4);
        assertTrue(task.start());
        assertTrue(task.start());
        assertEquals(List.of(task), info.getOrderedAutoCraftingTasks());
        assertNetwork(2, 0, 0);
        var held = task.getStorage();
        assertEquals(4L, held.getStorageUnsafe().getKey(raw));
        assertEquals(1L, held.getStorageUnsafe().getKey(mould));
        var step = task.getCraftingSteps().getFirst();
        task.moveNext(4);
        assertEquals(1, step.getVirtualRunning());
        task.moveNext(4);
        assertEquals(1L, held.getStorageUnsafe().getKey(product));
        assertEquals(1, step.getVirtualRunning());
        task.dispose();
        task.dispose();
        assertFalse(task.start());
        assertNetwork(5, 1, 1);
        assertTrue(held.getStorageUnsafe().isEmpty());
        assertTrue(info.getAutoCraftingSessions().isEmpty());
        assertTrue(info.getOrderedAutoCraftingTasks().isEmpty());
        verify(events).callEvent(any(AutoCraftingTaskStartingEvent.class));
    }

    @Test
    void aSingleMouldFinishesFourBatchesAndReturnsWithTheProducts() {
        var task = new AutoCraftingTask(info, recipe, 4);
        assertTrue(task.start());
        for (int tick = 0; tick < 5; tick++) {
            info.getVirtualCraftingDeviceUsed().clear();
            assertTrue(task.hasNext());
            task.moveNext(4);
        }
        assertFalse(task.hasNext());
        task.complete();
        assertNetwork(2, 1, 4);
        assertTrue(info.getOrderedAutoCraftingTasks().isEmpty());
    }

    @Test
    void borrowsOnlyEnoughReturnedToolsToFillTheAvailableSpeedAndRefundsEveryTool() {
        cell.addItem(mould, 9);
        var task = new AutoCraftingTask(info, recipe, 6);
        assertEquals(0, task.getPlannedNetOutput(mould));
        assertNetwork(6, 10, 0);
        assertTrue(task.start());
        assertNetwork(0, 6, 0);
        task.moveNext(16);
        var step = task.getCraftingSteps().getFirst();
        assertEquals(4, step.getVirtualRunning());
        task.moveNext(16);
        assertEquals(2, step.getVirtualRunning());
        task.dispose();
        assertNetwork(2, 10, 4);
    }

    @Test
    void losingSpareMouldsAfterPreviewOnlyReducesParallelism() {
        cell.addItem(mould, 3);
        var task = new AutoCraftingTask(info, recipe, 4);
        info.getStorage().takeItem(new ItemRequest(mould, 3));
        assertTrue(task.start());
        task.moveNext(4);
        assertEquals(1, task.getCraftingSteps().getFirst().getVirtualRunning());
        task.dispose();
        assertNetwork(6, 1, 0);
    }

    @Test
    void aMouldReleasedByTheNextMachineIsReusedWithoutExtraReservations() {
        var pressed = mock(ItemKey.class);
        var press = mock(CraftingRecipe.class);
        var parts = new ItemHashMap<Long>();
        parts.putKey(pressed, 1L);
        var inputs = recipe.getInputAmounts();
        when(press.getInputAmounts()).thenReturn(inputs);
        when(press.getOutputAmounts()).thenReturn(parts);
        when(press.netOutput(any())).thenCallRealMethod();
        when(press.getCraftType()).thenReturn(CraftType.CRAFTING_TABLE);
        when(recipe.getInputAmounts()).thenReturn(parts);
        info.setRecipeCache(Set.of(press, recipe));
        info.setInfiniteParallelProcessor(true);
        info.publishPlanningSnapshot();

        var task = new AutoCraftingTask(info, recipe, 4);
        assertEquals(4, task.getCount());
        assertEquals(4, task.getPlannedNetOutput(product));
        assertEquals(0, task.getPlannedNetOutput(mould));
        assertTrue(task.start());
        assertNetwork(2, 0, 0);
        for (int tick = 0; tick < 16 && task.hasNext(); tick++) {
            info.getVirtualCraftingDeviceUsed().clear();
            task.moveNext(4);
            assertEquals(1, task.getActiveSteps().size());
        }
        assertFalse(task.hasNext());
        task.complete();
        assertNetwork(2, 1, 4);
        assertFalse(info.getStorage().getStorageUnsafe().containsKey(pressed));
        assertTrue(info.getOrderedAutoCraftingTasks().isEmpty());
    }

    @Test
    void stockDepletedAfterPreviewReturnsOnlyWhatWasActuallyTaken() {
        var task = new AutoCraftingTask(info, recipe, 4);
        info.getStorage().takeItem(new ItemRequest(raw, 3));
        assertFalse(task.start());
        assertTrue(task.getStorage().getStorageUnsafe().isEmpty());
        assertTrue(info.getOrderedAutoCraftingTasks().isEmpty());
        task.dispose();
        assertNetwork(3, 1, 0);
        assertEquals(3L, cell.getStorageUnsafe().getKey(raw));
    }

    @Test
    void aLaterStorageFailureRollsBackEarlierDeliveriesRegardlessOfScanOrder() {
        var failure = new IllegalStateException("storage offline");
        var reads = new AtomicInteger();
        class Cell extends ItemStorage {
            @Override
            public ItemStorage takeItem(ItemRequest[] requests) {
                if (reads.incrementAndGet() == 2) throw failure;
                return super.takeItem(requests);
            }
        }
        var left = new Cell();
        var right = new Cell();
        left.addItem(raw, 2);
        right.addItem(raw, 2);
        right.addItem(mould, 1);
        info.setStorage(new StorageCollection(left, right));
        var task = new AutoCraftingTask(info, recipe, 4);
        assertFalse(task.start());
        assertTrue(task.getStorage().getStorageUnsafe().isEmpty());
        assertTrue(info.getOrderedAutoCraftingTasks().isEmpty());
        assertNetwork(4, 1, 0);
        verify(logger).log(eq(Level.SEVERE), anyString(), same(failure));
    }

    @Test
    void noRoomForRefundTransfersUnspentItemsToTemporaryStorageOnce() {
        var task = new AutoCraftingTask(info, recipe, 4);
        assertTrue(task.start());
        cell.setReadonly(true);
        task.dispose();
        task.dispose();
        assertNetwork(2, 0, 0);
        var pending = info.getTempStorage().getStorageUnsafe();
        assertEquals(4L, pending.getKey(raw));
        assertEquals(1L, pending.getKey(mould));
        assertTrue(task.getStorage().getStorageUnsafe().isEmpty());
    }

    @Test
    void movingRefundsFromTemporaryStorageToCellsDoesNotIncreaseAvailableStock() {
        var storage = new StorageCollection(cell, info.getTempStorage());
        info.setStorage(storage);
        cell.setReadonly(true);
        var held = new ItemStorage();
        held.addItem(raw, 4);
        AutoCraftingTask.returnHeldItems(info, held);
        assertEquals(10L, storage.snapshotForPlanning().applyAsLong(raw));
        assertEquals(4L, info.getTempStorage().getStorageUnsafe().getKey(raw));

        cell.setReadonly(false);
        info.pushTempItem(raw);
        assertTrue(info.getTempStorage().getStorageUnsafe().isEmpty());
        assertEquals(10L, cell.getStorageUnsafe().getKey(raw));
        assertEquals(10L, storage.snapshotForPlanning().applyAsLong(raw));
        assertNetwork(10, 1, 0);
    }

    @Test
    void refundAndTemporaryRetriesOnlyResendUnacceptedStacksAfterPartialFailures() {
        var template = new ItemStack(Material.STONE) {
            @Override public int hashCode() { return 1; }
            @Override public boolean isSimilar(ItemStack other) { return other.getType() == Material.STONE; }
        };
        var key = ItemKey.fromSingle(template);
        var held = new ItemStorage();
        held.addItem(key, 192);
        var destination = mock(IStorage.class, CALLS_REAL_METHODS);
        var accepted = new AtomicInteger();
        var calls = new AtomicInteger();
        var failure = new IllegalStateException("storage interrupted");
        doAnswer(call -> {
            ItemStack stack = call.<ItemStackCache>getArgument(0).getItemStack();
            int attempt = calls.incrementAndGet();
            boolean partial = attempt == 2 || attempt == 4;
            int received = partial ? 8 : stack.getAmount();
            accepted.addAndGet(received);
            stack.setAmount(stack.getAmount() - received);
            if (partial) throw failure;
            return null;
        }).when(destination).pushItem(any(ItemStackCache.class));
        info.setStorage(new StorageCollection(destination));

        AutoCraftingTask.returnHeldItems(info, held);
        assertTrue(held.getStorageUnsafe().isEmpty());
        assertEquals(72, accepted.get());
        assertEquals(120L, info.getTempStorage().getStorageUnsafe().getKey(key));

        info.pushTempItem(key);
        assertEquals(144, accepted.get());
        assertEquals(48L, info.getTempStorage().getStorageUnsafe().getKey(key));
        info.updateTempStorage();
        assertEquals(192, accepted.get());
        assertTrue(info.getTempStorage().getStorageUnsafe().isEmpty());
        verify(logger, times(2)).log(eq(Level.SEVERE), anyString(), same(failure));
    }

    @Test
    void checksRecipeGenerationAgainAfterTheStartingEvent() {
        var task = new AutoCraftingTask(info, recipe, 4);
        doAnswer(call -> {
            info.publishPlanningSnapshot();
            return null;
        }).when(events).callEvent(any(AutoCraftingTaskStartingEvent.class));
        assertFalse(task.start());
        assertNetwork(6, 1, 0);
        assertTrue(info.getOrderedAutoCraftingTasks().isEmpty());
    }

    @Test
    void rejectsAPendingRefreshAndAReplacementNetworkAtTheSameCoordinates() {
        var task = new AutoCraftingTask(info, recipe, 4);
        info.setNeedsRecipeUpdate(true);
        assertFalse(task.start());
        info.setNeedsRecipeUpdate(false);
        networks.locationToNetwork.put(info.getController(), new NetworkInfo(info.getController()));
        assertFalse(task.start());
        assertNetwork(6, 1, 0);
        verifyNoInteractions(events);
    }

    /** 可控地交错异步试算和主线程回调，不依赖计时或真正的 Bukkit 线程。 */
    private ArrayDeque<Runnable> captureJobs() {
        var pending = new ArrayDeque<Runnable>();
        when(scheduler.runTaskAsynchronously(same(instance), any(Runnable.class))).thenAnswer(call -> {
            pending.add(call.getArgument(1));
            return null;
        });
        when(scheduler.runTask(same(instance), any(Runnable.class))).thenAnswer(call -> {
            pending.add(call.getArgument(1));
            return null;
        });
        return pending;
    }

    @Test
    void manualProductOrderKeepsItsRecipeAndReportsNetOutputsBeforeStarting() {
        recipe.getOutputAmounts().putKey(product, 4L);
        var jobs = captureJobs();
        var previews = new ArrayList<AutoCraftingTask>();
        AutoCraftingTask.createForOutputAsync(info, recipe, product, 13, previews::add, error -> fail(error));
        jobs.remove().run();
        info.getStorage().pushItem(new ItemInfo(product, 2));
        jobs.remove().run();
        assertTrue(jobs.isEmpty());
        var task = previews.getFirst();
        assertNull(task.getTarget());
        assertSame(recipe, task.getRecipe());
        assertEquals(4, task.getCount());
        assertEquals(16, task.getPlannedNetOutput(product));
        assertEquals(0, task.getPlannedNetOutput(mould));
        assertEquals(-4, task.getPlannedNetOutput(raw));
        assertNetwork(6, 1, 2);
        assertTrue(task.start());
        assertNetwork(2, 0, 2);
        task.dispose();
        assertNetwork(6, 1, 2);
    }

    @Test
    void unrelatedInventoryChangesDoNotRestartASuccessfulPlan() {
        var jobs = captureJobs();
        var previews = new ArrayList<AutoCraftingTask>();
        var failures = new ArrayList<Throwable>();
        AutoCraftingTask.createAsync(info, recipe, 4, previews::add, failures::add);
        jobs.remove().run();
        cell.addItem(mock(ItemKey.class), 10);
        jobs.remove().run();
        assertTrue(jobs.isEmpty());
        assertTrue(failures.isEmpty());
        assertEquals(1, previews.size());
        assertNetwork(6, 1, 0);
        assertTrue(previews.getFirst().start());
        assertNetwork(2, 0, 0);
    }

    @Test
    void restockDropsAnOutdatedDeficitAndAcceptsARevisedRequestNextTick() {
        var jobs = captureJobs();
        NetworkUtils.doCraft(info, product, 4);
        jobs.remove().run();
        cell.addItem(product, 2);
        jobs.remove().run();
        assertTrue(jobs.isEmpty());
        assertTrue(info.getOrderedAutoCraftingTasks().isEmpty());
        assertNetwork(6, 1, 2);

        NetworkUtils.doCraft(info, product, 2);
        jobs.remove().run();
        jobs.remove().run();
        assertTrue(jobs.isEmpty());
        assertEquals(1, info.getOrderedAutoCraftingTasks().size());
        assertNetwork(4, 0, 2);
    }

    @Test
    void lostInventoryWhilePlanningTriggersANewShortageCalculationWithoutDebiting() {
        var failures = new ArrayList<Throwable>();
        var jobs = captureJobs();
        AutoCraftingTask.createAsync(info, recipe, 4, task -> fail("过期计划不应交付"), failures::add);
        jobs.remove().run();
        cell.takeItem(new ItemRequest(raw, 3));
        jobs.remove().run();
        jobs.remove().run();
        jobs.remove().run();
        assertTrue(jobs.isEmpty());
        assertEquals(1, failures.size());
        var shortage = assertInstanceOf(NoEnoughMaterialsException.class, failures.getFirst());
        assertEquals(1L, shortage.getMissingMaterials().getKey(raw));
        assertEquals(3L, shortage.getCraftableBatches());
        assertNetwork(3, 1, 0);
    }

    @Test
    void repeatedRecipeChangesStopAfterOneRetry() {
        var failures = new ArrayList<Throwable>();
        var jobs = captureJobs();
        AutoCraftingTask.createAsync(info, recipe, 4, task -> fail("过期计划不应交付"), failures::add);
        for (int i = 0; i < 2; i++) {
            jobs.remove().run();
            info.publishPlanningSnapshot();
            jobs.remove().run();
        }
        assertTrue(jobs.isEmpty());
        assertEquals(1, failures.size());
        var changed = assertInstanceOf(CraftPlanningException.class, failures.getFirst());
        assertEquals(CraftPlanningException.Reason.CHANGED, changed.getReason());
        assertNetwork(6, 1, 0);
    }
}
