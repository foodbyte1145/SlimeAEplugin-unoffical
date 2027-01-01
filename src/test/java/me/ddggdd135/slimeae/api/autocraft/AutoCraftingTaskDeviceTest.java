package me.ddggdd135.slimeae.api.autocraft;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.ConcurrentHashSet;
import me.ddggdd135.slimeae.api.database.v3.CraftTaskPersistence;
import me.ddggdd135.slimeae.api.interfaces.IMERealCraftDevice;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.CookingAllocator;
import me.ddggdd135.slimeae.libs.gugulib.api.AEMenu;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.ToastUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

class AutoCraftingTaskDeviceTest {
    private final UUID owner = UUID.randomUUID();
    private final CraftingRecipe recipe = mock(CraftingRecipe.class);
    private final Location loc = mock(Location.class);
    private final Block block = mock(Block.class);
    private final SlimefunBlockData data = mock(SlimefunBlockData.class);
    private NetworkInfo info;
    private final CookingAllocator device = mock(CookingAllocator.class);
    private final MockedStatic<SlimeAEPlugin> plugin = mockStatic(SlimeAEPlugin.class);
    private final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
    private final MockedStatic<StorageCacheUtils> cache = mockStatic(StorageCacheUtils.class);
    private final MockedStatic<SlimefunItem> registry = mockStatic(SlimefunItem.class);
    private final MockedConstruction<AEMenu> menus = mockConstruction(AEMenu.class, (menu, context) -> {
        var inventory = mock(Inventory.class);
        when(menu.getInventory()).thenReturn(inventory);
    });

    @BeforeEach
    void setUp() {
        var instance = mock(SlimeAEPlugin.class);
        var logger = mock(Logger.class);
        var plugins = mock(PluginManager.class);
        var scheduler = mock(BukkitScheduler.class);
        when(instance.getLogger()).thenReturn(logger);
        when(instance.getConfig()).thenReturn(new YamlConfiguration());
        plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        info = mock(NetworkInfo.class);
        when(info.isCurrentNetwork()).thenReturn(true);
        when(info.getAutoCraftingSessions()).thenReturn(new ConcurrentHashSet<>());
        when(info.addAutoCraftingTask(any())).thenReturn(true);
        when(recipe.getCraftType()).thenReturn(CraftType.COOKING);
        when(loc.isChunkLoaded()).thenReturn(true);
        when(loc.getBlock()).thenReturn(block);
        when(block.getLocation()).thenReturn(loc);
        when(data.isDataLoaded()).thenReturn(true);
        when(data.getSfId()).thenReturn("device");
        cache.when(() -> StorageCacheUtils.getBlock(loc)).thenReturn(data);
        registry.when(() -> SlimefunItem.getById("device")).thenReturn(device);
    }

    @AfterEach
    void tearDown() {
        menus.close();
        registry.close();
        cache.close();
        bukkit.close();
        plugin.close();
    }

    private AutoCraftingTask restore(boolean cancelling) {
        var step = new CraftStep(recipe, 0);
        step.addRunningDevice(loc);
        var task = AutoCraftingTask.restore(owner, info, recipe, 1, new ArrayList<>(List.of(step)),
                Map.of(), Set.of(), new ItemStorage(), 0, 63, cancelling, 1, null, 1);
        assertTrue(task.start());
        return task;
    }

    @Test
    void lostOwnershipDuringPollStopsTheOrderWithoutCreatingARefund() {
        var task = restore(false);
        var player = mock(Player.class);
        UUID playerId = UUID.randomUUID();
        task.setOwnerPlayer(playerId);
        bukkit.when(() -> Bukkit.getPlayer(playerId)).thenReturn(player);
        when(player.isOnline()).thenReturn(true);
        when(player.getLocation()).thenReturn(loc);
        when(device.ownsCraft(block, recipe, owner)).thenReturn(true, false);
        try (var toasts = mockStatic(ToastUtils.class)) {
            task.moveNext(1);
            assertTrue(task.isCancelling());
            assertFalse(task.hasNext());
            task.complete();
            task.dispose();
            toasts.verify(() -> ToastUtils.sendToast(same(player), any(), eq("&c任务中断！原因：设备占用丢失")));
            toasts.verifyNoMoreInteractions();
            verify(player).playSound(loc, "block.anvil.land", 1.0f, 1.0f);
        }
        assertTrue(task.getStorage().getStorageUnsafe().isEmpty());
        verify(device, never()).finishCrafting(block);
        verify(device, never()).cancelCrafting(block);
    }

    @Test
    void cancellationWaitsForChunkAndBlockDataBeforeReleasingOnlyItsOwnDevice() {
        var task = restore(true);
        when(loc.isChunkLoaded()).thenReturn(false);
        task.moveNext(1);
        assertTrue(task.hasNext());
        cache.verify(() -> StorageCacheUtils.getBlock(loc), never());
        when(loc.isChunkLoaded()).thenReturn(true);
        when(data.isDataLoaded()).thenReturn(false);
        task.moveNext(1);
        assertTrue(task.hasNext());
        cache.verify(() -> StorageCacheUtils.requestLoad(data), atLeastOnce());
        verifyNoInteractions(device);
        when(data.isDataLoaded()).thenReturn(true);
        when(device.ownsCraft(block, recipe, owner)).thenReturn(true);
        task.moveNext(1);
        assertEquals(TaskState.DISPOSED, task.getTaskState());
        verify(device).cancelCrafting(block);
    }

    @Test
    void suspensionSettlesOnlyTheOriginalOrdersFinishedBatch() {
        var persistence = mock(CraftTaskPersistence.class);
        plugin.when(SlimeAEPlugin::getCraftTaskPersistence).thenReturn(persistence);
        when(persistence.saveSuspended(any())).thenReturn(true);
        var product = mock(ItemKey.class);
        var outputs = new ItemHashMap<Long>();
        outputs.putKey(product, 2L);
        when(recipe.getOutputAmounts()).thenReturn(outputs);
        when(device.ownsCraft(block, recipe, owner)).thenReturn(true);
        when(device.isFinished(block)).thenReturn(true);
        when(device.getFinishedCraftingRecipe(block)).thenReturn(recipe);
        when(device.finishCrafting(block)).thenReturn(new ItemStorage(outputs));
        var task = restore(false);
        assertTrue(task.suspend());
        assertEquals(TaskState.SUSPENDED, task.getTaskState());
        assertEquals(2L, task.getStorage().getStorageUnsafe().getKey(product));
        assertFalse(task.hasNext());
        assertTrue(task.suspend());
        verify(device).finishCrafting(block);
        verify(persistence).saveSuspended(task);
    }

    @Test
    void anotherOrderAtTheSameLocationCannotBeCollectedOrCancelled() {
        var task = restore(false);
        when(device.ownsCraft(block, recipe, owner)).thenReturn(false);
        task.dispose();
        verify(device, never()).cancelCrafting(block);
        var stale = restore(true);
        stale.moveNext(1);
        assertEquals(TaskState.DISPOSED, stale.getTaskState());
        verify(device, never()).isFinished(block);
        verify(device, never()).finishCrafting(block);
        verify(device, never()).cancelCrafting(block);
    }

    @Test
    void targetMenuReadFailureReturnsTheEntireUnsentBatch() {
        var allocator = mock(CookingAllocator.class, CALLS_REAL_METHODS);
        var target = mock(Block.class);
        var targetLoc = mock(Location.class);
        when(target.getLocation()).thenReturn(targetLoc);
        when(targetLoc.isChunkLoaded()).thenReturn(true);
        doReturn(target).when(allocator).getTargetBlock(block);
        var failure = new IllegalStateException("menu unavailable");
        cache.when(() -> StorageCacheUtils.getMenu(targetLoc)).thenThrow(failure);
        var key = mock(ItemKey.class);
        var batch = new ItemStorage();
        batch.addItem(key, 9);

        assertFalse(allocator.startCrafting(block, recipe, batch, owner));
        assertFalse(allocator.ownsCraft(block, recipe, owner));
        assertEquals(9L, batch.getStorageUnsafe().getKey(key));
        verify(SlimeAEPlugin.getInstance().getLogger()).log(eq(Level.SEVERE), anyString(), same(failure));
    }

    @Test
    void failedTransferRefundsOnlyTheUnsentRemainderIfRecoveryAlsoFails() {
        verifyFailedTransfer(true, true);
    }

    @Test
    void failedTransferReturnsRecoveredInputsAndTheUnsentRemainder() {
        verifyFailedTransfer(true, false);
    }

    @Test
    void missingAllocatorDuringSaveRollsBackTheWholeDelivery() {
        cache.when(() -> StorageCacheUtils.getBlock(loc)).thenReturn(null);
        verifyFailedTransfer(false, false);
    }

    private void verifyFailedTransfer(boolean interruptPush, boolean interruptRecovery) {
        var allocator = mock(CookingAllocator.class, CALLS_REAL_METHODS);
        var target = mock(Block.class);
        var targetLoc = mock(Location.class);
        var menu = mock(BlockMenu.class);
        when(target.getLocation()).thenReturn(targetLoc);
        when(targetLoc.isChunkLoaded()).thenReturn(true);
        doReturn(target).when(allocator).getTargetBlock(block);
        cache.when(() -> StorageCacheUtils.getMenu(targetLoc)).thenReturn(menu);
        var template = new ItemStack(Material.STONE) {
            @Override public int hashCode() { return 1; }
            @Override public boolean isSimilar(ItemStack other) { return other.getType() == Material.STONE; }
        };
        var key = ItemKey.fromSingle(template);
        var inputs = new ItemStack[] {template.asQuantity(4), template.asQuantity(3), template.asQuantity(2)};
        when(recipe.getInput()).thenReturn(inputs);
        when(recipe.getOutput()).thenReturn(new ItemStack[0]);
        var batch = new ItemStorage(inputs);
        var destination = new ItemStorage() {
            @Override
            public void pushItem(ItemStack[] items) {
                pushItem(items[0]);
                if (interruptPush) {
                    addItem(key, 1);
                    items[1].setAmount(2);
                    throw new IllegalStateException("interrupted on second stack");
                }
                pushItem(items[1]);
                pushItem(items[2]);
            }

            @Override
            public ItemStorage takeItem(ItemRequest[] requests) {
                if (interruptRecovery) throw new IllegalStateException("cannot withdraw");
                return super.takeItem(requests);
            }
        };
        try (var items = mockStatic(ItemUtils.class, CALLS_REAL_METHODS)) {
            items.when(() -> ItemUtils.getStorage(target, false, false)).thenReturn(destination);
            assertFalse(allocator.startCrafting(block, recipe, batch, owner));
            assertFalse(allocator.ownsCraft(block, recipe, owner));
            assertEquals(interruptRecovery ? 4L : 9L, batch.getStorageUnsafe().getOrDefault(key, 0L));
            assertEquals(interruptRecovery ? 5L : 0L, destination.getStorageUnsafe().getOrDefault(key, 0L));
        } finally {
            allocator.cancelCrafting(block);
        }
    }

    @Test
    void allocatorTracksTheTaskEvenWhenTheRecipeIsIdentical() {
        var allocator = mock(CookingAllocator.class, CALLS_REAL_METHODS);
        var target = mock(Block.class);
        var targetLoc = mock(Location.class);
        var menu = mock(BlockMenu.class);
        when(target.getLocation()).thenReturn(targetLoc);
        when(targetLoc.isChunkLoaded()).thenReturn(true);
        doReturn(target).when(allocator).getTargetBlock(block);
        cache.when(() -> StorageCacheUtils.getMenu(loc)).thenReturn(menu);
        cache.when(() -> StorageCacheUtils.getMenu(targetLoc)).thenReturn(menu);
        var inputs = new ItemStack[0];
        when(recipe.getInput()).thenReturn(inputs);
        when(recipe.getOutput()).thenReturn(inputs);
        try (var items = mockStatic(ItemUtils.class)) {
            items.when(() -> ItemUtils.getStorage(target, false, false)).thenReturn(new ItemStorage());
            items.when(() -> ItemUtils.trimItems(inputs)).thenReturn(inputs);
            assertTrue(allocator.startCrafting(block, recipe, new ItemStorage(), owner));
            cache.verify(() -> StorageCacheUtils.setData(loc, "cooking_task", owner.toString()));
            assertTrue(allocator.ownsCraft(block, recipe, owner));
            assertFalse(allocator.ownsCraft(block, recipe, UUID.randomUUID()));
            when(targetLoc.isChunkLoaded()).thenReturn(false);
            assertFalse(allocator.isFinished(block));
            assertTrue(allocator.ownsCraft(block, recipe, owner));
            when(targetLoc.isChunkLoaded()).thenReturn(true);
            when(target.getType()).thenReturn(Material.AIR);
            assertFalse(allocator.isFinished(block));
            assertFalse(allocator.ownsCraft(block, recipe, owner));
            cache.verify(() -> StorageCacheUtils.removeData(loc, "cooking_task"));
        } finally {
            allocator.cancelCrafting(block);
        }
    }

    @Test
    void olderDevicesDoNotHaveToPublishARecipeBeforeTheyFinish() {
        var old = mock(IMERealCraftDevice.class, CALLS_REAL_METHODS);
        when(old.startCrafting(block, recipe)).thenReturn(true);
        assertTrue(old.startCrafting(block, recipe, new ItemStorage(), owner));
        assertTrue(old.ownsCraft(block, recipe, owner));
    }
}
