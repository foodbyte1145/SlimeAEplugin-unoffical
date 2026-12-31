package me.ddggdd135.slimeae.core.commands.subcommands;

import java.util.List;
import java.util.UUID;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.SubCommand;
import me.ddggdd135.slimeae.api.database.v3.RepairTask;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;

public class RepairCommand extends SubCommand {
    @Override
    @Nonnull
    public String getName() {
        return "repair";
    }

    @Override
    @Nonnull
    public String getDescription() {
        return "检测并修复数据库损坏";
    }

    @Override
    @Nonnull
    public String getUsage() {
        return "/ae repair [--level=N] [--dry-run] [--cell=<uuid>]";
    }

    @Override
    public boolean onCommand(
            @Nonnull CommandSender sender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        if (!sender.hasPermission("slimeae.admin")) {
            sender.sendMessage(ColorService.component("&c你没有权限使用这个命令"));
            return false;
        }
        int level = 4;
        boolean dryRun = false;
        String cellFilter = null;
        for (int i = 1; i < args.length; i++) {
            if (args[i].startsWith("--level=")) {
                try {
                    level = Integer.parseInt(args[i].substring(8));
                } catch (NumberFormatException ignored) {
                }
            } else if ("--dry-run".equals(args[i])) {
                dryRun = true;
            } else if (args[i].startsWith("--cell=")) {
                String value = args[i].substring(7);
                try {
                    UUID.fromString(value);
                    cellFilter = value;
                } catch (IllegalArgumentException ignored) {
                    sender.sendMessage(ColorService.component("&c无效的元件 UUID"));
                    return false;
                }
            }
        }
        sender.sendMessage(ColorService.component("&e开始修复检查 (level=" + level + ", dry-run=" + dryRun
                + (cellFilter == null ? "" : ", cell=" + cellFilter) + ")..."));
        var mgr = SlimeAEPlugin.getV3DatabaseManager();
        RepairTask task = new RepairTask(
                mgr.getConnectionManager(), mgr.getSchemaManager().getDDL(), level, dryRun, cellFilter);
        // 第 5 级需要反序列化 CUSTOM 模板，放到后台线程以免阻塞主线程。
        final boolean isDryRun = dryRun;
        if (level >= 5) {
            Bukkit.getScheduler().runTaskAsynchronously(SlimeAEPlugin.getInstance(), () -> {
                List<String> report = task.run();
                Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> finish(sender, report, task, isDryRun));
            });
        } else {
            finish(sender, task.run(), task, dryRun);
        }
        return true;
    }

    private void finish(@Nonnull CommandSender sender, @Nonnull List<String> report,
                        @Nonnull RepairTask task, boolean dryRun) {
        for (String line : report) {
            sender.sendMessage(ColorService.component("&7" + line));
        }
        if (!dryRun) {
            for (UUID uuid : task.getTouchedCells()) MEStorageCellCache.clearCache(uuid);
        }
        sender.sendMessage(ColorService.component("&a修复检查完成"));
    }

    @Override
    @Nullable public List<String> onTabComplete(
            @Nonnull CommandSender sender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        if (args.length == 2)
            return List.of("--level=0", "--level=1", "--level=2", "--level=3", "--level=4", "--level=5", "--dry-run",
                    "--cell=");
        if (args.length == 3) return List.of("--dry-run", "--cell=");
        return List.of();
    }
}
