package me.ddggdd135.slimeae.core.slimefun.terminals;

import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.items.SlimeAEItems;
import me.ddggdd135.slimeae.core.managers.PinnedManager;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ChestMenu;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ClickAction;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

public class MEAllInOneTerminal extends METerminal {

    static {
        addCacheClearHook(loc -> {
            if (loc == null) MEAllInOneTerminal.DISPLAY_ITEM_CACHE.clear();
        });
    }

    public MEAllInOneTerminal(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    @Override
    TerminalQuery.Mode queryMode() {
        return TerminalQuery.Mode.COMBINED;
    }

    /**
     * 显示项模板缓存包含下单提示，避免同一种物品在不同网络或样板下沿用旧提示。
     * 同一物品无论翻到哪一页、翻回多少次，都复用同一模板（使用时 clone，clone 不触发 applyToItem），
     * 把头颅 setItemMeta → applyToItem → ownerProfile.update() 的 Mojang 查询从
     * "每次重建都触发"降为"每个物品仅首次触发"，从根本上消除 429 批量限流。
     */
    private record DisplayKey(ItemStack item, long amount, boolean pinned, String orderHint, String missingDevice) {}
    private static final Map<DisplayKey, ItemStack> DISPLAY_ITEM_CACHE = BoundedCache.create(20_000);

    @Override
    void renderSlot(Block block, BlockMenu menu, NetworkInfo info, ItemHashMap<Long> storage, int slot,
                    TerminalSnapshot.Template template, TerminalQuery.Row row, long amount, boolean pinned) {
        ItemStack stack = template.stack();
        String orderHint = row.craftable()
                ? TerminalCraftOrder.combinedHint(info.getPlanningSnapshot(), template.key()) : null;
        ItemUtils.replaceMenuItem(menu, slot, cachedDisplayItem(stack, amount, pinned, orderHint, row.missingDevice()));
        menu.addMenuClickHandler(slot, handleAllInOneClick(
                block, menu, template.key(), amount > 0, row.craftable(), row.missingDevice()));
    }

    /** 带内容缓存的显示项获取：命中返回模板 clone，未命中才走 clone+setItemMeta 全流程。 */
    private ItemStack cachedDisplayItem(
            ItemStack itemStack, long amount, boolean isPinned, String orderHint, String missingDevice) {
        DisplayKey key = new DisplayKey(itemStack, amount, isPinned, orderHint, missingDevice);
        ItemStack template = DISPLAY_ITEM_CACHE.get(key);
        if (template == null) {
            template = ItemUtils.createDisplayItem(itemStack, amount, true, isPinned, orderHint);
            if (missingDevice != null) {
                ItemMeta meta = template.getItemMeta();
                if (meta != null) {
                    List<String> lore = meta.getLore();
                    if (lore == null) lore = new ArrayList<>();
                    lore.add(ColorService.asLegacyString("&4缺少 " + missingDevice + "！"));
                    meta.setLore(lore);
                    template.setItemMeta(meta);
                }
            }
            DISPLAY_ITEM_CACHE.put(key, template);
        }
        // clone 不触发 applyToItem/setItemMeta，不会重复发起头颅 profile 查询
        return template.clone();
    }

    private ChestMenu.AdvancedMenuClickHandler handleAllInOneClick(
            Block block,
            BlockMenu menu,
            ItemKey target,
            boolean hasStock,
            boolean hasCraftRecipe,
            String missingDevice) {
        return new ChestMenu.AdvancedMenuClickHandler() {
            @Override
            public boolean onClick(
                    InventoryClickEvent event, Player player, int i, ItemStack cursor, ClickAction clickAction) {
                NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
                if (!TerminalViews.canClick(menu, info)) return false;
                ItemStack display = target.getItemStack();

                if (SlimefunUtils.isItemSimilar(cursor, SlimeAEItems.AE_TERMINAL_TOPPER, true, false)) {
                    ItemStack template = display.asQuantity(display.getMaxStackSize());
                    PinnedManager pinnedManager = SlimeAEPlugin.getPinnedManager();
                    List<ItemStack> pinned = pinnedManager.getPinnedItems(player);
                    if (pinned == null) pinned = new ArrayList<>();
                    if (!pinned.contains(template.asOne())) pinnedManager.addPinned(player, template);
                    else pinnedManager.removePinned(player, template);
                    clearSortedItemsCache(block.getLocation());
                    return false;
                }

                if (clickAction.isRightClicked()) {
                    if (missingDevice != null) {
                        player.sendMessage(
                                ColorService.component("&4缺少 " + missingDevice + "，无法下单！"));
                        return false;
                    }
                    if (!hasCraftRecipe) {
                        player.sendMessage(ColorService.component("&c&l该物品没有可用的自动合成配方"));
                        return false;
                    }
                    TerminalCraftOrder.chooseRecipe(player, menu, info, target, clickAction.isShiftClicked());
                    return false;
                }

                if (!hasStock) return false;

                ItemStack itemStack = menu.getInventory().getItem(i);
                if (itemStack != null
                        && !itemStack.getType().isAir()
                        && !SlimefunUtils.isItemSimilar(itemStack, MenuItems.EMPTY, true, false)) {
                    ItemStack template = display.asQuantity(display.getMaxStackSize());

                    TerminalTransfer.withdraw(info, player, cursor, template, clickAction.isShiftClicked());
                }
                return false;
            }

            @Override
            public boolean onClick(Player player, int i, ItemStack itemStack, ClickAction clickAction) {
                return false;
            }
        };
    }
}
