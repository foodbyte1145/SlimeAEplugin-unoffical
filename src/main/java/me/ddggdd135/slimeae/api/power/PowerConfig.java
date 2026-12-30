package me.ddggdd135.slimeae.api.power;

import io.github.thebusybiscuit.slimefun4.api.exceptions.WrongItemStackException;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.utils.ColorService;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.meta.ItemMeta;

/** 耗电机制配置与机器 lore 维护。 */
public final class PowerConfig {
    public static final String CONTROLLER_ID = "ME_CONTROLLER";

    private static final Set<String> ASSEMBLER_IDS = Set.of(
            "MOLECULAR_ASSEMBLER",
            "ADVANCED_MOLECULAR_ASSEMBLER_1",
            "ADVANCED_MOLECULAR_ASSEMBLER_2",
            "LARGE_MOLECULAR_ASSEMBLER",
            "ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1",
            "ADVANCED_LARGE_MOLECULAR_ASSEMBLER_2",
            "VANILLA_MOLECULAR_ASSEMBLER",
            "ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1",
            "ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_2");

    private static volatile boolean enabled = false;
    private static volatile Map<String, Long> consumption = Map.of();

    private PowerConfig() {}

    public static void reload() {
        var plugin = SlimeAEPlugin.getInstance();
        if (plugin == null) {
            enabled = false;
            consumption = Map.of();
            return;
        }
        var config = plugin.getConfig();
        enabled = config.getBoolean("power.enabled", false);
        Map<String, Long> parsed = new HashMap<>();
        ConfigurationSection section = config.getConfigurationSection("power.consumption");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                long value = Math.max(0L, section.getLong(key, 0L));
                if (value > 0) parsed.put(key, value);
            }
        }
        consumption = Map.copyOf(parsed);
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /** 返回配置的有效耗电量；未配置或为 0 表示不耗电。 */
    public static long getConsumption(@Nonnull String slimefunItemId) {
        return consumption.getOrDefault(slimefunItemId, 0L);
    }

    /** 每 tick 可执行的合成数：4 点虚拟进度折算 1 次合成。 */
    public static int craftsPerTick(int speed) {
        return Math.max(0, speed) / 4;
    }

    /** 单台装配机每 tick 耗电预算 = 每 tick 合成数 × 配置值；饱和到 long 上限。 */
    public static long assemblerCraftCost(int speed, long perCraft) {
        if (perCraft <= 0 || speed <= 0) return 0L;
        long crafts = craftsPerTick(speed);
        if (crafts <= 0) return 0L;
        if (perCraft > Long.MAX_VALUE / crafts) return Long.MAX_VALUE;
        return crafts * perCraft;
    }

    /** 供测试注入配置使用。 */
    public static void applyForTest(boolean enabled, @Nonnull Map<String, Long> consumption) {
        PowerConfig.enabled = enabled;
        Map<String, Long> parsed = new HashMap<>();
        consumption.forEach((key, value) -> {
            if (value > 0) parsed.put(key, value);
        });
        PowerConfig.consumption = Map.copyOf(parsed);
    }

    /** 机器注册时在其 lore 末尾追加有效耗电说明；关闭机制或耗电为 0 时不追加。 */
    public static void appendLore(@Nonnull SlimefunItemStack stack) {
        if (!enabled) return;
        long per = getConsumption(stack.getItemId());
        if (per <= 0) return;
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) return;
        List<String> lore = meta.getLore() == null ? new ArrayList<>() : new ArrayList<>(meta.getLore());
        if (ASSEMBLER_IDS.contains(stack.getItemId())) {
            lore.add(ColorService.asLegacyString("⚡&7每次合成耗电: &b" + per + " &eJ"));
        } else {
            lore.add(ColorService.asLegacyString("⚡&b" + per + " &eJ&f/t"));
        }
        meta.setLore(lore);
        try {
            stack.setItemMeta(meta);
        } catch (WrongItemStackException e) {
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .warning("Cannot append power lore to already-registered item " + stack.getItemId()
                            + "; toggle power.enabled and restart to refresh lore");
        }
    }
}
