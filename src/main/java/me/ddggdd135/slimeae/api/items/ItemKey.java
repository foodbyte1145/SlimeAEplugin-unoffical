package me.ddggdd135.slimeae.api.items;

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.utils.ItemUtils;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/**
 * 物品身份键：以完整 ItemStack（含 ItemMeta / NBT / PDC 等全部自定义数据）作为相等性依据。
 *
 * <p>与外部 GuguLib 的 ItemKey 不同，这里<b>不做任何 NMS 往返</b>（不 unwrap/asCraftMirror），
 * 也不对 Slimefun 物品做 canonical 模板归一化——直接持有 {@code itemStack.asOne()} 的克隆，
 * 因此自定义 NBT（如魔法鱼桶的 fish_type / fish_weight 等 PublicBukkitValues）在存入与取出时完整保留。</p>
 *
 * <p>相等性使用 {@link ItemStack#isSimilar(ItemStack)}（对 NBT 敏感），hash 使用
 * {@link ItemStack#hashCode()}（Paper 1.20.1 已包含 ItemMeta），两者契约一致。</p>
 */
public class ItemKey {
    private final ItemStack itemStack;
    private volatile ItemType type;
    private final int hash;

    public ItemKey(@Nonnull ItemStack itemStack) {
        this(itemStack, false);
    }

    private ItemKey(@Nonnull ItemStack itemStack, boolean alreadySingle) {
        ItemStack one = alreadySingle ? itemStack : itemStack.asOne();
        this.itemStack = one;
        this.hash = one.hashCode();
    }

    /**
     * 由数量为 1 且调用方保证只读的 ItemStack 构造身份键，跳过 {@link ItemStack#asOne()} 的深拷贝。
     * 仅适用于静态共享条目（如 {@link CreativeItemMap#allItemStacks}），避免反复触发
     * SlimefunItemStack.clone() → CraftMetaItem.updateFromPatch 的昂贵重建。
     */
    @Nonnull public static ItemKey fromSingle(@Nonnull ItemStack itemStack) {
        return new ItemKey(itemStack, true);
    }

    @Nonnull
    public ItemStack getItemStack() {
        return itemStack;
    }

    @Nonnull
    public ItemType getType() {
        // 聚合与配方查表只用完整物品身份。仅在模糊过滤或检查嵌套元件时读取 Slimefun ID。
        ItemType cached = type;
        if (cached != null) return cached;
        synchronized (this) {
            if (type == null) type = resolveType(itemStack);
            return type;
        }
    }

    private static ItemType resolveType(@Nonnull ItemStack itemStack) {
        if (itemStack.getType().isAir() || itemStack.getAmount() == 0) {
            return new ItemType(false, null, Material.AIR);
        }
        if (itemStack instanceof SlimefunItemStack sfis) {
            return new ItemType(true, sfis.getItemId(), sfis.getType());
        }
        String id = ItemUtils.getSlimefunId(itemStack);
        if (id != null && !id.isEmpty()) {
            return new ItemType(true, id, itemStack.getType());
        }
        return new ItemType(false, null, itemStack.getType());
    }

    /**
     * 与给定 ItemStack 做忽略数量的同键比较，等价于 {@code equals(new ItemKey(other))}
     * 但跳过 asOne() 克隆与 hashCode() 计算。
     */
    public boolean matches(@Nonnull ItemStack other) {
        return itemStack.getType() == other.getType() && itemStack.isSimilar(other);
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) return true;
        if (!(o instanceof ItemKey that)) return false;
        return hash == that.hash && itemStack.isSimilar(that.itemStack);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public String toString() {
        return "ItemKey{itemStack=" + itemStack + '}';
    }
}
