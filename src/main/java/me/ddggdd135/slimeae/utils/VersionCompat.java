package me.ddggdd135.slimeae.utils;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import javax.annotation.Nonnull;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;

/**
 * 跨 Minecraft 1.20.x~1.21.x 与 26.x 的枚举兼容查找。
 *
 * <p>MC 26.x 移除了若干旧 Particle 别名与 {@code Enchantment.LUCK} 常量，
 * 这里通过候选名/注册键在运行时解析，保证同一份 jar 在多版本下可运行，不依赖 NMS 或反射。
 */
public final class VersionCompat {
    private static final Map<String, Particle> PARTICLES = new HashMap<>();
    private static final Map<String, Enchantment> ENCHANTMENTS = new HashMap<>();

    private VersionCompat() {}

    /** 按候选枚举名依次查找，返回第一个存在的粒子类型。 */
    @Nonnull
    public static Particle particle(@Nonnull String... candidates) {
        String key = String.join("|", candidates);
        Particle cached = PARTICLES.get(key);
        if (cached != null) return cached;
        for (String name : candidates) {
            try {
                Particle particle = Particle.valueOf(name);
                PARTICLES.put(key, particle);
                return particle;
            } catch (IllegalArgumentException ignored) {
                // 该版本不存在此别名，尝试下一个
            }
        }
        throw new IllegalStateException("No compatible Particle found: " + Arrays.toString(candidates));
    }

    /** 按原版注册键查找附魔（1.20.1 的 Enchantment.LUCK 与 26.x 的 luck_of_the_sea 键一致）。 */
    @Nonnull
    public static Enchantment enchantment(@Nonnull String key) {
        Enchantment cached = ENCHANTMENTS.get(key);
        if (cached != null) return cached;
        Enchantment enchantment = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(key));
        if (enchantment == null) {
            throw new IllegalStateException("Enchantment not found: " + key);
        }
        ENCHANTMENTS.put(key, enchantment);
        return enchantment;
    }

    /** 按候选枚举名依次查找材质，供高版本新增方块（如 TEST_BLOCK）在低版本回退使用。 */
    @Nonnull
    public static Material material(@Nonnull String... candidates) {
        for (String name : candidates) {
            try {
                return Material.valueOf(name);
            } catch (IllegalArgumentException ignored) {
                // 当前版本不存在该材质，尝试下一个候选
            }
        }
        throw new IllegalStateException("No compatible Material found: " + Arrays.toString(candidates));
    }
}
