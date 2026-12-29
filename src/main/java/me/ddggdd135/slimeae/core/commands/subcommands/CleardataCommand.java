package me.ddggdd135.slimeae.core.commands.subcommands;

import java.util.List;
import java.util.UUID;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.MEStorageCellFilterData;
import me.ddggdd135.slimeae.api.MEStorageCellStorageData;
import me.ddggdd135.slimeae.api.SubCommand;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

public class CleardataCommand extends SubCommand {
    @Override
    @Nonnull
    public String getName() {
        return "cleardata";
    }

    @Override
    @Nonnull
    public String getDescription() {
        return "清空存储元件的数据";
    }

    @Override
    @Nonnull
    public String getUsage() {
        return "/ae cleardata <StorageCell_UUID>";
    }

    @Override
    public boolean onCommand(
            @Nonnull CommandSender commandSender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        if (!commandSender.hasPermission("slimeae.cleardata")) {
            commandSender.sendMessage(ColorService.component("&a你没有权限使用这个命令"));
            return false;
        }
        if (args.length == 1) {
            if (!(commandSender instanceof Player player)) {
                commandSender.sendMessage(ColorService.component("&e用法:" + getUsage()));
                return false;
            } else {
                ItemStack itemStack = player.getInventory().getItemInMainHand();
                if (itemStack.getType().isAir()) {
                    commandSender.sendMessage(ColorService.component("&e你是要清除空气吗？"));
                    return false;
                }

                if (!MEItemStorageCell.isStorageCell(itemStack) || !MEItemStorageCell.isCurrentServer(itemStack)
                        || MEItemStorageCell.isCreativeCellItem(itemStack) || MEItemStorageCell.getSize(itemStack) <= 0) {
                    commandSender.sendMessage(ColorService.component("&e你确定你拿着存储元件？"));
                    return false;
                }
                UUID uuid = MEStorageCellCache.uuidOf(itemStack);
                if (uuid == null) {
                    commandSender.sendMessage(ColorService.component("&e该存储元件尚未绑定数据"));
                    return false;
                }
                deleteCell(uuid);
                if (MEStorageCellCache.getMEStorageCellCache(uuid) == null) {
                    new MEStorageCellCache(new MEStorageCellStorageData(itemStack), new MEStorageCellFilterData(itemStack));
                }
                MEItemStorageCell.updateLore(itemStack);
                commandSender.sendMessage(ColorService.component("&a成功清除了存储元件数据"));

                return false;
            }
        }

        UUID uuid;
        try {
            uuid = UUID.fromString(args[1]);
        } catch (IllegalArgumentException e) {
            commandSender.sendMessage("UUID错误");
            return false;
        }
        deleteCell(uuid);
        commandSender.sendMessage(ColorService.component("&a成功清除了存储元件数据"));
        return false;
    }

    private static void deleteCell(UUID uuid) {
        MEStorageCellCache.clearForDeletion(uuid);
        SlimeAEPlugin.getStorageCellStorageDataController().delete(uuid);
        SlimeAEPlugin.getStorageCellFilterDataController().delete(uuid);
        for (var info : SlimeAEPlugin.getNetworkData().AllNetworkData) {
            if (!info.isDisposed()) {
                info.getStorage().invalidateStorageCache();
                info.setNeedsStorageUpdate(true);
            }
        }
    }

    @Override
    @Nullable public List<String> onTabComplete(
            @Nonnull CommandSender commandSender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        return List.of();
    }
}
