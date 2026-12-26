package me.ddggdd135.slimeae.utils;

import io.github.sefiraat.networks.network.stackcaches.QuantumCache;
import io.github.sefiraat.networks.slimefun.network.NetworkQuantumStorage;
import io.github.sefiraat.networks.utils.Keys;
import io.github.sefiraat.networks.utils.datatypes.DataTypeMethods;
import io.github.sefiraat.networks.utils.datatypes.PersistentQuantumStorageType;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.io.BukkitObjectInputStream;

public class QuantumUtils {
    private static final String LEGACY_ALIAS = "io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack";
    private static final String PLAIN_ALIAS = "org.bukkit.inventory.ItemStack";

    @Nullable public static QuantumCache getQuantumCache(@Nonnull ItemStack itemStack) {
        final ItemMeta meta = itemStack.getItemMeta();
        if (meta == null) return null;

        for (NamespacedKey key : new NamespacedKey[] {
            Keys.QUANTUM_STORAGE_INSTANCE, Keys.QUANTUM_STORAGE_INSTANCE2, Keys.QUANTUM_STORAGE_INSTANCE3
        }) {
            try {
                QuantumCache cache = DataTypeMethods.getCustom(meta, key, PersistentQuantumStorageType.TYPE);
                if (cache != null) return cache;
            } catch (RuntimeException e) {
                // 已生成的坏量子（networks:item 的 "==" 为 SlimefunItemStack）在 Networks 侧反序列化失败，
                // 这里从原始字节流恢复内容物，随后经 setQuantumCache 写回即可修复为正常格式。
                QuantumCache recovered = recoverLegacyQuantumCache(meta, key);
                if (recovered != null) return recovered;
            }
        }
        return null;
    }

    /** 从带 SlimefunItemStack 别名的旧序列化字节中恢复 ItemStack，跳过 BukkitObjectInputStream 的自动反序列化。 */
    @Nullable private static ItemStack deserializeLegacyItem(@Nullable byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        try (BukkitObjectInputStream in = new BukkitObjectInputStream(new ByteArrayInputStream(bytes)) {
            @Override
            protected Object resolveObject(Object obj) {
                return obj;
            }
        }) {
            Object root = in.readObject();
            Class<?> wrapperClass = Class.forName("org.bukkit.util.io.Wrapper");
            if (!wrapperClass.isInstance(root)) return null;
            Field mapField = wrapperClass.getDeclaredField("map");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = (Map<String, Object>) mapField.get(root);
            Map<String, Object> fixed = new HashMap<>(raw);
            if (LEGACY_ALIAS.equals(fixed.get("=="))) {
                fixed.put("==", PLAIN_ALIAS);
            }
            return (ItemStack) ConfigurationSerialization.deserializeObject(fixed);
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable private static QuantumCache recoverLegacyQuantumCache(
            @Nonnull ItemMeta meta, @Nonnull NamespacedKey key) {
        PersistentDataContainer container =
                meta.getPersistentDataContainer().get(key, PersistentDataType.TAG_CONTAINER);
        if (container == null) return null;
        byte[] bytes = container.get(Keys.ITEM, PersistentDataType.BYTE_ARRAY);
        if (bytes == null) bytes = container.get(Keys.ITEM2, PersistentDataType.BYTE_ARRAY);
        if (bytes == null) bytes = container.get(Keys.ITEM3, PersistentDataType.BYTE_ARRAY);
        ItemStack item = deserializeLegacyItem(bytes);
        if (item == null) return null;
        return new QuantumCache(
                item,
                Keys.getAmountLong(container),
                Keys.getMaxAmount(container),
                Keys.getVoidExcess(container),
                container.getOrDefault(Keys.SUPPORTS_CUSTOM_MAX_AMOUNT, PersistentDataType.BOOLEAN, false));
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

    /**
     * 归一化为标准 Bukkit ItemStack（CraftItemStack），完整保留 ItemMeta / NBT / PDC。
     *
     * <p>Networks 的量子 PDC 用 BukkitObjectOutputStream + ConfigurationSerialization 序列化
     * QuantumCache 内的物品，其映射的 {@code ==} 类名取自 {@code getClass().getName()}。
     * SlimefunItemStack 未注册为 ConfigurationSerializable：一旦把它写进 QuantumCache，
     * 放置量子时 Networks 的 Keys.getQuantumCache 会在 getClassByAlias 得到 null 后抛 NPE，
     * 导致 BlockPlaceHandler 中断、量子内容物全部消失。
     */
    @Nullable public static ItemStack toPlainItemStack(@Nullable ItemStack source) {
        if (source == null || source.getType().isAir()) return null;
        ItemStack plain = new ItemStack(source.getType(), 1);
        ItemMeta meta = source.getItemMeta();
        if (meta != null) {
            plain.setItemMeta(meta.clone());
        }
        return plain;
    }

    public static void setQuantumCache(@Nonnull ItemStack itemStack, QuantumCache quantumCache) {
        ItemStack stored = quantumCache.getItemStack();
        if (stored != null) {
            ItemStack plain = toPlainItemStack(stored);
            if (plain != stored) quantumCache.setItemStack(plain);
        }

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
