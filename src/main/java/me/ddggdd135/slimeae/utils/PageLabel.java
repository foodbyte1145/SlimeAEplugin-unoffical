package me.ddggdd135.slimeae.utils;

import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.utils.ColorService;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** 翻页按钮页码显示工具，格式参考 NetworksExpansion NTW_GRID 的「页 x / y」。 */
public final class PageLabel {
    private PageLabel() {}

    /** @param page 当前页（0 起始） @param maxPage 最大页（0 起始） */
    @Nonnull
    public static String format(int page, int maxPage) {
        return ColorService.asLegacyString("&7页 &a" + (page + 1) + " / " + (maxPage + 1));
    }

    /** 返回追加页码 lore 的副本，不修改原按钮。 */
    @Nonnull
    public static ItemStack apply(@Nonnull ItemStack base, int page, int maxPage) {
        ItemStack copy = base.clone();
        ItemMeta meta = copy.getItemMeta();
        if (meta == null) return copy;
        List<String> lore = meta.getLore();
        List<String> next = lore == null ? new ArrayList<>(1) : new ArrayList<>(lore);
        next.add(format(page, maxPage));
        meta.setLore(next);
        copy.setItemMeta(meta);
        return copy;
    }
}
