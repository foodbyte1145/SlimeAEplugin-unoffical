package me.ddggdd135.slimeae.tasks;

import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import java.util.function.DoubleSupplier;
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
    private static final TickBudget BUDGET = new TickBudget();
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

        maintain(starting);
        if (!running) return;
        if (!queue.isEmpty()) queue.advance(deadline(budgetNanos));
        if (queue.isEmpty()) {
            running = false;
            Bukkit.getPluginManager().callEvent(new AEPostTaskEvent(type));
        }
    }

    protected abstract TickQueue.Work newWork(NetworkInfo info);

    protected void maintain(boolean starting) {}

    /** 两个主线程任务和网络刷新共享本 tick 的 MSPT 读数，空队列不读取。 */
    protected static long deadline(long budgetNanos) {
        long nanos = BUDGET.forTick(Bukkit.getCurrentTick(), budgetNanos, Bukkit::getAverageTickTime);
        return System.nanoTime() + nanos;
    }

    static final class TickBudget {
        private long sampledTick = Long.MIN_VALUE;
        private boolean busy;

        long forTick(int serverTick, long nanos, DoubleSupplier averageTickTime) {
            if (serverTick != sampledTick) {
                busy = averageTickTime.getAsDouble() >= 45.0;
                sampledTick = serverTick;
            }
            return busy ? nanos / 2 : nanos;
        }
    }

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
