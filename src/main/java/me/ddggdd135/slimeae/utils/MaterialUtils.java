package me.ddggdd135.slimeae.utils;

import java.util.Locale;
import javax.annotation.Nonnull;
import org.bukkit.Material;

/** 与 Material 相关的纯 Bukkit 工具，不依赖外部前置插件。 */
public final class MaterialUtils {

    private MaterialUtils() {}

    /**
     * 把 Material 枚举名转换为可读显示名，例如 {@code OAK_LOG} -> {@code Oak Log}。
     * 用于替换原来 {@code CMIMaterial.get(material).getTranslatedName()} 的显示用途。
     */
    @Nonnull
    public static String getDisplayName(@Nonnull Material material) {
        String[] words = material.name().toLowerCase(Locale.ROOT).split("_");
        StringBuilder builder = new StringBuilder();
        for (String word : words) {
            if (word.isEmpty()) continue;
            if (builder.length() > 0) builder.append(' ');
            builder.append(Character.toUpperCase(word.charAt(0))).append(word, 1, word.length());
        }
        return builder.toString();
    }
}
