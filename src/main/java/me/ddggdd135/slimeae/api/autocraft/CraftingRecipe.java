package me.ddggdd135.slimeae.api.autocraft;

import java.util.Objects;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.utils.CraftItemStackUtils;
import me.ddggdd135.slimeae.utils.ItemUtils;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

public class CraftingRecipe {
    private final CraftType craftType;
    private final ItemStack[] input;
    private final ItemStack[] output;
    private final int cachedHashCode;

    private volatile ItemHashMap<Long> cachedInputAmounts;
    private volatile ItemHashMap<Long> cachedOutputAmounts;

    public CraftingRecipe(@Nonnull CraftType craftType, @Nonnull ItemStack[] input, @Nonnull ItemStack[] output) {
        this.craftType = craftType;
        this.input = CraftItemStackUtils.asCraftCopy(input);
        this.output = CraftItemStackUtils.asCraftCopy(output);
        // input/output 为构造时不可变的副本，hashCode 只需计算一次；
        // refreshGUI 每 tick 对每个 step 取 hashCode，避免反复遍历 ItemStack 数组
        this.cachedHashCode = computeHashCode();
    }

    public CraftingRecipe(@Nonnull CraftType craftType, @Nonnull ItemStack[] input, @Nonnull ItemStack output) {
        this(craftType, input, new ItemStack[] {output});
    }

    @Nonnull
    public CraftType getCraftType() {
        return craftType;
    }

    @Nonnull
    public ItemStack[] getInput() {
        return input.clone();
    }

    @Nonnull
    public ItemStack[] getOutput() {
        return output.clone();
    }

    @Nonnull
    public ItemHashMap<Long> getInputAmounts() {
        ItemHashMap<Long> cached = cachedInputAmounts;
        if (cached != null) return cached;
        cached = ItemUtils.getAmounts(toBukkitCopy(input));
        cachedInputAmounts = cached;
        return cached;
    }

    @Nonnull
    public ItemHashMap<Long> getOutputAmounts() {
        ItemHashMap<Long> cached = cachedOutputAmounts;
        if (cached != null) return cached;
        cached = ItemUtils.getAmounts(toBukkitCopy(output));
        cachedOutputAmounts = cached;
        return cached;
    }

    /** 单批的净产量。只返还、不增加的模具不能作为该物品的生产样板。 */
    public long netOutput(@Nonnull ItemKey key) {
        return Math.subtractExact(getOutputAmounts().getOrDefault(key, 0L),
                getInputAmounts().getOrDefault(key, 0L));
    }

    /**
     * 将 CraftItemStack 数组转换为纯 Bukkit ItemStack 数组。
     * 避免 ItemKey 内部持有 CraftItemStack 的 NMS 引用，
     * 防止 NMS 对象被外部操作修改导致 ItemKey.equals() 失效。
     */
    private static ItemStack[] toBukkitCopy(ItemStack[] craftStacks) {
        ItemStack[] result = new ItemStack[craftStacks.length];
        for (int i = 0; i < craftStacks.length; i++) {
            ItemStack cs = craftStacks[i];
            if (cs == null || cs.getType().isAir()) {
                result[i] = new ItemStack(Material.AIR);
            } else {
                // 使用 new ItemStack(cs) 创建纯 Bukkit ItemStack 副本，
                // 与 CraftItemStack 完全解耦
                result[i] = new ItemStack(cs);
            }
        }
        return result;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        CraftingRecipe that = (CraftingRecipe) o;
        return craftType == that.craftType
                && sameSlots(input, that.input)
                && sameSlots(output, that.output);
    }

    @Override
    public int hashCode() {
        return cachedHashCode;
    }

    private int computeHashCode() {
        int result = Objects.hash(craftType);
        result = 31 * result + stableArrayHashCode(input);
        result = 31 * result + stableArrayHashCode(output);
        return result;
    }

    /** 与 ItemKey 一样按完整物品身份比较，同时保留槽位和数量。末尾空槽不影响配方。 */
    private static boolean sameSlots(ItemStack[] left, ItemStack[] right) {
        int length = slotCount(left);
        if (length != slotCount(right)) return false;
        for (int i = 0; i < length; i++) {
            ItemStack a = left[i], b = right[i];
            if (a.getType().isAir() || b.getType().isAir()) {
                if (a.getType().isAir() != b.getType().isAir()) return false;
            } else if (a.getAmount() != b.getAmount() || !a.isSimilar(b)) {
                return false;
            }
        }
        return true;
    }

    private static int slotCount(ItemStack[] slots) {
        int length = slots.length;
        while (length > 0 && slots[length - 1].getType().isAir()) length--;
        return length;
    }

    private static int stableArrayHashCode(ItemStack[] array) {
        int h = 1;
        int length = slotCount(array);
        for (int i = 0; i < length; i++) {
            ItemStack item = array[i];
            h = 31 * h + (item.getType().isAir() ? 0 : item.hashCode());
        }
        return h;
    }
}
