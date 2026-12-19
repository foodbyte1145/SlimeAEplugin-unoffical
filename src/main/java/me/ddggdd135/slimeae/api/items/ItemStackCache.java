package me.ddggdd135.slimeae.api.items;

import java.util.Objects;
import javax.annotation.Nonnull;
import org.bukkit.inventory.ItemStack;

/**
 * 物品与对应 {@link ItemKey} 的缓存对，API 对齐 GuguLib 的 ItemStackCache。
 */
public class ItemStackCache {
    private final ItemStack itemStack;
    private final ItemKey itemKey;

    public ItemStackCache(@Nonnull ItemStack itemStack) {
        this.itemStack = itemStack;
        this.itemKey = new ItemKey(itemStack);
    }

    @Nonnull
    public ItemStack getItemStack() {
        return itemStack;
    }

    @Nonnull
    public ItemKey getItemKey() {
        return itemKey;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        ItemStackCache that = (ItemStackCache) o;
        return Objects.equals(itemKey, that.itemKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(itemKey);
    }
}
