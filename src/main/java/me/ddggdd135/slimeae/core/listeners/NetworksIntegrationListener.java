package me.ddggdd135.slimeae.core.listeners;

import com.balugaq.netex.api.enums.StorageType;
import com.balugaq.netex.api.events.NetworkRootLocateStorageEvent;
import com.balugaq.netex.api.events.NetworkRootReadyEvent;
import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.sefiraat.networks.network.NetworkRoot;
import io.github.sefiraat.networks.network.NodeType;
import io.github.sefiraat.networks.network.stackcaches.BarrelIdentity;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.util.HashSet;
import java.util.Set;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.NetworksExpansionSwitch;
import me.ddggdd135.slimeae.integrations.networks.StorageToBarrelWrapper;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

public class NetworksIntegrationListener implements Listener {
    @EventHandler
    public void onNetworkRootReady(NetworkRootReadyEvent e) {
        //        NetworkRoot root = e.getRoot();
        //        for (Location location : root.getMonitors()) {
        //            SlimefunBlockData slimefunBlockData = StorageCacheUtils.getBlock(location);
        //            if (slimefunBlockData == null) continue;
        //            SlimefunItem slimefunItem = SlimefunItem.getById(slimefunBlockData.getSfId());
        //            if (slimefunItem instanceof NetworksExpansionSwitch networksExpansionSwitch) {
        //                NetworkInfo networkInfo = SlimeAEPlugin.getNetworkData().getNetworkInfo(location);
        //                if (networkInfo == null) return;
        //                Set<BarrelIdentity> barrelIdentities =
        //                        networksExpansionSwitch.wrapIStorageAsBarrelIdentities(location,
        // networkInfo.getStorage());
        //                root.getInputAbleBarrels().addAll(barrelIdentities);
        //                root.getOutputAbleBarrels().addAll(barrelIdentities);
        //                return;
        //            }
        //        }
    }

    @EventHandler
    public void onNetworkRootLocateStorage(NetworkRootLocateStorageEvent e) {
        if (!(e.getStorageType() == StorageType.BARREL)) {
            return;
        }
        refreshBarrels(e.getRoot(), e.isInputAble(), e.isOutputAble());
    }

    /** 刷新 Networks 侧可见的 AE barrel；缓存未命中时保留既有 wrapper，避免网络侧瞬间丢失全部 AE 物品。 */
    public static void refreshBarrels(@javax.annotation.Nonnull NetworkRoot root, boolean inputAble,
            boolean outputAble) {
        if (!NetworksExpansionSwitch.isAllowAE2Networks()) return;

        // 新版 NetworkRoot 用节点类型索引替代原来的 getMonitors()
        Set<Location> monitors = new HashSet<>();
        monitors.addAll(root.getNodes(NodeType.STORAGE_MONITOR));
        monitors.addAll(root.getNodes(NodeType.INPUT_ONLY_MONITOR));
        monitors.addAll(root.getNodes(NodeType.OUTPUT_ONLY_MONITOR));
        Set<BarrelIdentity> barrelIdentities = new HashSet<>();
        boolean cacheMiss = false;
        for (Location location : monitors) {
            SlimefunBlockData slimefunBlockData = StorageCacheUtils.getBlock(location);
            if (slimefunBlockData == null) continue;
            SlimefunItem slimefunItem = SlimefunItem.getById(slimefunBlockData.getSfId());
            if (slimefunItem instanceof NetworksExpansionSwitch networksExpansionSwitch) {
                NetworkInfo networkInfo = SlimeAEPlugin.getNetworkData().getNetworkInfo(location);
                if (networkInfo == null) continue;
                // 新增 wrapper 动态读取当前 NetworkInfo 存储快照，不再持有旧 StorageCollection 引用
                Set<BarrelIdentity> wrapped = networksExpansionSwitch.wrapIStorageAsBarrelIdentities(
                        location, networkInfo, networkInfo.getStorageNoNetworks(),
                        () -> refreshBarrels(root, inputAble, outputAble));
                if (wrapped == null) {
                    cacheMiss = true;
                    continue;
                }
                barrelIdentities.addAll(wrapped);
            }
        }
        // 缓存未命中时已排定主线程刷新，此时清空旧 wrapper 会让 Networks 侧完全看不到 AE 物品。
        if (cacheMiss) return;
        if (inputAble) {
            root.getInputAbleBarrels().removeIf(x -> x instanceof StorageToBarrelWrapper);
            root.getInputAbleBarrels().addAll(barrelIdentities);
        }
        if (outputAble) {
            root.getOutputAbleBarrels().removeIf(x -> x instanceof StorageToBarrelWrapper);
            root.getOutputAbleBarrels().addAll(barrelIdentities);
        }
    }
}
