package me.ddggdd135.slimeae.utils;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import me.ddggdd135.guguslimefunlib.libraries.colors.CMIChatColor;
import me.ddggdd135.guguslimefunlib.libraries.nbtapi.NBT;
import me.ddggdd135.guguslimefunlib.libraries.nbtapi.utils.NBTJsonUtil;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * 通过临时进度（advancement）向单个玩家弹出原版成就 toast。
 * 1.20.1 走旧版图标格式：display.icon = {"item": "...", "nbt": "<SNBT>"}。
 */
public final class ToastUtils {
    private static final int CLEANUP_TICKS = 40;

    private ToastUtils() {}

    /**
     * 向玩家弹出成就 toast。
     *
     * @param player 目标玩家（离线时直接忽略）
     * @param icon 图标物品，保留其 NBT（CustomModelData、头颅、Slimefun PDC 等）
     * @param legacyText 支持 & 颜色代码的提示文本
     */
    public static void sendToast(@Nonnull Player player, @Nonnull ItemStack icon, @Nonnull String legacyText) {
        if (!player.isOnline()) return;

        ItemStack iconCopy = (icon == null || icon.getType().isAir()) ? new ItemStack(Material.PAPER) : icon.asOne();
        NamespacedKey key = new NamespacedKey(
                SlimeAEPlugin.getInstance(),
                "toast_" + player.getUniqueId() + "_" + Long.toHexString(ThreadLocalRandom.current().nextLong()));
        String json = buildAdvancementJson(iconCopy, CMIChatColor.translate(legacyText));

        Runnable run = () -> showToast(player, key, json);
        if (Bukkit.isPrimaryThread()) {
            run.run();
        } else {
            Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), run);
        }
    }

    private static void showToast(Player player, NamespacedKey key, String json) {
        try {
            if (!loadAdvancement(key, json)) {
                removeAdvancement(key);
                return;
            }
            Advancement advancement = Bukkit.getAdvancement(key);
            if (advancement == null) {
                removeAdvancement(key);
                return;
            }
            if (!player.isOnline()) {
                removeAdvancement(key);
                return;
            }
            AdvancementProgress progress = player.getAdvancementProgress(advancement);
            for (String criteria : advancement.getCriteria()) {
                if (!progress.isDone()) {
                    progress.awardCriteria(criteria);
                }
            }
            Bukkit.getScheduler()
                    .runTaskLater(SlimeAEPlugin.getInstance(), () -> cleanupToast(player, key), CLEANUP_TICKS);
        } catch (Exception e) {
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .log(Level.WARNING, "Failed to show toast advancement " + key, e);
            removeAdvancement(key);
        }
    }

    private static void cleanupToast(Player player, NamespacedKey key) {
        try {
            Advancement advancement = Bukkit.getAdvancement(key);
            if (advancement != null) {
                AdvancementProgress progress = player.getAdvancementProgress(advancement);
                for (String criteria : advancement.getCriteria()) {
                    if (progress.getAwardedCriteria().contains(criteria)) {
                        progress.revokeCriteria(criteria);
                    }
                }
            }
        } catch (Exception e) {
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .log(Level.WARNING, "Failed to revoke toast advancement criteria " + key, e);
        } finally {
            removeAdvancement(key);
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean loadAdvancement(NamespacedKey key, String json) {
        Bukkit.getUnsafe().loadAdvancement(key, json);
        return Bukkit.getAdvancement(key) != null;
    }

    @SuppressWarnings("deprecation")
    private static void removeAdvancement(NamespacedKey key) {
        try {
            Bukkit.getUnsafe().removeAdvancement(key);
        } catch (Exception e) {
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .log(Level.WARNING, "Failed to remove toast advancement " + key, e);
        }
    }

    private static String buildAdvancementJson(ItemStack icon, String visibleLine) {
        String itemId = icon.getType().getKey().toString();
        String display = "{"
                + "\"icon\":" + buildIconJson(itemId, icon) + ","
                + "\"title\":\"" + jsonEscape(visibleLine) + "\","
                + "\"description\":\" \","
                + "\"frame\":\"task\","
                + "\"announce_to_chat\":false,"
                + "\"show_toast\":true,"
                + "\"hidden\":true"
                + "}";
        return "{\"criteria\":{\"instant\":{\"trigger\":\"minecraft:impossible\"}},\"display\":" + display + "}";
    }

    private static String buildIconJson(String itemId, ItemStack icon) {
        // 1.20.5+ 的 advancement display.icon 直接由 ItemStack.CODEC 解析（id + count + components），
        // 不能再使用旧版 {item, nbt} 包装，否则报 "No key id in MapLike[...]"。
        if (useModernIconFormat()) {
            try {
                String json = NBTJsonUtil.itemStackToJson(icon).toString();
                if (json != null && json.startsWith("{")) return json;
            } catch (Exception ignored) {
                // NBT-API 编码失败时退回仅 id，仍可正常弹出 toast
            }
            return "{\"id\":\"" + jsonEscape(itemId) + "\"}";
        }

        // 1.20.4 及以下：旧版 display.icon = {"item": "...", "nbt": "<SNBT>"}
        String nbt = null;
        try {
            nbt = NBT.itemStackToNBT(icon).toString();
        } catch (Exception ignored) {
            // 图标 NBT 序列化失败时退回仅按材质显示，不阻塞 toast
        }
        if (nbt == null || nbt.isEmpty() || "{}".equals(nbt)) {
            return "{\"item\":\"" + jsonEscape(itemId) + "\"}";
        }
        return "{\"item\":\"" + jsonEscape(itemId) + "\",\"nbt\":\"" + jsonEscape(nbt) + "\"}";
    }

    /** 1.20.5 起 Icon 改为 ItemStack.CODEC（id/components），与旧 item+nbt 格式不兼容。 */
    private static boolean useModernIconFormat() {
        String version = null;
        try {
            version = Bukkit.getServer().getMinecraftVersion();
        } catch (Throwable ignored) {
        }
        if (version == null || version.isEmpty()) {
            version = Bukkit.getBukkitVersion();
        }
        if (version == null || version.isEmpty()) return false;
        String[] parts = version.split("[.\\-]");
        int major = parseIntSafe(parts, 0);
        int minor = parseIntSafe(parts, 1);
        int patch = parseIntSafe(parts, 2);
        if (major != 1) return major > 1;
        if (minor != 20) return minor > 20;
        return patch >= 5;
    }

    private static int parseIntSafe(String[] parts, int index) {
        if (index >= parts.length) return 0;
        try {
            return Integer.parseInt(parts[index]);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static String jsonEscape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.toString();
    }
}
