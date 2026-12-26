package me.ddggdd135.slimeae.core.commands.subcommands;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.SubCommand;
import me.ddggdd135.slimeae.api.database.v3.V3DatabaseManager;
import me.ddggdd135.slimeae.tasks.NetworkTickerTask;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;

public class StatusCommand extends SubCommand {
    @Override
    @Nonnull
    public String getName() {
        return "status";
    }

    @Override
    @Nonnull
    public String getDescription() {
        return "查看存储系统状态";
    }

    @Override
    @Nonnull
    public String getUsage() {
        return "/ae status [perf [start|stop]]";
    }

    @Override
    public boolean onCommand(
            @Nonnull CommandSender sender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        if (!sender.hasPermission("slimeae.admin")) {
            sender.sendMessage(ColorService.component("&c你没有权限使用这个命令"));
            return false;
        }
        if (args.length >= 2 && args[1].equalsIgnoreCase("perf")) {
            NetworkTickerTask ticker = SlimeAEPlugin.getNetworkTicker();
            if (args.length == 3 && args[2].equalsIgnoreCase("start")) {
                ticker.setMeasuring(true);
                sender.sendMessage(ColorService.component("&a已开始新一轮网络计时"));
            } else if (args.length == 2 || (args.length == 3 && args[2].equalsIgnoreCase("stop"))) {
                if (ticker.getMetrics() == null) {
                    sender.sendMessage(ColorService.component("&e请先执行 /ae status perf start"));
                } else {
                    ticker.getMetrics().report().forEach(line -> sender.sendMessage(ColorService.component(line)));
                    if (args.length == 3) ticker.setMeasuring(false);
                }
            } else {
                sender.sendMessage(ColorService.component(getUsage()));
            }
            return true;
        }
        V3DatabaseManager mgr = SlimeAEPlugin.getV3DatabaseManager();
        sender.sendMessage(ColorService.component("&6========== SlimeAE 存储状态 =========="));
        sender.sendMessage(
                ColorService.component("&e后端: &f" + mgr.getStorageConfig().getBackend()));
        try (Connection conn = mgr.getConnectionManager().getReadConnection()) {
            try (Statement stmt = conn.createStatement()) {
                try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM ae_v3_cell_meta")) {
                    if (rs.next()) {
                        sender.sendMessage(ColorService.component("&e存储元件总数: &f" + rs.getInt(1)));
                    }
                }
                try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM ae_v3_item_templates")) {
                    if (rs.next()) {
                        sender.sendMessage(ColorService.component("&e物品模板总数: &f" + rs.getInt(1)));
                    }
                }
                try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM ae_v3_cell_items")) {
                    if (rs.next()) {
                        sender.sendMessage(ColorService.component("&e物品存储行数: &f" + rs.getInt(1)));
                    }
                }
                try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM ae_v3_journal WHERE applied = 0")) {
                    if (rs.next()) {
                        sender.sendMessage(ColorService.component("&e待处理日志数: &f" + rs.getInt(1)));
                    }
                }
                try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM ae_v3_journal_archive")) {
                    if (rs.next()) {
                        sender.sendMessage(ColorService.component("&e归档日志行数: &f" + rs.getInt(1)));
                    }
                }
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT config_value FROM ae_v3_schema_info WHERE config_key = 'schema_version'")) {
                    if (rs.next()) {
                        sender.sendMessage(ColorService.component("&e数据库版本: &fv" + rs.getString("config_value")));
                    }
                }
            }
        } catch (Exception e) {
            sender.sendMessage(ColorService.component("&c获取状态失败: " + e.getMessage()));
        }
        sender.sendMessage(ColorService.component("&6======================================"));
        return true;
    }

    @Override
    @Nullable public List<String> onTabComplete(
            @Nonnull CommandSender sender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        if (args.length == 2) return List.of("perf");
        if (args.length == 3 && args[1].equalsIgnoreCase("perf")) return List.of("start", "stop");
        return List.of();
    }
}
