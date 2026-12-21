package me.ddggdd135.slimeae.core;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.ConcurrentHashSet;
import me.ddggdd135.slimeae.api.autocraft.CraftType;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.enums.NetworkNodeType;
import me.ddggdd135.slimeae.api.interfaces.*;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.slimefun.ParallelDriver;
import me.ddggdd135.slimeae.integrations.networks.NetworksStorage;
import me.ddggdd135.slimeae.utils.NetworkUtils;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.inventory.ItemStack;

public class NetworkData {
    public final Set<NetworkInfo> AllNetworkData = ConcurrentHashMap.newKeySet();
    public final Map<Location, IMEObject> AllNetworkBlocks = new ConcurrentHashMap<>();
    public final Map<Location, IMEController> AllControllers = new ConcurrentHashMap<>();
    public final Map<Location, IMEStorageObject> AllStorageObjects = new ConcurrentHashMap<>();
    public final Map<Location, IMECraftHolder> AllCraftHolders = new ConcurrentHashMap<>();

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

        if (!updateChildren(info)) return null;
        if (!updateStorage(info)) return null;
        if (!updateAutoCraft(info)) return null;

        return info;
    }

    public boolean updateChildren(@Nonnull NetworkInfo info) {
        Location controller = info.getController();

        boolean needsScan = info.getChildren().size() <= 1;

        if (!needsScan) {
            for (Location child : info.getChildren()) {
                for (BlockFace face : IMEObject.Valid_Faces) {
                    Location adj = child.clone().add(face.getDirection());
                    if (AllNetworkBlocks.containsKey(adj) && !info.getChildren().contains(adj)) {
                        needsScan = true;
                        break;
                    }
                }
                if (needsScan) break;
            }
        }

        if (needsScan) {
            Set<Location> children = NetworkUtils.scan(controller.getBlock());
            for (Location location : children) {
                if (AllControllers.containsKey(location) && !location.equals(controller)) {
                    info.dispose();
                    return false;
                }
            }

            info.replaceChildren(children);
        }

        info.getChildren().removeIf(x -> {
            if (!AllNetworkBlocks.containsKey(x)) {
                locationToNetwork.remove(x, info);
                return true;
            }
            return false;
        });

        rebuildNodeIndexes(info);

        Set<Location> tickable = new HashSet<>();
        for (NetworkNodeType type : NetworkNodeType.values()) {
            if (type.isTickable()) tickable.addAll(info.getNodes(type));
        }
        info.setTickableChildren(tickable);

        return true;
    }

    /**
     * 按节点角色重建索引。角色推断集中在 {@link NetworkNodeType#of(IMEObject)}，
     * 与 NetworksExpansion 的 NodeType/NodeIndex 分层保持一致。
     */
    public void rebuildNodeIndexes(@Nonnull NetworkInfo info) {
        Map<NetworkNodeType, Set<Location>> newIndexes = new EnumMap<>(NetworkNodeType.class);
        for (Location loc : info.getChildren()) {
            NetworkNodeType type = NetworkNodeType.of(AllNetworkBlocks.get(loc));
            if (type == null) continue;
            newIndexes.computeIfAbsent(type, k -> new HashSet<>()).add(loc);
        }
        info.replaceNodeIndexes(newIndexes);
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
        int start = (int) ((tick / (long) interval) % (long) networks.size());
        for (int i = 0; i < perPass; i++) {
            NetworkInfo info = networks.get((start + i) % networks.size());
            if (info.isDisposed()) continue;
            Set<Location> before = new HashSet<>(info.getChildren());
            if (!updateChildren(info)) continue;
            if (!before.equals(info.getChildren())) info.markTopologyDirty();
        }
    }

    public boolean updateStorage(@Nonnull NetworkInfo info) {
        StorageCollection storageNoNetworks = new StorageCollection();
        StorageCollection storageCells = new StorageCollection();
        NetworksStorage networksStorage = null;
        for (Location location : info.getChildren()) {
            if (!AllStorageObjects.containsKey(location)) continue;
            IMEStorageObject slimefunItem = AllStorageObjects.get(location);
            IStorage storage = slimefunItem.getStorage(location.getBlock());
            if (storage instanceof NetworksStorage networksStorage1) {
                if (networksStorage != null) continue;

                networksStorage = networksStorage1;
                continue;
            }
            if (storage != null) {
                storageNoNetworks.addStorage(storage);
            }
        }
        storageNoNetworks.addStorage(info.getTempStorage());
        // MEDrive 等返回的 StorageCollection 会被 addStorage 展开为多个 MEStorageCellCache，
        // 因此必须从展开后的集合中筛选元件；直接在循环里判断 storage instanceof 会漏掉这些元件，
        // 导致 getStorageCells() 恒为空（量子 IO 端口、ME 清理器均依赖它）。
        for (me.ddggdd135.slimeae.api.interfaces.IStorage storage : storageNoNetworks.getStorages()) {
            if (storage instanceof me.ddggdd135.slimeae.api.items.MEStorageCellCache) {
                storageCells.addStorage(storage);
            }
        }
        info.setStorageNoNetworks(storageNoNetworks);
        info.setStorageCells(storageCells);
        StorageCollection storageCollection = new StorageCollection(storageNoNetworks);
        storageCollection.addStorage(networksStorage);
        info.setStorage(storageCollection);

        return true;
    }

    public boolean updateAutoCraft(@Nonnull NetworkInfo info) {
        Set<Location> newCraftingHolders = new ConcurrentHashSet<>();
        Map<Location, Set<CraftingRecipe>> newRecipeMap = new ConcurrentHashMap<>();
        Map<Location, Block[]> devicesCache = new HashMap<>();
        // 全部样板配方（含无设备支持的），用于计算"缺少装配室"配方集合
        Set<CraftingRecipe> allHolderRecipes = new HashSet<>();

        Set<CraftType> networkWideSupportedTypes = new HashSet<>();
        for (Location location : info.getChildren()) {
            IMEObject obj = AllNetworkBlocks.get(location);
            if (!(obj instanceof IMECraftDevice)) continue;
            SlimefunBlockData bd =
                    Slimefun.getDatabaseManager().getBlockDataController().getBlockData(location);
            if (bd == null) continue;
            SlimefunItem si = SlimefunItem.getById(bd.getSfId());
            if (si instanceof IMEVirtualCraftDevice vcd) {
                networkWideSupportedTypes.addAll(vcd.getSupportedCraftTypes());
            } else if (si instanceof IMECraftDevice) {
                // 非 IMEVirtualCraftDevice 的 IMECraftDevice，无法提前知道支持哪些类型
                // 但这种情况在当前代码中很少见，忽略即可
            }
        }

        for (Location location : info.getChildren()) {
            if (!AllCraftHolders.containsKey(location)) continue;
            IMECraftHolder slimefunItem = AllCraftHolders.get(location);
            newCraftingHolders.add(location);
            Block[] devices = slimefunItem.getCraftingDevices(location.getBlock());
            devicesCache.put(location, devices);
            Set<CraftingRecipe> supported = new HashSet<>();
            CraftingRecipe[] holderRecipes;
            if (slimefunItem instanceof me.ddggdd135.slimeae.core.slimefun.MEInterface meInterface) {
                holderRecipes = meInterface.getRecipes(location.getBlock());
            } else if (slimefunItem
                    instanceof me.ddggdd135.slimeae.core.slimefun.MEPatternInterface mePatternInterface) {
                holderRecipes = mePatternInterface.getRecipes(location.getBlock());
            } else {
                holderRecipes = slimefunItem.getSupportedRecipes(location.getBlock());
            }
            allHolderRecipes.addAll(Arrays.asList(holderRecipes));
            // 先用邻接设备匹配
            for (Block device : devices) {
                SlimefunBlockData blockData =
                        Slimefun.getDatabaseManager().getBlockDataController().getBlockData(device.getLocation());
                if (blockData == null) continue;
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
                if (!supported.contains(recipe) && networkWideSupportedTypes.contains(recipe.getCraftType())) {
                    supported.add(recipe);
                }
            }
            newRecipeMap.put(location, supported);
        }

        Map<CraftType, Integer> newSpeeds = new ConcurrentHashMap<>();
        for (Location location : info.getChildren()) {
            IMEObject obj = AllNetworkBlocks.get(location);
            if (!(obj instanceof IMECraftDevice)) continue;
            SlimefunBlockData bd = StorageCacheUtils.getBlock(location);
            if (bd == null) continue;
            SlimefunItem si = SlimefunItem.getById(bd.getSfId());
            if (!(si instanceof IMEVirtualCraftDevice device)) continue;
            int speed = device.getSpeed(location.getBlock());
            for (CraftType craftType : device.getSupportedCraftTypes()) {
                newSpeeds.merge(craftType, speed, Integer::sum);
            }
        }

        int totalParallelProcessors = 0;
        for (Location location : info.getChildren()) {
            IMEObject obj = AllNetworkBlocks.get(location);
            if (!(obj instanceof ParallelDriver driver)) continue;
            totalParallelProcessors += driver.getProcessorCount(location.getBlock());
        }
        info.setParallelProcessorCount(totalParallelProcessors);

        Map<ItemKey, CraftingRecipe> newOutputIndex = new HashMap<>();
        Map<CraftingRecipe, List<Location>> newRecipeToHolders = new HashMap<>();
        for (Map.Entry<Location, Set<CraftingRecipe>> entry : newRecipeMap.entrySet()) {
            Location loc = entry.getKey();
            for (CraftingRecipe r : entry.getValue()) {
                for (ItemStack output : r.getOutput()) {
                    newOutputIndex.putIfAbsent(new ItemKey(output.asOne()), r);
                }
                newRecipeToHolders.computeIfAbsent(r, k -> new ArrayList<>()).add(loc);
            }
        }

        // 先计算新的配方缓存快照
        Set<CraftingRecipe> newCachedRecipes = new HashSet<>();
        for (Set<CraftingRecipe> recipes : newRecipeMap.values()) {
            newCachedRecipes.addAll(recipes);
        }

        // 原子地替换底层数据：先设置 F9 缓存快照，使 getRecipes() 返回新结果，
        // 再通过 volatile 写入整体发布不可变快照。读方（异步终端 tick / 自动合成任务）
        // 要么看到完整旧快照、要么看到完整新快照，不存在 clear()+putAll() 的中间空窗口。
        info.setRecipeCache(Collections.unmodifiableSet(newCachedRecipes));
        info.setOutputIndex(newOutputIndex);
        info.setRecipeToHolders(newRecipeToHolders);
        info.setCachedCraftingDevices(devicesCache);
        info.replaceCraftingHolders(newCraftingHolders);
        info.replaceRecipeMap(newRecipeMap);
        info.replaceVirtualCraftingDeviceSpeeds(newSpeeds);

        // 存在样板但没有任何设备支持的配方 = 全部样板配方 - 可下单配方。
        // 与配方表同一批次原子发布，避免终端读到不一致的旧快照。
        Set<CraftingRecipe> recipesWithoutDevice = new HashSet<>(allHolderRecipes);
        recipesWithoutDevice.removeAll(newCachedRecipes);
        info.replaceRecipesWithoutDevice(recipesWithoutDevice);

        return true;
    }
}
