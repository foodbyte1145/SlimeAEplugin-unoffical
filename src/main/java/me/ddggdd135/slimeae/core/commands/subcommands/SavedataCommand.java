package me.ddggdd135.slimeae.core.commands.subcommands;

import java.util.List;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.SubCommand;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;

public class SavedataCommand extends SubCommand {
    @Override
    @Nonnull
    public String getName() {
        return "savedata";
    }

    @Override
    @Nonnull
    public String getDescription() {
        return "保存AE数据";
    }

    @Override
    @Nonnull
    public String getUsage() {
        return "/ae savedata";
    }

    @Override
    public boolean onCommand(
            @Nonnull CommandSender commandSender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        if (!commandSender.hasPermission("slimeae.savedata")) {
            commandSender.sendMessage(ColorService.component("&a你没有权限使用这个命令"));
            return false;
        }

        commandSender.sendMessage(ColorService.component("&e正在后台保存ME存储元件数据..."));
        SlimeAEPlugin.getV3DatabaseManager().saveAllAsync(ok -> {
            java.util.concurrent.CompletableFuture<?> reskin = SlimeAEPlugin.getReskinDataController().saveAllAsync();
            reskin.whenComplete((ignored, error) -> Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                if (ok && error == null) {
                    commandSender.sendMessage(ColorService.component("&a成功保存ME存储元件数据"));
                } else {
                    commandSender.sendMessage(ColorService.component("&c保存失败，部分变更仍留在内存中，请查看控制台日志"));
                }
            }));
        });

        return false;
    }

    @Override
    @Nullable public List<String> onTabComplete(
            @Nonnull CommandSender commandSender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        return List.of();
    }
}
