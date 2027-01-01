package me.ddggdd135.slimeae.core.slimefun.terminals;

import io.github.thebusybiscuit.slimefun4.utils.ChatUtils;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.logging.Level;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.AutoCraftingTask;
import me.ddggdd135.slimeae.api.autocraft.CraftPlanningException;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.exceptions.NoEnoughMaterialsException;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.libs.gugulib.api.AEMenu;
import me.ddggdd135.slimeae.libs.gugulib.items.AdvancedCustomItemStack;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.NetworkUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** 两种终端共用的下单流程。锁定点击时的样板与目标产物，重试时重新获取库存快照。 */
final class TerminalCraftOrder {
    private static final int PAGE_SIZE = 45;
    private final Player player;
    private final BlockMenu terminal;
    private final NetworkInfo network;
    private final CraftingRecipe recipe;
    private final ItemKey target;
    private final String product;
    private final long perBatch;
    private final AEMenu planning = new AEMenu("&e合成规划");
    /** 点击“尽可能合成”后库存可能再次变化，重试原订单始终使用首次输入的数量。 */
    private Quantity original;

    /** 只产出一件成品时简化操作提示。原样返还的工具不计作其他产物。 */
    static boolean singleProduct(CraftingRecipe recipe, ItemKey target) {
        if (recipe.netOutput(target) != 1) return false;
        for (ItemKey output : recipe.getOutputAmounts().sourceKeySet()) {
            if (!target.equals(output) && recipe.netOutput(output) > 0) return false;
        }
        return true;
    }

    /** 综合终端的库存行和置顶行都可能没有绑定样板，按目标物品检查全部可用样板。 */
    @Nullable
    static String combinedHint(NetworkInfo.PlanningSnapshot snapshot, ItemKey target) {
        var recipes = snapshot.candidates().getOrDefault(target, List.of());
        if (recipes.isEmpty()) return null;
        for (var recipe : recipes) {
            if (!singleProduct(recipe, target)) return ItemUtils.BATCH_ORDER_HINT;
        }
        return "&b右键下单";
    }

    private TerminalCraftOrder(Player player, BlockMenu terminal, NetworkInfo network,
                               CraftingRecipe recipe, ItemKey target) {
        this.player = player;
        this.terminal = terminal;
        this.network = network;
        this.recipe = recipe;
        this.target = target;
        product = ItemUtils.getItemName(target.getItemStack());
        perBatch = recipe.netOutput(target);
        planning.setSize(54);
    }

    /** 一体化终端每个物品只占一行，多个可用样板时先让玩家明确选择根配方。 */
    static void chooseRecipe(Player player, BlockMenu terminal, NetworkInfo network, ItemKey target, boolean byItem) {
        List<CraftingRecipe> recipes = network.getPlanningSnapshot().candidates().getOrDefault(target, List.of());
        if (recipes.isEmpty()) {
            player.sendMessage(ColorService.component("&c该物品没有可用的自动合成配方"));
        } else if (recipes.size() == 1) {
            prompt(player, terminal, network, recipes.getFirst(), target, byItem);
        } else {
            RecipeSelectMenu.openOrder(player, recipes, target, () -> {
                if (currentTerminal(terminal, network)) terminal.open(player);
                else player.closeInventory();
            }, recipe -> prompt(player, terminal, network, recipe, target, byItem));
        }
    }

    static void prompt(Player player, BlockMenu terminal, NetworkInfo network,
                       CraftingRecipe recipe, ItemKey target, boolean byItem) {
        TerminalCraftOrder order = new TerminalCraftOrder(player, terminal, network, recipe, target);
        if (!order.current()) {
            player.sendMessage(ColorService.component("&c网络或样板已变化，请重新下单"));
            player.closeInventory();
            return;
        }
        if (order.perBatch <= 0) {
            player.sendMessage(ColorService.component("&c该配方无法增加所选物品的数量"));
            return;
        }
        player.closeInventory();
        var previous = player.getOpenInventory().getTopInventory();
        player.sendMessage(ColorService.component("&e目标：" + order.product + " &7所选配方每批净产出 &f" + order.perBatch
                + " &7个。&e请输入" + (byItem ? "成品净增数量（按整批向上取整）" : "合成批次")
                + " &7（输入 cancel 取消）"));
        ChatUtils.awaitInput(player, msg -> Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
            if (player.isOnline() && previous.equals(player.getOpenInventory().getTopInventory())) {
                order.readAmount(msg.trim(), byItem);
            }
        }));
    }

    /** 前置配方也可能消耗或产出目标物品。始终保留玩家输入的单位，批次数和到账量由完整计划给出。 */
    record Quantity(long amount, boolean byItem) {
        Quantity {
            if (amount <= 0) throw new IllegalArgumentException("合成数量必须为正数");
        }

        void calculate(NetworkInfo network, CraftingRecipe recipe, ItemKey target,
                       Consumer<AutoCraftingTask> success, Consumer<Throwable> failure) {
            if (byItem) AutoCraftingTask.createForOutputAsync(network, recipe, target, amount, success, failure);
            else AutoCraftingTask.createAsync(network, recipe, amount, success, failure);
        }

        Optional<Quantity> partial(NoEnoughMaterialsException shortage) {
            long available = byItem ? shortage.getCraftableProducts() : shortage.getCraftableBatches();
            if (available <= 0 || available >= amount) return Optional.empty();
            return Optional.of(new Quantity(available, byItem));
        }

        String label() {
            return byItem ? "目标净增 " + amount + " 个" : "合成 " + amount + " 批";
        }

        String previewLabel(AutoCraftingTask task, ItemKey target) {
            long net = task.getPlannedNetOutput(target);
            String goal = byItem && amount != net ? label() + "，" : "";
            String change = net == 0 ? "预计库存不变" : (net > 0 ? "预计净增 " : "预计净减 ") + Math.abs(net) + " 个";
            return goal + task.getCount() + " 批，" + change;
        }
    }

    private void readAmount(String text, boolean byItem) {
        if ("cancel".equalsIgnoreCase(text)) {
            reopen();
            return;
        }
        try {
            long amount = Long.parseLong(text);
            int limit = NetworkInfo.getMaxCraftingAmount();
            if (amount < 1 || amount > limit) {
                player.sendMessage(ColorService.component("&c请输入 1 到 " + limit + (byItem ? " 之间的成品数量" : " 之间的批次")));
                reopen();
                return;
            }
            original = new Quantity(amount, byItem);
        } catch (NumberFormatException e) {
            player.sendMessage(ColorService.component("&c请输入有效的正整数"));
            reopen();
            return;
        }
        planning.open(player);
        plan(original);
    }

    private static boolean currentTerminal(BlockMenu terminal, NetworkInfo network) {
        var location = terminal.getLocation();
        var data = NetworkUtils.loadedBlock(location);
        return data != null && data.getBlockMenu() == terminal && !terminal.locked()
                && network.isCurrentNetwork() && network.isPowered()
                && SlimeAEPlugin.getNetworkData().getNetworkInfo(location) == network;
    }

    private boolean current() {
        return currentTerminal(terminal, network) && network.getPlanningSnapshot().recipes().contains(recipe);
    }

    private void reopen() {
        if (planning.getInventory().getViewers().contains(player)) player.closeInventory();
        var previous = player.getOpenInventory().getTopInventory();
        Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
            if (player.isOnline() && previous.equals(player.getOpenInventory().getTopInventory())
                    && currentTerminal(terminal, network)) {
                terminal.open(player);
            }
        });
    }

    private boolean viewingPlan() {
        return player.isOnline() && planning.getInventory().getViewers().contains(player);
    }

    private void plan(Quantity requested) {
        if (!viewingPlan()) return;
        if (!current()) {
            player.sendMessage(ColorService.component("&c网络或配方已变化，请重新下单"));
            reopen();
            return;
        }
        // 立刻撤掉重试按钮，防止同一窗口的连点产生多个计算请求。
        planning.wipe(0, 53, true);
        planning.addItem(22, new AdvancedCustomItemStack(Material.CLOCK, "&e正在计算 " + product,
                "&f" + requested.label(), "&7关闭窗口可取消下单"), ChestMenuUtils.getEmptyClickHandler());
        requested.calculate(network, recipe, target, task -> {
            if (!viewingPlan() || !current()) {
                task.dispose();
                if (viewingPlan()) {
                    player.sendMessage(ColorService.component("&c网络或配方已变化，请重新下单"));
                    reopen();
                }
                return;
            }
            preview(task, requested);
        }, error -> failed(requested, error));
    }

    private void failed(Quantity requested, Throwable error) {
        if (!(error instanceof CraftPlanningException || error instanceof NoEnoughMaterialsException)) {
            SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "终端合成规划失败", error);
        }
        if (!viewingPlan()) return;
        if (error instanceof NoEnoughMaterialsException shortage) {
            if (!current()) {
                player.sendMessage(ColorService.component("&c网络或样板已变化，请重新下单"));
                reopen();
                return;
            }
            var missing = List.copyOf(shortage.getMissingMaterials().keyEntrySet());
            player.sendMessage(ColorService.component("&c材料不足，尚未下单。&f" + requested.label()
                    + " &c还缺 " + missing.size() + " 种材料"));
            showMissing(requested.partial(shortage), missing, 0);
            return;
        }
        String message = error instanceof CraftPlanningException ? error.getMessage() : "合成规划失败，请联系管理员";
        player.sendMessage(ColorService.component("&c" + message));
        reopen();
    }

    private void showMissing(Optional<Quantity> suggestion, List<Map.Entry<ItemKey, Long>> missing, int page) {
        int maxPage = Math.max(0, (missing.size() - 1) / PAGE_SIZE);
        planning.wipe(0, 53, true);
        for (int i = page * PAGE_SIZE; i < Math.min(missing.size(), (page + 1) * PAGE_SIZE); i++) {
            var entry = missing.get(i);
            ItemStack icon = ItemUtils.createDisplayItem(entry.getKey().getItemStack(), entry.getValue(), false);
            icon.editMeta(meta -> {
                List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
                lore.add(0, ColorService.asLegacyString("&c还缺 &f" + entry.getValue() + " &c个"));
                meta.setLore(lore);
            });
            planning.replaceExistingItem(i % PAGE_SIZE, icon);
        }
        if (page > 0) {
            planning.addItem(45, MenuItems.withPageLabel(MenuItems.PAGE_PREVIOUS_STACK, page, maxPage), (p, s, i, a) -> {
                showMissing(suggestion, missing, page - 1);
                return false;
            });
        }
        if (page < maxPage) {
            planning.addItem(53, MenuItems.withPageLabel(MenuItems.PAGE_NEXT_STACK, page, maxPage), (p, s, i, a) -> {
                showMissing(suggestion, missing, page + 1);
                return false;
            });
        }
        planning.addItem(47, new AdvancedCustomItemStack(Material.PAPER, "&e重试原订单",
                "&f" + product, "&7" + original.label(), "&c上方为本次尝试所缺材料"), (p, s, i, a) -> {
            plan(original);
            return false;
        });
        suggestion.ifPresent(partial -> {
            planning.addItem(49, new AdvancedCustomItemStack(Material.LIME_DYE, "&a尽可能合成",
                    "&f" + product, "&a" + partial.label(), "&7点击重新计算，确认预览后才会启动"), (p, s, i, a) -> {
                plan(partial);
                return false;
            });
        });
        planning.addItem(51, MenuItems.CANCEL, (p, s, i, a) -> {
            reopen();
            return false;
        });
    }

    private void preview(AutoCraftingTask task, Quantity requested) {
        task.refreshGUI(PAGE_SIZE, false);
        AEMenu menu = task.getMenu();
        for (int slot = PAGE_SIZE; slot < 54; slot++) {
            menu.replaceExistingItem(slot, ChestMenuUtils.getBackground());
            menu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
        }
        boolean partial = !requested.equals(original);
        String summary = requested.previewLabel(task, target);
        menu.replaceExistingItem(49, new AdvancedCustomItemStack(Material.PAPER, "&e" + product,
                "&f" + summary, "&7所选样板每批净产出 " + perBatch + " 个", "&7确认时将重新检查并扣除材料",
                partial ? "&e点击重试原订单 &f" + original.label() : "&7取消可返回终端"));
        if (partial) {
            menu.addMenuClickHandler(49, (p, s, i, a) -> {
                // 关闭未提交的预览会丢弃本次试算。重新按首次输入的数量获取库存快照。
                planning.open(player);
                plan(original);
                return false;
            });
        }
        menu.replaceExistingItem(47, MenuItems.ACCEPT);
        menu.addMenuClickHandler(47, (p, s, i, a) -> {
            // 启动事件可能触发其他菜单操作，先撤销本次预览的确认和取消入口。
            menu.addMenuClickHandler(47, ChestMenuUtils.getEmptyClickHandler());
            menu.addMenuClickHandler(49, ChestMenuUtils.getEmptyClickHandler());
            menu.addMenuClickHandler(51, ChestMenuUtils.getEmptyClickHandler());
            if (network.getAutoCraftingSessions().size() >= NetworkInfo.getMaxCraftingSessions()) {
                player.sendMessage(ColorService.component("&c网络合成任务已达上限，请稍后重试"));
                player.closeInventory();
                task.dispose();
                reopen();
                return false;
            }
            task.setOwnerPlayer(player.getUniqueId());
            if (current() && task.start()) {
                player.sendMessage(ColorService.component("&a已提交合成任务 " + product + " &f" + summary));
                task.refreshGUI(54);
            } else {
                player.sendMessage(ColorService.component("&c库存、样板或网络状态已变化，任务未启动，请重新下单"));
                if (menu.getInventory().getViewers().contains(player)) {
                    player.closeInventory();
                    reopen();
                }
                task.dispose();
            }
            return false;
        });
        menu.replaceExistingItem(51, MenuItems.CANCEL);
        menu.addMenuClickHandler(51, (p, s, i, a) -> {
            player.closeInventory();
            task.dispose();
            reopen();
            return false;
        });
        menu.open(player);
        // 其他插件可能拦截 InventoryOpenEvent，此时不会触发预览菜单的关闭回调。
        if (!menu.getInventory().getViewers().contains(player)) task.dispose();
    }
}
