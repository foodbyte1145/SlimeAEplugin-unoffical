package me.ddggdd135.slimeae.core.slimefun.terminals;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.handlers.BlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.slimefun.tools.WirelessTerminal;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

public class MESecurityTerminal extends METerminal {
    public MESecurityTerminal(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    @Override
    public int[] getBorderSlots() {
        return new int[] {
            0, 1, 3, 4, 5, 6, 7, 8, 14, 15, 17, 23, 24, 26, 32, 33, 34, 35, 41, 42, 44, 45, 47, 49, 50, 51, 52, 53
        };
    }

    @Override
    public int[] getDisplaySlots() {
        return new int[] {9, 10, 11, 12, 13, 18, 19, 20, 21, 22, 27, 28, 29, 30, 31, 36, 37, 38, 39, 40};
    }

    @Override
    public int getInputSlot() {
        return 2;
    }

    @Override
    public int getChangeSort() {
        return 47;
    }

    @Override
    public int getFilter() {
        return 45;
    }

    @Override
    public int getPagePrevious() {
        return 46;
    }

    @Override
    public int getPageNext() {
        return 48;
    }

    public int getTerminalInputSlot() {
        return 16;
    }

    public int getTerminalOutputSlot() {
        return 43;
    }

    public int getDescriptionSlot() {
        return 25;
    }

    @Override
    public void init(@NotNull BlockMenuPreset preset) {
        super.init(preset);
        preset.addItem(
                getDescriptionSlot(),
                MenuItems.ME_SECURITY_TERMINAL_DESCRIPTION,
                ChestMenuUtils.getEmptyClickHandler());
    }

    @Override
    protected boolean hasPendingInput(BlockMenu menu) {
        return super.hasPendingInput(menu) || hasItem(menu.getInventory().getItem(getTerminalInputSlot()));
    }

    @Override
    protected void tickMenu(Block block, BlockMenu blockMenu) {
        super.tickMenu(block, blockMenu);
        ItemStack out = blockMenu.getInventory().getItem(getTerminalOutputSlot());
        if (out != null && !out.getType().isAir()) return;
        ItemStack in = blockMenu.getInventory().getItem(getTerminalInputSlot());
        WirelessTerminal wirelessTerminal = ItemUtils.getSlimefunItemFast(in, WirelessTerminal.class);
        if (wirelessTerminal == null) return;
        NetworkInfo networkInfo = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());

        if (networkInfo == null) return;
        for (Location location : networkInfo.getChildren()) {
            SlimefunItem sfItem = (SlimefunItem)
                    SlimeAEPlugin.getNetworkData().AllNetworkBlocks.get(location);

            if (sfItem == null || sfItem.getClass() != METerminal.class) continue;
            WirelessTerminal.bindTo(location.getBlock(), in);
            ItemUtils.replaceMenuItem(blockMenu, getTerminalOutputSlot(), in);
            ItemUtils.replaceMenuItem(blockMenu, getTerminalInputSlot(), null);

            return;
        }

        WirelessTerminal.bindTo(block, in);
        ItemUtils.replaceMenuItem(blockMenu, getTerminalOutputSlot(), in);
        ItemUtils.replaceMenuItem(blockMenu, getTerminalInputSlot(), null);
    }

    @Override
    protected BlockBreakHandler onBlockBreak() {
        return new SimpleBlockBreakHandler() {

            @Override
            public void onBlockBreak(@Nonnull Block b) {
                clearSortedItemsCache(b.getLocation());
                BlockMenu blockMenu = StorageCacheUtils.getMenu(b.getLocation());

                if (blockMenu != null) {
                    dropMenuItems(blockMenu, b.getLocation(), getInputSlot());
                    dropMenuItems(blockMenu, b.getLocation(), getTerminalInputSlot(), getTerminalOutputSlot());
                }
            }
        };
    }

    @Override
    public boolean fastInsert() {
        return super.fastInsert();
    }

    @Override
    public int getJEGFindingButtonSlot() {
        return 49;
    }
}
