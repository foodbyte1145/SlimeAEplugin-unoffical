package me.ddggdd135.slimeae.utils;

import io.github.sefiraat.networks.network.stackcaches.QuantumCache;
import io.github.sefiraat.networks.slimefun.network.NetworkQuantumStorage;
import io.github.sefiraat.networks.utils.Keys;
import io.github.sefiraat.networks.utils.datatypes.DataTypeMethods;
import io.github.sefiraat.networks.utils.datatypes.PersistentQuantumStorageType;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

public class QuantumUtils {

    @Nullable public static QuantumCache getQuantumCache(@Nonnull ItemStack itemStack) {
        final ItemMeta meta = itemStack.getItemMeta();

        QuantumCache cache =
                DataTypeMethods.getCustom(meta, Keys.QUANTUM_STORAGE_INSTANCE, PersistentQuantumStorageType.TYPE);

        if (cache == null) {
            cache = DataTypeMethods.getCustom(meta, Keys.QUANTUM_STORAGE_INSTANCE2, PersistentQuantumStorageType.TYPE);
        }

        if (cache == null) {
            cache = DataTypeMethods.getCustom(meta, Keys.QUANTUM_STORAGE_INSTANCE3, PersistentQuantumStorageType.TYPE);
        }

        return cache;
    }

    /**
     * 获取量子储存的缓存；若这是一个从未装填过的空白量子（PDC 无缓存），
     * 则按其等级的容量上限创建一个空缓存，使空量子可直接用于装填。
     *
     * @return 缓存；若物品不是量子储存则 {@code null}
     */
    @Nullable public static QuantumCache getOrCreateQuantumCache(@Nonnull ItemStack itemStack) {
        QuantumCache cache = getQuantumCache(itemStack);
        if (cache != null) return cache;

        SlimefunItem sfItem = SlimefunItem.getByItem(itemStack);
        if (!(sfItem instanceof NetworkQuantumStorage quantumStorage)) return null;

        long limit = Math.max(0L, quantumStorage.getMaxAmount());
        // 参数顺序：(存储物品, 当前数量, 容量上限, voidExcess, supportsCustomMaxAmount)
        return new QuantumCache(null, 0L, limit, false, quantumStorage.supportsCustomMaxAmount());
    }

    public static void setQuantumCache(@Nonnull ItemStack itemStack, QuantumCache quantumCache) {
        final ItemMeta meta = itemStack.getItemMeta();

        DataTypeMethods.setCustom(meta, Keys.QUANTUM_STORAGE_INSTANCE, PersistentQuantumStorageType.TYPE, quantumCache);
        // updateMetaLore 会改写倒数两行；空白量子（合成后未入过存储方块）lore 行数不足会越界，
        // 先用 addMetaLore 补齐标准结构（补 4 行），再让 updateMetaLore 写回数量。
        if (!meta.hasLore() || meta.getLore() == null || meta.getLore().size() < 2) {
            quantumCache.addMetaLore(meta);
        }
        quantumCache.updateMetaLore(meta);

        itemStack.setItemMeta(meta);
    }
}
