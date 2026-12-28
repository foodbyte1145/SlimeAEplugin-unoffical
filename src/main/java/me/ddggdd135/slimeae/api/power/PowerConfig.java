package me.ddggdd135.slimeae.api.power;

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
            lore.add(ColorService.asLegacyString("&7每次合成耗电: &b" + per + " &7× 装配室合成速度"));
        } else {
            lore.add(ColorService.asLegacyString("&7工作耗电: &b" + per + " &7/ 粘液刻"));
        }
        meta.setLore(lore);
        stack.setItemMeta(meta);
    }
}
