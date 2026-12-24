package me.ddggdd135.slimeae.utils;

import javax.annotation.Nonnull;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

public class CraftItemStackUtils {
    /** 深拷贝配方物品数组；null 槽位以 AIR 占位（与原 MatLib 镜像行为一致）。 */
    public static ItemStack[] asCraftCopy(@Nonnull ItemStack[] itemStacks) {
        ItemStack[] copy = new ItemStack[itemStacks.length];

        for (int i = 0; i < itemStacks.length; i++) {
            ItemStack itemStack = itemStacks[i];
            copy[i] = itemStack == null ? new ItemStack(Material.AIR, 1) : itemStack.clone();
        }

        return copy;
    }
}
