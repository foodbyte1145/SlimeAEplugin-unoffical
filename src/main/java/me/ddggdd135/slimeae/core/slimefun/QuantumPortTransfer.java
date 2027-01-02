package me.ddggdd135.slimeae.core.slimefun;

import io.github.sefiraat.networks.network.stackcaches.QuantumCache;
import io.github.sefiraat.networks.slimefun.network.NetworkQuantumStorage;
import me.ddggdd135.slimeae.api.operations.StorageTransfer;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.api.items.ItemInfo;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.QuantumCacheUtils;
import me.ddggdd135.slimeae.utils.QuantumUtils;
import org.bukkit.inventory.ItemStack;

/** 将可选的 Networks 类型留在联动类中，普通 ME IO 端口只传递 Bukkit / AE 类型。 */
final class QuantumPortTransfer {
    private QuantumPortTransfer() {}

    static boolean accepts(ItemStack stack) {
        return stack != null && !stack.getType().isAir() && stack.getAmount() == 1
                && ItemUtils.getSlimefunItemFast(stack, NetworkQuantumStorage.class) != null;
    }

    enum Result { FINISHED, MOVED, BLOCKED }

    static Result transfer(ItemStack stack, NetworkInfo info, boolean toNetwork) {
        QuantumCache cache = QuantumUtils.getQuantumCache(stack);
        if (cache == null || cache.getItemStack() == null || cache.getAmountLong() < 0) return Result.BLOCKED;
        long current = QuantumCacheUtils.getAmount(cache);
        long limit = QuantumCacheUtils.getLimit(cache);
        if (toNetwork ? current == 0 : current >= limit) return Result.FINISHED;

        ItemKey key = new ItemKey(cache.getItemStack());
        long batch = Math.max(1L, limit / 100L);
        if (toNetwork) {
            long requested = Math.min(batch, current);
            ItemInfo remaining = new ItemInfo(key, requested);
            try {
                info.getStorage().pushItem(remaining);
            } finally {
                long moved = requested - remaining.getAmount();
                if (moved > 0) {
                    QuantumCacheUtils.setAmount(cache, current - moved);
                    QuantumUtils.setQuantumCache(stack, cache);
                }
            }
        } else {
            var requests = new ItemRequest[] {new ItemRequest(key, Math.min(batch, limit - current))};
            StorageTransfer.deliver(info.getStorage(), info, requests, held -> {
                long received = held.getOrDefault(key, 0L);
                if (received == 0) return;
                QuantumCacheUtils.setAmount(cache, current + received);
                QuantumUtils.setQuantumCache(stack, cache);
                held.putKey(key, 0L);
            });
        }
        return QuantumCacheUtils.getAmount(cache) == current ? Result.BLOCKED : Result.MOVED;
    }
}
