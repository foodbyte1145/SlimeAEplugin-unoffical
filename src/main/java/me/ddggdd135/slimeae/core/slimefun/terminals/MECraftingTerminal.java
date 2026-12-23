package me.ddggdd135.slimeae.core.slimefun.terminals;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.handlers.BlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.libraries.dough.inventory.InvUtils;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.stream.IntStream;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.OverridingMethodsMustInvokeSuper;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.interfaces.IRecipeCompletableWithGuide;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.RecipeUtils;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ChestMenu;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ClickAction;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

public class MECraftingTerminal extends METerminal implements IRecipeCompletableWithGuide {
    public MECraftingTerminal(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    @Override
    public int[] getBorderSlots() {
        return new int[] {0, 1, 3, 4, 5, 14, 23, 32, 33, 34, 35, 41, 42, 44, 45, 47, 49, 50, 51, 52, 53};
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

    public int[] getCraftSlots() {
        return new int[] {6, 7, 8, 15, 16, 17, 24, 25, 26};
    }

    public int getCraftOutputSlot() {
        return 43;
    }

    public int getReturnItemSlot() {
        return 52;
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    public void init(@Nonnull BlockMenuPreset preset) {
        super.init(preset);
        preset.addItem(getReturnItemSlot(), MenuItems.PUSH_BACK);
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    public void newInstance(@Nonnull BlockMenu blockMenu, @Nonnull Block block) {
        super.newInstance(blockMenu, block);
        blockMenu.replaceExistingItem(getCraftOutputSlot(), MenuItems.EMPTY);
        blockMenu.addMenuClickHandler(getCraftOutputSlot(), new ChestMenu.AdvancedMenuClickHandler() {
            @Override
            public boolean onClick(
                    InventoryClickEvent inventoryClickEvent,
                    Player player,
                    int i,
                    ItemStack cursor,
                    ClickAction clickAction) {
                NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
                if (info == null) return false;
                BlockMenu blockMenu = StorageCacheUtils.getMenu(block.getLocation());
                if (blockMenu == null) return false;
                // 本次点击只做一次全量配方匹配，后续复用该结果
                CraftingRecipe recipe = matchRecipe(blockMenu);
                ItemStack matched = recipeOutput(recipe);
                if (matched == null || matched.getType().isAir()) return false;
                if (cursor.getType().isAir() || SlimefunUtils.isItemSimilar(matched, cursor, true, false)) {
                    if (inventoryClickEvent.isShiftClick()) {
                        Inventory playerInventory = player.getInventory();
                        int count = 0;
                        while (matched != null
                                && !matched.getType().isAir()
                                && InvUtils.fits(
                                        playerInventory,
                                        matched,
                                        IntStream.range(0, playerInventory.getSize())
                                                .toArray())
                                && count < 64) {
                            doCraft(blockMenu, info, recipe);
                            playerInventory.addItem(matched);
                            // 消耗后只需对当前配方做轻量校验；输入矩阵确实变化时才重新全量匹配
                            if (!ItemUtils.matchesAll(readCraftInputs(blockMenu), recipe.getInput(), true)) {
                                recipe = matchRecipe(blockMenu);
                                matched = recipeOutput(recipe);
                            }
                            count++;
                        }
                        updateCraftingGui(blockMenu, matched);
                    } else if (inventoryClickEvent.isLeftClick()
                            && cursor.getAmount() + matched.getAmount() <= matched.getMaxStackSize()) {
                        if (cursor.getType().isAir()
                                || (SlimefunUtils.isItemSimilar(matched, cursor, true, false)
                                        && cursor.getAmount() + matched.getAmount() <= cursor.getMaxStackSize())) {
                            ItemStack newCursor = matched.clone();
                            newCursor.add(cursor.getAmount());
                            player.setItemOnCursor(newCursor);
                            doCraft(blockMenu, info, recipe);
                            updateCraftingGui(blockMenu, matched);
                        }
                    }
                }
                return false;
            }

            @Override
            public boolean onClick(Player player, int i, ItemStack itemStack, ClickAction clickAction) {
                return false;
            }
        });
        blockMenu.addMenuClickHandler(getReturnItemSlot(), (player, i, itemStack, clickAction) -> {
            NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
            if (info == null) return false;
            IStorage networkStorage = info.getStorage();
            for (int slot : getCraftSlots()) {
                ItemStack item = blockMenu.getItemInSlot(slot);
                if (item != null && !item.getType().isAir()) networkStorage.pushItem(item);
            }
            blockMenu.markDirty();
            return false;
        });

        addJEGRecipeButton(blockMenu, getJEGRecipeButtonSlot());
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    protected void tick(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        me.ddggdd135.slimeae.utils.ItemUtils.runOnMainThread(block, () -> tickOnMainThread(block, item, data));
    }

    @Override
    protected void tickOnMainThread(
            @Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        super.tickOnMainThread(block, item, data);
        BlockMenu blockMenu = StorageCacheUtils.getMenu(block.getLocation());
        if (blockMenu == null) return;
        if (blockMenu.hasViewer()) updateCraftingGui(blockMenu);
    }

    public void updateCraftingGui(@Nonnull Block block) {
        BlockMenu inv = StorageCacheUtils.getMenu(block.getLocation());
        if (inv == null) return;
        updateCraftingGui(inv);
    }

    private void updateCraftingGui(@Nonnull BlockMenu inv) {
        updateCraftingGui(inv, recipeOutput(matchRecipe(inv)));
    }

    private void updateCraftingGui(@Nonnull BlockMenu inv, @Nullable ItemStack matched) {
        if (matched == null) {
            inv.replaceExistingItem(getCraftOutputSlot(), MenuItems.EMPTY);
            return;
        }
        inv.replaceExistingItem(getCraftOutputSlot(), ItemUtils.createDisplayItem(matched, matched.getAmount(), false));
    }

    public void doCraft(@Nonnull Block block) {
        BlockMenu blockMenu = StorageCacheUtils.getMenu(block.getLocation());
        if (blockMenu == null) return;
        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
        if (info == null) return;
        CraftingRecipe recipe = matchRecipe(blockMenu);
        if (recipe == null) return;
        doCraft(blockMenu, info, recipe);
    }

    private void doCraft(@Nonnull BlockMenu blockMenu, @Nonnull NetworkInfo info, @Nonnull CraftingRecipe recipe) {
        IStorage networkStorage = info.getStorage();
        ItemStack[] input = recipe.getInput();
        int[] craftSlots = getCraftSlots();
        for (int i = 0; i < craftSlots.length; i++) {
            ItemStack itemStack = blockMenu.getItemInSlot(craftSlots[i]);
            if (itemStack == null || itemStack.getType().isAir()) continue;
            if (i >= input.length) {
                itemStack.setAmount(itemStack.getAmount() - 1);
                continue;
            }
            ItemStack needed = input[i];
            if (needed == null || needed.getType().isAir()) continue;
            itemStack.setAmount(itemStack.getAmount() - needed.getAmount());
            if (itemStack.getAmount() == 0) {
                ItemStack[] gotten = networkStorage
                        .takeItem(new ItemRequest(new ItemKey(needed), needed.getAmount()))
                        .toItemStacks();
                if (gotten.length != 0) itemStack.setAmount(gotten[0].getAmount());
            }
        }
        blockMenu.markDirty();
    }

    @Nullable public ItemStack matchItem(@Nonnull Block block) {
        return recipeOutput(matchRecipe(block));
    }

    @Nullable private ItemStack recipeOutput(@Nullable CraftingRecipe recipe) {
        if (recipe == null || recipe.getOutput().length != 1) return null;
        return recipe.getOutput()[0].clone();
    }

    public CraftingRecipe matchRecipe(@Nonnull Block block) {
        BlockMenu inv = StorageCacheUtils.getMenu(block.getLocation());
        if (inv == null) return null;
        return matchRecipe(inv);
    }

    private CraftingRecipe matchRecipe(@Nonnull BlockMenu inv) {
        return RecipeUtils.getRecipe(readCraftInputs(inv), RecipeUtils.CRAFTING_TABLE_TYPES);
    }

    @Nonnull private ItemStack[] readCraftInputs(@Nonnull BlockMenu inv) {
        int[] slots = getCraftSlots();
        ItemStack[] inputs = new ItemStack[slots.length];
        for (int i = 0; i < slots.length; i++) {
            inputs[i] = inv.getItemInSlot(slots[i]);
        }
        return inputs;
    }

    @Override
    protected BlockBreakHandler onBlockBreak() {
        return new SimpleBlockBreakHandler() {

            @Override
            public void onBlockBreak(@Nonnull Block b) {
                BlockMenu blockMenu = StorageCacheUtils.getMenu(b.getLocation());

                if (blockMenu != null) {
                    blockMenu.dropItems(b.getLocation(), getInputSlot());
                    blockMenu.dropItems(b.getLocation(), getCraftSlots());
                }
            }
        };
    }

    @Override
    public boolean fastInsert() {
        return super.fastInsert();
    }

    @Override
    public int[] getIngredientSlots() {
        return getCraftSlots();
    }

    public int getJEGRecipeButtonSlot() {
        return 53;
    }

    @Override
    public int getJEGFindingButtonSlot() {
        return 49;
    }
}
