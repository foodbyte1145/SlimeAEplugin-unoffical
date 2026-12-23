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
import org.bukkit.Bukkit;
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

        // 查询异常 CUSTOM 模板 + 落盘 journal + 应用 checkpoint 全部放到 checkpoint 线程，
        // 避免异常元件（数千条 CUSTOM 行）阻塞主线程；完成后回主线程清缓存并刷新网络。
        String cellUuid = uuid.toString();
        commandSender.sendMessage(CMIChatColor.translate("&e正在异步清理CUSTOM模板数据，请稍候..."));
        SlimeAEPlugin.getV3DatabaseManager().submitCheckpointTask(() -> {
            int removed;
            try {
                removed = SlimeAEPlugin.getStorageCellStorageDataController()
                        .cleanCustomTemplates(cellUuid);
                // 立即落盘 journal 并应用 checkpoint，使清理结果对后续 loadData 即刻生效
                SlimeAEPlugin.getV3DatabaseManager().forceCheckpoint();
            } catch (Exception e) {
                SlimeAEPlugin.getInstance()
                        .getLogger()
                        .warning("Async clean customdata failed for " + cellUuid + ": " + e.getMessage());
                Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                    if (player.isOnline()) {
                        player.sendMessage(CMIChatColor.translate("&c清理失败，请查看后台日志"));
                    }
                });
                return;
            }
            Bukkit.getScheduler()
                    .runTask(SlimeAEPlugin.getInstance(), () -> finishClean(player, uuid, removed));
        });
        return false;
    }

    private void finishClean(@Nonnull Player player, @Nonnull UUID uuid, int removed) {
        MEStorageCellCache.clearCache(uuid);
        MEStorageCellStorageData.clearCache(uuid);
        // 清理期间玩家可能已换手或下线：仅当仍手持同一元件时才更新 lore
        if (player.isOnline()) {
            ItemStack held = player.getInventory().getItemInMainHand();
            UUID heldUuid = null;
            if (MEItemStorageCell.isStorageCell(held)) {
                heldUuid = NBT.get(held, x -> {
                    return x.getUUID(MEItemStorageCell.UUID_KEY);
                });
            }
            if (uuid.equals(heldUuid)) {
                MEStorageCellCache.removeOversizeLore(held);
            }
        }

        for (NetworkInfo info : SlimeAEPlugin.getNetworkData().AllNetworkData) {
            if (!info.isDisposed()) info.setNeedsStorageUpdate(true);
        }

        if (!player.isOnline()) return;
        if (removed > 0) {
            player.sendMessage(
                    CMIChatColor.translate("&a成功清除了 " + removed + " 条CUSTOM模板数据，元件已恢复正常"));
        } else {
            player.sendMessage(CMIChatColor.translate("&a该元件没有需要清理的CUSTOM模板数据"));
        }
    }

    @Override
    @Nullable public List<String> onTabComplete(
            @Nonnull CommandSender commandSender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        if (args.length == 2) return List.of("customdata");
        return List.of();
    }
}
