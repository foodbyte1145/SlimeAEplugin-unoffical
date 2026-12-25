package me.ddggdd135.slimeae.core.slimefun;

import io.github.sefiraat.networks.network.stackcaches.QuantumCache;
import io.github.sefiraat.networks.slimefun.network.NetworkQuantumStorage;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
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

    /** 仅在该量子存储可移入输出槽时返回 true。 */
    static boolean transfer(ItemStack stack, IStorage storage, boolean toNetwork) {
        QuantumCache cache = QuantumUtils.getQuantumCache(stack);
        if (cache == null || cache.getItemStack() == null) return false;
        long current = QuantumCacheUtils.getAmount(cache);
        long limit = QuantumCacheUtils.getLimit(cache);
        if (toNetwork ? current <= 0 : current >= limit) return true;

        ItemKey key = new ItemKey(cache.getItemStack());
        long batch = Math.max(1L, limit / 100L);
        if (toNetwork) {
            long requested = Math.min(batch, current);
            ItemInfo remaining = new ItemInfo(key, requested);
            storage.pushItem(remaining);
            current -= requested - remaining.getAmount();
        } else {
            long requested = Math.min(batch, limit - current);
            current += storage.takeItem(new ItemRequest(key, requested)).getStorageUnsafe().getOrDefault(key, 0L);
        }
        QuantumCacheUtils.setAmount(cache, current);
        QuantumUtils.setQuantumCache(stack, cache);
        return false;
    }
}
