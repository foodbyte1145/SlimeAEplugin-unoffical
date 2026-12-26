package me.ddggdd135.slimeae.bench;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

/** 仅打入独立测试插件，三个待测版本可共用。只从本地控制台启停。 */
public final class TickProbe extends JavaPlugin implements Listener {
    private static final long DURATION = 600_000_000_000L;
    private TickWindow window;
    private boolean skipCommandTick;
    private long start;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)) return true;
        if (args.length != 1) return false;
        if (args[0].equalsIgnoreCase("start")) {
            if (window != null) {
                getLogger().info("已有采样在进行，提前结束请用 aetickprobe stop");
                return true;
            }
            window = new TickWindow();
            skipCommandTick = true;
            getLogger().info("从下一个完整 tick 开始采样，600 秒后自动汇总");
        } else if (args[0].equalsIgnoreCase("stop")) {
            if (window == null) getLogger().info("当前没有进行中的采样");
            else finish("手动结束", System.nanoTime());
        } else {
            return false;
        }
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTickEnd(ServerTickEndEvent event) {
        if (window == null) return;
        long now = System.nanoTime();
        if (skipCommandTick) {
            skipCommandTick = false;
            start = now;
            return;
        }
        boolean full = window.record(event.getTickDuration());
        if (now - start >= DURATION) finish("完成", now);
        else if (full) finish("样本达到上限，提前结束", now);
    }

    private void finish(String reason, long now) {
        TickWindow measured = window;
        window = null;
        long elapsedMillis = skipCommandTick ? 0 : (now - start) / 1_000_000;
        getLogger().info(reason + "，时长 " + elapsedMillis + " ms，" + measured.summary());
    }
}
