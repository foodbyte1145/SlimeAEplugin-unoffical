package me.ddggdd135.slimeae.core.commands.subcommands;

import static org.mockito.Mockito.*;

import java.util.UUID;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import me.ddggdd135.slimeae.utils.ColorService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

class ViewitemsCommandTest {
    enum Scenario { OPEN_CIRCUIT, TIMEOUT, PROGRESS, SWAPPED }

    @ParameterizedTest
    @EnumSource(Scenario.class)
    void reportsFailuresOnlyWhileHoldingTheOriginalCell(Scenario scenario) {
        UUID uuid = UUID.randomUUID();
        var player = mock(Player.class);
        var inventory = mock(PlayerInventory.class);
        var view = mock(InventoryView.class);
        var held = new ItemStack(Material.PAPER);
        var other = new ItemStack(Material.BOOK);
        when(player.hasPermission("slimeae.viewitems")).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(held);
        when(player.getOpenInventory()).thenReturn(view);
        when(view.getTopInventory()).thenReturn(mock(Inventory.class));

        var scheduler = mock(BukkitScheduler.class);
        var plugin = mock(SlimeAEPlugin.class);
        var task = mock(BukkitTask.class);
        when(task.getTaskId()).thenReturn(7);
        when(scheduler.runTaskTimer(same(plugin), any(Runnable.class), eq(1L), eq(5L))).thenReturn(task);
        try (var bukkit = mockStatic(Bukkit.class);
                var instance = mockStatic(SlimeAEPlugin.class);
                var cells = mockStatic(MEItemStorageCell.class);
                var cache = mockStatic(MEStorageCellCache.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            instance.when(SlimeAEPlugin::getInstance).thenReturn(plugin);
            cells.when(() -> MEItemStorageCell.awaitStorage(same(player), eq(uuid), any(), any(), any(), any()))
                    .thenCallRealMethod();
            cells.when(() -> MEItemStorageCell.cancelWait(player)).thenCallRealMethod();
            cells.when(() -> MEItemStorageCell.isStorageCell(any())).thenReturn(true);
            cells.when(() -> MEItemStorageCell.isCurrentServer(any())).thenReturn(true);
            cache.when(() -> MEStorageCellCache.identifyCell(held)).thenReturn(uuid);
            cache.when(() -> MEStorageCellCache.uuidOf(same(held))).thenReturn(uuid);
            cache.when(() -> MEStorageCellCache.uuidOf(same(other))).thenReturn(UUID.randomUUID());
            new ViewitemsCommand().onCommand(player, mock(Command.class), "ae", new String[] {"viewitems"});
            var waiter = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskTimer(same(plugin), waiter.capture(), eq(1L), eq(5L));

            if (scenario == Scenario.SWAPPED) when(inventory.getItemInMainHand()).thenReturn(other);
            if (scenario == Scenario.OPEN_CIRCUIT) {
                cache.when(() -> MEStorageCellCache.isAwaitingProbe(uuid)).thenReturn(true);
                cache.when(() -> MEStorageCellCache.syncLoadLore(held, false)).thenReturn(true);
            }
            if (scenario == Scenario.PROGRESS) {
                for (int i = 1; i < 120; i++) waiter.getValue().run();
                cache.when(() -> MEStorageCellCache.loadProgress(uuid)).thenReturn(128);
                waiter.getValue().run();
            }
            if (scenario == Scenario.TIMEOUT || scenario == Scenario.PROGRESS) {
                for (int i = 1; i < 120; i++) waiter.getValue().run();
                verify(scheduler, never()).cancelTask(anyInt());
            }
            waiter.getValue().run();
            verify(scheduler).cancelTask(7);
            var failed = scenario == Scenario.SWAPPED ? never() : times(1);
            cache.verify(() -> MEStorageCellCache.logViewFailure(eq(uuid), anyLong()), failed);
            verify(player, failed).sendMessage(ColorService.component("&c元件读取失败，请稍后重试或联系管理员。"));
            verify(inventory, times(scenario == Scenario.OPEN_CIRCUIT ? 1 : 0)).setItemInMainHand(same(held));
            cache.verify(() -> MEStorageCellCache.syncLoadLore(same(other), anyBoolean()), never());
        }
    }
}
