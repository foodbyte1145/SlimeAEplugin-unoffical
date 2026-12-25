package me.ddggdd135.slimeae.core.slimefun;

import com.balugaq.netex.api.enums.FeedbackType;
import io.github.sefiraat.networks.NetworkStorage;
import io.github.sefiraat.networks.network.NetworkRoot;
import io.github.sefiraat.networks.network.NodeDefinition;
import io.github.sefiraat.networks.network.NodeType;
import io.github.sefiraat.networks.network.stackcaches.BarrelIdentity;
import io.github.sefiraat.networks.slimefun.network.NetworkObject;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.database.v3.SwitchOwnerRegistry;
import me.ddggdd135.slimeae.api.interfaces.IMEStorageObject;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.integrations.networks.NetworksStorage;
import me.ddggdd135.slimeae.integrations.networks.StorageToBarrelWrapper;
import me.ddggdd135.slimeae.utils.ColorService;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/*
 * 只能在网络拓展里用
 */
public class NetworksExpansionSwitch extends NetworkObject implements IMEStorageObject {
    private static final Set<StorageCollection> pendingRefresh = ConcurrentHashMap.newKeySet();
    private static boolean allowNetworks2AE;
    private static boolean allowAE2Networks;
    private static int maxWrappedItems;

    /** NetworksExpansion 每 tick 重建 NetworkRoot，按 root 实例短时缓存构造结果，避免同刻重复全量扫描。 */
    private static final Map<NetworkRoot, CachedRootStorage> rootStorageCache = new ConcurrentHashMap<>();
    private static final long ROOT_CACHE_TTL_NANOS = 100_000_000L;
    private static final int MAX_CACHED_ROOTS = 64;
    private static final Set<UUID> warnedPlayers = ConcurrentHashMap.newKeySet();
    private static final AtomicBoolean notifyScheduled = new AtomicBoolean(false);

    private static final class CachedRootStorage {
        final NetworksStorage storage;
        final long createdAtNanos;

        CachedRootStorage(NetworksStorage storage, long createdAtNanos) {
            this.storage = storage;
            this.createdAtNanos = createdAtNanos;
        }
    }

    public NetworksExpansionSwitch(
            ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe, NodeType.STORAGE_MONITOR);
    }

    @Override
    public void onNetworkUpdate(Block block, NetworkInfo networkInfo) {}

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}

    @Override
    @Nullable public IStorage getStorage(Block block) {
        if (!allowNetworks2AE) return null;
        NodeDefinition definition = NetworkStorage.getNode(block.getLocation());
        if (definition == null || definition.getNode() == null) {
            if (SlimeAEPlugin.getNetworksExpansionIntegration().isLoaded())
                sendFeedback(block.getLocation(), FeedbackType.NO_NETWORK_FOUND);
            return null;
        }

        NetworkRoot root = definition.getNode().getRoot();
        long now = System.nanoTime();
        CachedRootStorage cached = rootStorageCache.get(root);
        if (cached != null && now - cached.createdAtNanos < ROOT_CACHE_TTL_NANOS) {
            return cached.storage;
        }
        if (rootStorageCache.size() >= MAX_CACHED_ROOTS) {
            rootStorageCache.clear();
        }
        NetworksStorage created = new NetworksStorage(root);
        rootStorageCache.put(root, new CachedRootStorage(created, now));
        return created;
    }

    /**
     * 异步事件线程只读已预热缓存，禁止触发全量重建；并用上限保护避免异常数据每 tick 生成数万 wrapper。
     *
     * @return null 表示缓存未命中且已排定主线程刷新，调用方必须保留现有 barrel，禁止清空。
     */
    @Nullable public Set<BarrelIdentity> wrapIStorageAsBarrelIdentities(
            @Nonnull Location location, @Nonnull NetworkInfo networkInfo, @Nullable IStorage storage,
            @Nonnull Runnable mainThreadRefresh) {
        if (storage == null) {
            return new HashSet<>();
        }

        if (!(storage instanceof StorageCollection collection)) return Set.of();
        ItemHashMap<Long> itemMap = collection.getStorageUnsafeIfCached();
        if (itemMap == null) {
            // 联动事件可从异步线程到达。每个视图只排一次主线程刷新，禁止在回调中扫描世界。
            if (Bukkit.isPrimaryThread()) {
                itemMap = collection.getStorageUnsafe();
            } else {
                if (pendingRefresh.add(collection)) {
                    try {
                        Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                            try {
                                if (!networkInfo.isDisposed() && networkInfo.getStorageNoNetworks() == collection) {
                                    mainThreadRefresh.run();
                                }
                            } finally {
                                pendingRefresh.remove(collection);
                            }
                        });
                    } catch (RuntimeException ex) {
                        pendingRefresh.remove(collection);
                        throw ex;
                    }
                }
                return null;
            }
        }

        int limit = maxWrappedItems;
        Set<BarrelIdentity> result = new HashSet<>();
        int count = 0;
        for (ItemKey key : itemMap.sourceKeySet()) {
            if (limit > 0 && count >= limit) {
                notifyOwnerOnce(location);
                break;
            }
            Long amount = itemMap.getKey(key);
            if (amount == null || amount <= 0) continue;
            result.add(new StorageToBarrelWrapper(location, networkInfo, key, amount));
            count++;
        }

        return result;
    }

    /** 超限只提醒该交换器的放置者一次，不刷屏后台日志；放置者离线时不计入已提醒。 */
    private static void notifyOwnerOnce(@Nonnull Location location) {
        SwitchOwnerRegistry registry = SlimeAEPlugin.getSwitchOwnerRegistry();
        if (registry == null) return;
        UUID owner = registry.getOwner(location);
        if (owner == null || warnedPlayers.contains(owner)) return;
        if (!notifyScheduled.compareAndSet(false, true)) return;
        try {
            Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                try {
                    Player player = Bukkit.getPlayer(owner);
                    if (player == null || !player.isOnline() || !warnedPlayers.add(owner)) return;
                    player.sendMessage(ColorService.component("&e[SlimeAE] 网络交换机包装 AE 存储条目超过上限 "
                            + maxWrappedItems + "，已截断以防止 Networks 侧性能退化，请检查异常存储数据。"));
                } finally {
                    notifyScheduled.set(false);
                }
            });
        } catch (IllegalStateException e) {
            notifyScheduled.set(false);
        }
    }

    public static void invalidateRootCache() {
        rootStorageCache.clear();
    }

    public static void reloadConfig() {
        allowNetworks2AE = SlimeAEPlugin.getInstance()
                .getConfig()
                .getBoolean("networks-expansion-switch.allow-networks-to-ae", true);
        allowAE2Networks = SlimeAEPlugin.getInstance()
                .getConfig()
                .getBoolean("networks-expansion-switch.allow-ae-to-networks", true);
        maxWrappedItems = Math.max(
                0,
                SlimeAEPlugin.getInstance()
                        .getConfig()
                        .getInt("networks-expansion-switch.max-wrapped-items", 4096));
    }

    public static boolean isAllowAE2Networks() {
        return allowAE2Networks;
    }

    public static boolean isAllowNetworks2AE() {
        return allowNetworks2AE;
    }
}
