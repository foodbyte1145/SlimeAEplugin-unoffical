package me.ddggdd135.slimeae.core.commands.subcommands;

import static me.ddggdd135.slimeae.core.slimefun.terminals.METerminal.*;

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.utils.ChatUtils;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.libs.gugulib.api.AEMenu;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.*;
import me.ddggdd135.slimeae.api.items.CreativeItemMap;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import me.ddggdd135.slimeae.core.slimefun.terminals.METerminal;
import me.ddggdd135.slimeae.core.slimefun.terminals.TerminalSearchIndex;
import me.ddggdd135.slimeae.core.slimefun.terminals.TerminalTransfer;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ChestMenu;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ClickAction;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

public class ViewitemsCommand extends SubCommand {
    private static final class ViewState {
        volatile String filter = "";
        volatile int sort = 0;
        volatile int page = 0;
    }

    private final Map<UUID, ViewState> viewStates = new ConcurrentHashMap<>();
    private static final Map<AEMenu, BukkitTask> INPUT_TASKS = new ConcurrentHashMap<>();

    private ViewState state(UUID cellUuid) {
        return viewStates.computeIfAbsent(cellUuid, k -> new ViewState());
    }

    public static void stopAllInputTasks() {
        INPUT_TASKS.forEach((menu, task) -> {
            task.cancel();
            MEStorageCellCache.releaseCells(menu);
        });
        INPUT_TASKS.clear();
    }

    @Override
    @Nonnull
    public String getName() {
        return "viewitems";
    }

    @Override
    @Nonnull
    public String getDescription() {
        return "查看存储元件中的物品";
    }

    @Override
    @Nonnull
    public String getUsage() {
        return "/ae viewitems";
    }

    @Override
    public boolean onCommand(
            @Nonnull CommandSender commandSender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        if (!commandSender.hasPermission("slimeae.viewitems")) {
            commandSender.sendMessage(ColorService.component("&a你没有权限使用这个命令"));
            return false;
        }

        if (!(commandSender instanceof Player player)) {
            commandSender.sendMessage(ColorService.component("&e只能由玩家运行这个命令"));
            return false;
        } else {
            ItemStack itemStack = player.getInventory().getItemInMainHand();
            if (itemStack.getType().isAir()) {
                commandSender.sendMessage(ColorService.component("&e你是要查看空气吗？"));
                return false;
            }

            MEItemStorageCell.cancelWait(player);
            UUID uuid = MEStorageCellCache.identifyCell(itemStack);
            if (uuid == null) {
                commandSender.sendMessage(ColorService.component("&e你确定你拿着存储元件？"));
                return false;
            }
            long started = System.nanoTime();
            MEStorageCellCache data = MEItemStorageCell.getStorageFast(itemStack);
            if (MEStorageCellCache.syncLoadLore(itemStack, data != null)) {
                player.getInventory().setItemInMainHand(itemStack);
            }
            if (data != null) {
                openMenu(player, data);
            } else {
                player.sendMessage(ColorService.component("&e正在读取元件，请保持手持该元件。"));
                Inventory previous = player.getOpenInventory().getTopInventory();
                MEItemStorageCell.awaitStorage(player, uuid, () -> {
                    if (!player.isOnline() || !player.hasPermission("slimeae.viewitems")
                            || !previous.equals(player.getOpenInventory().getTopInventory())) return null;
                    return player.getInventory().getItemInMainHand();
                }, loaded -> openMenu(player, loaded), () -> {
                    MEStorageCellCache.logViewFailure(uuid, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                    player.sendMessage(ColorService.component("&c元件读取失败，请稍后重试或联系管理员。"));
                }, changed -> player.getInventory().setItemInMainHand(changed));
            }
        }
        return false;
    }

    private static boolean isCurrent(MEStorageCellCache data) {
        return MEStorageCellCache.getMEStorageCellCache(data.getUuid()) == data;
    }

    private void openMenu(Player player, MEStorageCellCache data) {
        UUID cellUuid = data.getUuid();
        ViewState state = state(cellUuid);
        state.filter = "";
        state.sort = 0;
        state.page = 0;

        AEMenu menu = new AEMenu("&e存储元件 " + cellUuid);
        menu.setPlayerInventoryClickable(true);
        menu.setEmptySlotsClickable(true);
        for (int slot : getBorderSlots()) {
            menu.addItem(slot, ChestMenuUtils.getBackground());
            menu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
        }
        menu.setSize(54);
        menu.addMenuCloseHandler(p -> stopInputTask(menu));

        menu.replaceExistingItem(getPageNext(), MenuItems.PAGE_NEXT_STACK);
        menu.addMenuClickHandler(getPageNext(), (ignore, i, cursor, clickAction) -> {
            state.page++;
            updateGui(menu, data);
            return false;
        });

        menu.replaceExistingItem(getPagePrevious(), MenuItems.PAGE_PREVIOUS_STACK);
        menu.addMenuClickHandler(getPagePrevious(), (ignore, i, cursor, clickAction) -> {
            state.page--;
            updateGui(menu, data);
            return false;
        });

        menu.replaceExistingItem(getChangeSort(), MenuItems.CHANGE_SORT_STACK);
        menu.addMenuClickHandler(getChangeSort(), (ignore, i, cursor, clickAction) -> {
            Comparator<Map.Entry<ItemStack, Long>> sort = METerminal.int2Sort(state.sort);
            state.sort = sort == ALPHABETICAL_SORT ? 1 : 0;
            updateGui(menu, data);
            return false;
        });

        menu.replaceExistingItem(getFilter(), MenuItems.FILTER_STACK);
        menu.addMenuClickHandler(getFilter(), (ignore, i, cursor, clickAction) -> {
            if (clickAction.isRightClicked()) {
                state.filter = "";
                state.page = 0;
                updateGui(menu, data);
            } else {
                player.closeInventory();
                player.sendMessage(ChatColor.YELLOW + "请输入你想要过滤的物品名称(显示名)或类型");
                ChatUtils.awaitInput(player, filter -> Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                    if (filter.isBlank() || !player.isOnline() || !player.hasPermission("slimeae.viewitems")
                            || !isCurrent(data)) {
                        return;
                    }
                    ItemStack held = player.getInventory().getItemInMainHand();
                    if (!MEItemStorageCell.isStorageCell(held) || MEItemStorageCell.getStorageFast(held) != data) return;
                    state.filter = filter.toLowerCase(Locale.ROOT);
                    state.page = 0;
                    player.sendMessage(ChatColor.GREEN + "已启用过滤器");
                    menu.open(player);
                    updateGui(menu, data);
                    startInputTask(menu, data);
                }));
            }
            return false;
        });

        for (int slot : getDisplaySlots()) {
            menu.replaceExistingItem(slot, MenuItems.EMPTY);
            menu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
        }

        menu.open(player);
        updateGui(menu, data);
        startInputTask(menu, data);
    }

    @Override
    @Nullable public List<String> onTabComplete(
            @Nonnull CommandSender commandSender, @Nonnull Command command, @Nonnull String s, @Nonnull String[] args) {
        return List.of();
    }

    private void stopInputTask(AEMenu menu) {
        BukkitTask task = INPUT_TASKS.remove(menu);
        if (task != null) task.cancel();
        MEStorageCellCache.releaseCells(menu);
    }

    /** 每个打开的菜单只保留一个主线程任务，关闭/插件停用时立即取消。 */
    private void startInputTask(AEMenu menu, MEStorageCellCache data) {
        if (INPUT_TASKS.containsKey(menu)) return;
        data.retainFor(menu);
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(SlimeAEPlugin.getInstance(), () -> {
            if (menu.getInventory().getViewers().isEmpty() || !isCurrent(data)) {
                stopInputTask(menu);
                return;
            }
            ItemStack itemStack = menu.getItemInSlot(getInputSlot());
            if (itemStack != null && !itemStack.getType().isAir()) {
                data.pushItem(itemStack);
                if (itemStack.getAmount() <= 0) menu.replaceExistingItem(getInputSlot(), null);
                updateGui(menu, data);
            }
        }, 3L, 3L);
        BukkitTask previous = INPUT_TASKS.putIfAbsent(menu, task);
        if (previous != null) task.cancel();
    }

    private void updateGui(AEMenu menu, MEStorageCellCache data) {
        if (!isCurrent(data)) return;
        Player viewer = null;
        for (HumanEntity entity : menu.getInventory().getViewers()) {
            if (entity instanceof Player p && p.isOnline()) {
                viewer = p;
                break;
            }
        }
        if (viewer == null) return;

        ItemHashMap<Long> storage = data.getStorageUnsafe();
        ViewState state = state(data.getUuid());
        String filter = state.filter.toLowerCase(Locale.ROOT);

        List<Map.Entry<ItemStack, Long>> items;
        if (filter.isEmpty()) {
            items = new ArrayList<>(storage.entrySet());
        } else {
            // 与终端搜索共享字符倒排索引和 JEG 命中缓存，避免每 3 tick 全量扫描元件与重复查询 JEG。
            TerminalSearchIndex index = TerminalSearchIndex.instance();
            if (!index.covers(storage)) {
                for (ItemKey key : storage.sourceKeySet()) index.ensureIndexed(key, key.getItemStack());
            }
            Set<String> guideMatches = METerminal.resolveGuideMatches(viewer, filter);
            items = new ArrayList<>();
            for (ItemKey key : index.candidates(filter, guideMatches)) {
                Long amount = storage.getKey(key);
                if (amount == null || amount <= 0) continue;
                ItemStack stack = key.getItemStack();
                if (guideMatches != null) {
                    SlimefunItem slimefunItem = SlimefunItem.getByItem(stack);
                    if (slimefunItem == null || !guideMatches.contains(slimefunItem.getId())) continue;
                }
                items.add(Map.entry(stack, amount));
            }
        }

        if (storage instanceof CreativeItemMap) items.sort(MATERIAL_SORT);
        else items.sort(METerminal.int2Sort(state.sort));

        int displayCount = getDisplaySlots().length;
        int maxPage = (int) Math.max(0, Math.ceil(items.size() / (double) displayCount) - 1);
        if (state.page > maxPage) state.page = maxPage;
        if (state.page < 0) state.page = 0;

        menu.replaceExistingItem(getPageNext(), MenuItems.withPageLabel(MenuItems.PAGE_NEXT_STACK, state.page, maxPage));
        menu.replaceExistingItem(
                getPagePrevious(), MenuItems.withPageLabel(MenuItems.PAGE_PREVIOUS_STACK, state.page, maxPage));

        int startIndex = state.page * displayCount;
        int endIndex = Math.min(startIndex + displayCount, items.size());

        for (int i = 0; i < displayCount; i++) {
            int slot = getDisplaySlots()[i];
            int index = startIndex + i;
            if (index >= endIndex) {
                menu.replaceExistingItem(slot, MenuItems.EMPTY);
                menu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
                continue;
            }
            Map.Entry<ItemStack, Long> entry = items.get(index);
            ItemStack itemStack = entry.getKey();
            if (itemStack == null || itemStack.getType().isAir()) {
                menu.replaceExistingItem(slot, MenuItems.EMPTY);
                menu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
                continue;
            }
            menu.replaceExistingItem(slot, ItemUtils.createDisplayItem(itemStack, entry.getValue()));
            menu.addMenuClickHandler(slot, handleGuiClick(menu, data, itemStack));
        }
    }

    private ChestMenu.AdvancedMenuClickHandler handleGuiClick(AEMenu menu, MEStorageCellCache data, ItemStack display) {
        return new ChestMenu.AdvancedMenuClickHandler() {
            @Override
            public boolean onClick(
                    InventoryClickEvent inventoryClickEvent,
                    Player player,
                    int i,
                    ItemStack cursor,
                    ClickAction clickAction) {
                if (!isCurrent(data)) return false;
                Inventory playerInventory = player.getInventory();
                ItemStack itemStack = menu.getItemInSlot(i);
                if (itemStack != null
                        && !itemStack.getType().isAir()
                        && !SlimefunUtils.isItemSimilar(itemStack, MenuItems.EMPTY, true, false)) {
                    ItemStack template = display.asQuantity(display.getMaxStackSize());
                    if (clickAction.isShiftClicked()) {
                        ItemStack expected = template.asQuantity(template.getMaxStackSize());
                        // 预检不能向背包发放样板。库存随时可能变化，只交付实际取出的数量。
                        if (TerminalTransfer.fits(playerInventory, expected)) {
                            ItemStack[] gotten = data.takeItem(
                                            new ItemRequest(new ItemKey(template), template.getMaxStackSize()))
                                    .toItemStacks();
                            if (gotten.length != 1 || !template.isSimilar(gotten[0])
                                    || !TerminalTransfer.tryInsert(playerInventory, gotten[0])) {
                                for (ItemStack stack : gotten) {
                                    data.pushItem(stack);
                                    // 取出后过滤条件可能不允许回存。剩余实物退还玩家，不能直接丢弃。
                                    if (stack.getAmount() > 0) player.getWorld().dropItem(player.getLocation(), stack);
                                }
                            }
                        }
                    } else if (TerminalTransfer.canMerge(cursor, template.asQuantity(1))) {
                        ItemStack[] gotten = data.takeItem(new ItemRequest(new ItemKey(template), 1)).toItemStacks();
                        if (gotten.length == 1 && template.isSimilar(gotten[0])) {
                            player.setItemOnCursor(TerminalTransfer.merged(cursor, gotten[0]));
                        } else {
                            for (ItemStack stack : gotten) data.pushItem(stack);
                        }
                    }
                }
                updateGui(menu, data);
                return false;
            }

            @Override
            public boolean onClick(Player player, int i, ItemStack itemStack, ClickAction clickAction) {
                return false;
            }
        };
    }

    private int[] getBorderSlots() {
        return new int[] {17, 26};
    }

    private int[] getDisplaySlots() {
        return new int[] {
            0, 1, 2, 3, 4, 5, 6, 7,
            9, 10, 11, 12, 13, 14, 15, 16,
            18, 19, 20, 21, 22, 23, 24, 25,
            27, 28, 29, 30, 31, 32, 33, 34,
            36, 37, 38, 39, 40, 41, 42, 43,
            45, 46, 47, 48, 49, 50, 51, 52
        };
    }

    private int getInputSlot() {
        return 8;
    }

    private int getChangeSort() {
        return 26;
    }

    private int getFilter() {
        return 35;
    }

    private int getPagePrevious() {
        return 44;
    }

    private int getPageNext() {
        return 53;
    }
}
