package me.ddggdd135.slimeae.core.commands.subcommands;

import static org.mockito.Mockito.*;

import java.util.List;
import java.util.UUID;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.database.v3.V3DatabaseManager;
import me.ddggdd135.slimeae.api.database.v3.V3StorageCellController;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.core.NetworkData;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import me.ddggdd135.slimeae.utils.ColorService;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

class CleanCommandTest {
    enum Header { LEGACY, CURRENT, NONE }

    @ParameterizedTest
    @EnumSource(Header.class)
    void cleanupOnlyReplacesTheLegacyPromptAndDoesNotAssumeRecovery(Header header) {
        var uuid = UUID.randomUUID();
        var plugin = mock(SlimeAEPlugin.class);
        var database = mock(V3DatabaseManager.class);
        var storage = mock(V3StorageCellController.class);
        var scheduler = mock(BukkitScheduler.class);
        var player = mock(Player.class);
        var inventory = mock(PlayerInventory.class);
        var held = mock(ItemStack.class);
        var meta = mock(ItemMeta.class);
        when(player.isOnline()).thenReturn(true);
        when(player.hasPermission("slimeae.cleardata")).thenReturn(true);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(held);
        when(held.getItemMeta()).thenReturn(meta);
        when(held.setItemMeta(meta)).thenReturn(true);
        var warning = ColorService.component("&c元件状态异常，请联系管理。");
        var original = Component.text("已有说明");
        when(meta.lore()).thenReturn(switch (header) {
            case LEGACY -> List.of(ColorService.component(MEStorageCellCache.OVERSIZE_LORE), original);
            case CURRENT -> List.of(warning, original);
            case NONE -> List.of(original);
        });
        try (var bukkit = mockStatic(Bukkit.class);
                var instance = mockStatic(SlimeAEPlugin.class);
                var items = mockStatic(MEItemStorageCell.class);
                var cache = mockStatic(MEStorageCellCache.class, call ->
                        call.getMethod().getName().equals("uuidOf") ? uuid : call.callRealMethod())) {
            instance.when(SlimeAEPlugin::getInstance).thenReturn(plugin);
            instance.when(SlimeAEPlugin::getV3DatabaseManager).thenReturn(database);
            instance.when(SlimeAEPlugin::getStorageCellStorageDataController).thenReturn(storage);
            instance.when(SlimeAEPlugin::getNetworkData).thenReturn(new NetworkData());
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            items.when(() -> MEItemStorageCell.isStorageCell(held)).thenReturn(true);
            items.when(() -> MEItemStorageCell.isCurrentServer(held)).thenReturn(true);
            new CleanCommand().onCommand(player, mock(Command.class), "ae", new String[] {"clean", "customdata"});
            var task = ArgumentCaptor.forClass(Runnable.class);
            verify(database).submitCheckpointTask(task.capture());
            verifyNoInteractions(storage);
            task.getValue().run();
            verify(storage).cleanCustomTemplates(uuid.toString());
            verify(scheduler).runTask(same(plugin), task.capture());
            task.getValue().run();
            cache.verify(() -> MEStorageCellCache.clearCache(uuid));
            cache.verify(() -> MEStorageCellCache.removeOversizeLore(any()), never());
            verify(inventory, times(1)).getItemInMainHand();
            if (header == Header.LEGACY) {
                verify(meta).lore(List.of(warning, original));
                verify(inventory).setItemInMainHand(held);
            } else {
                verify(held, never()).setItemMeta(any());
                verify(inventory, never()).setItemInMainHand(any());
            }
        }
    }
}
