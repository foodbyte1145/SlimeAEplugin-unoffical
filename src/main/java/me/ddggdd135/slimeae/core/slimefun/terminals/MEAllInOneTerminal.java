package me.ddggdd135.slimeae.core.slimefun.terminals;

import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.utils.ChatUtils;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import me.ddggdd135.slimeae.libs.gugulib.api.AEMenu;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.AutoCraftingTask;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.exceptions.NoEnoughMaterialsException;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.items.SlimeAEItems;
import me.ddggdd135.slimeae.core.managers.PinnedManager;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ChestMenu;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ClickAction;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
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
     * 显示项模板缓存：key = 物品内容指纹 + 显示量 + 置顶 + 可合成。
     * 同一物品无论翻到哪一页、翻回多少次，都复用同一模板（使用时 clone，clone 不触发 applyToItem），
     * 把头颅 setItemMeta → applyToItem → ownerProfile.update() 的 Mojang 查询从
     * "每次重建都触发"降为"每个物品仅首次触发"，从根本上消除 429 批量限流。
     */
    private record DisplayKey(ItemStack item, long amount, boolean pinned, boolean craftable, String missingDevice) {}
    private static final Map<DisplayKey, ItemStack> DISPLAY_ITEM_CACHE = BoundedCache.create(20_000);

    @Override
    void renderSlot(Block block, BlockMenu menu, NetworkInfo info, ItemHashMap<Long> storage, int slot,
                    TerminalSnapshot.Template template, TerminalQuery.Row row, long amount, boolean pinned) {
        ItemStack stack = template.stack();
        ItemUtils.replaceMenuItem(menu, slot, cachedDisplayItem(stack, amount, pinned, row.craftable(), row.missingDevice()));
        menu.addMenuClickHandler(slot, handleAllInOneClick(block, menu, stack, amount > 0, row.craftable(), row.missingDevice()));
    }

    /** 带内容缓存的显示项获取：命中返回模板 clone，未命中才走 clone+setItemMeta 全流程。 */
    private ItemStack cachedDisplayItem(
            ItemStack itemStack, long amount, boolean isPinned, boolean craftable, String missingDevice) {
        DisplayKey key = new DisplayKey(itemStack, amount, isPinned, craftable, missingDevice);
        ItemStack template = DISPLAY_ITEM_CACHE.get(key);
        if (template == null) {
            template = ItemUtils.createDisplayItem(itemStack, amount, true, isPinned, craftable);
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
            ItemStack display,
            boolean hasStock,
            boolean hasCraftRecipe,
            String missingDevice) {
        return new ChestMenu.AdvancedMenuClickHandler() {
            @Override
            public boolean onClick(
                    InventoryClickEvent event, Player player, int i, ItemStack cursor, ClickAction clickAction) {
                NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
                if (!TerminalViews.canClick(menu, info)) return false;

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
                    CraftingRecipe recipe = info.getRecipeFor(display);
                    if (recipe == null) {
                        player.sendMessage(ColorService.component("&c&l该物品没有可用的自动合成配方"));
                        return false;
                    }
                    triggerCraftPlanning(player, recipe, info, block);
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

    private void triggerCraftPlanning(Player player, CraftingRecipe recipe, NetworkInfo info, Block block) {
        player.closeInventory();
        player.sendMessage(ColorService.component("&e输入合成数量 &7(输入cancel取消)"));
        ChatUtils.awaitInput(player, msg -> {
            Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                if (!player.isOnline() || !info.isCurrentNetwork() || !info.isPowered()
                        || SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation()) != info
                        || !info.getRecipes().contains(recipe)) return;
                player.sendMessage(ColorService.component("&a&l计算中..."));
                try {
                    int amount = Integer.parseInt(msg);
                    if (amount > NetworkInfo.getMaxCraftingAmount()) {
                        player.sendMessage(
                                ColorService.component("&c&l一次最多只能合成" + NetworkInfo.getMaxCraftingAmount() + "个物品"));
                        reopenTerminal(player, block);
                        return;
                    }
                    if (amount <= 0) {
                        player.sendMessage(ColorService.component("&c&l请输入大于0的数字"));
                        reopenTerminal(player, block);
                        return;
                    }
                    AutoCraftingTask.createAsync(
                            info,
                            recipe,
                            amount,
                            task -> {
                                if (!player.isOnline()) {
                                    task.dispose();
                                    return;
                                }
                                showCraftPreview(player, info, block, task);
                            },
                            error -> handleCraftError(player, block, error));
                } catch (NumberFormatException e) {
                    player.sendMessage(ColorService.component("&c&l无效的数字"));
                    reopenTerminal(player, block);
                }
            });
        });
    }

    private void showCraftPreview(Player player, NetworkInfo info, Block block, AutoCraftingTask task) {
        task.refreshGUI(45, false);
        AEMenu menu = task.getMenu();
        int[] borders = new int[] {45, 46, 48, 49, 50, 52, 53};
        for (int slot : borders) {
            menu.replaceExistingItem(slot, ChestMenuUtils.getBackground());
            menu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
        }
        menu.replaceExistingItem(47, MenuItems.ACCEPT);
        menu.addMenuClickHandler(47, (p, s, itemStack, action) -> {
            if (info.getAutoCraftingSessions().size() >= NetworkInfo.getMaxCraftingSessions()) {
                player.sendMessage(ColorService.component(
                        "&c&l这个网络已经有" + NetworkInfo.getMaxCraftingSessions() + "个合成任务了"));
                task.dispose();
                return false;
            }
            task.setOwnerPlayer(player.getUniqueId());
            if (task.start()) {
                player.sendMessage(ColorService.component("&a&l成功规划了合成任务"));
                task.refreshGUI(54);
            } else {
                player.sendMessage(ColorService.component("&c&l网络状态已变化，合成任务未启动"));
                task.dispose();
            }
            return false;
        });
        menu.replaceExistingItem(51, MenuItems.CANCEL);
        menu.addMenuClickHandler(51, (p, s, itemStack, action) -> {
            player.closeInventory();
            task.dispose();
            reopenTerminal(player, block);
            return false;
        });
        menu.open(player);
    }

    private void handleCraftError(Player player, Block block, Throwable e) {
        if (!player.isOnline()) return;
        if (e instanceof NoEnoughMaterialsException nee) {
            player.sendMessage(ColorService.component("&c&l没有足够的材料:"));
            for (Map.Entry<ItemStack, Long> entry : nee.getMissingMaterials().entrySet()) {
                String itemName = ItemUtils.getItemName(entry.getKey());
                player.sendMessage(ColorService.component("  &e- &f" + itemName + " &cx " + entry.getValue()));
            }
        } else {
            player.sendMessage(ColorService.component("&c&l" + e.getMessage()));
        }
        reopenTerminal(player, block);
    }

    private void reopenTerminal(Player player, Block block) {
        Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
            BlockMenu menu =
                    com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils.getMenu(block.getLocation());
            if (menu != null) {
                menu.open(player);
            }
        });
    }
}
