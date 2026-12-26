package me.ddggdd135.slimeae.core.slimefun;

import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.core.NetworkInfo;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

/**
 * 创世计算单元：接入网络后，把网络中所有分子装配机对应的 CraftType 虚拟速度池置为
 * {@link #UNLIMITED_SPEED}，并绕过 auto-crafting.max-devices-per-tick 设备预算上限。
 *
 * <p>刻意不实现 {@code IMEVirtualCraftDevice}，以免把全部 CraftType 注入
 * {@code networkWideSupportedTypes}、让网络凭空获得未安装机器的可合成配方。
 */
public class GenesisComputationUnit extends SlimefunItem implements IMEObject {

    public static final int UNLIMITED_SPEED = Integer.MAX_VALUE;

    public GenesisComputationUnit(
            ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    @Override
    public void onNetworkUpdate(Block block, NetworkInfo networkInfo) {}

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}
}
