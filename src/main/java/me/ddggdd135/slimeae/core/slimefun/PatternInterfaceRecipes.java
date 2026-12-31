package me.ddggdd135.slimeae.core.slimefun;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.logging.Level;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.interfaces.IMECraftDevice;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.inventory.ItemStack;

final class PatternInterfaceRecipes {
    private PatternInterfaceRecipes() {}

    static Block[] findDevices(Block block, BlockFace[] faces) {
        List<Block> result = new ArrayList<>();
        for (BlockFace face : faces) {
            Block relative = block.getRelative(face);
            if (getDevice(relative) != null) result.add(relative);
        }
        return result.toArray(Block[]::new);
    }

    @Nullable
    private static IMECraftDevice getDevice(Block block) {
        SlimefunBlockData data = StorageCacheUtils.getBlock(block.getLocation());
        if (data == null || data.isPendingRemove()) return null;
        return SlimefunItem.getById(data.getSfId()) instanceof IMECraftDevice device ? device : null;
    }

    static CraftingRecipe[] supportedRecipes(Block[] devices, Supplier<CraftingRecipe[]> recipes) {
        Set<CraftingRecipe> result = new HashSet<>();
        for (Block block : devices) {
            IMECraftDevice device = getDevice(block);
            if (device == null) continue;
            // Pattern.getRecipe 可能更新样板数据，每个仍有效的设备都要重新读取。
            for (CraftingRecipe recipe : recipes.get()) {
                if (!result.contains(recipe) && device.isSupport(block, recipe)) result.add(recipe);
            }
        }
        return result.toArray(CraftingRecipe[]::new);
    }

    static CraftingRecipe[] readRecipes(Block block, Supplier<int[]> patternSlots) {
        BlockMenu menu = StorageCacheUtils.getMenu(block.getLocation());
        if (menu == null) return new CraftingRecipe[0];
        Set<CraftingRecipe> result = new HashSet<>();
        for (int slot : patternSlots.get()) {
            ItemStack item = menu.getItemInSlot(slot);
            if (item == null || item.getType().isAir()) continue;
            try {
                if (ItemUtils.getSlimefunItemFast(item, Pattern.class) == null) continue;
                CraftingRecipe recipe = Pattern.getRecipe(item);
                if (recipe != null) result.add(recipe);
            } catch (NullPointerException | IllegalStateException e) {
                SlimeAEPlugin plugin = SlimeAEPlugin.getInstance();
                if (plugin != null) plugin.getLogger().log(Level.FINE, "跳过无法解析的样板，槽位 " + slot, e);
            }
        }
        return result.toArray(CraftingRecipe[]::new);
    }
}
