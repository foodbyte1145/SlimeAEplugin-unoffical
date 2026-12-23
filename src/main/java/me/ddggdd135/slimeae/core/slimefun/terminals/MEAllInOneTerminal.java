package me.ddggdd135.slimeae.core.slimefun.terminals;

import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.libraries.dough.inventory.InvUtils;
import io.github.thebusybiscuit.slimefun4.utils.ChatUtils;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import me.ddggdd135.guguslimefunlib.api.AEMenu;
import me.ddggdd135.slimeae.api.items.CreativeItemMap;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.guguslimefunlib.libraries.colors.CMIChatColor;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.AutoCraftingTask;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.exceptions.NoEnoughMaterialsException;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.StorageCollection;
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
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

public class MEAllInOneTerminal extends METerminal {

    /**
     * 方案1+2：整页签名缓存。键为终端位置，值为上一次构建好的"过滤+排序+分页"结果。
     * 只要存储指纹/配方/过滤/排序/分页/置顶六项签名不变，就复用整页数据，
     * 彻底跳过对每个存储条目 new ItemKey()（asOne→asQuantity→clone→ItemMetaSnapshot）的深拷贝链。
     * 与父类 SortedItemsCache 并列维护，因为本终端额外合成了 craftableKeys。
     */
    private static final Map<org.bukkit.Location, GuiPageCache> GUI_PAGE_CACHE = new ConcurrentHashMap<>();

    /**
     * 创造存储元件的内容来自全局静态的 {@link CreativeItemMap#allItemStacks}（全服原版 + Slimefun 物品）。
     * 对其中每个条目构造 ItemKey 会触发 SlimefunItemStack.clone() → CraftMetaItem.updateFromPatch
     * （含玩家头颅 meta 重建），每次打开终端全量重建会卡死主线程。
     * 因此按静态表内容只构建一次身份键映射，后续打开/翻页/缓存失效时直接浅拷贝复用。
     */
    private static volatile Map<ItemKey, Long> creativeMergedCache;
    private static int creativeMergedSize = -1;

    @javax.annotation.Nonnull private static Map<ItemKey, Long> getCreativeMerged() {
        int expectedSize = CreativeItemMap.allItemStacks.size();
        Map<ItemKey, Long> cached = creativeMergedCache;
        if (cached != null && creativeMergedSize == expectedSize) return cached;
        synchronized (MEAllInOneTerminal.class) {
            cached = creativeMergedCache;
            if (cached == null || creativeMergedSize != expectedSize) {
                LinkedHashMap<ItemKey, Long> built = new LinkedHashMap<>();
                for (Map.Entry<ItemStack, Long> entry : CreativeItemMap.allItemStacks.entrySet()) {
                    built.put(ItemKey.fromSingle(entry.getKey()), entry.getValue());
                }
                creativeMergedCache = Collections.unmodifiableMap(built);
                creativeMergedSize = expectedSize;
            }
            return creativeMergedCache;
        }
    }

    static {
        // 父类清缓存时（取物、置顶、关闭等）连带清理本终端整页缓存；loc 为 null 表示"清空全部"
        addCacheClearHook(loc -> {
            if (loc == null) {
                GUI_PAGE_CACHE.clear();
            } else {
                // 创造存储元件的内容是全局静态表，取物/关闭/置顶等通用清理不会改变存储内容；
                // 过滤/排序/置顶/配方变化由 buildSignature 捕获，故保留整页缓存避免重复重建。
                // 方块已破坏时必须照常清理，防止按 Location 累积缓存。
                GuiPageCache cached = GUI_PAGE_CACHE.get(loc);
                if (cached == null
                        || !cached.creative
                        || com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils.getBlock(loc)
                                == null) {
                    GUI_PAGE_CACHE.remove(loc);
                }
            }
        });
    }

    public MEAllInOneTerminal(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    /** 全量结果缓存（不区分页）：显示项（自带 craftable 标记）+ 结果签名。翻页只切页，不重建。 */
    private static final class GuiPageCache {
        final String signature;
        final List<DisplayEntry> allItems;
        final int pinnedCount;
        final boolean creative;

        GuiPageCache(String signature, List<DisplayEntry> allItems, int pinnedCount, boolean creative) {
            this.signature = signature;
            this.allItems = allItems;
            this.pinnedCount = pinnedCount;
            this.creative = creative;
        }
    }

    /** 携带"可合成"标记的简单 Map.Entry；标记随条目一起过滤/排序，无需并行列表对齐。 */
    private static final class DisplayEntry extends java.util.AbstractMap.SimpleEntry<ItemStack, Long> {
        final boolean craftable;
        /** 缺少的设备名称；非 null 表示该产物配方存在但缺少装配室，仅展示不可下单。 */
        final String missingDevice;

        DisplayEntry(ItemStack stack, long amount, boolean craftable) {
            this(stack, amount, craftable, null);
        }

        DisplayEntry(ItemStack stack, long amount, boolean craftable, String missingDevice) {
            super(stack, amount);
            this.craftable = craftable;
            this.missingDevice = missingDevice;
        }
    }

    @Override
    public void updateGui(@javax.annotation.Nonnull Block block) {
        BlockMenu blockMenu =
                com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils.getMenu(block.getLocation());
        // 方案补充：无 viewer 直接返回。F8 缓存等所有 GUI 工作都不会发生。
        if (blockMenu == null || !blockMenu.hasViewer()) return;

        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
        if (info == null) {
            for (int slot : getDisplaySlots()) {
                blockMenu.replaceExistingItem(slot, MenuItems.EMPTY);
                blockMenu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
            }
            GUI_PAGE_CACHE.remove(block.getLocation());
            return;
        }

        IStorage networkStorage = info.getStorage();
        ItemHashMap<Long> storage = networkStorage.getStorageUnsafe();

        List<?> viewers = blockMenu.getInventory().getViewers();
        if (viewers.isEmpty()) return;
        Player player = (Player) viewers.get(0);

        String filter = getFilter(block).toLowerCase(java.util.Locale.ROOT);
        updateFilterButton(blockMenu, filter);

        int page = getPage(block);
        org.bukkit.Location loc = block.getLocation();
        int sortId = getSortId(block);

        // ---- 方案1+翻页修复：签名不含 page，翻页只切页不重建；零 ItemKey 深拷贝 ----
        String signature = buildSignature(info, (StorageCollection) networkStorage, filter, sortId, player);

        GuiPageCache cached = GUI_PAGE_CACHE.get(loc);
        List<DisplayEntry> allItems;
        int pinnedCount;

        if (cached != null && cached.signature.equals(signature)) {
            allItems = cached.allItems;
            pinnedCount = cached.pinnedCount;
        } else {
            // 签名失效（存储/配方/过滤/排序/置顶变化）才重建全量列表；翻页永不触发
            RebuiltAll rebuilt = rebuildAll(info, storage, filter, block, player);
            allItems = rebuilt.allItems;
            pinnedCount = rebuilt.pinnedCount;
            GUI_PAGE_CACHE.put(
                    loc, new GuiPageCache(signature, allItems, pinnedCount, storage instanceof CreativeItemMap));
        }

        renderPage(block, blockMenu, loc, page, allItems, pinnedCount);
    }

    /** 读取当前排序方式的数值 id（与父类 updateGui 保持一致）。 */
    private int getSortId(Block block) {
        String value = com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils.getData(
                block.getLocation(), SORT_KEY);
        return value != null ? Integer.parseInt(value) : 0;
    }

    /** 全量重建结果。 */
    private static final class RebuiltAll {
        final List<DisplayEntry> allItems;
        final int pinnedCount;

        RebuiltAll(List<DisplayEntry> allItems, int pinnedCount) {
            this.allItems = allItems;
            this.pinnedCount = pinnedCount;
        }
    }

    /**
     * 廉价签名：存储内容指纹（O(1)，由 StorageCollection 缓存维护）+ 配方数量/输出指纹
     * + 过滤 + 排序 + 置顶数量。不含分页——翻页只切页不重建。
     *
     * <p>存储指纹不再在此处 O(n) 遍历全网条目：StorageCollection 在缓存重建时全量计算、
     * push/take 时增量维护（adjustCache），外部存储变更经 200ms 缓存重建覆盖。
     * 这消除了 spark 采样中本方法 self 15.36% 的热点。
     */
    private String buildSignature(
            NetworkInfo info,
            StorageCollection storage,
            String filter,
            int sortId,
            Player player) {
        String storageFingerprint = storage.getContentFingerprint();

        int pinnedCount = 0;
        List<ItemStack> pinned = SlimeAEPlugin.getPinnedManager().getPinnedItems(player);
        if (pinned != null) pinnedCount = pinned.size();

        // 配方指纹：用输出物品的类型哈希聚合，配方内容变化（非仅数量）也能触发重建
        int recipeHash = 0;
        for (CraftingRecipe recipe : info.getRecipes()) {
            for (ItemStack output : recipe.getOutput()) {
                if (output == null || output.getType().isAir()) continue;
                recipeHash = recipeHash * 31 + output.getType().hashCode();
            }
        }

        // 缺少装配室的配方也纳入签名：设备变化导致缺/不缺状态切换时能触发列表重建
        int noDeviceHash = 0;
        for (CraftingRecipe recipe : info.getRecipesWithoutDevice()) {
            for (ItemStack output : recipe.getOutput()) {
                if (output == null || output.getType().isAir()) continue;
                noDeviceHash = noDeviceHash * 31 + output.getType().hashCode();
            }
        }

        return storageFingerprint + "|"
                + info.getRecipes().size() + "|" + recipeHash + "|"
                + info.getRecipesWithoutDevice().size() + "|" + noDeviceHash + "|"
                + filter + "|" + sortId + "|" + pinnedCount;
    }

    /**
     * 方案3：重建全量列表（不分页）。ItemKey 深拷贝仅在签名失效时发生；
     * craftable 标记封装进 DisplayEntry，随条目一起过滤/排序/置顶，无并行列表对齐问题。
     */
    private RebuiltAll rebuildAll(
            NetworkInfo info,
            ItemHashMap<Long> storage,
            String filter,
            Block block,
            Player player) {
        Set<CraftingRecipe> recipes = info.getRecipes();
        java.util.Set<ItemKey> craftableKeys = new java.util.HashSet<>();
        for (CraftingRecipe recipe : recipes) {
            for (ItemStack output : recipe.getOutput()) {
                if (output == null || output.getType().isAir()) continue;
                craftableKeys.add(new ItemKey(output));
            }
        }

        // 缺少装配室的配方：产物仍作为按钮展示，但不可下单。
        // 同一产物已有可下单配方时不重复标注缺设备。
        java.util.Map<ItemKey, String> missingDeviceKeys = new java.util.HashMap<>();
        for (CraftingRecipe recipe : info.getRecipesWithoutDevice()) {
            String deviceName = recipe.getCraftType().getRequiredDeviceName();
            for (ItemStack output : recipe.getOutput()) {
                if (output == null || output.getType().isAir()) continue;
                ItemKey key = new ItemKey(output);
                if (craftableKeys.contains(key)) continue;
                missingDeviceKeys.putIfAbsent(key, deviceName);
            }
        }

        // 创造存储元件的内容是全局静态表，复用一次性构建的 ItemKey 映射，
        // 避免每次打开界面/缓存失效时对全服物品重新 new ItemKey（含头颅 meta 重建）
        boolean creative = storage instanceof CreativeItemMap;
        LinkedHashMap<ItemKey, Long> merged =
                creative ? new LinkedHashMap<>(getCreativeMerged()) : new LinkedHashMap<>();
        if (!creative) {
            // 一条 ItemKey 只构造一次：既作为去重键，也用于 craftable 判定，显示项直接复用其 ItemStack
            for (Map.Entry<ItemStack, Long> entry : storage.entrySet()) {
                merged.put(new ItemKey(entry.getKey()), entry.getValue());
            }
        }
        for (ItemKey key : craftableKeys) merged.putIfAbsent(key, 0L);
        for (ItemKey key : missingDeviceKeys.keySet()) merged.putIfAbsent(key, 0L);

        List<DisplayEntry> items = new ArrayList<>(merged.size());
        for (Map.Entry<ItemKey, Long> entry : merged.entrySet()) {
            boolean craftable = craftableKeys.contains(entry.getKey());
            String missingDevice = craftable ? null : missingDeviceKeys.get(entry.getKey());
            items.add(new DisplayEntry(entry.getKey().getItemStack(), entry.getValue(), craftable, missingDevice));
        }

        if (!filter.isEmpty()) {
            if (!SlimeAEPlugin.getJustEnoughGuideIntegration().isLoaded()) {
                items.removeIf(x -> doFilterNoJEG(x, filter));
            } else {
                boolean isPinyinSearch = com.balugaq.jeg.implementation.JustEnoughGuide.getConfigManager()
                        .isPinyinSearch();
                List<io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem> slimefunItemsList =
                        getCachedFilterItems(player, filter, isPinyinSearch);
                java.util.Set<io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem> slimefunItemSet =
                        new java.util.HashSet<>(slimefunItemsList);
                items.removeIf(x -> doFilterWithJEG(x, slimefunItemSet, filter));
            }
        }

        if (creative) items.sort(MATERIAL_SORT);
        else items.sort(getSort(block));

        int pinnedCount = 0;
        if (filter.isEmpty()) {
            PinnedManager pinnedManager = SlimeAEPlugin.getPinnedManager();
            List<ItemStack> pinnedItems = pinnedManager.getPinnedItems(player);
            if (pinnedItems == null) pinnedItems = new ArrayList<>();
            for (ItemStack pinned : pinnedItems) {
                ItemKey pinnedKey = new ItemKey(pinned);
                Long amt = merged.get(pinnedKey);
                if (amt == null) continue;
                boolean craftable = craftableKeys.contains(pinnedKey);
                String missingDevice = craftable ? null : missingDeviceKeys.get(pinnedKey);
                items.add(0, new DisplayEntry(pinned, amt, craftable, missingDevice));
                pinnedCount++;
            }
        }

        // 不做分页——返回全量列表，翻页由 renderPage 切页；翻页永不触发重建
        return new RebuiltAll(items, pinnedCount);
    }

    /**
     * 显示项模板缓存：key = 物品内容指纹 + 显示量 + 置顶 + 可合成。
     * 同一物品无论翻到哪一页、翻回多少次，都复用同一模板（使用时 clone，clone 不触发 applyToItem），
     * 把头颅 setItemMeta → applyToItem → ownerProfile.update() 的 Mojang 查询从
     * "每次重建都触发"降为"每个物品仅首次触发"，从根本上消除 429 批量限流。
     */
    private static final Map<Long, ItemStack> DISPLAY_ITEM_CACHE = new ConcurrentHashMap<>();
    private static final int DISPLAY_ITEM_CACHE_MAX = 20000;

    private void renderPage(
            Block block,
            BlockMenu blockMenu,
            org.bukkit.Location loc,
            int page,
            List<DisplayEntry> allItems,
            int pinnedCount) {
        int[] slots = getDisplaySlots();

        // 页码归一化（缓存命中路径也生效，翻页后越界页自动回落）
        int maxPage = (int) Math.max(0, Math.ceil(allItems.size() / (double) slots.length) - 1);
        if (page > maxPage) {
            page = maxPage;
            setPage(block, page);
        }
        int startIndex = page * slots.length;
        int endIndex = Math.min(startIndex + slots.length, allItems.size());

        DisplaySlotCache slotCache = displaySlotCacheMap.computeIfAbsent(loc, k -> new DisplaySlotCache());

        for (int i = 0; i < slots.length; i++) {
            int slot = slots[i];
            int index = startIndex + i;
            if (index >= endIndex || index >= allItems.size()) {
                if (!slotCache.isEmptySlot(slot)) {
                    blockMenu.replaceExistingItem(slot, MenuItems.EMPTY);
                    blockMenu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
                    slotCache.markEmpty(slot);
                }
                continue;
            }
            DisplayEntry entry = allItems.get(index);
            ItemStack itemStack = entry.getKey();
            if (itemStack == null || itemStack.getType().isAir()) {
                if (!slotCache.isEmptySlot(slot)) {
                    blockMenu.replaceExistingItem(slot, MenuItems.EMPTY);
                    blockMenu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
                    slotCache.markEmpty(slot);
                }
                continue;
            }
            // 全局索引 < 置顶数即为置顶项（置顶条目总在列表最前）
            boolean isPinned = index < pinnedCount;
            long amount = entry.getValue();
            boolean hasCraftRecipe = entry.craftable;
            String missingDevice = entry.missingDevice;

            // 方案4：槽位内容未变则跳过（包括 replaceExistingItem 与 handler 重建）
            if (slotCache.isUnchanged(slot, itemStack, amount, isPinned, hasCraftRecipe, missingDevice)) continue;

            blockMenu.replaceExistingItem(
                    slot, cachedDisplayItem(itemStack, amount, isPinned, hasCraftRecipe, missingDevice));
            blockMenu.addMenuClickHandler(
                    slot, handleAllInOneClick(block, blockMenu, itemStack, amount > 0, hasCraftRecipe, missingDevice));
            slotCache.update(slot, itemStack, amount, isPinned, hasCraftRecipe, missingDevice);
        }
    }

    /** 带内容缓存的显示项获取：命中返回模板 clone，未命中才走 clone+setItemMeta 全流程。 */
    private ItemStack cachedDisplayItem(
            ItemStack itemStack, long amount, boolean isPinned, boolean craftable, String missingDevice) {
        long key = 0;
        key = key * 31 + itemStack.hashCode();
        key = key * 31 + amount;
        key = key * 31 + (isPinned ? 3 : 7);
        key = key * 31 + (craftable ? 11 : 13);
        key = key * 31 + (missingDevice == null ? 17 : missingDevice.hashCode());
        ItemStack template = DISPLAY_ITEM_CACHE.get(key);
        if (template == null) {
            template = ItemUtils.createDisplayItem(itemStack, amount, true, isPinned, craftable);
            if (missingDevice != null) {
                ItemMeta meta = template.getItemMeta();
                if (meta != null) {
                    List<String> lore = meta.getLore();
                    if (lore == null) lore = new ArrayList<>();
                    lore.add(CMIChatColor.translate("&4缺少 " + missingDevice + "！"));
                    meta.setLore(lore);
                    template.setItemMeta(meta);
                }
            }
            if (DISPLAY_ITEM_CACHE.size() >= DISPLAY_ITEM_CACHE_MAX) DISPLAY_ITEM_CACHE.clear();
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
                if (info == null) return false;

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
                                CMIChatColor.translate("&4缺少 " + missingDevice + "，无法下单！"));
                        return false;
                    }
                    if (!hasCraftRecipe) {
                        player.sendMessage(CMIChatColor.translate("&c&l该物品没有可用的自动合成配方"));
                        return false;
                    }
                    CraftingRecipe recipe = info.getRecipeFor(display);
                    if (recipe == null) {
                        player.sendMessage(CMIChatColor.translate("&c&l该物品没有可用的自动合成配方"));
                        return false;
                    }
                    triggerCraftPlanning(player, recipe, info, block);
                    return false;
                }

                if (!hasStock) return false;

                IStorage networkStorage = info.getStorage();
                Inventory playerInventory = player.getInventory();
                ItemStack itemStack = menu.getItemInSlot(i);
                if (itemStack != null
                        && !itemStack.getType().isAir()
                        && !SlimefunUtils.isItemSimilar(itemStack, MenuItems.EMPTY, true, false)) {
                    ItemStack template = display.asQuantity(display.getMaxStackSize());

                    if (clickAction.isShiftClicked()
                            && InvUtils.fits(
                                    playerInventory,
                                    template,
                                    IntStream.range(0, 36).toArray())) {
                        playerInventory.addItem(networkStorage
                                .takeItem(new ItemRequest(new ItemKey(template), template.getMaxStackSize()))
                                .toItemStacks());
                    } else if (cursor.getType().isAir()
                            || (SlimefunUtils.isItemSimilar(template, cursor, true, false)
                                    && cursor.getAmount() + 1 <= cursor.getMaxStackSize())) {
                        ItemStack[] gotten = networkStorage
                                .takeItem(new ItemRequest(new ItemKey(template), 1))
                                .toItemStacks();
                        if (gotten.length != 0) {
                            ItemStack newCursor = gotten[0];
                            newCursor.add(cursor.getAmount());
                            player.setItemOnCursor(newCursor);
                        }
                    }
                }
                clearSortedItemsCache(block.getLocation());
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
        player.sendMessage(CMIChatColor.translate("&e输入合成数量 &7(输入cancel取消)"));
        ChatUtils.awaitInput(player, msg -> {
            if (!SlimeAEPlugin.getNetworkData().AllNetworkData.contains(info)) return;
            Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                try {
                    int amount = Integer.parseInt(msg);
                    if (amount > NetworkInfo.getMaxCraftingAmount()) {
                        player.sendMessage(
                                CMIChatColor.translate("&c&l一次最多只能合成" + NetworkInfo.getMaxCraftingAmount() + "个物品"));
                        reopenTerminal(player, block);
                        return;
                    }
                    if (amount <= 0) {
                        player.sendMessage(CMIChatColor.translate("&c&l请输入大于0的数字"));
                        reopenTerminal(player, block);
                        return;
                    }
                    AutoCraftingTask task = new AutoCraftingTask(info, recipe, amount);
                    Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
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
                                player.sendMessage(CMIChatColor.translate(
                                        "&c&l这个网络已经有" + NetworkInfo.getMaxCraftingSessions() + "个合成任务了"));
                                task.dispose();
                                return false;
                            }
                            task.setOwnerPlayer(player.getUniqueId());
                            if (task.start()) {
                                player.sendMessage(CMIChatColor.translate("&a&l成功规划了合成任务"));
                                task.refreshGUI(54);
                            } else {
                                player.sendMessage(CMIChatColor.translate("&c&l网络状态已变化，合成任务未启动"));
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
                    });
                } catch (NumberFormatException e) {
                    player.sendMessage(CMIChatColor.translate("&c&l无效的数字"));
                    reopenTerminal(player, block);
                } catch (NoEnoughMaterialsException e) {
                    player.sendMessage(CMIChatColor.translate("&c&l没有足够的材料:"));
                    for (Map.Entry<ItemStack, Long> entry :
                            e.getMissingMaterials().entrySet()) {
                        String itemName = ItemUtils.getItemName(entry.getKey());
                        player.sendMessage(CMIChatColor.translate("  &e- &f" + itemName + " &cx " + entry.getValue()));
                    }
                    reopenTerminal(player, block);
                } catch (Exception e) {
                    player.sendMessage(CMIChatColor.translate("&c&l" + e.getMessage()));
                    reopenTerminal(player, block);
                }
            });
            player.sendMessage(CMIChatColor.translate("&a&l计算中..."));
        });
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
