package me.ddggdd135.slimeae.utils;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.libs.gugulib.libraries.colors.CMIChatColor;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.slimefun.CookingAllocator;
import me.ddggdd135.slimeae.core.slimefun.MEInterface;
import me.ddggdd135.slimeae.core.slimefun.MEPatternInterface;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * 编码样板后的网络自动载入：把编码好的样板放入 AE 网络内可用的样板接口空槽，
 * 并在聊天栏反馈产物名与剩余空槽数。绑定流程分配器的接口不参与（与样板管理终端一致）。
 *
 * <p>调用方在返回 false 时应把样板保留在机器输出槽作为兜底，避免样板丢失。
 */
public final class PatternAutoLoader {

    private PatternAutoLoader() {}

    private static final class FreeSlot {
        final BlockMenu menu;
        final int slot;

        FreeSlot(BlockMenu menu, int slot) {
            this.menu = menu;
            this.slot = slot;
        }
    }

    /**
     * 把编码好的样板放入 AE 网络可用的样板接口空槽。
     *
     * @return true 表示已成功载入网络接口；false 表示无可用空槽（调用方应保留样板到输出槽）
     */
    public static boolean load(
            @Nonnull Player player,
            @Nonnull Location source,
            @Nonnull ItemStack encodedPattern,
            @Nonnull CraftingRecipe recipe) {
        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(source);
        List<FreeSlot> free = info == null ? new ArrayList<>() : collectFreeSlots(info);

        if (free.isEmpty()) {
            player.sendMessage(CMIChatColor.translate("&c可用槽位不足！"));
            return false;
        }

        FreeSlot target = free.get(0);
        target.menu.replaceExistingItem(target.slot, encodedPattern.clone());
        info.setNeedsRecipeUpdate(true);

        int remaining = free.size() - 1;
        player.sendMessage(CMIChatColor.translate(
                "&e产物为 " + outputName(recipe) + " &e的样板已载入&f，&a剩余空槽 " + remaining));
        return true;
    }

    @Nonnull
    private static String outputName(@Nonnull CraftingRecipe recipe) {
        for (ItemStack output : recipe.getOutput()) {
            if (output != null && !output.getType().isAir()) {
                return ItemUtils.getItemName(output);
            }
        }
        return "";
    }

    @Nonnull
    private static List<FreeSlot> collectFreeSlots(@Nonnull NetworkInfo info) {
        List<FreeSlot> result = new ArrayList<>();
        for (Location holderLoc : info.getCraftingHolders()) {
            SlimefunBlockData blockData =
                    Slimefun.getDatabaseManager().getBlockDataController().getBlockData(holderLoc);
            if (blockData == null) continue;
            SlimefunItem sfItem = SlimefunItem.getById(blockData.getSfId());
            if (sfItem == null) continue;

            int[] patternSlots;
            if (sfItem instanceof MEPatternInterface mpi) {
                patternSlots = mpi.getPatternSlots();
            } else if (sfItem instanceof MEInterface mi) {
                patternSlots = mi.getPatternSlots();
            } else {
                continue;
            }

            // 绑定流程分配器的接口专用于流程配方，禁止自动放入普通样板（读取/取出不受限）
            if (isAllocatorBoundInterface(holderLoc.getBlock())) continue;

            BlockMenu holderMenu = blockData.getBlockMenu();
            if (holderMenu == null) continue;
            for (int slot : patternSlots) {
                ItemStack existing = holderMenu.getItemInSlot(slot);
                if (existing == null
                        || existing.getType().isAir()
                        || SlimefunUtils.isItemSimilar(existing, MenuItems.PATTERN, true, false)) {
                    result.add(new FreeSlot(holderMenu, slot));
                }
            }
        }
        return result;
    }

    private static boolean isAllocatorBoundInterface(@Nonnull Block block) {
        for (BlockFace face : MEInterface.VaildBlockFace) {
            Block relative = block.getRelative(face);
            SlimefunBlockData data = StorageCacheUtils.getBlock(relative.getLocation());
            if (data == null) continue;
            SlimefunItem item = SlimefunItem.getById(data.getSfId());
            if (item instanceof CookingAllocator) return true;
        }
        return false;
    }
}
