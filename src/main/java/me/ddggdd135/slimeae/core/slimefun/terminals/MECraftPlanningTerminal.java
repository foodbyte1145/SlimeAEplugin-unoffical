package me.ddggdd135.slimeae.core.slimefun.terminals;

import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.SlimeAEItems;
import me.ddggdd135.slimeae.core.managers.PinnedManager;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

public class MECraftPlanningTerminal extends METerminal {

    public MECraftPlanningTerminal(
            ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    @Override
    TerminalQuery.Mode queryMode() {
        return TerminalQuery.Mode.PLANNING;
    }

    @Override
    void renderSlot(Block block, BlockMenu menu, NetworkInfo info, ItemHashMap<Long> storage, int slot,
                    TerminalSnapshot.Template template, TerminalQuery.Row row, long stock, boolean pinned) {
        ItemStack itemStack = template.stack();
        CraftingRecipe recipe = template.recipe();
        ItemStack displayItem = ItemUtils.createDisplayItem(itemStack, stock, false, false);
        ItemMeta meta = displayItem.getItemMeta();
        ArrayList<String> lore = new ArrayList<>();
        lore.add("&7当前库存: &f" + stock);
        lore.add("&7合成方式: &f" + recipe.getCraftType().getDisplayName());
        lore.add("");
        setRecipeLore(recipe, lore, storage);
        if (recipe.getOutputAmounts().size() > 1) {
            lore.add("&7每批同时产出或返还");
            for (var entry : recipe.getOutputAmounts().keyEntrySet()) {
                if (template.key().equals(entry.getKey())) continue;
                lore.add("  &f" + ItemUtils.getItemName(entry.getKey().getItemStack()) + " &ex " + entry.getValue());
            }
        }
        lore.add("");
        if (row.missingDevice() != null) {
            lore.add("&4缺少 " + row.missingDevice() + "！");
        } else if (TerminalCraftOrder.singleProduct(recipe, template.key())) {
            lore.add("&e点击下单");
        } else {
            lore.add("&7每批净产出 &f" + recipe.netOutput(template.key()) + " 个");
            lore.add("&e点击按批次下单 &7| &eShift 点击按成品数量下单");
        }
        if (pinned) lore.add("&e===已置顶===");
        meta.setLore(ColorService.asLegacyString(lore));
        displayItem.setItemMeta(meta);
        ItemUtils.replaceMenuItem(menu, slot, displayItem);
        menu.addMenuClickHandler(slot, (p, slot1, item, action) -> {
            if (TerminalViews.canClick(menu, info)) {
                handleItemClick(p, template, row.missingDevice(), info, menu, action.isShiftClicked());
            }
            return false;
        });
    }

    private static void setRecipeLore(CraftingRecipe recipe, List<String> lore, ItemHashMap<Long> storage) {
        lore.add("&7材料列表:");
        for (Map.Entry<ItemKey, Long> entry : recipe.getInputAmounts().keyEntrySet()) {
            String itemName = ItemUtils.getItemName(entry.getKey().getItemStack());
            long matStockVal = storage.getOrDefault(entry.getKey(), 0L);
            lore.add("  &f" + itemName + " &ex " + entry.getValue() + " &7(库存: &f" + matStockVal + "&7)");
        }
    }

    private void handleItemClick(Player player, TerminalSnapshot.Template entry, String missingDevice,
                                 NetworkInfo info, BlockMenu menu, boolean byItem) {
        // 缺少对应装配室/设备：仅展示，拦截下单并提示所需设备
        if (missingDevice != null) {
            player.sendMessage(ColorService.component(
                    "&4缺少 " + missingDevice + "，无法下单！"));
            return;
        }
        if (SlimefunUtils.isItemSimilar(player.getItemOnCursor(), SlimeAEItems.AE_TERMINAL_TOPPER, true, false)) {
            ItemStack template = entry.stack().asOne();
            PinnedManager pinnedManager = SlimeAEPlugin.getPinnedManager();
            List<ItemStack> pinned = pinnedManager.getPinnedItems(player);
            if (pinned == null) pinned = new ArrayList<>();
            if (!pinned.contains(template)) pinnedManager.addPinned(player, template);
            else pinnedManager.removePinned(player, template);
            updateGui(menu.getLocation().getBlock());
            return;
        }
        TerminalCraftOrder.prompt(player, menu, info, entry.recipe(), entry.key(), byItem);
    }
}
