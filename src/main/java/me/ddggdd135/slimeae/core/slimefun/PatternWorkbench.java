package me.ddggdd135.slimeae.core.slimefun;

import com.balugaq.jeg.utils.GuideUtil;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.handlers.BlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.libs.gugulib.api.interfaces.InventoryBlock;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.listeners.JEGCompatibleListener;
import me.ddggdd135.slimeae.core.listeners.PatternEncodeListener;
import me.ddggdd135.slimeae.core.slimefun.terminals.CraftTypeSelector;
import me.ddggdd135.slimeae.core.slimefun.terminals.PatternEncoder;
import me.ddggdd135.slimeae.utils.PatternUtils;
import me.ddggdd135.slimeae.utils.RecipeUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

public class PatternWorkbench extends SlimefunItem implements InventoryBlock, IMEObject, PatternEncoder.Slots {
    public PatternWorkbench(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
        createPreset(this);
        addItemHandler(onBlockBreak());
    }

    @Override
    public int[] getCraftSlots() {
        return new int[] {3, 4, 5, 6, 7, 8, 12, 13, 14, 15, 16, 17, 21, 22, 23, 24, 25, 26};
    }

    public int[] getBorderSlots() {
        return new int[] {30, 31, 32, 33, 34, 35, 44, 48, 49, 50, 52, 53};
    }

    public int getGuideEncodeSlot() {
        return 40;
    }

    @Override
    public int[] getInputSlots() {
        return getCraftSlots();
    }

    @Override
    public int[] getOutputSlots() {
        return getCraftOutputSlots();
    }

    @Override
    public int[] getCraftOutputSlots() {
        return new int[] {0, 1, 9, 10, 18, 19, 27, 28, 36, 37, 45, 46};
    }

    public int[] getCraftOutputBorderSlots() {
        return new int[] {2, 11, 20, 29, 38, 47};
    }

    public int getCraftButtonSlot() {
        return 42;
    }

    public int getCraftTypeSlot() {
        return 51;
    }

    @Override
    public int getPatternSlot() {
        return 41;
    }

    @Override
    public int getPatternOutputSlot() {
        return 43;
    }

    @Override
    public void init(@Nonnull BlockMenuPreset preset) {
        for (int slot : getBorderSlots()) {
            preset.addItem(slot, ChestMenuUtils.getBackground());
            preset.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
        }

        for (int slot : getCraftOutputBorderSlots()) {
            preset.addItem(slot, MenuItems.CRAFTING_OUTPUT_BORDER);
            preset.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
        }

        preset.addItem(getCraftButtonSlot(), MenuItems.CRAFT_ITEM);
    }

    @Override
    public void newInstance(@Nonnull BlockMenu blockMenu, @Nonnull Block block) {
        blockMenu.addMenuClickHandler(getCraftButtonSlot(), (player, i, itemStack, clickAction) -> {
            PatternEncoder.encodeFromGrid(this, block, null);
            return false;
        });

        if (SlimeAEPlugin.getJustEnoughGuideIntegration().isLoaded()) {
            blockMenu.replaceExistingItem(getGuideEncodeSlot(), MenuItems.JEG_PATTERN_ENCODE_BUTTON);
            blockMenu.addMenuClickHandler(getGuideEncodeSlot(), (player, i, itemStack, clickAction) -> {
                // 参考 JEG 配方补全的 INHERIT 模式：保留玩家指南历史，
                // 让 GuideUtil.openGuide 走 openLastEntry 打开当前页，而不是清空历史回主界面。
                PatternEncodeListener.start(player, block.getLocation());
                JEGCompatibleListener.addCallback(player.getUniqueId(), ((event, profile) -> {
                    PatternEncodeListener.clear(player);
                    BlockMenu actualMenu = StorageCacheUtils.getMenu(block.getLocation());
                    if (actualMenu == null) return;
                    if (!actualMenu
                            .getPreset()
                            .getID()
                            .equals(blockMenu.getPreset().getID())) return;

                    encodePatternFromGuide(actualMenu, block, player, event.getClickedItem());
                    event.setCancelled(true);

                    player.updateInventory();
                    actualMenu.open(player);
                }));
                // 不调用 tagGuideOpen：它会 clearGuideHistory，导致 openGuide 打开空历史=主界面。
                // JEG 仅在 RecipeCompleteOpenMode.NEW 模式下才清历史；我们要的是 INHERIT。
                GuideUtil.openGuide(player);
                return false;
            });
        }

        CraftTypeSelector.install(blockMenu, block, this::getCraftTypeSlot);
    }

    private void encodePatternFromGuide(
            @Nonnull BlockMenu blockMenu, @Nonnull Block block, @Nullable Player player, @Nullable ItemStack clickedItem) {
        if (clickedItem == null || clickedItem.getType().isAir()) return;
        // 先解析配方，排除指南中的导航/装饰图标（无配方），避免在点击它们时误提示。
        CraftingRecipe recipe = RecipeUtils.getRecipe(clickedItem);
        if (recipe == null) return;
        // 原版物品走 Bukkit.getRecipesFor 回退，生成的样板无法在 ME 样板接口使用，
        // 需到 ME 原版样板终端手动编码。在消耗空白样板之前拦截，避免误扣材料。
        if (SlimefunItem.getByItem(clickedItem) == null) {
            if (player != null) {
                player.sendMessage(ColorService.component("&4原版物品需要在 ME原版样板终端 手动编码！"));
            }
            return;
        }
        ItemStack out = blockMenu.getItemInSlot(getPatternOutputSlot());
        if (out != null && !out.getType().isAir()) return;
        if (!PatternUtils.tryAutoFillBlankPattern(blockMenu, getPatternSlot(), block)) return;
        ItemStack in = blockMenu.getItemInSlot(getPatternSlot());
        PatternEncoder.encodeSelected(this, blockMenu, player, in, recipe);
    }

    @Nonnull
    private BlockBreakHandler onBlockBreak() {
        return new SimpleBlockBreakHandler() {

            @Override
            public void onBlockBreak(@Nonnull Block b) {
                BlockMenu blockMenu = StorageCacheUtils.getMenu(b.getLocation());
                if (blockMenu == null) return;

                blockMenu.dropItems(b.getLocation(), getCraftSlots());
                blockMenu.dropItems(b.getLocation(), getOutputSlots());
                blockMenu.dropItems(b.getLocation(), getPatternSlot());
                blockMenu.dropItems(b.getLocation(), getPatternOutputSlot());
            }
        };
    }

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}
}
