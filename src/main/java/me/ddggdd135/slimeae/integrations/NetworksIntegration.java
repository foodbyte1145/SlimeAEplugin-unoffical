package me.ddggdd135.slimeae.integrations;

import io.github.sefiraat.networks.network.stackcaches.ItemRequest;
import java.util.Arrays;
import me.ddggdd135.slimeae.api.interfaces.Integration;
import org.bukkit.Bukkit;

public class NetworksIntegration implements Integration {
    private boolean cache = false;
    private boolean isCached = false;

    @Override
    public boolean isLoaded() {
        if (!isCached) {
            if (Bukkit.getPluginManager().isPluginEnabled("Networks-Changed")) {
                cache = true;
            }
            if (Bukkit.getPluginManager().isPluginEnabled("Networks")) {
                try {
                    Class.forName("com.ytdd9527.networksexpansion.utils.JavaUtil");
                    cache = false;
                } catch (ClassNotFoundException e) {
                    cache = true;
                }
            }
            isCached = true;
        }
        return cache;
    }

    public ItemRequest[] asNetworkRequests(me.ddggdd135.slimeae.api.items.ItemRequest[] requests) {
        // Networks 的 ItemRequest 只接受 int，超范围时钳到上限而不是强转成负数
        return Arrays.stream(requests)
                .map(x -> new io.github.sefiraat.networks.network.stackcaches.ItemRequest(
                        x.getKey().getItemStack(),
                        (int) Math.min(Math.max(0L, x.getAmount()), (long) Integer.MAX_VALUE)))
                .toArray(io.github.sefiraat.networks.network.stackcaches.ItemRequest[]::new);
    }
}
