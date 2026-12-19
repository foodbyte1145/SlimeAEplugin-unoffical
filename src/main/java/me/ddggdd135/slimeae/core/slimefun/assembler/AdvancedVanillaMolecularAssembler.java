package me.ddggdd135.slimeae.core.slimefun.assembler;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import javax.annotation.Nonnull;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

public class AdvancedVanillaMolecularAssembler extends VanillaMolecularAssembler {
    private final int defaultSpeed;

    public AdvancedVanillaMolecularAssembler(
            ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe, int defaultSpeed) {
        super(itemGroup, item, recipeType, recipe);
        this.defaultSpeed = defaultSpeed;
    }

    @Override
    public int getSpeed(@Nonnull Block block) {
        SlimefunBlockData data = StorageCacheUtils.getBlock(block.getLocation());
        if (data == null || data.getBlockMenu() == null) return 0;
        return (int) ((getAccelerationSpeed(block, data) / 1.5 + 1) * defaultSpeed);
    }
}
