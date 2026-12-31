package me.ddggdd135.slimeae.core;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.core.slimefun.MEDrive;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import me.ddggdd135.slimeae.libs.gugulib.api.AEMenu;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ChestMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

class DriveWaitTest {
    private final Location drive = new Location(null, 2, 3, 4);
    private final UUID uuid = UUID.randomUUID();

    @Test
    void oldCustomLimitIsIgnoredAndBatchSizesAreBoundedOnReload() {
        try (var plugin = mockStatic(SlimeAEPlugin.class)) {
            var instance = mock(SlimeAEPlugin.class);
            var config = new YamlConfiguration();
            when(instance.getConfig()).thenReturn(config);
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            config.set("network.storage-max-custom-templates-per-cell", 2048);
            NetworkInfo.reloadConfig();
            assertEquals(0, NetworkInfo.getStorageMaxCustomTemplatesPerCell());
            assertEquals(128, NetworkInfo.getStorageLoadBatchSize());
            for (int size : new int[] {-1, 1, 60, 512, 4096}) {
                config.set("network.storage-load-batch-size", size);
                NetworkInfo.reloadConfig();
                assertEquals(Math.clamp(size, 1, 512), NetworkInfo.getStorageLoadBatchSize());
            }
            config.set("network.storage-load-batch-size", null);
            NetworkInfo.reloadConfig();
        }
    }

    @Test
    void warnsAfterTenSecondsThenOncePerMinute() {
        var wait = new NetworkInfo.DriveWait();
        assertEquals(0, wait.warningSeconds(drive, 13, uuid, 0));
        assertEquals(0, wait.warningSeconds(drive, 13, uuid, SECONDS.toNanos(10) - 1));
        assertEquals(10, wait.warningSeconds(drive.clone(), 13, uuid, SECONDS.toNanos(10)));
        assertEquals(0, wait.warningSeconds(drive, 13, uuid, SECONDS.toNanos(69)));
        assertEquals(70, wait.warningSeconds(drive, 13, uuid, SECONDS.toNanos(70)));
    }

    @Test
    void changingTheMenuSlotCellOrDriveStartsANewWait() {
        var wait = new NetworkInfo.DriveWait();
        var other = drive.clone().add(0, 0, 1);
        assertEquals(0, wait.warningSeconds(drive, -1, null, 0));
        assertEquals(10, wait.warningSeconds(drive, -1, null, SECONDS.toNanos(10)));
        assertEquals(0, wait.warningSeconds(drive, 12, uuid, SECONDS.toNanos(70)));
        assertEquals(0, wait.warningSeconds(drive, 13, uuid, SECONDS.toNanos(80)));
        assertEquals(0, wait.warningSeconds(drive, 13, UUID.randomUUID(), SECONDS.toNanos(90)));
        assertEquals(0, wait.warningSeconds(drive, 13, uuid, SECONDS.toNanos(100)));
        assertEquals(0, wait.warningSeconds(other, 13, uuid, SECONDS.toNanos(110)));
        wait.clear();
        assertEquals(0, wait.warningSeconds(other, 13, uuid, SECONDS.toNanos(120)));
        assertEquals(10, wait.warningSeconds(other, 13, uuid, SECONDS.toNanos(130)));
    }

    @Nested
    class Refresh {
        private final NetworkData network = new NetworkData();
        private final BlockMenu menu = mock(BlockMenu.class);
        private final Logger logger = mock(Logger.class);
        private final UUID secondId = UUID.randomUUID();
        private final MEStorageCellCache first = mock(MEStorageCellCache.class);
        private final MEStorageCellCache second = mock(MEStorageCellCache.class);
        private final MockedStatic<SlimeAEPlugin> plugin = mockStatic(SlimeAEPlugin.class);
        private final MockedStatic<StorageCacheUtils> blocks = mockStatic(StorageCacheUtils.class);
        private final MockedStatic<MEItemStorageCell> items = mockStatic(MEItemStorageCell.class);
        private final MockedStatic<MEStorageCellCache> cells = mockStatic(MEStorageCellCache.class);
        private NetworkInfo info;
        private ItemStack stack;
        private ItemStack other;
        private long deadline;

        @BeforeEach
        void setUp() {
            var instance = mock(SlimeAEPlugin.class);
            when(instance.getConfig()).thenReturn(new YamlConfiguration());
            when(instance.getLogger()).thenReturn(logger);
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            try (var menus = mockConstruction(AEMenu.class)) {
                info = new NetworkInfo(new Location(null, 1, 3, 4), Set.of(drive));
            }
            var machine = mock(MEDrive.class);
            when(machine.getId()).thenReturn("drive");
            when(machine.getMEItemStorageCellSlots()).thenReturn(new int[] {13, 14});
            network.AllStorageObjects.put(drive, machine);
            var data = mock(SlimefunBlockData.class);
            when(data.getSfId()).thenReturn("drive");
            blocks.when(() -> StorageCacheUtils.getBlock(drive)).thenReturn(data);
            blocks.when(() -> StorageCacheUtils.getMenu(drive)).thenReturn(menu);
            stack = mount(13, uuid);
            other = mount(14, secondId);
            when(first.getUuid()).thenReturn(uuid);
            when(second.getUuid()).thenReturn(secondId);
            items.when(() -> MEItemStorageCell.getStorageFast(other)).thenReturn(second);
            cells.when(() -> MEStorageCellCache.describeLoad(uuid)).thenReturn("tpl_id=27");
            deadline = System.nanoTime() + SECONDS.toNanos(60);
        }

        @AfterEach
        void tearDown() {
            cells.close();
            items.close();
            blocks.close();
            plugin.close();
        }

        private ItemStack mount(int slot, UUID id) {
            ItemStack item = mock(ItemStack.class);
            when(menu.getItemInSlot(slot)).thenReturn(item);
            items.when(() -> MEItemStorageCell.isStorageCell(item)).thenReturn(true);
            items.when(() -> MEItemStorageCell.isCurrentServer(item)).thenReturn(true);
            cells.when(() -> MEStorageCellCache.uuidOf(item)).thenReturn(id);
            return item;
        }

        @Test
        void prefetchesLaterSlotsButKeepsThePreviousInventoryUntilReady() {
            var previous = info.getStorage();
            items.when(() -> MEItemStorageCell.getStorageFast(stack)).thenReturn(null, null, first);
            info.driveWait.warningSeconds(drive, 13, uuid, System.nanoTime() - SECONDS.toNanos(11));
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            var stale = info.getStorageRefreshState();
            verify(second).retainFor(stale);
            info.setNeedsStorageUpdate(true);
            cells.verify(() -> MEStorageCellCache.releaseCells(stale));
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            assertSame(previous, info.getStorage());
            items.verify(() -> MEItemStorageCell.getStorageFast(other), times(2));
            verify(logger).warning(argThat((String line) -> line.contains("(2, 3, 4)")
                    && line.contains("槽位=13") && line.contains(uuid.toString()) && line.contains("tpl_id=27")));
            cells.verify(() -> MEStorageCellCache.syncLoadLore(stack, false), times(2));

            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(Set.of(first, second), info.getStorageCells().getStorages());
            assertNull(info.driveRecovery);
            verify(menu, never()).markDirty();
            cells.verify(() -> MEStorageCellCache.syncLoadLore(stack, true));
        }

        @Test
        void savesNewlyAssignedUuidOnceWithoutWaitingForAViewerOrLoreChange() {
            cells.when(() -> MEStorageCellCache.uuidOf(stack)).thenReturn(null, uuid);
            cells.when(() -> MEStorageCellCache.isLoadPending(uuid)).thenReturn(true);
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            verify(menu).markDirty();
            cells.when(() -> MEStorageCellCache.isLoadPending(uuid)).thenReturn(false);
            items.when(() -> MEItemStorageCell.getStorageFast(stack)).thenReturn(first);
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            verify(menu, times(1)).markDirty();
            assertEquals(Set.of(first, second), info.getStorageCells().getStorages());
        }

        @Test
        void retriesDeferredSlotsEvenWhileTheFirstReadIsBusy() {
            cells.when(() -> MEStorageCellCache.isLoadPending(uuid)).thenReturn(true);
            items.when(() -> MEItemStorageCell.getStorageFast(other)).thenReturn(null, null, second);
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            var state = info.getStorageRefreshState();
            assertEquals(1, state.waiting.size());
            assertEquals(1, state.deferred.size());
            cells.when(() -> MEStorageCellCache.isLoadPending(secondId)).thenReturn(true);
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(2, state.waiting.size());
            assertTrue(state.deferred.isEmpty());
            items.verify(() -> MEItemStorageCell.getStorageFast(stack));
            assertTrue(info.getStorageCells().getStorages().isEmpty());

            cells.when(() -> MEStorageCellCache.isLoadPending(uuid)).thenReturn(false);
            cells.when(() -> MEStorageCellCache.isLoadPending(secondId)).thenReturn(false);
            items.when(() -> MEItemStorageCell.getStorageFast(stack)).thenReturn(first);
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(Set.of(first, second), info.getStorageCells().getStorages());
        }

        @Test
        void isolatesOnlyFailedCellsAndRejoinsAfterRecoveryWithinBudget() {
            cells.when(() -> MEStorageCellCache.isLoadPending(uuid)).thenReturn(true);
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            cells.when(() -> MEStorageCellCache.isLoadPending(uuid)).thenReturn(false);
            cells.when(() -> MEStorageCellCache.hasLoadFailure(uuid)).thenReturn(true);
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(Set.of(second), info.getStorageCells().getStorages());
            verify(logger).warning(contains("已隔离"));
            var healthy = info.getStorage();
            info.driveRecovery.nextCheck = System.nanoTime();
            network.tickDriveRecoveryUntil(info, System.nanoTime());
            assertEquals(0, info.driveRecovery.index);
            network.tickDriveRecoveryUntil(info, deadline);
            assertFalse(info.needsStorageUpdate());
            assertFalse(info.needsDriveRecovery());
            assertSame(healthy, info.getStorage());

            items.when(() -> MEItemStorageCell.getStorageFast(stack)).thenReturn(first);
            cells.when(() -> MEStorageCellCache.hasLoadFailure(uuid)).thenReturn(false);
            info.driveRecovery.nextCheck = System.nanoTime();
            network.tickDriveRecoveryUntil(info, deadline);
            assertTrue(info.needsStorageUpdate());
            assertSame(healthy, info.getStorage());
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertNull(info.driveRecovery);
            assertEquals(Set.of(first, second), info.getStorageCells().getStorages());
            cells.verify(() -> MEStorageCellCache.syncLoadLore(stack, true), atLeastOnce());
        }

        @Test
        void stalledReadStopsBlockingTheNetworkWithoutCancellingTheRequest() {
            cells.when(() -> MEStorageCellCache.isLoadPending(uuid)).thenReturn(true);
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            assertNull(info.driveRecovery);
            cells.when(() -> MEStorageCellCache.isReadStalled(uuid)).thenReturn(true);
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(Set.of(second), info.getStorageCells().getStorages());
            verify(logger).warning(contains("继续后台读取"));
            cells.verify(() -> MEStorageCellCache.clearCache(uuid), never());

            cells.when(() -> MEStorageCellCache.isLoadPending(uuid)).thenReturn(false);
            cells.when(() -> MEStorageCellCache.isReadStalled(uuid)).thenReturn(false);
            items.when(() -> MEItemStorageCell.getStorageFast(stack)).thenReturn(first);
            info.driveRecovery.nextCheck = System.nanoTime();
            network.tickDriveRecoveryUntil(info, deadline);
            assertTrue(info.needsStorageUpdate());
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(Set.of(first, second), info.getStorageCells().getStorages());
        }

        @Test
        void swappedCellInvalidatesTheScanBeforeTheOldRequestFinishes() {
            cells.when(() -> MEStorageCellCache.isLoadPending(uuid)).thenReturn(true);
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            var stale = info.getStorageRefreshState();
            var replacement = mount(13, UUID.randomUUID());
            var newCell = mock(MEStorageCellCache.class);
            items.when(() -> MEItemStorageCell.getStorageFast(replacement)).thenReturn(newCell);
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            assertNull(info.getStorageRefreshState());
            cells.verify(() -> MEStorageCellCache.releaseCells(stale));
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(Set.of(newCell, second), info.getStorageCells().getStorages());
            items.verify(() -> MEItemStorageCell.getStorageFast(stack));
        }

        @Test
        void replacingAPrefetchedCellWithoutAClickCannotPublishOrKeepTheOldCell() {
            when(menu.getItemInSlot(13)).thenReturn(null);
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            var previous = info.getStorage();
            assertTrue(previous.getStorages().contains(second));
            when(menu.getItemInSlot(13)).thenReturn(stack);
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            var stale = info.getStorageRefreshState();
            var replacementId = UUID.randomUUID();
            var replacement = mount(14, replacementId);
            var newCell = mock(MEStorageCellCache.class);
            when(newCell.getUuid()).thenReturn(replacementId);
            items.when(() -> MEItemStorageCell.getStorageFast(replacement)).thenReturn(newCell);
            items.when(() -> MEItemStorageCell.getStorageFast(stack)).thenReturn(first);

            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            cells.verify(() -> MEStorageCellCache.releaseCells(stale));
            assertFalse(info.isStorageRefreshPending());
            assertSame(previous, info.getStorage());
            assertFalse(previous.getStorages().contains(second));
            assertTrue(info.getStorageCells().getStorages().isEmpty());
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(Set.of(first, newCell), info.getStorageCells().getStorages());
        }

        @Test
        void malformedUuidDoesNotBlockTheNextSlotOrBindANewCell() {
            cells.when(() -> MEStorageCellCache.uuidOf(stack)).thenReturn(null);
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(Set.of(second), info.getStorageCells().getStorages());
            assertNotNull(info.driveRecovery);
            verify(logger).warning(contains("已隔离"));
            verify(menu, never()).markDirty();
        }

        @Test
        void waitingForAColdCellDoesNotKeepAReplacedCellWritable() {
            when(menu.getItemInSlot(13)).thenReturn(null);
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(Set.of(second), info.getStorageCells().getStorages());
            when(menu.getItemInSlot(13)).thenReturn(stack);
            cells.when(() -> MEStorageCellCache.isLoadPending(uuid)).thenReturn(true);
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            mount(14, UUID.randomUUID());
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            assertFalse(info.isStorageRefreshPending());
            assertFalse(info.getStorage().getStorages().contains(second));
            assertTrue(info.getStorageCells().getStorages().isEmpty());
        }

        @Test
        void rechecksCacheIdentityAfterWaitingEvenWhenTheUuidIsUnchanged() {
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            var replacement = mock(MEStorageCellCache.class);
            when(replacement.getUuid()).thenReturn(secondId);
            items.when(() -> MEItemStorageCell.getStorageFast(other)).thenReturn(replacement);
            items.when(() -> MEItemStorageCell.getStorageFast(stack)).thenReturn(first);
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            assertFalse(info.isStorageRefreshPending());
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(Set.of(first, replacement), info.getStorageCells().getStorages());
        }

        @Test
        void removingAnAlreadyScannedCellInvalidatesBothPublishedAndPendingViews() {
            plugin.when(SlimeAEPlugin::getNetworkData).thenReturn(network);
            network.locationToNetwork.put(drive, info);
            var block = mock(Block.class);
            when(block.getLocation()).thenReturn(drive);
            var machine = (MEDrive) network.AllStorageObjects.get(drive);
            doCallRealMethod().when(machine).newInstance(menu, block);
            machine.newInstance(menu, block);
            var handler = ArgumentCaptor.forClass(ChestMenu.MenuClickHandler.class);
            verify(menu).addMenuClickHandler(eq(14), handler.capture());
            when(menu.getItemInSlot(13)).thenReturn(null);
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertTrue(info.getStorage().getStorages().contains(second));
            when(menu.getItemInSlot(13)).thenReturn(stack);
            assertFalse(network.tickStorageRefreshUntil(info, deadline));
            var stale = info.getStorageRefreshState();
            assertTrue(stale.storageNoNetworks.getStorages().contains(second));

            try (var bukkit = mockStatic(Bukkit.class)) {
                bukkit.when(Bukkit::getScheduler).thenReturn(mock(BukkitScheduler.class));
                handler.getValue().onClick(null, 14, null, null);
            }
            cells.verify(() -> MEStorageCellCache.releaseCells(stale));
            assertFalse(info.isStorageRefreshPending());
            assertFalse(info.getStorage().getStorages().contains(second));
            assertTrue(info.getStorageCells().getStorages().isEmpty());
            when(menu.getItemInSlot(14)).thenReturn(null);
            items.when(() -> MEItemStorageCell.getStorageFast(stack)).thenReturn(first);
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(Set.of(first), info.getStorageCells().getStorages());
        }

        @Test
        void recoveryRechecksTheMountedCellAndStopsWhenPowerIsLost() {
            cells.when(() -> MEStorageCellCache.hasLoadFailure(uuid)).thenReturn(true);
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            info.driveRecovery.nextCheck = System.nanoTime();
            when(menu.locked()).thenReturn(true);
            network.tickDriveRecoveryUntil(info, deadline);
            assertFalse(info.needsStorageUpdate());
            when(menu.locked()).thenReturn(false);
            when(menu.getItemInSlot(13)).thenReturn(null);
            info.driveRecovery.nextCheck = System.nanoTime();
            network.tickDriveRecoveryUntil(info, deadline);
            assertTrue(info.needsStorageUpdate());
            assertNull(info.driveRecovery);
            items.verify(() -> MEItemStorageCell.getStorageFast(stack));
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertEquals(Set.of(second), info.getStorageCells().getStorages());

            when(menu.getItemInSlot(13)).thenReturn(stack);
            assertTrue(network.tickStorageRefreshUntil(info, deadline));
            assertNotNull(info.driveRecovery);
            info.setNeedsStorageUpdate(false);
            info.setPowered(false);
            assertNull(info.driveRecovery);
            info.setPowered(true);
            assertTrue(info.needsStorageUpdate());
        }
    }
}
