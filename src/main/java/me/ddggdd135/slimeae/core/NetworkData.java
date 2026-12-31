package me.ddggdd135.slimeae.core;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.autocraft.CraftType;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.enums.NetworkNodeType;
import me.ddggdd135.slimeae.api.interfaces.*;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.core.NetworkInfo.DriveSlot;
import me.ddggdd135.slimeae.core.NetworkInfo.StorageRefreshState;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.core.slimefun.GenesisComputationUnit;
import me.ddggdd135.slimeae.core.slimefun.MEDrive;
import me.ddggdd135.slimeae.core.slimefun.MEInterface;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import me.ddggdd135.slimeae.core.slimefun.MEPatternInterface;
import me.ddggdd135.slimeae.core.slimefun.ParallelDriver;
import me.ddggdd135.slimeae.core.slimefun.Pattern;
import me.ddggdd135.slimeae.integrations.networks.NetworksStorage;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.NetworkUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.inventory.ItemStack;

public class NetworkData {
    public final Set<NetworkInfo> AllNetworkData = ConcurrentHashMap.newKeySet();
    public final Map<Location, IMEObject> AllNetworkBlocks = new ConcurrentHashMap<>();
    public final Map<Location, IMEController> AllControllers = new ConcurrentHashMap<>();
    public final Map<Location, IMEStorageObject> AllStorageObjects = new ConcurrentHashMap<>();
    public final Map<Location, IMECraftHolder> AllCraftHolders = new ConcurrentHashMap<>();
    public final Map<Location, me.ddggdd135.slimeae.core.slimefun.EnergyCell> AllEnergyCells = new ConcurrentHashMap<>();

    public final Map<Location, NetworkInfo> locationToNetwork = new ConcurrentHashMap<>();

    @Nullable public NetworkInfo getNetworkInfo(Location location) {
        NetworkInfo info = locationToNetwork.get(location);
        if (info != null) {
            if (!info.isDisposed()) return info;
            locationToNetwork.remove(location, info);
        }

        if (!AllControllers.containsKey(location)) {
            for (BlockFace face : IMEObject.Valid_Faces) {
                Location neighbor = location.clone().add(face.getDirection());
                if (!AllNetworkBlocks.containsKey(neighbor)) continue;
                NetworkInfo neighborInfo = locationToNetwork.get(neighbor);
                if (neighborInfo == null || neighborInfo.isDisposed()) continue;
                if (neighborInfo.getController().equals(neighbor)
                        || neighborInfo.getChildren().contains(neighbor)) {
                    return locationToNetwork.computeIfAbsent(location, k -> neighborInfo);
                }
            }
        }

        for (NetworkInfo ni : AllNetworkData) {
            if (ni.isDisposed()) continue;
            if (ni.getController().equals(location)) {
                locationToNetwork.put(location, ni);
                return ni;
            }
        }

        for (NetworkInfo ni : AllNetworkData) {
            if (ni.isDisposed()) continue;
            if (ni.getChildren().contains(location)) {
                locationToNetwork.put(location, ni);
                return ni;
            }
        }
        return null;
    }

    public NetworkInfo refreshNetwork(Location controller) {
        if (!AllControllers.containsKey(controller)) return null;
        NetworkInfo info = getNetworkInfo(controller);
        if (info == null) {
            info = new NetworkInfo(controller);
            AllNetworkData.add(info);
            locationToNetwork.put(controller, info);
        }

        // 新网络也走分帧扫描，避免控制器的 Slimefun 回调同步遍历整个网络。
        info.markTopologyDirty();
        return info;
    }

    static final class TopologyRefresh {
        final Iterator<Location> check;
        final Set<Location> found = new HashSet<>();
        NetworkUtils.Scan scan;

        TopologyRefresh(NetworkInfo info) {
            check = info.getChildren().iterator();
            if (info.getChildren().size() <= 1 || !info.getChildren().contains(info.getController())) {
                scan = new NetworkUtils.Scan(info.getController(), found);
            }
        }
    }

    public boolean updateChildren(@Nonnull NetworkInfo info) {
        info.setNeedsChildrenUpdate(true);
        return tickTopologyUntil(info, Long.MAX_VALUE);
    }

    /** 巡检只比较邻接关系。完整遍历结束后才发布新节点，并处理多控制器。 */
    public boolean tickTopologyUntil(@Nonnull NetworkInfo info, long deadline) {
        if (info.isDisposed()) return false;
        if (!info.needsChildrenUpdate() && !info.isTopologyCheckPending()) return true;
        if (info.topologyRefresh == null) info.topologyRefresh = new TopologyRefresh(info);
        TopologyRefresh state = info.topologyRefresh;
        Location controller = info.getController();
        while (state.scan == null && state.check.hasNext()) {
            if (System.nanoTime() >= deadline) return false;
            Location child = state.check.next();
            for (BlockFace face : IMEObject.Valid_Faces) {
                Location adj = child.clone().add(face.getDirection());
                if (AllNetworkBlocks.containsKey(adj) != info.getChildren().contains(adj)
                        || (AllControllers.containsKey(adj) && !adj.equals(controller))) {
                    state.scan = new NetworkUtils.Scan(controller, state.found);
                    break;
                }
            }
        }

        boolean changed = info.needsChildrenUpdate();
        if (state.scan != null) {
            if (!state.scan.advance(deadline)) return false;
            if (state != info.topologyRefresh || info.isDisposed()) return false;
            // 扫描期间尚未进入 locationToNetwork 的节点也可能被拆掉，不能发布断开的旧路径。
            if (!state.found.contains(controller) || !AllNetworkBlocks.keySet().containsAll(state.found)) {
                info.markTopologyDirty();
                return false;
            }
            for (Iterator<Location> it = state.found.iterator(); it.hasNext();) {
                Location loc = it.next();
                if (AllControllers.containsKey(loc) && !loc.equals(controller)) {
                    if (loc.isChunkLoaded() && StorageCacheUtils.getSfItem(loc) instanceof IMEController) {
                        killAdditionalController(loc);
                    }
                    it.remove();
                }
            }
            if (!state.found.equals(info.getChildren())) {
                info.replaceChildren(state.found);
                changed = true;
            }
        }
        info.topologyRefresh = null;
        if (changed) {
            rebuildNodeIndexes(info);
            Set<Location> tickable = new HashSet<>();
            for (NetworkNodeType type : NetworkNodeType.values()) {
                if (type.isTickable()) tickable.addAll(info.getNodes(type));
            }
            info.setTickableChildren(tickable);
            info.setNeedsChildrenUpdate(false);
            info.setNeedsStorageUpdate(true);
            info.setNeedsRecipeUpdate(true);
        }
        return true;
    }

    /**
     * 拆除连通网络中的额外 ME 控制器（非 root），参考 NetworksExpansion 的 killAdditionalController。
     * 清除 Slimefun 方块数据、掉落控制器、置空方块，并清理该位置的网络映射与所属网络。
     */
    private void killAdditionalController(@Nonnull Location location) {
        SlimefunItem sfItem = StorageCacheUtils.getSfItem(location);
        if (sfItem == null) return;

        // 先清掉该位置自身登记的网络，避免残留 NetworkInfo 继续 tick / 重建
        NetworkInfo orphan = locationToNetwork.remove(location);
        if (orphan != null && orphan.getController().equals(location)) {
            orphan.dispose();
        }
        AllControllers.remove(location);
        AllNetworkBlocks.remove(location);
        AllStorageObjects.remove(location);
        AllCraftHolders.remove(location);

        Slimefun.getDatabaseManager().getBlockDataController().removeBlock(location);
        location.getWorld().dropItemNaturally(location, sfItem.getItem());
        location.getBlock().setType(Material.AIR);
    }

    /** 仅在首次遇到某种节点类时反射，包含继承的第三方回调。 */
    record Callbacks(boolean update, boolean timeConsuming) {}

    static final ClassValue<Callbacks> CALLBACKS = new ClassValue<>() {
        @Override
        protected Callbacks computeValue(Class<?> type) {
            try {
                return new Callbacks(overrides(type, "onNetworkUpdate"), overrides(type, "onNetworkTimeConsumingTick"));
            } catch (NoSuchMethodException | LinkageError e) {
                // 可选联动未加载时反射可能解析不到其它方法的参数类型，保留兼容调用。
                SlimeAEPlugin.getInstance().getLogger().log(java.util.logging.Level.WARNING,
                        "Cannot inspect network callback on " + type.getName(), e);
                return new Callbacks(true, true);
            }
        }

        private boolean overrides(Class<?> type, String method) throws NoSuchMethodException {
            return type.getMethod(method, Block.class, NetworkInfo.class).getDeclaringClass() != IMEObject.class;
        }
    };

    /**
     * 按节点角色重建索引。角色推断集中在 {@link NetworkNodeType#of(IMEObject)}，
     * 与 NetworksExpansion 的 NodeType/NodeIndex 分层保持一致。
     */
    public void rebuildNodeIndexes(@Nonnull NetworkInfo info) {
        Map<NetworkNodeType, Set<Location>> newIndexes = new EnumMap<>(NetworkNodeType.class);
        Set<Location> updates = new LinkedHashSet<>();
        Set<Location> timeConsuming = new HashSet<>();
        for (Location loc : info.getChildren()) {
            IMEObject object = AllNetworkBlocks.get(loc);
            if (object == null) continue;
            Callbacks callbacks = CALLBACKS.get(object.getClass());
            if (callbacks.update()) updates.add(loc);
            if (callbacks.timeConsuming()) timeConsuming.add(loc);
            NetworkNodeType type = NetworkNodeType.of(object);
            if (type == null) continue;
            newIndexes.computeIfAbsent(type, k -> new HashSet<>()).add(loc);
        }
        info.replaceNodeIndexes(newIndexes);
        info.setUpdateChildren(updates);
        info.setTimeConsumingChildren(timeConsuming);
    }

    /** 放置或拆除后，分帧重建结束前仍按当前成员派发，避免新节点漏掉首轮更新。 */
    public int dispatchUpdates(NetworkInfo info) {
        boolean dirty = info.needsChildrenUpdate();
        int count = 0;
        for (Location loc : dirty ? info.getChildren() : info.getUpdateChildren()) {
            if (info.isDisposed()) break;
            IMEObject node = AllNetworkBlocks.get(loc);
            if (node == null || (dirty && !CALLBACKS.get(node.getClass()).update())) continue;
            node.onNetworkUpdate(loc.getBlock(), info);
            count++;
        }
        return count;
    }

    /**
     * 错峰巡检：只做拓扑一致性校验（{@link #updateChildren}），不再每 160 tick 对全网做
     * 存储/配方全量重建。仅当拓扑确实变化时置脏，由 ticker 后续按阶段增量消费。
     */
    public void verifyTopology(long tick) {
        int interval = NetworkInfo.getTopologyVerifyIntervalTicks();
        if (interval <= 0 || tick % interval != 0) return;

        List<NetworkInfo> networks = new ArrayList<>(AllNetworkData);
        if (networks.isEmpty()) return;

        int maxPerPass = NetworkInfo.getTopologyVerifyMaxPerPass();
        int perPass = Math.min(maxPerPass, (networks.size() + interval - 1) / interval);
        int start = Math.floorMod((tick / interval - 1) * perPass, networks.size());
        for (int i = 0; i < perPass; i++) {
            NetworkInfo info = networks.get((start + i) % networks.size());
            if (!info.isDisposed() && !info.isTopologyCheckPending()) {
                info.topologyRefresh = new TopologyRefresh(info);
            }
        }
    }

    /**
     * 同步兼容入口：不设预算一次性完成存储重建。热路径已改用 {@link #tickStorageRefresh} 分帧消费。
     */
    public boolean updateStorage(@Nonnull NetworkInfo info) {
        return tickStorageRefresh(info, -1);
    }

    /** 发布阶段预留时间，避免切片扫描耗尽整帧预算后才开始重建索引。 */
    private static final long PUBLISH_RESERVE_NANOS = 1_000_000L;
    /** 大量请求尚未完成时，每帧只轮询一段，给补投和其它网络留出时间。 */
    private static final int WAITING_CHECKS_PER_FRAME = 64;
    private final Map<DriveSlot, Long> isolationWarnings = BoundedCache.create(4096);

    /**
     * 推进一次存储重建分帧。
     *
     * @param budgetNanos 本帧预算；&lt; 0 表示不设预算（同步兼容入口使用）
     * @return true 表示本轮重建已完成并已一次性发布快照
     */
    public boolean tickStorageRefresh(@Nonnull NetworkInfo info, long budgetNanos) {
        return tickStorageRefreshUntil(info, budgetNanos < 0 ? Long.MAX_VALUE : System.nanoTime() + budgetNanos);
    }

    /** 使用调用方提供的绝对帧截止时间，使多个网络共享同一帧预算。 */
    public boolean tickStorageRefreshUntil(@Nonnull NetworkInfo info, long deadlineNanos) {
        if (info.isDisposed() || !info.isPowered()) return true;

        StorageRefreshState state = info.getStorageRefreshState();
        if (state == null) {
            state = new StorageRefreshState(info.getChildren());
            info.setStorageRefreshState(state);
        }
        long deadline = deadlineNanos;
        boolean scanning = state.index < state.children.size();
        int previousCells = state.scanned.size();

        while (state.index < state.children.size()) {
            if (System.nanoTime() >= deadline) return false;
            Location location = state.children.get(state.index);
            if (!AllStorageObjects.containsKey(location)) {
                state.index++;
                state.currentDrive = null;
                state.currentSlots = null;
                state.slotIndex = 0;
                continue;
            }
            IMEStorageObject slimefunItem = AllStorageObjects.get(location);

            // 按槽分帧，冷盘由后台读取。当前扫描已引用的盘也要保护，直到整网发布或扫描作废。
            if (slimefunItem instanceof MEDrive drive) {
                if (!location.equals(state.currentDrive)) {
                    state.currentDrive = location;
                    state.currentSlots = drive.getMEItemStorageCellSlots();
                    state.slotIndex = 0;
                }
                SlimefunBlockData data = StorageCacheUtils.getBlock(location);
                if (data == null || data.isPendingRemove() || !drive.getId().equals(data.getSfId())) {
                    state.index++;
                    state.currentDrive = null;
                    state.currentSlots = null;
                    state.slotIndex = 0;
                    continue;
                }
                // 区块已登记但菜单仍在异步加载时，保持当前游标和上一份完整库存。
                BlockMenu blockMenu = StorageCacheUtils.getMenu(location);
                if (blockMenu == null || blockMenu.locked()) {
                    warnDriveWait(info, location, -1, null, blockMenu == null ? "菜单尚未就绪" : "菜单已锁定");
                    return false;
                }
                int[] slots = state.currentSlots;
                while (state.slotIndex < slots.length) {
                    int slot = slots[state.slotIndex];
                    ItemStack itemStack = blockMenu.getItemInSlot(slot);
                    if (MEItemStorageCell.isStorageCell(itemStack) && MEItemStorageCell.isCurrentServer(itemStack)) {
                        // 继续预取后续槽位和其它驱动器。排队中的盘仍是快照发布的必要条件。
                        MEStorageCellCache result = MEDrive.loadSlot(blockMenu, slot, itemStack);
                        if (result != null) {
                            // 创造元件共享无 UUID 的缓存，旧实物仍可能带有自己的 UUID。
                            UUID id = result.getUuid() != null ? result.getUuid() : MEStorageCellCache.uuidOf(itemStack);
                            attachCell(state, new DriveSlot(location, slot, id), result);
                        } else {
                            DriveSlot pending = new DriveSlot(location, slot, MEStorageCellCache.uuidOf(itemStack));
                            if (!isolateUnavailable(info, state, pending)) {
                                if (MEStorageCellCache.isLoadPending(pending.uuid())) state.waiting.addLast(pending);
                                else state.deferred.addLast(pending);
                            }
                        }
                    }
                    state.slotIndex++;
                    if (System.nanoTime() >= deadline) return false;
                }
                state.index++;
                state.currentDrive = null;
                state.currentSlots = null;
                state.slotIndex = 0;
                continue;
            }

            IStorage storage = slimefunItem.getStorage(location.getBlock());
            if (storage instanceof NetworksStorage networksStorage1) {
                if (state.networksStorage == null) state.networksStorage = networksStorage1;
            } else if (storage != null) {
                state.storageNoNetworks.addStorage(storage);
            }
            state.index++;
            if (System.nanoTime() >= deadline) return false;
        }

        if (!scanning && !advancePendingDrives(info, state, deadline)) return false;
        if (!state.waiting.isEmpty() || !state.deferred.isEmpty()) {
            // 外部插件可能绕过点击回调换盘。等待期间轮转复核，避免旧快照一直读写已拔掉的盘。
            if (previousCells > 0 && System.nanoTime() < deadline) {
                if (state.waitingCheckIndex >= previousCells) state.waitingCheckIndex = 0;
                if (!verifyCell(info, state, state.waitingCheckIndex++)) return false;
            }
            // 队列会轮转，按同一槽位累计等待时间，直到它已就绪或被隔离。
            if (state.warningSlot == null) {
                state.warningSlot = state.waiting.isEmpty() ? state.deferred.getFirst() : state.waiting.getFirst();
            }
            DriveSlot first = state.warningSlot;
            warnDriveWait(info, first.drive(), first.slot(), first.uuid(), null);
            return false;
        }

        // 等待其它元件时，外部插件也可能直接改槽，不经过驱动器的点击回调。
        // 仅复核先前帧挂入的盘。预算耗尽时保留游标，菜单锁定可能持续多帧，解锁后重新核对。
        while (state.verified < previousCells) {
            if (deadline != Long.MAX_VALUE && System.nanoTime() >= deadline - PUBLISH_RESERVE_NANOS) return false;
            if (!verifyCell(info, state, state.verified)) {
                state.verified = 0;
                return false;
            }
            state.verified++;
        }
        if (state != info.getStorageRefreshState() || info.isDisposed() || !info.isPowered()) return false;
        if (deadline != Long.MAX_VALUE && System.nanoTime() >= deadline - PUBLISH_RESERVE_NANOS) return false;
        // 帧预算内不在此一次性预加载聚合缓存：大菜单（如 MEUnit）的全量扫描留到首次读取或
        // Networks 主线程刷新回调按需构建，避免发布阶段突破单帧预算。
        publishStorageSnapshot(info, state, deadline == Long.MAX_VALUE);
        info.setStorageRefreshState(null);
        if (!state.isolated.isEmpty()) info.driveRecovery = new NetworkInfo.DriveRecovery(state.isolated);
        info.driveWait.clear();
        return true;
    }

    private boolean verifyCell(NetworkInfo info, StorageRefreshState state, int index) {
        var scanned = state.scanned.get(index);
        MountedCell mounted = findMountedCell(info, scanned.slot());
        if (mounted == null) {
            if (info.getStorageRefreshState() != state) info.detachStorageCell(scanned.cell());
            return false;
        }
        if (MEItemStorageCell.getStorageFast(mounted.stack()) == scanned.cell()) return true;
        info.setNeedsStorageUpdate(true);
        info.detachStorageCell(scanned.cell());
        return false;
    }

    /** 先收取已完成的请求。即便队首仍在加载，也利用空出的名额补投此前被全局队列拒绝的盘。 */
    private boolean advancePendingDrives(NetworkInfo info, StorageRefreshState state, long deadline) {
        return advanceQueue(info, state, state.waiting, deadline)
                && advanceQueue(info, state, state.deferred, deadline);
    }

    private boolean advanceQueue(
            NetworkInfo info, StorageRefreshState state, Deque<DriveSlot> queue, long deadline) {
        boolean waiting = queue == state.waiting;
        int checks = waiting ? Math.min(queue.size(), WAITING_CHECKS_PER_FRAME) : queue.size();
        for (int i = 0; i < checks; i++) {
            if (System.nanoTime() >= deadline) return false;
            DriveSlot pending = queue.getFirst();
            // 仍在排队的盘只复核队首实物，后续已就绪或失败的请求可以先行处理。
            if (waiting && MEStorageCellCache.isLoadPending(pending.uuid())
                    && !MEStorageCellCache.hasLoadFailure(pending.uuid())
                    && !MEStorageCellCache.isReadStalled(pending.uuid())) {
                if (i == 0 && findMountedCell(info, pending) == null) return false;
                queue.addLast(queue.removeFirst());
                continue;
            }
            MountedCell mounted = findMountedCell(info, pending);
            if (mounted == null) return false;
            MEStorageCellCache result = MEDrive.loadSlot(mounted.menu(), pending.slot(), mounted.stack());
            if (result != null) {
                attachCell(state, pending, result);
            } else if (!isolateUnavailable(info, state, pending)) {
                if (MEStorageCellCache.isLoadPending(pending.uuid())) state.waiting.addLast(pending);
                else if (waiting) state.deferred.addLast(pending);
                else break;
                queue.removeFirst();
                continue;
            }
            if (state.warningSlot == pending) state.warningSlot = null;
            queue.removeFirst();
        }
        return true;
    }

    private static void attachCell(StorageRefreshState state, DriveSlot slot, MEStorageCellCache result) {
        result.retainFor(state);
        state.storageNoNetworks.addStorage(result);
        state.scanned.add(new NetworkInfo.ScannedCell(slot, result));
    }

    private boolean isolateUnavailable(NetworkInfo info, StorageRefreshState state, DriveSlot pending) {
        // 本服非创造元件在 getStorageFast 后仍无 UUID，说明标识损坏，不能为其分配新空盘。
        boolean failed = pending.uuid() == null || MEStorageCellCache.hasLoadFailure(pending.uuid());
        // 后台读取长时间没有进度时，只让本轮快照跳过该盘。保留原请求，不标记异常或触发熔断。
        if (!failed && !MEStorageCellCache.isReadStalled(pending.uuid())) return false;
        state.isolated.add(pending);
        long now = System.nanoTime();
        Long last = isolationWarnings.get(pending);
        if (last == null || now - last >= TimeUnit.MINUTES.toNanos(1)) {
            isolationWarnings.put(pending, now);
            String action = failed ? "已隔离读取异常的存储元件" : "元件或全部读取名额已停滞 30 秒，暂时跳过并继续后台读取";
            SlimeAEPlugin.getInstance().getLogger().warning(action + "，控制器=" + blockPosition(info.getController())
                    + "，驱动器=" + blockPosition(pending.drive())
                    + "，菜单槽位=" + pending.slot() + "，元件 UUID=" + pending.uuid()
                    + "，原因=" + MEStorageCellCache.describeLoad(pending.uuid()));
        }
        return true;
    }

    private record MountedCell(BlockMenu menu, ItemStack stack) {}

    /** 菜单暂不可用时等待；换盘、移除或换网后只能重新扫描，不能挂入旧请求的结果。 */
    @Nullable private MountedCell findMountedCell(NetworkInfo info, DriveSlot slot) {
        Location location = slot.drive();
        if (info.getChildren().contains(location) && AllStorageObjects.get(location) instanceof MEDrive drive) {
            SlimefunBlockData data = StorageCacheUtils.getBlock(location);
            if (data != null && !data.isPendingRemove() && drive.getId().equals(data.getSfId())) {
                BlockMenu menu = StorageCacheUtils.getMenu(location);
                if (menu == null || menu.locked()) {
                    if (info.isStorageRefreshPending()) {
                        warnDriveWait(info, location, -1, null, menu == null ? "菜单尚未就绪" : "菜单已锁定");
                    }
                    return null;
                }
                ItemStack stack = menu.getItemInSlot(slot.slot());
                if (MEItemStorageCell.isStorageCell(stack) && MEItemStorageCell.isCurrentServer(stack)
                        && Objects.equals(slot.uuid(), MEStorageCellCache.uuidOf(stack))) {
                    return new MountedCell(menu, stack);
                }
            }
        }
        info.setNeedsStorageUpdate(true);
        return null;
    }

    /** 与网络刷新共用帧预算。只有故障盘恢复或槽位变化才触发一次整网重建。 */
    public void tickDriveRecoveryUntil(NetworkInfo info, long deadline) {
        if (info.isDisposed() || !info.isPowered() || !info.needsDriveRecovery()) return;
        var recovery = info.driveRecovery;
        while (recovery.index < recovery.slots.size()) {
            if (System.nanoTime() >= deadline) return;
            DriveSlot slot = recovery.slots.get(recovery.index++);
            MountedCell mounted = findMountedCell(info, slot);
            if (info.driveRecovery != recovery) return;
            if (mounted != null && MEDrive.loadSlot(mounted.menu(), slot.slot(), mounted.stack()) != null) {
                info.setNeedsStorageUpdate(true);
                return;
            }
        }
        recovery.defer();
    }

    private static void warnDriveWait(
            NetworkInfo info, Location drive, int slot, @Nullable UUID uuid, @Nullable String menuReason) {
        long seconds = info.driveWait.warningSeconds(drive, slot, uuid, System.nanoTime());
        if (seconds == 0) return;
        String reason = menuReason != null ? menuReason : MEStorageCellCache.describeLoad(uuid);
        SlimeAEPlugin.getInstance().getLogger().warning("ME 网络存储刷新已等待 " + seconds
                + " 秒，控制器=" + blockPosition(info.getController()) + "，驱动器=" + blockPosition(drive)
                + "，菜单槽位=" + (slot < 0 ? "不可用" : slot) + "，元件 UUID=" + (uuid == null ? "未知" : uuid)
                + "，原因=" + reason);
    }

    private static String blockPosition(Location location) {
        var world = location.getWorld();
        return (world == null ? "未知世界" : world.getName()) + " ("
                + location.getBlockX() + ", " + location.getBlockY() + ", " + location.getBlockZ() + ")";
    }

    /** 一次性发布存储快照，读方只会看到完整旧快照或完整新快照。 */
    private void publishStorageSnapshot(
            @Nonnull NetworkInfo info, @Nonnull NetworkInfo.StorageRefreshState state, boolean warmCache) {
        StorageCollection storageNoNetworks = state.storageNoNetworks;
        storageNoNetworks.addStorage(info.getTempStorage());
        // MEDrive 等返回的 StorageCollection 会被 addStorage 展开为多个 MEStorageCellCache，
        // 因此必须从展开后的集合中筛选元件；直接在循环里判断 storage instanceof 会漏掉这些元件，
        // 导致 getStorageCells() 恒为空（量子 IO 端口、ME 清理器均依赖它）。
        StorageCollection storageCells = new StorageCollection();
        java.util.List<UUID> activeUuids = new java.util.ArrayList<>();
        for (IStorage storage : storageNoNetworks.getStorages()) {
            if (storage instanceof MEStorageCellCache cell) {
                storageCells.addStorage(cell);
                if (cell.getUuid() != null) activeUuids.add(cell.getUuid());
            }
        }
        if (warmCache) {
            // 同步兼容入口（无帧预算）才主动加载；帧预算内由首次读取或 Networks 主线程回调按需构建。
            storageNoNetworks.getStorageUnsafe();
        }
        info.setStorageNoNetworks(storageNoNetworks);
        info.setStorageCells(storageCells);
        StorageCollection storageCollection = new StorageCollection(storageNoNetworks);
        storageCollection.addStorage(state.networksStorage);
        StorageCollection.linkViews(storageCollection, storageNoNetworks, storageCells);
        info.setStorage(storageCollection);
        MEStorageCellCache.replaceActiveCells(info, activeUuids);
    }

    /**
     * 推进一次配方重建分帧。
     *
     * @param budgetNanos 本帧预算；&lt; 0 表示不设预算（同步兼容入口使用）
     * @return true 表示本轮重建已完成并已发布快照
     */
    public boolean tickRecipeRefresh(@Nonnull NetworkInfo info, long budgetNanos) {
        return tickRecipeRefreshUntil(info, budgetNanos < 0 ? Long.MAX_VALUE : System.nanoTime() + budgetNanos);
    }

    /** 使用调用方提供的绝对帧截止时间，使多个网络共享同一帧预算。 */
    public boolean tickRecipeRefreshUntil(@Nonnull NetworkInfo info, long deadlineNanos) {
        if (info.isDisposed()) return true;

        NetworkInfo.RecipeRefreshState state = info.getRecipeRefreshState();
        if (state == null) {
            state = new NetworkInfo.RecipeRefreshState(info.getChildren());
            info.setRecipeRefreshState(state);
        }
        long deadline = deadlineNanos;

        while (true) {
            switch (state.phase) {
                case SCAN -> {
                    if (state.scanIndex < state.children.size()) {
                        Location location = state.children.get(state.scanIndex++);
                        IMEObject obj = AllNetworkBlocks.get(location);
                        if (obj instanceof IMECraftDevice) {
                            SlimefunBlockData bd = StorageCacheUtils.getBlock(location);
                            if (bd != null && !bd.isPendingRemove()) {
                                SlimefunItem si = SlimefunItem.getById(bd.getSfId());
                                if (si instanceof IMEVirtualCraftDevice vcd) {
                                    state.networkWideSupportedTypes.addAll(vcd.getSupportedCraftTypes());
                                }
                            }
                        }
                        if (AllCraftHolders.containsKey(location)) state.holders.add(location);
                        break;
                    }
                    state.phase = NetworkInfo.RecipeRefreshState.Phase.HOLDERS;
                }
                case HOLDERS -> {
                    if (state.holderIndex < state.holders.size()) {
                        if (!processHolderStep(state, deadline)) return false;
                        state.holderIndex++;
                        state.slotIndex = 0;
                        state.currentHolderRecipes = null;
                        state.currentDevices = null;
                        break;
                    }
                    state.phase = NetworkInfo.RecipeRefreshState.Phase.SPEEDS;
                }
                case SPEEDS -> {
                    if (state.speedIndex < state.children.size()) {
                        Location location = state.children.get(state.speedIndex++);
                        IMEObject obj = AllNetworkBlocks.get(location);
                        if (obj instanceof IMECraftDevice) {
                            SlimefunBlockData bd = StorageCacheUtils.getBlock(location);
                            if (bd != null && !bd.isPendingRemove()) {
                                SlimefunItem si = SlimefunItem.getById(bd.getSfId());
                                if (si instanceof IMEVirtualCraftDevice device) {
                                    int speed = device.getSpeed(location.getBlock());
                                    long perCraft = me.ddggdd135.slimeae.api.power.PowerConfig.getConsumption(si.getId());
                                    int craftsPerTick = me.ddggdd135.slimeae.api.power.PowerConfig.craftsPerTick(speed);
                                    long tickBudget = me.ddggdd135.slimeae.api.power.PowerConfig.assemblerCraftCost(
                                            speed, perCraft);
                                    for (CraftType type : device.getSupportedCraftTypes()) {
                                        state.newSpeeds.merge(
                                                type,
                                                speed,
                                                (a, b) -> (int) Math.min((long) a + b, Integer.MAX_VALUE));
                                        if (craftsPerTick > 0) {
                                            state.newCraftsPerTick.merge(type, (long) craftsPerTick, Long::sum);
                                            if (tickBudget > 0) {
                                                state.newCraftPowerBudget.merge(
                                                        type,
                                                        tickBudget,
                                                        (a, b) -> a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b);
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (obj instanceof GenesisComputationUnit) {
                            state.genesisComputationUnit = true;
                        }
                        if (obj instanceof ParallelDriver driver) {
                            SlimefunBlockData bd = StorageCacheUtils.getBlock(location);
                            if (bd != null && SlimefunItem.getById(bd.getSfId()) instanceof ParallelDriver) {
                                Block block = location.getBlock();
                                if (driver.hasInfiniteParallelProcessor(block)) {
                                    state.infiniteParallelProcessor = true;
                                }
                                state.totalParallelProcessors += driver.getProcessorCount(block);
                            }
                        }
                        break;
                    }
                    if (state.genesisComputationUnit) {
                        state.newSpeeds.replaceAll((type, speed) -> GenesisComputationUnit.UNLIMITED_SPEED);
                    }
                    state.phase = NetworkInfo.RecipeRefreshState.Phase.FINALIZE;
                }
                case FINALIZE -> {
                    if (deadline != Long.MAX_VALUE
                            && System.nanoTime() >= deadline - PUBLISH_RESERVE_NANOS) return false;
                    publishRecipeSnapshot(info, state);
                    info.setRecipeRefreshState(null);
                    return true;
                }
            }
            if (System.nanoTime() >= deadline) return false;
        }
    }

    /** 推进单个 holder；返回 false 表示预算耗尽、该 holder 尚未处理完。 */
    private boolean processHolderStep(@Nonnull NetworkInfo.RecipeRefreshState state, long deadline) {
        Location location = state.holders.get(state.holderIndex);
        IMECraftHolder holder = AllCraftHolders.get(location);
        if (holder == null) return true;

        Block block = location.getBlock();
        if (state.currentDevices == null) {
            state.currentDevices = holder.getCraftingDevices(block);
            state.newCraftingHolders.add(location);
            state.devicesCache.put(location, state.currentDevices);
        }
        Block[] devices = state.currentDevices;

        if (state.currentHolderRecipes == null) state.currentHolderRecipes = new HashSet<>();
        Set<CraftingRecipe> parsed = state.currentHolderRecipes;

        int[] slots = null;
        if (holder instanceof MEPatternInterface mpi) slots = mpi.getPatternSlots();
        else if (holder instanceof MEInterface mi) slots = mi.getPatternSlots();

        CraftingRecipe[] holderRecipes;
        if (slots == null) {
            // 其余 holder 不含可逐槽解析的样板，一次取完即可
            holderRecipes = holder.getSupportedRecipes(block);
        } else {
            BlockMenu menu = StorageCacheUtils.getMenu(location);
            if (menu == null || menu.locked()) {
                SlimefunBlockData data = StorageCacheUtils.getBlock(location);
                if (data != null && !data.isPendingRemove() && SlimefunItem.getById(data.getSfId()) == holder) {
                    // getMenu 已请求后台加载。本帧直接让出，不能空转或将临时空菜单发布给合成终端。
                    return false;
                }
                holderRecipes = new CraftingRecipe[0];
            } else {
                // 逐槽解析：单个样板接口最多 54 槽，每次只解析到预算耗尽为止
                while (state.slotIndex < slots.length) {
                    ItemStack patternItem = menu.getItemInSlot(slots[state.slotIndex++]);
                    if (patternItem != null && !patternItem.getType().isAir()) {
                        try {
                            if (ItemUtils.getSlimefunItemFast(patternItem, Pattern.class) != null) {
                                CraftingRecipe recipe = Pattern.getRecipe(patternItem);
                                if (recipe != null) parsed.add(recipe);
                            }
                        } catch (NullPointerException | IllegalStateException ignored) {
                            // 与原 getRecipes() 的容错保持一致
                        }
                    }
                    if (System.nanoTime() >= deadline) return false;
                }
                holderRecipes = parsed.toArray(CraftingRecipe[]::new);
            }
        }

        state.allHolderRecipes.addAll(Arrays.asList(holderRecipes));
        Set<CraftingRecipe> supported = new HashSet<>();
        for (Block device : devices) {
            SlimefunBlockData blockData = StorageCacheUtils.getBlock(device.getLocation());
            if (blockData == null || blockData.isPendingRemove()) continue;
            SlimefunItem sfItem = SlimefunItem.getById(blockData.getSfId());
            if (sfItem instanceof IMECraftDevice craftDevice) {
                for (CraftingRecipe recipe : holderRecipes) {
                    if (!supported.contains(recipe) && craftDevice.isSupport(device, recipe)) {
                        supported.add(recipe);
                    }
                }
            }
        }
        for (CraftingRecipe recipe : holderRecipes) {
            if (!supported.contains(recipe) && state.networkWideSupportedTypes.contains(recipe.getCraftType())) {
                supported.add(recipe);
            }
        }
        state.newRecipeMap.put(location, supported);
        return true;
    }

    private void publishRecipeSnapshot(@Nonnull NetworkInfo info, @Nonnull NetworkInfo.RecipeRefreshState state) {
        Map<ItemKey, CraftingRecipe> newOutputIndex = new HashMap<>();
        Map<CraftingRecipe, List<Location>> newRecipeToHolders = new HashMap<>();
        for (Map.Entry<Location, Set<CraftingRecipe>> entry : state.newRecipeMap.entrySet()) {
            Location loc = entry.getKey();
            for (CraftingRecipe r : entry.getValue()) {
                for (ItemStack output : r.getOutput()) {
                    newOutputIndex.putIfAbsent(new ItemKey(output), r);
                }
                newRecipeToHolders.computeIfAbsent(r, k -> new ArrayList<>()).add(loc);
            }
        }

        Set<CraftingRecipe> newCachedRecipes = new HashSet<>();
        for (Set<CraftingRecipe> recipes : state.newRecipeMap.values()) {
            newCachedRecipes.addAll(recipes);
        }

        // 全部中间结果计算完成后才一次性 volatile 发布，读方只会看到完整旧/新快照
        info.setRecipeCache(Collections.unmodifiableSet(newCachedRecipes));
        info.setOutputIndex(newOutputIndex);
        info.setRecipeToHolders(newRecipeToHolders);
        info.setCachedCraftingDevices(state.devicesCache);
        info.replaceCraftingHolders(state.newCraftingHolders);
        info.replaceRecipeMap(state.newRecipeMap);
        info.replaceVirtualCraftingDeviceSpeeds(state.newSpeeds);
        // 每次合成耗电 = 配置值；每 tick 总耗电 = 每 tick 合成数 × 配置值。
        // 同 CraftType 多台装配室按各自的每 tick 合成数加权平均单次耗电，满负荷时总扣电等于预算之和。
        Map<CraftType, Long> craftPowerPerCraft = new HashMap<>();
        for (Map.Entry<CraftType, Long> entry : state.newCraftsPerTick.entrySet()) {
            long crafts = entry.getValue();
            long budget = state.newCraftPowerBudget.getOrDefault(entry.getKey(), 0L);
            long perCraft = crafts > 0 ? budget / crafts : 0L;
            if (perCraft > 0) craftPowerPerCraft.put(entry.getKey(), perCraft);
        }
        info.replaceCraftPowerPerCraft(craftPowerPerCraft);
        info.setParallelProcessorCount(state.totalParallelProcessors);
        info.setInfiniteParallelProcessor(state.infiniteParallelProcessor);
        info.setGenesisComputationUnit(state.genesisComputationUnit);

        Set<CraftingRecipe> recipesWithoutDevice = new HashSet<>(state.allHolderRecipes);
        recipesWithoutDevice.removeAll(newCachedRecipes);
        // 流程配方（COOKING）依赖流程分配器而非装配室；缺少分配器时不再提示，也不在合成终端显示。
        // 从快照源头排除，两个消费终端（AllInOne / CraftPlanning）自然都不会生成对应按钮与 lore。
        recipesWithoutDevice.removeIf(recipe -> recipe.getCraftType() == CraftType.COOKING);
        info.replaceRecipesWithoutDevice(recipesWithoutDevice);
        // 与配方/索引/速度同一次 volatile 发布，供异步规划只读取同一代快照。
        info.publishPlanningSnapshot();
    }

    /** 同步兼容入口：一次性跑完分帧状态机。热路径已改为 tickRecipeRefresh 分帧调用。 */
    public boolean updateAutoCraft(@Nonnull NetworkInfo info) {
        if (info.isDisposed()) return false;
        info.setRecipeRefreshState(null);
        tickRecipeRefresh(info, -1L);
        return true;
    }
}
