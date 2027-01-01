package me.ddggdd135.slimeae.core.commands.subcommands;

import java.util.List;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.SubCommand;
import me.ddggdd135.slimeae.core.managers.PlayerSoundManager;
import me.ddggdd135.slimeae.utils.ColorService;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** 设置玩家个人「下单完成」音效，支持自定义资源包空间命名 ID、音量与音调。 */
public class SetSoundCommand extends SubCommand {
    @Override
    @Nonnull
    public String getName() {
        return "setsound";
    }

    @Override
    @Nonnull
    public String getDescription() {
        return "设置个人下单完成音效";
    }

    @Override
    @Nonnull
    public String getUsage() {
        return "/ae setsound <音效ID|reset|none> [音量] [音调]";
    }

    @Override
    public boolean onCommand(
            @Nonnull CommandSender sender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ColorService.component("&c该命令仅玩家可使用"));
            return false;
        }
        PlayerSoundManager manager = SlimeAEPlugin.getPlayerSoundManager();
        if (args.length == 1) {
            PlayerSoundManager.Setting current = manager.get(player.getUniqueId());
            String status = current.isDisabled() ? "&c已关闭"
                    : "&e" + current.sound() + " &7(音量=" + current.volume() + ", 音调=" + current.pitch() + ")";
            player.sendMessage(ColorService.component("&a当前下单完成音效: " + status));
            player.sendMessage(ColorService.component("&7用法: " + getUsage()));
            player.sendMessage(ColorService.component("&7reset=恢复默认，none=关闭，&e支持命名空间！&7省略则默认 minecraft"));
            return true;
        }
        if (args.length > 4) {
            player.sendMessage(ColorService.component("&c用法: " + getUsage()));
            return false;
        }
        try {
            PlayerSoundManager.Setting setting = PlayerSoundManager.parse(
                    args[1], args.length >= 3 ? args[2] : null, args.length >= 4 ? args[3] : null);
            manager.set(player.getUniqueId(), setting);
            if (setting.isDisabled()) {
                player.sendMessage(ColorService.component("&a已关闭下单完成音效"));
            } else if (setting.isDefault()) {
                player.sendMessage(ColorService.component("&a已恢复默认下单完成音效: &e" + setting.sound()));
            } else {
                player.sendMessage(ColorService.component("&a下单完成音效已设为 &e" + setting.sound()
                        + " &7(音量=" + setting.volume() + ", 音调=" + setting.pitch() + ")"));
            }
            return true;
        } catch (IllegalArgumentException e) {
            player.sendMessage(ColorService.component("&c" + e.getMessage()));
            player.sendMessage(ColorService.component("&7用法: " + getUsage()));
            return false;
        }
    }

    @Override
    @Nullable public List<String> onTabComplete(
            @Nonnull CommandSender sender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        if (args.length == 2) {
            return List.of("reset", "none", "minecraft:entity.player.levelup",
                    "minecraft:entity.experience_orb.pickup", "minecraft:block.note_block.pling");
        }
        if (args.length == 3) return List.of("1.0", "0.5", "2.0");
        if (args.length == 4) return List.of("1.0", "0.5", "1.5", "2.0");
        return List.of();
    }
}
