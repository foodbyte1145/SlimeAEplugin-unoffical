package me.ddggdd135.slimeae.tasks;

import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.enums.AETaskType;
import me.ddggdd135.slimeae.api.events.AEPostTaskEvent;
import me.ddggdd135.slimeae.api.events.AEPreTaskEvent;
import me.ddggdd135.slimeae.core.NetworkInfo;
import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;

/** 逻辑轮次遵循 Slimefun 间隔，未完成的轮次每个服务器 tick 续跑，前后事件各发一次。 */
abstract class NetworkTickLoop implements Runnable {
    private final TickQueue queue = new TickQueue(System::nanoTime);
    private final AETaskType type;
    private final long budgetNanos;
    private BukkitTask timer;
    private int tickRate;
    private int delay;
    private volatile boolean halted;
    private volatile boolean paused;
    private boolean running;
    protected long tick;

    NetworkTickLoop(AETaskType type, long budgetNanos) {
        this.type = type;
        this.budgetNanos = budgetNanos;
    }

    public void start(@Nonnull SlimeAEPlugin plugin) {
        tickRate = Math.max(1, Slimefun.getCfg().getInt("URID.custom-ticker-delay"));
        timer = Bukkit.getScheduler().runTaskTimer(plugin, this, 10L, 1L);
    }

    @Override
    public final void run() {
        try {
            run0();
        } catch (Exception | LinkageError e) {
            SlimeAEPlugin.getInstance().getLogger().log(Level.SEVERE, "Failed to tick " + type, e);
        }
    }

    public final void run0() {
        if (paused || halted) return;
        if (delay > 0) delay--;
        boolean starting = !running && delay == 0;
        if (starting) {
            delay = tickRate;
            AEPreTaskEvent event = new AEPreTaskEvent(type);
            Bukkit.getPluginManager().callEvent(event);
            if (event.isCancelled()) return;
            running = true;
            tick++;
            for (NetworkInfo info : SlimeAEPlugin.getNetworkData().AllNetworkData) {
                if (info.isDisposed()) continue;
                TickQueue.Work work = newWork(info);
                if (work != null) queue.add(work);
            }
        }

        // 接近 50ms 时缩短本轮切片，保留最低进度，不能把慢服上的设备完全饿死。
        boolean busy = Bukkit.getAverageTickTime() >= 45.0;
        maintain(starting, busy);
        if (!running) return;
        queue.advance(System.nanoTime() + (busy ? budgetNanos / 2 : budgetNanos));
        if (queue.isEmpty()) {
            running = false;
            Bukkit.getPluginManager().callEvent(new AEPostTaskEvent(type));
        }
    }

    protected abstract TickQueue.Work newWork(NetworkInfo info);

    protected void maintain(boolean starting, boolean busy) {}

    public boolean isHalted() {
        return halted;
    }

    public void halt() {
        halted = true;
        if (timer != null) timer.cancel();
    }

    public int getTickRate() {
        return tickRate;
    }

    public boolean isPaused() {
        return paused;
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
    }
}
