package me.ddggdd135.slimeae.core.commands.subcommands;

import java.util.List;
import java.util.UUID;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.guguslimefunlib.libraries.colors.CMIChatColor;
import me.ddggdd135.guguslimefunlib.libraries.nbtapi.NBT;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.MEStorageCellStorageData;
import me.ddggdd135.slimeae.api.SubCommand;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** 清除手持存储元件中的异常 CUSTOM 模板数据，保留其他数据不变。 */
public class CleanCommand extends SubCommand {
    @Override
    @Nonnull
    public String getName() {
        return "clean";
    }

    @Override
    @Nonnull
    public String getDescription() {
        return "清理存储元件的异常CUSTOM模板数据";
    }

    @Override
    @Nonnull
    public String getUsage() {
        return "/ae clean customdata";
    }

    @Override
    public boolean onCommand(
            @Nonnull CommandSender commandSender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        if (!commandSender.hasPermission("slimeae.cleardata")) {
            commandSender.sendMessage(CMIChatColor.translate("&a你没有权限使用这个命令"));
            return false;
        }
        if (args.length < 2 || !"customdata".equalsIgnoreCase(args[1])) {
            commandSender.sendMessage(CMIChatColor.translate("&e用法:" + getUsage()));
            return false;
        }
        if (!(commandSender instanceof Player player)) {
            commandSender.sendMessage(CMIChatColor.translate("&e该命令只能由玩家手持存储元件执行"));
            return false;
        }

        ItemStack itemStack = player.getInventory().getItemInMainHand();
        if (!MEItemStorageCell.isStorageCell(itemStack)) {
            commandSender.sendMessage(CMIChatColor.translate("&e你确定你拿着存储元件？"));
            return false;
        }
        if (!MEItemStorageCell.isCurrentServer(itemStack)) {
            commandSender.sendMessage(CMIChatColor.translate("&e该存储元件不属于本服务器"));
            return false;
        }
        UUID uuid = NBT.get(itemStack, x -> {
            return x.getUUID(MEItemStorageCell.UUID_KEY);
        });
        if (uuid == null) {
            commandSender.sendMessage(CMIChatColor.translate("&e该存储元件尚未绑定数据"));
            return false;
        }

        int removed = SlimeAEPlugin.getStorageCellStorageDataController()
                .cleanCustomTemplates(uuid.toString());
        // 立即落盘 journal 并应用 checkpoint，使清理结果对后续 loadData 即刻生效
        SlimeAEPlugin.getV3DatabaseManager().forceCheckpoint();

        MEStorageCellCache.clearCache(uuid);
        MEStorageCellStorageData.clearCache(uuid);
        MEStorageCellCache.removeOversizeLore(itemStack);

        for (NetworkInfo info : SlimeAEPlugin.getNetworkData().AllNetworkData) {
            if (!info.isDisposed()) info.setNeedsStorageUpdate(true);
        }

        if (removed > 0) {
            commandSender.sendMessage(
                    CMIChatColor.translate("&a成功清除了 " + removed + " 条CUSTOM模板数据，元件已恢复正常"));
        } else {
            commandSender.sendMessage(CMIChatColor.translate("&a该元件没有需要清理的CUSTOM模板数据"));
        }
        return false;
    }

    @Override
    @Nullable public List<String> onTabComplete(
            @Nonnull CommandSender commandSender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        if (args.length == 2) return List.of("customdata");
        return List.of();
    }
}
