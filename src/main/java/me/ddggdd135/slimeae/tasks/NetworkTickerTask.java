package me.ddggdd135.slimeae.tasks;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.AutoCraftingTask;
import me.ddggdd135.slimeae.api.autocraft.TaskState;
import me.ddggdd135.slimeae.api.database.v3.CraftTaskPersistence;
import me.ddggdd135.slimeae.api.enums.AETaskType;
import me.ddggdd135.slimeae.api.interfaces.IMEController;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkData;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.integrations.networks.QuantumSyncState;
import me.ddggdd135.slimeae.utils.RecipeUtils;
import org.bukkit.Bukkit;
import org.bukkit.Location;

public class NetworkTickerTask extends NetworkTickLoop {
    private static final int MAX_TRANSIENT_CONTROLLER_MISSES = 5;
    private static final long SHARED_REFRESH_BUDGET_NANOS = 8_000_000L;
    private final Deque<NetworkInfo> refresh = new ArrayDeque<>();
    private final Set<NetworkInfo> queued = Collections.newSetFromMap(new IdentityHashMap<>());
    public final Object2IntOpenHashMap<Location> errorTimes = new Object2IntOpenHashMap<>();
    private NetworkMetrics metrics;
    private QuantumSyncState quantum;
    private boolean quantumUnavailable;

    public NetworkMetrics getMetrics() {
        return metrics;
    }

    public boolean isDisplayRecheckRound() {
        return tick % 20 == 0;
    }

    public void setMeasuring(boolean enabled) {
        metrics = enabled ? new NetworkMetrics() : null;
    }

    public NetworkTickerTask() {
        super(AETaskType.NETWORK_TICKER, 4_000_000L);
    }

    @Override
    protected void maintain(boolean starting) {
        NetworkMetrics stats = metrics;
        long start = stats == null ? 0 : System.nanoTime();
        NetworkData data = SlimeAEPlugin.getNetworkData();
        if (stats != null) stats.begin(starting, data.AllNetworkData.size());
        if (starting) {
            if (tick % 2000 == 0) errorTimes.clear();
            long before = stats == null ? 0 : System.nanoTime();
            data.verifyTopology(tick);
            if (stats != null) {
                stats.verify.finish(before, before + SHARED_REFRESH_BUDGET_NANOS);
                before = System.nanoTime();
            }
            for (NetworkInfo info : data.AllNetworkData) {
                queueRefresh(info);
            }
            if (stats != null) stats.enqueue.finish(before, before + SHARED_REFRESH_BUDGET_NANOS);
        }

        // 刷新与续跑共用一个入口，每个服务器 tick 每个网络最多刷新一次。
        if (stats != null) stats.queueSize(refresh.size());
        boolean warmup = RecipeUtils.isRecipeIndexPending();
        boolean networks = !quantumUnavailable && (SlimeAEPlugin.getNetworksIntegration().isLoaded()
                || SlimeAEPlugin.getNetworksExpansionIntegration().isLoaded());
        if (!refresh.isEmpty() || warmup || networks) {
            long deadline = deadline(SHARED_REFRESH_BUDGET_NANOS);
            long before = stats == null ? 0 : System.nanoTime();
            if (networks) {
                try {
                    if (quantum == null) quantum = new QuantumSyncState();
                    quantum.advance(Bukkit.getCurrentTick(), Math.min(deadline, System.nanoTime() + 400_000L));
                } catch (LinkageError e) {
                    quantumUnavailable = true;
                    SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "Networks 版本不兼容，已停止量子巡检", e);
                } catch (RuntimeException e) {
                    SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "量子存储巡检失败", e);
                }
            }
            // 通常只用剩余时间。连续 20 帧没能推进时让预加载先跑一批，避免大网络一直占满预算。
            boolean warmFirst = warmup && RecipeUtils.recipeIndexNeedsTurn();
            if (warmFirst) RecipeUtils.advanceRecipeIndex(deadline, stats);
            refreshNetworks(data, deadline, stats);
            if (warmup && !warmFirst) RecipeUtils.advanceRecipeIndex(deadline, stats);
            if (stats != null) stats.refresh.finish(before, deadline);
        }
        CraftTaskPersistence persistence = SlimeAEPlugin.getCraftTaskPersistence();
        if (persistence != null) {
            long applied = stats == null ? 0 : persistence.appliedRestores();
            if (stats != null && !persistence.hasPendingRestores()) stats.emptyRestores++;
            long before = System.nanoTime();
            persistence.advanceRestores(before + 1_000_000L);
            if (stats != null) {
                stats.restore.finish(before, before + 1_000_000L);
                stats.applied += persistence.appliedRestores() - applied;
            }
        }
        // 维护、巡检和入队原本没有硬截止时间，仅用 8 ms 作观测阈值。
        if (stats != null) stats.maintain.finish(start, start + SHARED_REFRESH_BUDGET_NANOS);
    }

    private void refreshNetworks(NetworkData data, long deadline, NetworkMetrics stats) {
        for (int remaining = refresh.size(); remaining > 0 && System.nanoTime() < deadline; remaining--) {
            NetworkInfo info = refresh.removeFirst();
            queued.remove(info);
            if (stats != null) stats.dequeued(info);
            if (!info.isCurrentNetwork() || !info.getController().isChunkLoaded()) continue;
            try {
                long before = stats == null ? 0 : System.nanoTime();
                boolean ready = data.tickTopologyUntil(info, deadline);
                if (stats != null) stats.topology.finish(before, deadline);
                if (ready && info.isPowered()) {
                    if ((info.needsStorageUpdate() || info.needsDriveRecovery()) && System.nanoTime() < deadline) {
                        if (stats != null) before = System.nanoTime();
                        if (!info.needsStorageUpdate()) data.tickDriveRecoveryUntil(info, deadline);
                        if (info.needsStorageUpdate() && data.tickStorageRefreshUntil(info, deadline)) {
                            info.setNeedsStorageUpdate(false);
                        }
                        if (stats != null) stats.storage.finish(before, deadline);
                    }
                    if (info.needsRecipeUpdate() && System.nanoTime() < deadline) {
                        if (stats != null) before = System.nanoTime();
                        if (data.tickRecipeRefreshUntil(info, deadline)) info.setNeedsRecipeUpdate(false);
                        if (stats != null) stats.recipe.finish(before, deadline);
                    }
                }
                queueRefresh(info);
            } catch (Exception | LinkageError e) {
                SlimeAEPlugin.getInstance().getLogger().log(Level.SEVERE,
                        "Failed to refresh network " + info.getController(), e);
            }
        }
    }

    private void queueRefresh(NetworkInfo info) {
        boolean topologyDirty = info.needsChildrenUpdate() || info.isTopologyCheckPending();
        // 断电网络只允许推进拓扑刷新，不重建存储/配方；恢复由 MEController 每粘液刻按实时拓扑检测。
        boolean allowed = info.isPowered() || topologyDirty;
        if (!info.isDisposed() && allowed
                && (topologyDirty || info.needsStorageUpdate() || info.needsDriveRecovery() || info.needsRecipeUpdate())
                && queued.add(info)) {
            refresh.addLast(info);
            if (metrics != null) metrics.enqueued(info);
        }
    }

    @Override
    protected TickQueue.Work newWork(NetworkInfo info) {
        return new NetworkWork(info);
    }

    private final class NetworkWork implements TickQueue.Work {
        private final NetworkInfo info;
        private Iterator<ItemKey> temporary;
        private Iterator<Location> nodes;
        private List<AutoCraftingTask> tasks;
        private int taskIndex;
        private SlimefunBlockData checkedController;
        private int checkedTick;

        NetworkWork(NetworkInfo info) {
            this.info = info;
        }

        @Override
        public boolean advance(long deadline) {
            if (!info.isCurrentNetwork()) return true;
            Location controller = info.getController();
            if (!controller.isChunkLoaded()) {
                info.markControllerAvailable();
                return true;
            }
            if (me.ddggdd135.slimeae.api.power.PowerConfig.isEnabled() && !info.isPowered()) return true;
            // 只复用当前工作在本服务器 tick 的成功校验。跨帧、换网和拓扑变化都重新查。
            int serverTick = Bukkit.getCurrentTick();
            if (checkedController == null || checkedTick != serverTick || checkedController.isPendingRemove()
                    || info.needsChildrenUpdate()) {
                SlimefunBlockData block = StorageCacheUtils.getBlock(controller);
                if (block == null || block.isPendingRemove()
                        || !(SlimefunItem.getById(block.getSfId()) instanceof IMEController)) {
                    if (info.markControllerUnavailable() >= MAX_TRANSIENT_CONTROLLER_MISSES) info.dispose();
                    return true;
                }
                checkedController = block;
                checkedTick = serverTick;
                info.markControllerAvailable();
            }
            if (info.needsChildrenUpdate()) return true;
            if (temporary == null) {
                if (tick % 160 == 0 && !info.isRestoreAttempted()) {
                    CraftTaskPersistence persistence = SlimeAEPlugin.getCraftTaskPersistence();
                    if (persistence != null) persistence.requestRestore(info);
                }
                // 同一轮跨帧只清一次，避免给低优先级任务重复分配虚拟速度。
                info.getVirtualCraftingDeviceUsed().clear();
                temporary = info.tempStorageKeys();
            }
            while (temporary.hasNext()) {
                if (System.nanoTime() >= deadline) return false;
                info.pushTempItem(temporary.next());
            }
            if (nodes == null) nodes = info.getTickableChildren().iterator();
            while (nodes.hasNext()) {
                if (System.nanoTime() >= deadline) return false;
                Location loc = nodes.next();
                if (!info.getTickableChildren().contains(loc) || !loc.isChunkLoaded()) continue;
                tickNode(info, loc);
                if (info.isDisposed() || info.needsChildrenUpdate()) return true;
            }
            if (tasks == null) tasks = info.getOrderedAutoCraftingTasks();
            while (taskIndex < tasks.size()) {
                if (System.nanoTime() >= deadline) return false;
                AutoCraftingTask task = tasks.get(taskIndex);
                TaskState state = task.getTaskState();
                if (state != TaskState.DISPOSED && state != TaskState.SUSPENDED
                        && info.getAutoCraftingSessions().contains(task)) {
                    if (!task.hasNext()) task.complete();
                    else if (!task.moveNextUntil(
                                    info.hasGenesisComputationUnit()
                                            ? Integer.MAX_VALUE
                                            : NetworkInfo.getMaxDevicesPerTick(),
                                    deadline))
                        return false;
                }
                taskIndex++;
                if (info.isDisposed()) return true;
            }
            if (System.nanoTime() >= deadline) return false;
            info.updateAutoCraftingMenu();
            return true;
        }
    }

    private void tickNode(NetworkInfo info, Location loc) {
        int times = errorTimes.getOrDefault(loc, 0);
        if (times >= 4) return;
        IMEObject item = SlimeAEPlugin.getNetworkData().AllNetworkBlocks.get(loc);
        if (item == null) return;
        try {
            item.onNetworkTick(loc.getBlock(), info);
        } catch (Exception | LinkageError e) {
            SlimeAEPlugin.getInstance().getLogger().log(Level.SEVERE, "Failed to tick " + loc, e);
            errorTimes.put(loc, times + 1);
        }
    }
}
