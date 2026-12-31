package me.ddggdd135.slimeae.core.slimefun.terminals;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.handlers.BlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import java.util.Arrays;
import java.util.Objects;
import javax.annotation.Nonnull;
import javax.annotation.OverridingMethodsMustInvokeSuper;
import me.ddggdd135.slimeae.api.autocraft.CraftType;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.items.SlimeAEItems;
import me.ddggdd135.slimeae.core.slimefun.Pattern;
import me.ddggdd135.slimeae.utils.VanillaRecipeUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

public class MEVanillaPatternTerminal extends METerminal implements PatternEncoder.Slots {
    private static final String CRAFT_TYPE_KEY = "vanilla_craft_type";
    private static final CraftType[] VANILLA_TYPES = {
        CraftType.VANILLA_CRAFTING_TABLE,
        CraftType.VANILLA_FURNACE,
        CraftType.VANILLA_BLAST_FURNACE,
        CraftType.VANILLA_SMOKER,
        CraftType.VANILLA_STONECUTTER
    };

    public MEVanillaPatternTerminal(
            ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    @Override
    public int[] getBorderSlots() {
        return new int[] {0, 1, 3, 5, 12, 13, 14, 21, 23, 30, 31, 34, 35, 39, 41, 48, 49, 50, 51, 52, 53};
    }

    @Override
    public int[] getDisplaySlots() {
        return new int[] {9, 10, 11, 18, 19, 20, 27, 28, 29, 36, 37, 38, 45, 46, 47};
    }

    @Override
    public int getInputSlot() {
        return 2;
    }

    @Override
    public int getChangeSort() {
        return 21;
    }

    @Override
    public int getFilter() {
        return 30;
    }

    @Override
    public int getPagePrevious() {
        return 39;
    }

    @Override
    public int getPageNext() {
        return 48;
    }

    @Override
    public int[] getCraftSlots() {
        return new int[] {6, 7, 8, 15, 16, 17, 24, 25, 26};
    }

    @Override
    public int[] getCraftOutputSlots() {
        return new int[] {42, 43, 44};
    }

    public int getReturnItemSlot() {
        return 34;
    }

    public int getCraftTypeSlot() {
        return 33;
    }

    public int getCraftButtonSlot() {
        return 22;
    }

    @Override
    public int getPatternSlot() {
        return 4;
    }

    @Override
    public int getPatternOutputSlot() {
        return 40;
    }

    public int getRecipeSelectSlot() {
        return 32;
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    public void init(@Nonnull BlockMenuPreset preset) {
        super.init(preset);
        preset.addItem(getReturnItemSlot(), MenuItems.PUSH_BACK);
        preset.addItem(getCraftButtonSlot(), MenuItems.CRAFT_ITEM);
        preset.addItem(getRecipeSelectSlot(), MenuItems.RECIPE_SELECT);
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    public void newInstance(@Nonnull BlockMenu blockMenu, @Nonnull Block block) {
        super.newInstance(blockMenu, block);
        blockMenu.addMenuClickHandler(getReturnItemSlot(), (player, i, itemStack, clickAction) -> {
            NetworkInfo info =
                    me.ddggdd135.slimeae.SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
            if (info == null) return false;
            IStorage networkStorage = info.getStorage();
            for (int slot : getCraftSlots()) {
                ItemStack item = blockMenu.getItemInSlot(slot);
                if (item != null && !item.getType().isAir()) networkStorage.pushItem(item);
            }
            for (int slot : getCraftOutputSlots()) {
                ItemStack item = blockMenu.getItemInSlot(slot);
                if (item != null && !item.getType().isAir()) networkStorage.pushItem(item);
            }
            return false;
        });

        blockMenu.replaceExistingItem(getCraftTypeSlot(), getVanillaTypeIcon(getStoredVanillaType(block)));
        blockMenu.addMenuClickHandler(getCraftTypeSlot(), (player, i, cursor, clickAction) -> {
            CraftType current = getStoredVanillaType(block);
            CraftType next = getNextVanillaType(current);
            StorageCacheUtils.setData(block.getLocation(), CRAFT_TYPE_KEY, next.name());
            blockMenu.replaceExistingItem(i, getVanillaTypeIcon(next));
            return false;
        });

        blockMenu.addMenuClickHandler(getCraftButtonSlot(), (player, i, itemStack, clickAction) -> {
            makePattern(block, player);
            return false;
        });

        blockMenu.addMenuClickHandler(getRecipeSelectSlot(), (player, i, itemStack, clickAction) -> {
            handleRecipeSelect(block, player, clickAction.isShiftClicked());
            return false;
        });
    }

    @Nonnull
    private CraftType getStoredVanillaType(@Nonnull Block block) {
        String stored = StorageCacheUtils.getData(block.getLocation(), CRAFT_TYPE_KEY);
        if (stored == null || stored.isEmpty()) return CraftType.VANILLA_CRAFTING_TABLE;
        CraftType type = CraftType.fromName(stored);
        if (type == null || !type.isVanilla()) return CraftType.VANILLA_CRAFTING_TABLE;
        return type;
    }

    @Nonnull
    private CraftType getNextVanillaType(@Nonnull CraftType current) {
        for (int i = 0; i < VANILLA_TYPES.length; i++) {
            if (VANILLA_TYPES[i] == current) {
                return VANILLA_TYPES[(i + 1) % VANILLA_TYPES.length];
            }
        }
        return VANILLA_TYPES[0];
    }

    @Nonnull
    private ItemStack getVanillaTypeIcon(@Nonnull CraftType type) {
        return switch (type) {
            case VANILLA_FURNACE -> MenuItems.VANILLA_FURNACE.clone();
            case VANILLA_BLAST_FURNACE -> MenuItems.VANILLA_BLAST_FURNACE.clone();
            case VANILLA_SMOKER -> MenuItems.VANILLA_SMOKER.clone();
            case VANILLA_STONECUTTER -> MenuItems.VANILLA_STONECUTTER.clone();
            default -> MenuItems.VANILLA_CRAFTING_TABLE.clone();
        };
    }

    private void makePattern(Block block, Player player) {
        BlockMenu blockMenu = PatternEncoder.prepare(this, block);
        if (blockMenu == null) return;
        ItemStack in = blockMenu.getItemInSlot(getPatternSlot());

        CraftType vanillaType = getStoredVanillaType(block);
        ItemStack toOut = SlimeAEItems.ENCODED_PATTERN.clone();
        toOut.setAmount(1);

        CraftingRecipe recipe = vanillaType == CraftType.VANILLA_CRAFTING_TABLE
                ? makeVanillaCraftingPattern(blockMenu)
                : makeProcessPattern(blockMenu, vanillaType);
        if (recipe == null) return;
        in.subtract();
        Pattern.setRecipe(toOut, recipe);
        PatternEncoder.loadOrOutput(this, blockMenu, player, toOut, recipe);
    }

    private CraftingRecipe makeVanillaCraftingPattern(BlockMenu blockMenu) {
        ItemStack[] inputs = PatternEncoder.readGrid(blockMenu, getCraftSlots());

        boolean hasSlimefunItem = Arrays.stream(inputs)
                .filter(Objects::nonNull)
                .filter(x -> !x.getType().isAir())
                .anyMatch(x -> me.ddggdd135.slimeae.utils.ItemUtils.getSlimefunId(x) != null);
        if (hasSlimefunItem) return null;

        return VanillaRecipeUtils.getCraftingTableRecipe(inputs);
    }

    private CraftingRecipe makeProcessPattern(BlockMenu blockMenu, CraftType type) {
        ItemStack[] inputs = PatternEncoder.readItems(blockMenu, getCraftSlots());
        ItemStack[] outputs = PatternEncoder.readItems(blockMenu, getCraftOutputSlots());
        if (inputs.length == 0 || outputs.length == 0) return null;

        ItemStack input = inputs[0];
        ItemStack output = outputs[0];

        if (me.ddggdd135.slimeae.utils.ItemUtils.getSlimefunId(input) != null) return null;

        return VanillaRecipeUtils.findRecipeByOutput(input, output, type);
    }

    private void handleRecipeSelect(@Nonnull Block block, @Nonnull Player player, boolean shiftClick) {
        PatternEncoder.openSelection(this, block, player, shiftClick, () -> getStoredVanillaType(block));
    }

    @Override
    protected BlockBreakHandler onBlockBreak() {
        return new SimpleBlockBreakHandler() {
            @Override
            public void onBlockBreak(@Nonnull Block b) {
                BlockMenu blockMenu = StorageCacheUtils.getMenu(b.getLocation());
                if (blockMenu != null) {
                    dropMenuItems(blockMenu, b.getLocation(), getInputSlot());
                    dropMenuItems(blockMenu, b.getLocation(), getCraftSlots());
                    dropMenuItems(blockMenu, b.getLocation(), getCraftOutputSlots());
                    dropMenuItems(blockMenu, b.getLocation(), getPatternSlot());
                    dropMenuItems(blockMenu, b.getLocation(), getPatternOutputSlot());
                }
                clearSortedItemsCache(b.getLocation());
            }
        };
    }

    @Override
    public int getJEGFindingButtonSlot() {
        return 12;
    }
}
