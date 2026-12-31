package me.ddggdd135.slimeae.utils;

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Base64;
import java.util.Set;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import de.tr7zw.changeme.nbtapi.NBT;
import de.tr7zw.changeme.nbtapi.NBTItem;
import de.tr7zw.changeme.nbtapi.iface.ReadableNBT;
import me.ddggdd135.slimeae.core.items.MenuItems;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

public class SerializeUtils {
    private static final Logger logger = Logger.getLogger("SlimeAE-Serialize");

    @Nonnull
    public static String object2String(@Nullable Object object) {
        if (object instanceof ItemStack itemStack) {
            String id = getId(itemStack);
            if (id != null) return id;
        }
        // 兼容旧调用方的空串约定。V3 持久化直接调用下方严格版本。
        try {
            return object2StringFull(object);
        } catch (UncheckedIOException e) {
            logger.log(Level.WARNING, "物品序列化失败", e);
            return "";
        }
    }

    /**
     * 无条件把 ItemStack 完整序列化为 Base64，绕过 {@link #getId(ItemStack)} 的模板简写短路。
     * 用于 V3 模板注册：带自定义 NBT 的物品必须存完整数据，不能退化成 SLIMEFUN_/VANILLA_ id。
     */
    @Nonnull
    public static String object2StringFull(@Nullable Object object) {
        var stream = new ByteArrayOutputStream();
        try (var bs = new BukkitObjectOutputStream(stream)) {
            bs.writeObject(object);
        } catch (IOException e) {
            throw new UncheckedIOException("无法完整序列化物品", e);
        }
        return Base64.getMimeEncoder().encodeToString(stream.toByteArray());
    }

    @Nullable public static Object string2Object(@Nonnull String base64Str) {
        return string2Object(base64Str, e -> logger.warning("[SlimeAE] 物品序列化数据损坏，已跳过: " + e.getMessage()));
    }

    /** 模板读取方可在保留原有 null 返回语义的同时，记录带 tpl_id 的原始异常。 */
    @Nullable public static Object string2Object(@Nonnull String base64Str, @Nonnull Consumer<Exception> onFailure) {
        if (base64Str.startsWith("SLIMEFUN_")) {
            String id = base64Str.substring(9);
            if (id.equals(MenuItems.EMPTY.getItemId())) return null;
            SlimefunItem slimefunItem = SlimefunItem.getById(id);
            if (slimefunItem == null) return null;
            return slimefunItem.getItem().clone();
        }
        if (base64Str.startsWith("VANILLA_")) {
            String id = base64Str.substring(8);
            Material material = Material.getMaterial(id);
            if (material == null) return null;

            return new ItemStack(material);
        }
        if (base64Str.isBlank()) {
            return null;
        }

        String data = repairLegacyEscapedBase64(base64Str);
        try {
            var stream = new ByteArrayInputStream(Base64.getMimeDecoder().decode(data));
            try (var bs = new BukkitObjectInputStream(stream)) {
                return bs.readObject();
            }
        } catch (IllegalArgumentException | IOException | ClassNotFoundException e) {
            onFailure.accept(e);
            return null;
        }
    }

    /**
     * 兼容旧版导入流程遗留的字面 {@code \r\n} / {@code \n} / {@code \r} 转义序列。
     * 合法 Base64 不含反斜杠，因此此替换对正常数据无副作用，且能让已入库的坏模板自动恢复。
     */
    private static String repairLegacyEscapedBase64(@Nonnull String base64Str) {
        if (base64Str.indexOf('\\') < 0) return base64Str;
        return base64Str.replace("\\r\\n", "\r\n").replace("\\r", "\r").replace("\\n", "\n");
    }

    public static long getItemHash(ItemStack itemStack) {
        NBTItem nbtItem = new NBTItem(itemStack);
        return itemStack.getType().hashCode() * 33L + nbtItem.hashCode();
    }

    @Nullable public static String getId(@Nullable ItemStack itemStack) {
        if (itemStack == null || itemStack.getType().isAir()) return "VANILLA_AIR";
        String sfId = ItemUtils.getSlimefunId(itemStack);
        if (sfId != null) {
            SlimefunItem slimefunItem = SlimefunItem.getById(sfId);
            if (slimefunItem != null && slimefunItem.getItem().asOne().equals(itemStack.asOne()))
                return "SLIMEFUN_" + sfId;
        }

        Material material = itemStack.getType();

        if (new ItemStack(material).equals(itemStack)) return "VANILLA_" + material;

        return null;
    }

    /**
     * 专供 V3 模板注册使用的分类判定：带自定义 PDC（除 slimefun id 外）的物品一律返回 null，
     * 强制走 CUSTOM 完整序列化，避免退化成 SLIMEFUN_/VANILLA_ 模板 id 而丢失实例 NBT
     * （如魔法鱼桶 fish_type/fish_weight/fish_weight_rarity）。
     *
     * <p>与 {@link #getId(ItemStack)} 分开，是因为 PinnedManager/Filter 等仍依赖原语义做持久化键。
     */
    @Nullable public static String getIdForTemplate(@Nullable ItemStack itemStack) {
        if (itemStack == null || itemStack.getType().isAir()) return "VANILLA_AIR";
        if (hasCustomPdc(itemStack)) return null;
        return getId(itemStack);
    }

    /**
     * 检测物品是否携带 Slimefun id 之外的自定义 PDC 键。
     * 只要 PublicBukkitValues 中除 {@code slimefun:slimefun_item} 外还有任意键即视为自定义物品。
     */
    private static boolean hasCustomPdc(@Nonnull ItemStack itemStack) {
        try {
            return Boolean.TRUE.equals(NBT.get(itemStack, nbt -> {
                ReadableNBT pdc = nbt.getCompound("PublicBukkitValues");
                if (pdc == null) return false;
                Set<String> keys = pdc.getKeys();
                if (keys == null || keys.isEmpty()) return false;
                // 只有 slimefun_item 一个键 → 纯 Slimefun 模板，不算自定义
                for (String key : keys) {
                    if (!"slimefun:slimefun_item".equals(key)) return true;
                }
                return false;
            }));
        } catch (Throwable ignored) {
            // NBT 读取失败时保守处理：视为自定义，走完整序列化，宁可多存不可丢数据
            return true;
        }
    }

    @Nonnull
    public static String boolToString(boolean bool) {
        if (bool) return "true";

        return "false";
    }

    public static boolean stringToBool(@Nonnull String s) {
        return s.equals("true");
    }
}
