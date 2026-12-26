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
import me.ddggdd135.slimeae.integrations.networks.QuantumStorage;
import org.bukkit.Location;

public class NetworkTickerTask extends NetworkTickLoop {
    private static final int MAX_TRANSIENT_CONTROLLER_MISSES = 5;
    private static final long SHARED_REFRESH_BUDGET_NANOS = 8_000_000L;
    private final Deque<NetworkInfo> refresh = new ArrayDeque<>();
    private final Set<NetworkInfo> queued = Collections.newSetFromMap(new IdentityHashMap<>());
    public final Object2IntOpenHashMap<Location> errorTimes = new Object2IntOpenHashMap<>();

    public NetworkTickerTask() {
        super(AETaskType.NETWORK_TICKER, 4_000_000L);
    }

    @Override
    protected void maintain(boolean starting) {
        NetworkData data = SlimeAEPlugin.getNetworkData();
        if (starting) {
            if (tick % 2000 == 0) errorTimes.clear();
            data.verifyTopology(tick);
            for (NetworkInfo info : data.AllNetworkData) {
                queueRefresh(info);
            }
        }

        // 刷新与续跑共用一个入口，每个服务器 tick 每个网络最多刷新一次。
        if (!refresh.isEmpty()) refreshNetworks(data, deadline(SHARED_REFRESH_BUDGET_NANOS));
        CraftTaskPersistence persistence = SlimeAEPlugin.getCraftTaskPersistence();
        if (persistence != null) persistence.advanceRestores(System.nanoTime() + 1_000_000L);
    }

    private void refreshNetworks(NetworkData data, long deadline) {
        for (int remaining = refresh.size(); remaining > 0 && System.nanoTime() < deadline; remaining--) {
            NetworkInfo info = refresh.removeFirst();
            queued.remove(info);
            if (!info.isCurrentNetwork() || !info.getController().isChunkLoaded()) continue;
            try {
                if (data.tickTopologyUntil(info, deadline)) {
                    if (info.needsStorageUpdate() && System.nanoTime() < deadline
                            && data.tickStorageRefreshUntil(info, deadline)) {
                        info.setNeedsStorageUpdate(false);
                    }
                    if (info.needsRecipeUpdate() && System.nanoTime() < deadline
                            && data.tickRecipeRefreshUntil(info, deadline)) {
                        info.setNeedsRecipeUpdate(false);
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
        if (!info.isDisposed() && (info.needsChildrenUpdate() || info.isTopologyCheckPending()
                || info.needsStorageUpdate() || info.needsRecipeUpdate()) && queued.add(info)) {
            refresh.addLast(info);
        }
    }

    @Override
    protected TickQueue.Work newWork(NetworkInfo info) {
        return new NetworkWork(info);
    }

    private final class NetworkWork implements TickQueue.Work {
        private final NetworkInfo info;
        private Iterator<ItemKey> temporary;
        private Iterator<QuantumStorage> quantum;
        private Iterator<Location> nodes;
        private List<AutoCraftingTask> tasks;
        private int taskIndex;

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
            SlimefunBlockData block = StorageCacheUtils.getBlock(controller);
            if (block == null || !(SlimefunItem.getById(block.getSfId()) instanceof IMEController)) {
                if (info.markControllerUnavailable() >= MAX_TRANSIENT_CONTROLLER_MISSES) info.dispose();
                return true;
            }
            info.markControllerAvailable();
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
            if (quantum == null) quantum = info.getQuantumStorages().iterator();
            while (quantum.hasNext()) {
                if (System.nanoTime() >= deadline) return false;
                QuantumStorage storage = quantum.next();
                if (info.getStorage().getStorages().contains(storage)) storage.sync();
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
