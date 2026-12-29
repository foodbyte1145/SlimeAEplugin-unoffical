package me.ddggdd135.slimeae.core.slimefun.terminals;

import com.balugaq.jeg.api.groups.SearchGroup;
import com.balugaq.jeg.implementation.JustEnoughGuide;
import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.handlers.BlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.utils.ChatUtils;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import javax.annotation.OverridingMethodsMustInvokeSuper;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.libs.gugulib.api.abstracts.TickingBlock;
import me.ddggdd135.slimeae.libs.gugulib.api.interfaces.InventoryBlock;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IItemFilterFindableWithGuide;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.api.items.CreativeItemMap;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.items.SlimeAEItems;
import me.ddggdd135.slimeae.core.managers.PinnedManager;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.PinyinCache;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ChestMenu;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ClickAction;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import net.guizhanss.minecraft.guizhanlib.gugu.minecraft.helpers.inventory.ItemStackHelper;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import me.ddggdd135.slimeae.utils.VersionCompat;

public class METerminal extends TickingBlock implements IMEObject, InventoryBlock, IItemFilterFindableWithGuide {
    private static final Collator CHINA_COLLATOR = Collator.getInstance(Locale.CHINA);

    /** 按名称排序：比较预计算的 CollationKey，避免每次比较都走 Collator 规则表。 */
    public static final Comparator<Map.Entry<ItemStack, Long>> ALPHABETICAL_SORT = Comparator.comparing(
            itemStackIntegerEntry -> getSortCollationKey(itemStackIntegerEntry.getKey()));

    public static final Comparator<Map.Entry<ItemStack, Long>> NUMERICAL_SORT = Map.Entry.comparingByValue();
    public static final Comparator<Map.Entry<ItemStack, Long>> MATERIAL_SORT = Comparator.comparing(
            itemStackIntegerEntry -> itemStackIntegerEntry.getKey().getType().ordinal(), Integer::compare);
    public static final String PAGE_KEY = "page";
    public static final String SORT_KEY = "sort";
    public static final String FILTER_KEY = "filter";

    // === 搜索结果缓存：按拼音开关与关键词全局共享，避免同词重复全量查询 JEG ===
    private static final Map<String, Set<String>> GUIDE_MATCHES = BoundedCache.create(512);
    private static final Map<String, Long> GUIDE_MATCHES_TIME = BoundedCache.create(512);
    private static final long GUIDE_MATCHES_TTL = 60_000L;

    /** 翻页按钮页码标签缓存，避免同一页面每 tick 重复克隆 ItemMeta。 */
    private static final Map<Location, String> pageLabelCache = BoundedCache.create(4096);
    /** 排序按钮模板：按排序方式缓存带 lore 的按钮，避免每 tick 重复克隆 ItemMeta。 */
    private static final Map<Integer, ItemStack> sortButtonCache = new ConcurrentHashMap<>();
    /** 排序按钮显示状态缓存，避免排序方式未变化时每 tick 替换菜单项。 */
    private static final Map<Location, Integer> sortButtonState = BoundedCache.create(4096);
    /** 打开菜单时触发整网存储/配方重扫的节流时间戳，避免搜索输入后重开叠加整网刷新。 */
    private static final Map<Location, Long> lastOpenRefresh = BoundedCache.create(4096);
    private static final long OPEN_REFRESH_INTERVAL = 10_000L;

    // === F8: 每个槽位的上一次显示状态缓存（子类 MEAllInOneTerminal 复用同一套 diff 机制） ===
    // 关闭菜单时保留缓存以便再次打开即时显示，因此使用有界 LRU 防止位置累积泄漏。
    static final Map<Location, DisplaySlotCache> displaySlotCacheMap = BoundedCache.create(4096);

    private static final Map<ItemStack, java.text.CollationKey> sortKeyCache = BoundedCache.create(20_000);

    /** 置顶顺序也参与比较。缓存只保留玩家标识，不持有在线玩家对象。 */
    protected record ViewerState(UUID playerId, List<ItemStack> pinned) {
        static ViewerState capture(Player player, String filter) {
            List<ItemStack> pinned = filter.isEmpty() ? SlimeAEPlugin.getPinnedManager().getPinnedItems(player) : null;
            return new ViewerState(player.getUniqueId(), pinned == null ? List.of() : List.copyOf(pinned));
        }
    }

    protected record PageKey(String storage, long recipeRevision, String filter, int sort, ViewerState viewer) {
        // 库存一直变动时允许继续使用上次的顺序，数量在渲染本页时复核。其它变化必须丢弃旧页。
        boolean sameView(PageKey other) {
            return other != null && recipeRevision == other.recipeRevision && sort == other.sort
                    && filter.equals(other.filter) && viewer.equals(other.viewer);
        }
    }

    public int[] getBorderSlots() {
        return new int[] {17, 26};
    }

    public int[] getDisplaySlots() {
        return new int[] {
            0, 1, 2, 3, 4, 5, 6, 7,
            9, 10, 11, 12, 13, 14, 15, 16,
            18, 19, 20, 21, 22, 23, 24, 25,
            27, 28, 29, 30, 31, 32, 33, 34,
            36, 37, 38, 39, 40, 41, 42, 43,
            45, 46, 47, 48, 49, 50, 51, 52
        };
    }

    public int getInputSlot() {
        return 8;
    }

    public int getChangeSort() {
        return 26;
    }

    public int getFilter() {
        return 35;
    }

    public int getPagePrevious() {
        return 44;
    }

    public int getPageNext() {
        return 53;
    }

    /** 更新上下页按钮的页码显示（1 起始），页码未变化时跳过 ItemMeta 克隆。 */
    protected void updatePageButtons(@Nonnull BlockMenu menu, int page, int maxPage) {
        String label = MenuItems.formatPageLabel(page, maxPage);
        if (label.equals(pageLabelCache.get(menu.getLocation()))) return;
        pageLabelCache.put(menu.getLocation(), label);
        ItemUtils.replaceMenuItem(menu, getPageNext(), MenuItems.withPageLabel(MenuItems.PAGE_NEXT_STACK, page, maxPage));
        ItemUtils.replaceMenuItem(menu,
                getPagePrevious(), MenuItems.withPageLabel(MenuItems.PAGE_PREVIOUS_STACK, page, maxPage));
    }

    /** 排序方式名称，与 {@link #int2Sort(int)} 保持一致。 */
    private static String sortName(int sortId) {
        return switch (sortId) {
            case 1 -> "数量排序";
            case 2 -> "材质排序";
            default -> "名称排序";
        };
    }

    /** 生成带当前排序方式 lore 的排序按钮，模板按 sortId 缓存，返回副本避免菜单间共享实例。 */
    private static ItemStack sortButtonStack(int sortId) {
        return sortButtonCache.computeIfAbsent(sortId, id -> {
            ItemStack item = new ItemStack(MenuItems.CHANGE_SORT_STACK);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                List<String> lore = new ArrayList<>();
                lore.add("");
                lore.add(ColorService.asLegacyString("&7当前排序方式: &b" + sortName(id)));
                meta.setLore(ColorService.asLegacyString(lore));
                item.setItemMeta(meta);
            }
            return item;
        }).clone();
    }

    /** 更新排序按钮的当前排序方式显示，未变化时跳过菜单替换。 */
    protected void updateSortButton(@Nonnull BlockMenu menu, int sortId) {
        if (Integer.valueOf(sortId).equals(sortButtonState.get(menu.getLocation()))) return;
        sortButtonState.put(menu.getLocation(), sortId);
        ItemUtils.replaceMenuItem(menu, getChangeSort(), sortButtonStack(sortId));
    }

    @Override
    public boolean isSynchronized() {
        return false;
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    protected void tick(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        // tick 由 Slimefun 异步 TickerTask 调用（保持 isSynchronized=false，避免与 SlimefunTimeit
        // 等监控插件的非线程安全 Map 在主线程/异步线程并发访问）；实际菜单/容器操作统一回主线程。
        ItemUtils.runOnMainThread(block, () -> tickOnMainThread(block, item, data));
    }

    protected void tickOnMainThread(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        Location loc = data.getLocation();
        if (data.isPendingRemove() || !loc.isChunkLoaded() || !getId().equals(data.getSfId())) return;
        if (!data.isDataLoaded()) {
            if (StorageCacheUtils.getBlock(loc) == data) StorageCacheUtils.requestLoad(data);
            return;
        }
        BlockMenu blockMenu = data.getBlockMenu();
        if (blockMenu == null || blockMenu.locked()) return;
        if (!blockMenu.hasViewer() && !hasPendingInput(blockMenu)) return;
        // 异步 ticker 提交后可能发生移动、拆除或同址重建。只有实际工作才查询当前身份。
        if (!loc.equals(block.getLocation()) || StorageCacheUtils.getBlock(loc) != data
                || data.getBlockMenu() != blockMenu) return;
        tickMenu(block, blockMenu);
    }

    protected boolean hasPendingInput(BlockMenu menu) {
        return hasItem(menu.getInventory().getItem(getInputSlot()));
    }

    protected static boolean hasItem(ItemStack item) {
        return item != null && !item.getType().isAir();
    }

    protected void tickMenu(Block block, BlockMenu blockMenu) {
        if (blockMenu.hasViewer()) updateGui(block);
        if (pushInputToNetwork()) {
            ItemStack itemStack = blockMenu.getInventory().getItem(getInputSlot());
            if (hasItem(itemStack)) {
                NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
                if (info == null) return;
                info.getStorage().pushItem(itemStack);
                blockMenu.markDirty();
            }
        }
    }

    /** 输入槽物品是否随 tick 自动推入网络存储。子类若有专属分发逻辑（如样板管理终端）应覆写为 false。 */
    protected boolean pushInputToNetwork() {
        return true;
    }

    public METerminal(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
        createPreset(this);
        addItemHandler(onBlockBreak());
    }

    protected BlockBreakHandler onBlockBreak() {
        return new SimpleBlockBreakHandler() {

            @Override
            public void onBlockBreak(@Nonnull Block b) {
                BlockMenu blockMenu = StorageCacheUtils.getMenu(b.getLocation());

                if (blockMenu != null) {
                    dropMenuItems(blockMenu, b.getLocation(), getInputSlot());
                }
                // 清理缓存，防止内存泄漏
                clearSortedItemsCache(b.getLocation());
            }
        };
    }

    /** 移动后的菜单不能调用内部依赖 getItemInSlot 的 dropItems，否则拆除时会丢失原库存。 */
    protected static void dropMenuItems(BlockMenu menu, Location location, int... slots) {
        if (!ItemUtils.usesMovedInventory(menu)) {
            menu.dropItems(location, slots);
            return;
        }
        for (int slot : slots) {
            ItemStack item = menu.getInventory().getItem(slot);
            if (hasItem(item)) {
                location.getWorld().dropItemNaturally(location, item);
                menu.replaceExistingItem(slot, null, false);
            }
        }
    }

    public int getPage(Block block) {
        String value = StorageCacheUtils.getData(block.getLocation(), PAGE_KEY);
        if (value == null || Integer.parseInt(value) < 0) return 0;
        return Integer.parseInt(value);
    }

    public void setPage(Block block, int value) {
        if (value < 0) {
            StorageCacheUtils.setData(block.getLocation(), PAGE_KEY, "0");
            return;
        }
        StorageCacheUtils.setData(block.getLocation(), PAGE_KEY, String.valueOf(value));
    }

    public Comparator<Map.Entry<ItemStack, Long>> getSort(Block block) {
        String value = StorageCacheUtils.getData(block.getLocation(), SORT_KEY);
        if (value == null) return ALPHABETICAL_SORT;
        return int2Sort(Integer.parseInt(value));
    }

    public void setSort(Block block, int value) {
        if (value < 0 || value > 2) {
            StorageCacheUtils.setData(block.getLocation(), SORT_KEY, "0");
            return;
        }
        StorageCacheUtils.setData(block.getLocation(), SORT_KEY, String.valueOf(value));
    }

    @Nonnull
    public String getFilter(@Nonnull Block block) {
        String filter = StorageCacheUtils.getData(block.getLocation(), FILTER_KEY);
        if (filter == null) {
            setFilter(block, "");
            return "";
        }

        return filter;
    }

    public void setFilter(@Nonnull Block block, @Nonnull String filter) {
        StorageCacheUtils.setData(block.getLocation(), FILTER_KEY, filter);
    }

    TerminalQuery.Mode queryMode() {
        return TerminalQuery.Mode.STORAGE;
    }

    void clearQuerySlots(BlockMenu menu) {
        displaySlotCacheMap.remove(menu.getLocation());
        for (int slot : getDisplaySlots()) {
            ItemUtils.replaceMenuItem(menu, slot, MenuItems.EMPTY);
            menu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
        }
    }

    public void updateGui(@Nonnull Block block) {
        Location location = block.getLocation();
        BlockMenu menu = StorageCacheUtils.getMenu(location);
        if (menu == null || !menu.hasViewer() || menu.locked()) return;
        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(location);
        if (info == null || !info.isPowered()) {
            clearSortedItemsCache(location);
            clearQuerySlots(menu);
            return;
        }
        var viewers = menu.getInventory().getViewers();
        if (viewers.isEmpty() || !(viewers.getFirst() instanceof Player viewer)) return;

        String filter = getFilter(block).toLowerCase(Locale.ROOT);
        String sortKey = StorageCacheUtils.getData(location, SORT_KEY);
        int sort = sortKey == null ? 0 : Integer.parseInt(sortKey);
        updateFilterButton(menu, filter);
        updateSortButton(menu, sort);

        StorageCollection networkStorage = info.getStorage();
        String signature = networkStorage.getContentFingerprint();
        ItemHashMap<Long> storage = networkStorage.getStorageUnsafe();
        long recipes = queryMode() == TerminalQuery.Mode.STORAGE ? 0L : info.getRecipeRevision();
        PageKey key = new PageKey(signature, recipes, filter, sort, ViewerState.capture(viewer, filter));
        TerminalViews.Page view = TerminalViews.request(this, menu, info, key, viewer, storage);
        if (view == null) return;

        int[] slots = getDisplaySlots();
        List<TerminalQuery.Row> rows = view.result().rows();
        int page = getPage(block);
        int maxPage = Math.max(0, (rows.size() - 1) / slots.length);
        if (page > maxPage) {
            page = maxPage;
            setPage(block, page);
        }
        updatePageButtons(menu, page, maxPage);
        DisplaySlotCache cache = displaySlotCacheMap.computeIfAbsent(location, k -> new DisplaySlotCache());
        for (int i = 0; i < slots.length; i++) {
            int slot = slots[i];
            int index = page * slots.length + i;
            if (index < rows.size()) {
                TerminalQuery.Row row = rows.get(index);
                TerminalSnapshot.Template template = view.templates().get(row.index());
                // 创造模式的一体化终端仍以静态表为准，表外可合成物品只显示配方。
                long amount = storage instanceof CreativeItemMap ? row.amount() : storage.getOrDefault(template.key(), 0L);
                if (hasItem(template.stack()) && (amount > 0 || row.craftable() || row.missingDevice() != null)) {
                    boolean pinned = index < view.result().pinnedCount();
                    if (queryMode() == TerminalQuery.Mode.PLANNING
                            || !cache.isUnchanged(slot, template.stack(), amount, pinned, row.craftable(), row.missingDevice())) {
                        renderSlot(block, menu, info, storage, slot, template, row, amount, pinned);
                        cache.update(slot, template.stack(), amount, pinned, row.craftable(), row.missingDevice());
                    }
                    continue;
                }
            }
            if (!cache.isEmptySlot(slot)) {
                ItemUtils.replaceMenuItem(menu, slot, MenuItems.EMPTY);
                menu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
                cache.markEmpty(slot);
            }
        }
    }

    void renderSlot(Block block, BlockMenu menu, NetworkInfo info, ItemHashMap<Long> storage, int slot,
                    TerminalSnapshot.Template template, TerminalQuery.Row row, long amount, boolean pinned) {
        ItemUtils.replaceMenuItem(menu, slot, ItemUtils.createDisplayItem(template.stack(), amount, true, pinned));
        menu.addMenuClickHandler(slot, handleGuiClick(block, menu, template.stack()));
    }

    private ChestMenu.AdvancedMenuClickHandler handleGuiClick(Block block, BlockMenu menu, ItemStack display) {
        return new ChestMenu.AdvancedMenuClickHandler() {
            @Override
            public boolean onClick(
                    InventoryClickEvent inventoryClickEvent,
                    Player player,
                    int i,
                    ItemStack cursor,
                    ClickAction clickAction) {
                NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
                if (!TerminalViews.canClick(menu, info)) return false;
                ItemStack itemStack = menu.getInventory().getItem(i);
                if (itemStack != null
                        && !itemStack.getType().isAir()
                        && !SlimefunUtils.isItemSimilar(itemStack, MenuItems.EMPTY, true, false)) {
                    ItemStack template = display.asQuantity(display.getMaxStackSize());

                    if (SlimefunUtils.isItemSimilar(cursor, SlimeAEItems.AE_TERMINAL_TOPPER, true, false)) {
                        PinnedManager pinnedManager = SlimeAEPlugin.getPinnedManager();
                        List<ItemStack> pinned = pinnedManager.getPinnedItems(player);
                        if (pinned == null) pinned = new ArrayList<>();
                        if (!pinned.contains(template.asOne())) pinnedManager.addPinned(player, template);
                        else pinnedManager.removePinned(player, template);
                        // F7: 置顶变化，使排序缓存失效，让 tick 刷新 GUI
                        clearSortedItemsCache(block.getLocation());
                        return false;
                    }

                    TerminalTransfer.withdraw(info, player, cursor, template, clickAction.isShiftClicked());
                }
                // 库存指纹会触发重排，连续取物期间仍能使用当前页。
                return false;
            }

            @Override
            public boolean onClick(Player player, int i, ItemStack itemStack, ClickAction clickAction) {
                return false;
            }
        };
    }

    @Override
    public int[] getInputSlots() {
        return new int[0];
    }

    @Override
    public int[] getOutputSlots() {
        return new int[0];
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    public void init(@Nonnull BlockMenuPreset preset) {
        for (int slot : getBorderSlots()) {
            preset.addItem(slot, ChestMenuUtils.getBackground());
            preset.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
        }
        preset.setSize(54);
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    public void newInstance(@Nonnull BlockMenu menu, @Nonnull Block block) {
        menu.addMenuCloseHandler(player -> {
            // 保留已发布的视图和展示槽缓存：再次打开时先显示旧页（数量按实时库存核对），
            // 后台同时追赶最新数据，避免异步重建造成的“闪一下”。
            pageLabelCache.remove(block.getLocation());
        });
        menu.addMenuOpeningHandler(player -> {
            NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
            if (info != null) {
                info.getStorage().invalidateStorageCache();
                info.getStorage().clearTakeAndPushCache();
                long now = System.currentTimeMillis();
                Long last = lastOpenRefresh.get(block.getLocation());
                if (last == null || now - last >= OPEN_REFRESH_INTERVAL) {
                    lastOpenRefresh.put(block.getLocation(), now);
                    info.setNeedsStorageUpdate(true);
                    info.setNeedsRecipeUpdate(true);
                }
            }
        });

        menu.replaceExistingItem(getPageNext(), MenuItems.PAGE_NEXT_STACK);
        menu.addMenuClickHandler(getPageNext(), (player, i, cursor, clickAction) -> {
            setPage(block, getPage(block) + 1);
            updateGui(block);
            return false;
        });

        menu.replaceExistingItem(getPagePrevious(), MenuItems.PAGE_PREVIOUS_STACK);
        menu.addMenuClickHandler(getPagePrevious(), (player, i, cursor, clickAction) -> {
            setPage(block, getPage(block) - 1);
            updateGui(block);
            return false;
        });

        sortButtonState.remove(menu.getLocation());
        menu.replaceExistingItem(getChangeSort(), sortButtonStack(0));
        menu.addMenuClickHandler(getChangeSort(), (player, i, cursor, clickAction) -> {
            String value = StorageCacheUtils.getData(block.getLocation(), SORT_KEY);
            if (value == null) {
                setSort(block, 0);
            } else {
                setSort(block, Integer.parseInt(value) + 1);
            }
            updateGui(block);
            return false;
        });

        menu.replaceExistingItem(getFilter(), MenuItems.FILTER_STACK);
        menu.addMenuClickHandler(getFilter(), (player, i, cursor, clickAction) -> {
            if (clickAction.isShiftClicked()) {
                String filter = getFilter(block);
                if (filter.isEmpty()) {
                    player.sendMessage(ColorService.component("&c&l你还没有设置过滤器"));
                    player.closeInventory();
                    return false;
                }

                player.chat("/sf search " + filter);
                return false;
            }

            if (clickAction.isRightClicked()) {
                setFilter(block, "");
                return false;
            }

            player.closeInventory();
            player.sendMessage(ChatColor.YELLOW + "请输入你想要过滤的物品名称(显示名)或类型");
            ChatUtils.awaitInput(player, filter -> {
                if (filter.isBlank()) {
                    return;
                }
                setFilter(block, filter.toLowerCase(Locale.ROOT));
                player.sendMessage(ChatColor.GREEN + "已启用过滤器");
                menu.open(player);
            });

            return false;
        });

        for (int slot : getDisplaySlots()) {
            menu.replaceExistingItem(slot, MenuItems.EMPTY);
            // 首开窗口期（newInstance 到首次 tick updateGui 之间）也必须禁止拿取：
            // 否则玩家在打开瞬间点击展示槽位会经 ChestMenu 默认处理器取走 _AE_MN_EMPTY_ 占位物品
            menu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
        }

        menu.addMenuClickHandler(getInputSlot(), (player, slot, cursor, clickAction) -> {
            NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
            if (info == null) {
                return true;
            }

            ItemStack cursorItem = player.getItemOnCursor();
            if (cursorItem != null && !cursorItem.getType().isAir()) {
                info.getStorage().pushItem(cursorItem);
                player.setItemOnCursor(cursorItem.getAmount() <= 0 ? null : cursorItem);
            }

            ItemStack slotItem = menu.getInventory().getItem(getInputSlot());
            if (slotItem != null && !slotItem.getType().isAir()) {
                info.getStorage().pushItem(slotItem);
                menu.markDirty();
            }

            return false;
        });

        if (fastInsert()) {
            installFastInsertHandler(menu, block);
        }

        addJEGFindingButton(menu, getJEGFindingButtonSlot());
    }

    /** 安装 Shift+左键滑动快速插入处理器。子类可覆写以改变快速插入的目标（如样板接口）。 */
    protected void installFastInsertHandler(@Nonnull BlockMenu menu, @Nonnull Block block) {
        menu.addPlayerInventoryClickHandler((p, s, itemStack, a) -> {
            if (!a.isShiftClicked() || a.isRightClicked()) {
                return true;
            }

            // Shift+Left-click
            NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
            if (info == null) {
                return false;
            }

            if (itemStack != null && !itemStack.getType().isAir()) {
                info.getStorage().pushItem(itemStack);
            }

            return false;
        });
    }

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}

    public static Comparator<Map.Entry<ItemStack, Long>> int2Sort(int id) {
        if (id == 0) return ALPHABETICAL_SORT;
        if (id == 1) return NUMERICAL_SORT;
        if (id == 2) return MATERIAL_SORT;
        return ALPHABETICAL_SORT;
    }

    /** 取物品的中文排序键；CollationKey 生成需同步 Collator，缓存命中时无锁。 */
    private static java.text.CollationKey getSortCollationKey(ItemStack item) {
        return sortKeyCache.computeIfAbsent(item, k -> {
            String name = ColorService.stripColor(ItemUtils.getItemName(k));
            synchronized (CHINA_COLLATOR) {
                return CHINA_COLLATOR.getCollationKey(name);
            }
        });
    }

    public static String getSortKey(ItemStack item) {
        return getSortCollationKey(item).getSourceString();
    }

    protected boolean doFilterNoJEG(Map.Entry<ItemStack, Long> x, String filter) {
        String itemType = x.getKey().getType().toString().toLowerCase(Locale.ROOT);
        if (itemType.startsWith(filter)) {
            return false;
        }
        String displayName = ItemStackHelper.getDisplayName(x.getKey());
        String cleanName = ChatColor.stripColor(displayName).toLowerCase(Locale.ROOT);

        return !cleanName.contains(filter);
    }

    /**
     * 使用 Set 参数的 JEG 过滤方法 (F4: HashSet 优化)
     */
    protected boolean doFilterWithJEG(Map.Entry<ItemStack, Long> x, Set<SlimefunItem> slimefunItems, String filter) {
        ItemStack item = x.getKey();
        if (item.getType().isItem() && SlimefunItem.getOptionalByItem(item).isEmpty()) {
            String displayName = ItemStackHelper.getDisplayName(item);
            String cleanName = ChatColor.stripColor(displayName).toLowerCase(Locale.ROOT);

            // F2: 使用拼音缓存
            String pyName = PinyinCache.toPinyinFull(cleanName);
            String pyFirstLetter = PinyinCache.toPinyinFirstLetter(cleanName);
            boolean matches = cleanName.contains(filter)
                    || pyName.contains(filter.toLowerCase())
                    || pyFirstLetter.contains(filter.toLowerCase());
            return !matches;
        }
        Optional<SlimefunItem> sfItem = SlimefunItem.getOptionalByItem(item);
        // F4: Set.contains() 是 O(1)
        return sfItem.map(s -> !slimefunItems.contains(s)).orElse(true);
    }

    /**
     * 解析 JEG 命中的 Slimefun 物品 ID 集合。SearchGroup 构造函数内已执行 filterItems，
     * 直接读取 slimefunItemList，避免旧实现再调用一次 filterItems 造成重复全量过滤与相关度排序。
     * 终端只用它筛选本地库存，不展示 JEG 菜单，因此结果可按关键词跨玩家共享。
     */
    @javax.annotation.Nullable
    public static Set<String> resolveGuideMatches(Player player, String filter) {
        if (filter.isEmpty() || !SlimeAEPlugin.getJustEnoughGuideIntegration().isLoaded()) return null;
        boolean pinyin = JustEnoughGuide.getConfigManager().isPinyinSearch();
        String cacheKey = pinyin + "|" + filter;
        long now = System.currentTimeMillis();
        Long cachedTime = GUIDE_MATCHES_TIME.get(cacheKey);
        if (cachedTime != null && now - cachedTime < GUIDE_MATCHES_TTL) {
            return GUIDE_MATCHES.get(cacheKey);
        }

        SearchGroup group = new SearchGroup(null, player, filter, pinyin);
        Set<String> ids = new HashSet<>(group.slimefunItemList.size());
        for (SlimefunItem item : group.slimefunItemList) ids.add(item.getId());
        Set<String> result = Set.copyOf(ids);
        GUIDE_MATCHES.put(cacheKey, result);
        GUIDE_MATCHES_TIME.put(cacheKey, now);
        return result;
    }

    /** 兼容旧子类的搜索入口：只执行一次 JEG 过滤。 */
    protected List<SlimefunItem> getCachedFilterItems(Player player, String filter, boolean isPinyinSearch) {
        return new SearchGroup(null, player, filter, isPinyinSearch).slimefunItemList;
    }

    /**
     * 清空搜索缓存
     */
    public static void clearSearchCache() {
        GUIDE_MATCHES.clear();
        GUIDE_MATCHES_TIME.clear();
    }

    /** 子类终端可注册自己的额外缓存清理器。 */
    private static final java.util.List<java.util.function.Consumer<Location>> CACHE_CLEAR_HOOKS =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void addCacheClearHook(java.util.function.Consumer<Location> hook) {
        CACHE_CLEAR_HOOKS.add(hook);
    }

    public static void clearSortedItemsCache(@Nonnull Location loc) {
        TerminalViews.invalidate(loc);
        displaySlotCacheMap.remove(loc);
        lastFilterDisplayMap.remove(loc);
        sortButtonState.remove(loc);
        lastOpenRefresh.remove(loc);
        for (java.util.function.Consumer<Location> hook : CACHE_CLEAR_HOOKS) hook.accept(loc);
    }

    /**
     * 清空所有排序结果缓存和显示槽位缓存
     */
    public static void clearAllSortedItemsCache() {
        TerminalViews.clear();
        pageLabelCache.clear();
        displaySlotCacheMap.clear();
        lastFilterDisplayMap.clear();
        sortButtonState.clear();
        for (java.util.function.Consumer<Location> hook : CACHE_CLEAR_HOOKS) hook.accept(null);
        sortKeyCache.clear();
        clearSearchCache();
    }

    /**
     * F8: 显示槽位缓存内部类
     * 记录每个槽位上一次显示的物品类型和数量，避免无谓的 replaceExistingItem + createDisplayItem
     */
    static class DisplaySlotCache {
        // slot -> 编码：物品类型 + 数量 + 是否置顶（+ 可合成标记）
        private final Map<Integer, SlotState> slotStates = new HashMap<>();

        boolean isEmptySlot(int slot) {
            SlotState state = slotStates.get(slot);
            return state != null && state.isEmpty;
        }

        void markEmpty(int slot) {
            slotStates.put(slot, SlotState.EMPTY);
        }

        boolean isUnchanged(int slot, @Nonnull ItemStack itemStack, long amount, boolean isPinned) {
            return isUnchanged(slot, itemStack, amount, isPinned, false);
        }

        /** 子类扩展：把 craftable 标记纳入签名，避免可合成状态变化时槽位不刷新。 */
        boolean isUnchanged(int slot, @Nonnull ItemStack itemStack, long amount, boolean isPinned, boolean craftable) {
            return isUnchanged(slot, itemStack, amount, isPinned, craftable, null);
        }

        /** 子类扩展：把"缺少装配室"设备名也纳入签名，缺设备状态变化时槽位及时刷新。 */
        boolean isUnchanged(
                int slot,
                @Nonnull ItemStack itemStack,
                long amount,
                boolean isPinned,
                boolean craftable,
                String missingDevice) {
            SlotState state = slotStates.get(slot);
            if (state == null || state.isEmpty) return false;
            return state.amount == amount
                    && state.isPinned == isPinned
                    && state.craftable == craftable
                    && java.util.Objects.equals(state.missingDevice, missingDevice)
                    && (state.item == itemStack || state.item.isSimilar(itemStack));
        }

        void update(int slot, @Nonnull ItemStack itemStack, long amount, boolean isPinned) {
            update(slot, itemStack, amount, isPinned, false);
        }

        void update(int slot, @Nonnull ItemStack itemStack, long amount, boolean isPinned, boolean craftable) {
            update(slot, itemStack, amount, isPinned, craftable, null);
        }

        void update(int slot, @Nonnull ItemStack itemStack, long amount, boolean isPinned, boolean craftable, String missingDevice) {
            slotStates.put(slot, new SlotState(itemStack, amount, isPinned, craftable, missingDevice));
        }

        private static class SlotState {
            static final SlotState EMPTY = new SlotState(null, 0, false, false, null);

            final ItemStack item;
            final long amount;
            final boolean isPinned;
            final boolean craftable;
            final String missingDevice;
            final boolean isEmpty;

            SlotState(
                    ItemStack item,
                    long amount,
                    boolean isPinned,
                    boolean craftable,
                    String missingDevice) {
                this.item = item;
                this.amount = amount;
                this.isPinned = isPinned;
                this.craftable = craftable;
                this.missingDevice = missingDevice;
                this.isEmpty = (item == null);
            }
        }
    }

    public boolean fastInsert() {
        return true;
    }

    public int getJEGFindingButtonSlot() {
        return 17;
    }

    private static final Map<Location, String> lastFilterDisplayMap = BoundedCache.create(4096);

    protected void updateFilterButton(BlockMenu blockMenu, String filter) {
        Location loc = blockMenu.getLocation();
        String last = lastFilterDisplayMap.get(loc);
        if (filter.equals(last)) return;
        lastFilterDisplayMap.put(loc, filter);
        if (filter.isEmpty()) {
            ItemUtils.replaceMenuItem(blockMenu, getFilter(), MenuItems.FILTER_STACK);
        } else {
            ItemUtils.replaceMenuItem(blockMenu, getFilter(), createSearchingFilterItem(filter));
        }
    }

    private static ItemStack createSearchingFilterItem(String filter) {
        ItemStack item = new ItemStack(Material.NAME_TAG);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ColorService.asLegacyString("&a搜索中: &f" + filter));
            meta.setLore(ColorService.asLegacyString(List.of("", "&e左键修改过滤器", "&e右键清除过滤器", "&aShift点击将在粘液书中搜索当前物品")));
            meta.addEnchant(VersionCompat.enchantment("luck_of_the_sea"), 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
            item.setItemMeta(meta);
        }
        return item;
    }
}
