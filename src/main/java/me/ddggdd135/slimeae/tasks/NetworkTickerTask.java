package me.ddggdd135.slimeae.tasks;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.LocationUtils;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.AutoCraftingTask;
import me.ddggdd135.slimeae.api.autocraft.TaskState;
import me.ddggdd135.slimeae.api.database.v3.CraftTaskPersistence;
import me.ddggdd135.slimeae.api.enums.AETaskType;
import me.ddggdd135.slimeae.api.events.AEPostTaskEvent;
import me.ddggdd135.slimeae.api.events.AEPreTaskEvent;
import me.ddggdd135.slimeae.api.interfaces.IMEController;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkData;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.integrations.networks.QuantumStorage;
import org.bukkit.Bukkit;
import org.bukkit.Location;

public class NetworkTickerTask implements Runnable {
    private static final int MAX_TRANSIENT_CONTROLLER_MISSES = 5;
    /** 所有网络共享的单帧刷新预算：存储与配方合计 8ms，避免按网络数量线性放大。 */
    private static final long SHARED_REFRESH_BUDGET_NANOS = 8_000_000L;
    private final AtomicBoolean refreshFollowUpScheduled = new AtomicBoolean(false);
    /** 轮转起点：预算耗尽时下一帧从下一个网络开始，防止大网络 starvation。 */
    private int refreshCursor = 0;
    public Object2IntOpenHashMap<Location> errorTimes = new Object2IntOpenHashMap<>();
    private int tickRate;
    private int errorResetTime = 2000;
    private boolean halted = false;

    private volatile boolean paused = false;
    private volatile long tick = 0;

    public void start(@Nonnull SlimeAEPlugin plugin) {
        this.tickRate = Slimefun.getCfg().getInt("URID.custom-ticker-delay");
        Bukkit.getScheduler().runTaskLater(SlimeAEPlugin.getInstance(), this, 10);
    }

    @Override
    public void run() {
        long startTime = System.currentTimeMillis();

        run0();

        if (halted) return;

        long elapsed = System.currentTimeMillis() - startTime;
        long nextDelay = Math.max(tickRate * 50L - elapsed, 0) / 50;

        Bukkit.getScheduler().runTaskLater(SlimeAEPlugin.getInstance(), this, nextDelay);
    }

    public void run0() {
        if (paused) {
            return;
        }

        try {
            // Run our ticker code
            if (!halted) {
                AEPreTaskEvent preTaskEventEvent = new AEPreTaskEvent(AETaskType.NETWORK_TICKER);
                Bukkit.getPluginManager().callEvent(preTaskEventEvent);
                if (preTaskEventEvent.isCancelled()) return;

                tick++;
                if (tick % errorResetTime == 0) errorTimes.clear();

                NetworkData networkData = SlimeAEPlugin.getNetworkData();
                // 错峰巡检只校验拓扑；稳态下不再对全网做存储/配方全量重建
                networkData.verifyTopology(tick);

                // ArrayList 快照：避免每 tick 的 HashSet 哈希计算与桶分配，同时保持快照语义；
                // 按轮转起点排列，存储与配方重建共用同一个绝对帧截止时间。
                long refreshDeadline = System.nanoTime() + SHARED_REFRESH_BUDGET_NANOS;
                List<NetworkInfo> allNetworkData = rotatedNetworks(networkData.AllNetworkData);
                for (NetworkInfo info : allNetworkData) {
                    if (info.isDisposed()) continue;

                    // 事件驱动的分阶段消费：拓扑 -> 存储 -> 配方。
                    // 配方重建按预算分帧推进；未完成时保留 needsRecipeUpdate，由轻量 follow-up 在后续 tick 继续。
                    if (info.needsChildrenUpdate()) {
                        if (!networkData.updateChildren(info)) continue;
                        info.setNeedsChildrenUpdate(false);
                        info.setNeedsStorageUpdate(true);
                        info.setNeedsRecipeUpdate(true);
                    }
                    if (info.needsStorageUpdate()
                            && networkData.tickStorageRefreshUntil(info, refreshDeadline)) {
                        info.setNeedsStorageUpdate(false);
                    }
                    if (info.needsRecipeUpdate()
                            && networkData.tickRecipeRefreshUntil(info, refreshDeadline)) {
                        info.setNeedsRecipeUpdate(false);
                    }

                    // 任务恢复与网络构造解耦，保持原有 160 tick 节奏；每个网络对象只查一次挂起任务，
                    // 避免在同一条主线程 tick 上反复同步执行 SQL 查询
                    if (tick % 160 == 0 && !info.isRestoreAttempted()) {
                        CraftTaskPersistence persistence = SlimeAEPlugin.getCraftTaskPersistence();
                        if (persistence != null) {
                            try {
                                // 查询失败返回 -1，此时不标记已尝试，下一轮自动重试。
                                if (persistence.tryRestore(info) >= 0) info.setRestoreAttempted(true);
                            } catch (Exception e) {
                                SlimeAEPlugin.getInstance()
                                        .getLogger()
                                        .log(Level.WARNING, "Failed to restore tasks for network", e);
                            }
                        } else {
                            info.setRestoreAttempted(true);
                        }
                    }
                    Location controller = info.getController();
                    // 区块卸载是临时状态：绝不销毁网络或挂起合成任务，否则在制材料会随内存任务消失。
                    // 保留 NetworkInfo 与全部任务，区块重新加载后 MEController.tick 会重建索引并自动继续 tick。
                    if (!controller.isChunkLoaded()) {
                        info.markControllerAvailable();
                        continue;
                    }
                    SlimefunBlockData slimefunBlockData = StorageCacheUtils.getBlock(controller);
                    if (slimefunBlockData == null) {
                        if (info.markControllerUnavailable() >= MAX_TRANSIENT_CONTROLLER_MISSES) {
                            info.dispose();
                        }
                        continue;
                    }

                    SlimefunItem slimefunItem = SlimefunItem.getById(slimefunBlockData.getSfId());
                    if (!(slimefunItem instanceof IMEController)) {
                        if (info.markControllerUnavailable() >= MAX_TRANSIENT_CONTROLLER_MISSES) {
                            info.dispose();
                        }
                        continue;
                    }
                    info.markControllerAvailable();
                    info.getVirtualCraftingDeviceUsed().clear();
                    info.updateTempStorage();

                    StorageCollection storageCollection = info.getStorage();
                    for (IStorage storage : storageCollection.getStorages()) {
                        if (storage instanceof QuantumStorage quantumStorage) {
                            quantumStorage.sync();
                        }
                    }

                    NetworkInfo finalInfo = info;
                    new ArrayList<>(info.getTickableChildren()).forEach(x -> {
                        int times = errorTimes.getOrDefault(x, 0);
                        if (times >= 4) {
                            return;
                        }

                        IMEObject imeObject =
                                SlimeAEPlugin.getNetworkData().AllNetworkBlocks.get(x);
                        if (imeObject == null) return;
                        try {
                            imeObject.onNetworkTick(x.getBlock(), finalInfo);
                        } catch (Exception | LinkageError e) {
                            SlimeAEPlugin.getInstance()
                                    .getLogger()
                                    .log(
                                            Level.SEVERE,
                                            e,
                                            () ->
                                                    "An Exception was caught while ticking the Network Tickers Task for SlimeAE, Block Location: "
                                                            + LocationUtils.locationToString(x));
                            times++;
                            errorTimes.put(x, times);
                        }
                    });

                    // tick autoCrafting：按优先级顺序执行（索引 0 最高），
                    // 高优先级任务先占用本 tick 的存储原料、真实设备与虚拟合成速度。
                    for (AutoCraftingTask task : info.getOrderedAutoCraftingTasks()) {
                        TaskState state = task.getTaskState();
                        if (state == TaskState.DISPOSED || state == TaskState.SUSPENDED) continue;
                        if (!task.hasNext()) {
                            task.complete();
                        } else task.moveNext(NetworkInfo.getMaxDevicesPerTick());
                    }
                    info.updateAutoCraftingMenu();
                }

                AEPostTaskEvent postTaskEvent = new AEPostTaskEvent(AETaskType.NETWORK_TICKER);
                Bukkit.getPluginManager().callEvent(postTaskEvent);

                scheduleRefreshFollowUpIfNeeded();
            }
        } catch (Exception | LinkageError x) {
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .log(
                            Level.SEVERE,
                            x,
                            () -> "An Exception was caught while ticking the Network Tickers Task for SlimeAE");
        }
    }

    /**
     * 存储与配方重建可能跨多个 tick。用轻量 follow-up 每 tick 只推进分帧，
     * 不等待完整 ticker 周期，也不重复执行节点 tick / 自动合成等重逻辑。
     */
    private void scheduleRefreshFollowUpIfNeeded() {
        if (paused || halted || refreshFollowUpScheduled.get()) return;
        NetworkData networkData = SlimeAEPlugin.getNetworkData();
        boolean anyPending = false;
        for (NetworkInfo info : networkData.AllNetworkData) {
            if (info.isDisposed()) continue;
            if (info.needsStorageUpdate()
                    || info.isStorageRefreshPending()
                    || info.needsRecipeUpdate()
                    || info.isRecipeRefreshPending()) {
                anyPending = true;
                break;
            }
        }
        if (!anyPending || !refreshFollowUpScheduled.compareAndSet(false, true)) return;

        Bukkit.getScheduler().runTaskLater(SlimeAEPlugin.getInstance(), () -> {
            refreshFollowUpScheduled.set(false);
            NetworkData data = SlimeAEPlugin.getNetworkData();
            long refreshDeadline = System.nanoTime() + SHARED_REFRESH_BUDGET_NANOS;
            for (NetworkInfo info : rotatedNetworks(data.AllNetworkData)) {
                if (info.isDisposed()) continue;
                if (info.needsStorageUpdate()
                        && data.tickStorageRefreshUntil(info, refreshDeadline)) {
                    info.setNeedsStorageUpdate(false);
                }
                if (info.needsRecipeUpdate()
                        && data.tickRecipeRefreshUntil(info, refreshDeadline)) {
                    info.setNeedsRecipeUpdate(false);
                }
            }
            scheduleRefreshFollowUpIfNeeded();
        }, 1L);
    }

    private List<NetworkInfo> rotatedNetworks(java.util.Collection<NetworkInfo> networks) {
        List<NetworkInfo> list = new ArrayList<>(networks);
        if (list.size() < 2) return list;
        int start = Math.floorMod(refreshCursor++, list.size());
        if (start == 0) return list;
        List<NetworkInfo> rotated = new ArrayList<>(list.size());
        rotated.addAll(list.subList(start, list.size()));
        rotated.addAll(list.subList(0, start));
        return rotated;
    }

    public boolean isHalted() {
        return halted;
    }

    public void halt() {
        halted = true;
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
