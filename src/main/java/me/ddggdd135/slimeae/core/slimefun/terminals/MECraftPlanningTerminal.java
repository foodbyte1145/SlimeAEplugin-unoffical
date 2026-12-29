package me.ddggdd135.slimeae.core.slimefun.terminals;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.utils.ChatUtils;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.*;
import me.ddggdd135.slimeae.libs.gugulib.api.AEMenu;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.AutoCraftingTask;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.exceptions.NoEnoughMaterialsException;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.items.SlimeAEItems;
import me.ddggdd135.slimeae.core.managers.PinnedManager;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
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
        lore.add("");
        setRecipeLore(recipe, lore, storage);
        lore.add("");
        if (row.missingDevice() != null) {
            lore.add("&4缺少 " + row.missingDevice() + "！");
        } else {
            lore.add("  &e可合成");
        }
        if (pinned) lore.add("&e===已置顶===");
        meta.setLore(ColorService.asLegacyString(lore));
        displayItem.setItemMeta(meta);
        ItemUtils.replaceMenuItem(menu, slot, displayItem);
        menu.addMenuClickHandler(slot, (p, slot1, item, action) -> {
            if (TerminalViews.canClick(menu, info)) handleItemClick(p, template, row.missingDevice(), info, block);
            return false;
        });
    }

    private static void setRecipeLore(CraftingRecipe recipe, List<String> lore, ItemHashMap<Long> storage) {
        Map<ItemStack, Integer> materialCount = new LinkedHashMap<>();
        for (ItemStack stack : recipe.getInput()) {
            if (stack == null || stack.getType().isAir()) continue;
            boolean found = false;
            for (Map.Entry<ItemStack, Integer> existing : materialCount.entrySet()) {
                if (existing.getKey().isSimilar(stack)) {
                    materialCount.put(existing.getKey(), existing.getValue() + stack.getAmount());
                    found = true;
                    break;
                }
            }
            if (!found) materialCount.put(stack, stack.getAmount());
        }
        lore.add("&7材料列表:");
        for (Map.Entry<ItemStack, Integer> entry : materialCount.entrySet()) {
            String itemName = ItemUtils.getItemName(entry.getKey());
            Long matStock = storage.get(entry.getKey());
            long matStockVal = matStock != null ? matStock : 0L;
            lore.add("  &f" + itemName + " &ex " + entry.getValue() + " &7(库存: &f" + matStockVal + "&7)");
        }
    }

    private void handleItemClick(Player player, TerminalSnapshot.Template entry, String missingDevice, NetworkInfo info, Block block) {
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
            updateGui(block);
            return;
        }
        player.closeInventory();
        player.sendMessage(ColorService.component("&e输入合成数量 &7(输入cancel取消)"));
        ChatUtils.awaitInput(player, msg -> {
            Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                if (!player.isOnline() || !info.isCurrentNetwork() || !info.isPowered()
                        || SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation()) != info
                        || !info.getRecipes().contains(entry.recipe())) return;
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
                            entry.recipe(),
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
        int acceptSlot = 47;
        int cancelSlot = 51;
        for (int slot1 : borders) {
            menu.replaceExistingItem(slot1, ChestMenuUtils.getBackground());
            menu.addMenuClickHandler(slot1, ChestMenuUtils.getEmptyClickHandler());
        }
        menu.replaceExistingItem(acceptSlot, MenuItems.ACCEPT);
        menu.addMenuClickHandler(acceptSlot, (p, s, itemStack1, action) -> {
            if (info.getAutoCraftingSessions().size() >= NetworkInfo.getMaxCraftingSessions()) {
                player.sendMessage(ColorService.component(
                        "&c&l这个网络已经有" + NetworkInfo.getMaxCraftingSessions() + "个合成任务了"));
                task.dispose();
                return false;
            }
            if (!info.isCurrentNetwork()) {
                player.sendMessage(ColorService.component("&c&l网络状态已变化，合成任务未启动"));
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
        menu.replaceExistingItem(cancelSlot, MenuItems.CANCEL);
        menu.addMenuClickHandler(cancelSlot, (p, s, itemStack1, action) -> {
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
            BlockMenu menu = StorageCacheUtils.getMenu(block.getLocation());
            if (menu != null) {
                menu.open(player);
            }
        });
    }
}
