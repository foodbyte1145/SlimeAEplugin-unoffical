package me.ddggdd135.slimeae.core.slimefun;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.sefiraat.networks.network.stackcaches.QuantumCache;
import io.github.sefiraat.networks.slimefun.network.NetworkQuantumStorage;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.handlers.BlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.utils.ChatUtils;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.libs.gugulib.api.abstracts.TickingBlock;
import me.ddggdd135.slimeae.libs.gugulib.api.interfaces.InventoryBlock;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.QuantumCacheUtils;
import me.ddggdd135.slimeae.utils.QuantumUtils;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ChestMenu;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ClickAction;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * 量子 IO 端口：把 AE 存储元件里的物品转入量子储存，或把量子储存里的物品转入 AE 网络。
 *
 * <p>展示区仅显示接入网络的存储元件内容物，按「磁盘 + 物品」分堆展示；玩家选中一堆后，
 * 通过操作按钮把该物品从磁盘取出并装填到输入槽的量子储存中（装满后送入输出槽），
 * 或把输入槽中量子储存的内容物全部退回 AE 网络。
 */
public class QuantumIOPort extends TickingBlock implements IMEObject, InventoryBlock {

    private static final String PAGE_KEY = "qio_page";
    private static final String FILTER_KEY = "qio_filter";
    private static final String SELECTED_KEY = "qio_selected";
    private static final String AMOUNT_KEY = "qio_amount";
    private static final int PAGE_SIZE = 24;

    /** 每方块展示签名缓存：内容未变化时跳过整页重建，避免每 tick 重建 24 个展示项。 */
    private static final Map<org.bukkit.Location, String> SIGNATURE_CACHE = new ConcurrentHashMap<>();

    private static final int[] DISPLAY_SLOTS = {
        0, 1, 2, 3, 4, 5, 6, 7,
        9, 10, 11, 12, 13, 14, 15, 16,
        18, 19, 20, 21, 22, 23, 24, 25
    };
    private static final int FILTER_SLOT = 8;
    private static final int NEXT_SLOT = 17;
    private static final int PREV_SLOT = 26;
    private static final int[] BACKGROUND_SLOTS = {27, 36, 45, 31, 35, 44, 53};
    private static final int[] INPUT_TEXTURE_SLOTS = {28, 29, 30, 37, 39, 46, 47, 48};
    private static final int[] OUTPUT_TEXTURE_SLOTS = {32, 33, 34, 41, 43, 50, 51, 52};
    private static final int INPUT_SLOT = 38;
    private static final int OUTPUT_SLOT = 42;
    private static final int OPERATE_SLOT = 40;
    private static final int GUIDE_SLOT = 49;

    private static final String GUIDE_LORE = "&7左键: 用选中物品装填输入槽的量子储存\n"
            + "&7shift+左键: 设定本次装填数量\n"
            + "&7右键: 清除已设定的数量\n"
            + "&7shift+右键: 将量子储存内容物退回AE网络";

    public QuantumIOPort(
            ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
        createPreset(this);
        addItemHandler(onBlockBreak());
    }

    // ------------------------------------------------------------------
    // InventoryBlock 槽位定义
    // ------------------------------------------------------------------

    @Override
    public int[] getInputSlots() {
        return new int[] {INPUT_SLOT};
    }

    @Override
    public int[] getOutputSlots() {
        return new int[] {OUTPUT_SLOT};
    }

    @Override
    public void init(@Nonnull BlockMenuPreset preset) {
        preset.drawBackground(BACKGROUND_SLOTS);
        int[] allTextures = new int[INPUT_TEXTURE_SLOTS.length + OUTPUT_TEXTURE_SLOTS.length];
        System.arraycopy(INPUT_TEXTURE_SLOTS, 0, allTextures, 0, INPUT_TEXTURE_SLOTS.length);
        System.arraycopy(OUTPUT_TEXTURE_SLOTS, 0, allTextures, INPUT_TEXTURE_SLOTS.length, OUTPUT_TEXTURE_SLOTS.length);
        preset.drawBackground(ChestMenuUtils.getBackground(), allTextures);
    }

    @Override
    public void newInstance(@Nonnull BlockMenu menu, @Nonnull Block block) {
        // 打开时强制重建展示页，避免沿用旧签名导致展示槽停留在 EMPTY
        SIGNATURE_CACHE.remove(block.getLocation());
        // 输入 / 输出槽纹理：Slimefun 本体提供的 _UI_INPUT_SLOT / _UI_OUTPUT_SLOT
        for (int slot : INPUT_TEXTURE_SLOTS) {
            menu.replaceExistingItem(slot, ChestMenuUtils.getInputSlotTexture());
            menu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
        }
        for (int slot : OUTPUT_TEXTURE_SLOTS) {
            menu.replaceExistingItem(slot, ChestMenuUtils.getOutputSlotTexture());
            menu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
        }

        // 展示槽默认占位，禁取，避免首开窗口期被玩家拿走
        for (int slot : DISPLAY_SLOTS) {
            menu.replaceExistingItem(slot, MenuItems.EMPTY);
            menu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
        }

        // 搜索
        menu.replaceExistingItem(FILTER_SLOT, MenuItems.FILTER_STACK);
        menu.addMenuClickHandler(FILTER_SLOT, (player, slot, cursor, action) -> {
            if (action.isRightClicked()) {
                setFilter(block, "");
                updateGui(block);
                return false;
            }
            player.closeInventory();
            player.sendMessage(ColorService.component("&e请输入要过滤的物品名称(输入cancel取消)"));
            ChatUtils.awaitInput(player, msg -> Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                if (!menuExists(block)) return;
                if (msg == null || msg.equalsIgnoreCase("cancel")) {
                    reopenMenu(player, block);
                    return;
                }
                setFilter(block, msg.trim());
                setPage(block, 0);
                reopenMenu(player, block);
            }));
            return false;
        });

        // 翻页
        menu.replaceExistingItem(NEXT_SLOT, MenuItems.PAGE_NEXT_STACK);
        menu.addMenuClickHandler(NEXT_SLOT, (player, slot, cursor, action) -> {
            setPage(block, getPage(block) + 1);
            updateGui(block);
            return false;
        });
        menu.replaceExistingItem(PREV_SLOT, MenuItems.PAGE_PREVIOUS_STACK);
        menu.addMenuClickHandler(PREV_SLOT, (player, slot, cursor, action) -> {
            setPage(block, getPage(block) - 1);
            updateGui(block);
            return false;
        });

        // 操作按钮
        menu.replaceExistingItem(OPERATE_SLOT, createOperateItem(block));
        menu.addMenuClickHandler(OPERATE_SLOT, (player, slot, cursor, action) -> {
            handleOperateClick(player, block, action);
            return false;
        });

        // 操作指南
        menu.replaceExistingItem(GUIDE_SLOT, createGuideItem());
        menu.addMenuClickHandler(GUIDE_SLOT, (player, slot, cursor, action) -> false);

        // 输入 / 输出槽：禁取纹理槽的点击处理器已覆盖，真实槽位保持默认存取
    }

    @Nonnull
    private BlockBreakHandler onBlockBreak() {
        return new SimpleBlockBreakHandler() {
            @Override
            public void onBlockBreak(@Nonnull Block b) {
                SIGNATURE_CACHE.remove(b.getLocation());
                BlockMenu blockMenu = StorageCacheUtils.getMenu(b.getLocation());
                if (blockMenu == null) return;
                blockMenu.dropItems(b.getLocation(), getInputSlots());
                blockMenu.dropItems(b.getLocation(), getOutputSlots());
            }
        };
    }

    // ------------------------------------------------------------------
    // Ticking / IMEObject
    // ------------------------------------------------------------------

    @Override
    public boolean isSynchronized() {
        return false;
    }

    @Override
    protected void tick(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        ItemUtils.runOnMainThread(block, () -> {
            BlockMenu blockMenu = StorageCacheUtils.getMenu(block.getLocation());
            if (blockMenu != null && blockMenu.hasViewer()) updateGui(block);
        });
    }

    @Override
    public void onNetworkUpdate(Block block, NetworkInfo networkInfo) {}

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}

    // ------------------------------------------------------------------
    // GUI 刷新
    // ------------------------------------------------------------------

    public void updateGui(@Nonnull Block block) {
        BlockMenu blockMenu = StorageCacheUtils.getMenu(block.getLocation());
        if (blockMenu == null) return;
        if (!blockMenu.hasViewer()) return;

        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
        if (info == null) {
            for (int slot : DISPLAY_SLOTS) {
                blockMenu.replaceExistingItem(slot, MenuItems.EMPTY);
                blockMenu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
            }
            return;
        }

        List<CellEntry> entries = collectCellEntries(info);
        String filter = getFilter(block).toLowerCase(Locale.ROOT);
        if (!filter.isEmpty()) {
            entries.removeIf(entry -> {
                String name = ColorService.stripColor(ItemUtils.getItemName(entry.itemKey.getItemStack()));
                return name == null || !name.toLowerCase(Locale.ROOT).contains(filter);
            });
        }
        entries.sort(Comparator.comparing(
                (CellEntry e) -> ColorService.stripColor(ItemUtils.getItemName(e.itemKey.getItemStack()))));

        // 预计算重复物品集合（同一物品存在于多个磁盘），避免逐条 O(n²) 扫描
        Set<ItemKey> seen = new HashSet<>();
        Set<ItemKey> duplicated = new HashSet<>();
        for (CellEntry entry : entries) {
            if (!seen.add(entry.itemKey)) duplicated.add(entry.itemKey);
        }

        // 签名：仅在展示内容 / 顺序 / 数量 / 选中 / 设定数量变化时重建整页
        StringBuilder sig = new StringBuilder();
        sig.append(getPage(block)).append('|').append(filter).append('|').append(getSelected(block)).append('|')
                .append(getAmount(block));
        for (CellEntry entry : entries) {
            sig.append(';').append(entryId(entry)).append(':').append(entry.amount);
        }
        String signature = sig.toString();
        if (signature.equals(SIGNATURE_CACHE.get(block.getLocation()))) return;
        SIGNATURE_CACHE.put(block.getLocation(), signature);

        int page = getPage(block);
        int maxPage = (int) Math.max(0, Math.ceil(entries.size() / (double) PAGE_SIZE) - 1);
        if (page > maxPage) {
            page = maxPage;
            setPage(block, page);
        }
        blockMenu.replaceExistingItem(NEXT_SLOT, MenuItems.withPageLabel(MenuItems.PAGE_NEXT_STACK, page, maxPage));
        blockMenu.replaceExistingItem(PREV_SLOT, MenuItems.withPageLabel(MenuItems.PAGE_PREVIOUS_STACK, page, maxPage));
        int start = page * PAGE_SIZE;
        String selected = getSelected(block);

        for (int i = 0; i < DISPLAY_SLOTS.length; i++) {
            int slot = DISPLAY_SLOTS[i];
            int idx = start + i;
            if (idx >= entries.size()) {
                blockMenu.replaceExistingItem(slot, MenuItems.EMPTY);
                blockMenu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
                continue;
            }
            CellEntry entry = entries.get(idx);
            String id = entryId(entry);
            blockMenu.replaceExistingItem(slot, createCellDisplayItem(entry, id.equals(selected), duplicated));
            blockMenu.addMenuClickHandler(slot, (player, s, cursor, action) -> {
                setSelected(block, id);
                updateGui(block);
                return false;
            });
        }

        blockMenu.replaceExistingItem(OPERATE_SLOT, createOperateItem(block));
    }

    /** 收集网络中所有存储元件的内容物，按「磁盘 + 物品」逐堆生成条目。 */
    private List<CellEntry> collectCellEntries(@Nonnull NetworkInfo info) {
        List<CellEntry> result = new ArrayList<>();
        StorageCollection cells = info.getStorageCells();
        if (cells == null) return result;
        for (me.ddggdd135.slimeae.api.interfaces.IStorage storage : cells.getStorages()) {
            if (!(storage instanceof MEStorageCellCache cache)) continue;
            UUID uuid = cache.getUuid();
            ItemHashMap<Long> contents = cache.getStorageUnsafe();
            for (Map.Entry<ItemKey, Long> e : contents.keyEntrySet()) {
                if (e.getValue() == null || e.getValue() <= 0) continue;
                result.add(new CellEntry(uuid, e.getKey(), e.getValue(), cache));
            }
        }
        return result;
    }

    private ItemStack createCellDisplayItem(CellEntry entry, boolean selected, Set<ItemKey> duplicated) {
        ItemStack display = entry.itemKey.getItemStack().clone();
        display.setAmount(1);
        ItemMeta meta = display.getItemMeta();
        if (meta == null) return display;

        List<String> lore = new ArrayList<>();
        if (selected) lore.add(ColorService.asLegacyString("&e已选中"));
        lore.add("");
        lore.add(ColorService.asLegacyString("&7磁盘内数量: &f" + entry.amount));
        // 同一种物品存在于多个磁盘时，标注磁盘 UUID 以区分不同堆
        if (duplicated.contains(entry.itemKey)) {
            lore.add(ColorService.asLegacyString("&7磁盘UUID: &f" + entry.diskUuid));
        }
        lore.add("");
        lore.add(ColorService.asLegacyString("&e点击选中"));
        meta.setLore(lore);
        display.setItemMeta(meta);
        return display;
    }

    // ------------------------------------------------------------------
    // 操作按钮逻辑
    // ------------------------------------------------------------------

    private void handleOperateClick(Player player, Block block, ClickAction action) {
        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
        if (info == null) {
            player.sendMessage(ColorService.component("&c该机器未接入网络"));
            return;
        }
        BlockMenu menu = StorageCacheUtils.getMenu(block.getLocation());
        if (menu == null) return;

        if (action.isShiftClicked() && action.isRightClicked()) {
            exportQuantumToNetwork(player, block, menu, info);
            return;
        }
        if (action.isShiftClicked()) {
            askAmount(player, block);
            return;
        }
        if (action.isRightClicked()) {
            setAmount(block, 0);
            menu.replaceExistingItem(OPERATE_SLOT, createOperateItem(block));
            player.sendMessage(ColorService.component("&a已清除设定数量"));
            return;
        }
        fillQuantumFromDisk(player, block, menu, info);
    }

    /** 左键：把选中物品从磁盘取出并装填到输入槽的量子储存，装满后送入输出槽。 */
    private void fillQuantumFromDisk(Player player, Block block, BlockMenu menu, NetworkInfo info) {
        String selectedId = getSelected(block);
        if (selectedId.isEmpty()) {
            player.sendMessage(ColorService.component("&c请先点击一个物品选中"));
            return;
        }
        CellEntry entry = findEntry(info, selectedId);
        if (entry == null) {
            player.sendMessage(ColorService.component("&c选中的物品已不存在"));
            return;
        }

        ItemStack quantum = menu.getItemInSlot(INPUT_SLOT);
        if (!isQuantumStorage(quantum)) {
            player.sendMessage(ColorService.component("&c请在输入槽放置量子储存"));
            return;
        }
        ItemStack output = menu.getItemInSlot(OUTPUT_SLOT);
        if (output != null && !output.getType().isAir()) {
            player.sendMessage(ColorService.component("&c输出槽已满，请先取走量子储存"));
            return;
        }

        // 输入槽即使堆叠了多个量子，也只取一个参与装填
        ItemStack working = quantum.asOne();
        QuantumCache cache = QuantumUtils.getOrCreateQuantumCache(working);
        if (cache == null) {
            player.sendMessage(ColorService.component("&c量子储存数据异常"));
            return;
        }
        ItemStack stored = cache.getItemStack();
        if (stored != null && !stored.getType().isAir() && !stored.isSimilar(entry.itemKey.getItemStack())) {
            player.sendMessage(ColorService.component("&c量子储存内已有其他物品"));
            return;
        }

        long limit = QuantumCacheUtils.getLimit(cache);
        long current = QuantumCacheUtils.getAmount(cache);
        long space = Math.max(0L, limit - current);
        if (space <= 0) {
            player.sendMessage(ColorService.component("&c量子储存已满"));
            return;
        }
        long configured = getAmount(block);
        long want = configured > 0 ? Math.min(configured, space) : space;

        me.ddggdd135.slimeae.api.items.ItemStorage taken = entry.cache.takeItem(
                new me.ddggdd135.slimeae.api.items.ItemRequest(entry.itemKey, want));
        long filled = taken.getStorageUnsafe().getOrDefault(entry.itemKey, 0L);
        if (filled <= 0) {
            player.sendMessage(ColorService.component("&c磁盘内该物品不足"));
            return;
        }
        if (stored == null || stored.getType().isAir()) {
            cache.setItemStack(entry.itemKey.getItemStack().clone());
        }
        QuantumCacheUtils.setAmount(cache, current + filled);
        QuantumUtils.setQuantumCache(working, cache);

        // 每次左键装填后都把该量子送到输出槽（输出槽占用已在上方拦截）
        consumeOne(menu, quantum);
        ItemStack leftover = menu.pushItem(working, getOutputSlots());
        if (leftover != null && !leftover.getType().isAir() && leftover.getAmount() > 0) {
            menu.replaceExistingItem(INPUT_SLOT, leftover);
        }
        menu.markDirty();
        // 更新磁盘数量显示
        updateGui(block);
    }

    /** shift+右键：把输入槽中量子储存的内容物全部退回 AE 网络，完成后输出空量子储存。 */
    private void exportQuantumToNetwork(Player player, Block block, BlockMenu menu, NetworkInfo info) {
        ItemStack quantum = menu.getItemInSlot(INPUT_SLOT);
        if (!isQuantumStorage(quantum)) {
            player.sendMessage(ColorService.component("&c请在输入槽放置量子储存"));
            return;
        }
        ItemStack output = menu.getItemInSlot(OUTPUT_SLOT);
        if (output != null && !output.getType().isAir()) {
            player.sendMessage(ColorService.component("&c输出槽已满，请先取走量子储存"));
            return;
        }
        // 只取一个量子储存参与操作
        ItemStack working = quantum.asOne();
        QuantumCache cache = QuantumUtils.getOrCreateQuantumCache(working);
        if (cache == null) {
            player.sendMessage(ColorService.component("&c量子储存数据异常"));
            return;
        }
        ItemStack stored = cache.getItemStack();
        long amount = QuantumCacheUtils.getAmount(cache);
        if (stored == null || stored.getType().isAir() || amount <= 0) {
            player.sendMessage(ColorService.component("&c量子储存内没有物品"));
            return;
        }

        me.ddggdd135.slimeae.api.items.ItemInfo itemInfo =
                new me.ddggdd135.slimeae.api.items.ItemInfo(new ItemKey(stored), amount);
        info.getStorage().pushItem(itemInfo);
        long leftover = itemInfo.getAmount();
        long pushed = amount - leftover;

        // 与 MEIOPort 的倒空模式一致：数量归零即视为空量子，保留物品引用避免 lore 行数不足越界
        QuantumCacheUtils.setAmount(cache, leftover);
        QuantumUtils.setQuantumCache(working, cache);
        // 消耗输入槽一个，输出清空后的量子储存
        consumeOne(menu, quantum);
        ItemStack outputLeftover = menu.pushItem(working, getOutputSlots());
        if (outputLeftover != null && !outputLeftover.getType().isAir() && outputLeftover.getAmount() > 0) {
            menu.replaceExistingItem(INPUT_SLOT, outputLeftover);
        }
        menu.markDirty();
        player.sendMessage(ColorService.component("&a已向AE网络退回 &f" + pushed + " &a个物品"));
        updateGui(block);
    }

    /** shift+左键：类似搜索样式询问装填数量，结果写入 40 按钮 lore。 */
    private void askAmount(Player player, Block block) {
        player.closeInventory();
        player.sendMessage(ColorService.component("&e请输入本次装填数量 &7(输入cancel取消)"));
        ChatUtils.awaitInput(player, msg -> Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
            if (!menuExists(block)) return;
            if (msg == null || msg.equalsIgnoreCase("cancel")) {
                reopenMenu(player, block);
                return;
            }
            try {
                long value = Long.parseLong(msg.trim());
                if (value <= 0) {
                    player.sendMessage(ColorService.component("&c请输入大于0的数字"));
                } else {
                    setAmount(block, value);
                    player.sendMessage(ColorService.component("&a已设定数量: &f" + value));
                }
            } catch (NumberFormatException e) {
                player.sendMessage(ColorService.component("&c无效的数字"));
            }
            reopenMenu(player, block);
        }));
    }

    /** 从输入槽消耗一个量子储存（考虑堆叠，剩余数量留在输入槽）。 */
    private static void consumeOne(BlockMenu menu, ItemStack quantum) {
        int remaining = quantum.getAmount() - 1;
        if (remaining > 0) {
            ItemStack rest = quantum.clone();
            rest.setAmount(remaining);
            menu.replaceExistingItem(INPUT_SLOT, rest);
        } else {
            menu.replaceExistingItem(INPUT_SLOT, null);
        }
    }

    // ------------------------------------------------------------------
    // 辅助方法
    // ------------------------------------------------------------------

    private static boolean isQuantumStorage(@Nullable ItemStack itemStack) {
        return itemStack != null
                && !itemStack.getType().isAir()
                && itemStack.getAmount() > 0
                && ItemUtils.getSlimefunItemFast(itemStack, NetworkQuantumStorage.class) != null;
    }

    @Nullable
    private CellEntry findEntry(NetworkInfo info, String id) {
        for (CellEntry entry : collectCellEntries(info)) {
            if (entryId(entry).equals(id)) return entry;
        }
        return null;
    }

    private static String entryId(CellEntry entry) {
        return entry.diskUuid + "|" + entry.itemKey.hashCode();
    }

    private ItemStack createOperateItem(Block block) {
        ItemStack item = MenuItems.QUANTUM_IO_OPERATE.clone();
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            List<String> lore = new ArrayList<>();
            long amount = getAmount(block);
            if (amount > 0) {
                lore.add(ColorService.asLegacyString("&b已设定数量：" + amount));
            } else {
                lore.add(ColorService.asLegacyString("&7未设定数量 (默认装满)"));
            }
            for (String line : GUIDE_LORE.split("\n")) lore.add(ColorService.asLegacyString(line));
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static ItemStack createGuideItem() {
        ItemStack item = MenuItems.QUANTUM_IO_GUIDE.clone();
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            List<String> lore = new ArrayList<>();
            for (String line : GUIDE_LORE.split("\n")) lore.add(ColorService.asLegacyString(line));
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static boolean menuExists(Block block) {
        return StorageCacheUtils.getMenu(block.getLocation()) != null;
    }

    private static void reopenMenu(Player player, Block block) {
        Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
            BlockMenu menu = StorageCacheUtils.getMenu(block.getLocation());
            if (menu != null) menu.open(player);
        });
    }

    private static int getPage(Block block) {
        String value = StorageCacheUtils.getData(block.getLocation(), PAGE_KEY);
        try {
            return value == null ? 0 : Math.max(0, Integer.parseInt(value));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void setPage(Block block, int page) {
        StorageCacheUtils.setData(block.getLocation(), PAGE_KEY, String.valueOf(Math.max(0, page)));
    }

    private static String getFilter(Block block) {
        String value = StorageCacheUtils.getData(block.getLocation(), FILTER_KEY);
        return value == null ? "" : value;
    }

    private static void setFilter(Block block, String filter) {
        StorageCacheUtils.setData(block.getLocation(), FILTER_KEY, filter == null ? "" : filter);
    }

    private static String getSelected(Block block) {
        String value = StorageCacheUtils.getData(block.getLocation(), SELECTED_KEY);
        return value == null ? "" : value;
    }

    private static void setSelected(Block block, String selected) {
        StorageCacheUtils.setData(block.getLocation(), SELECTED_KEY, selected);
    }

    private static long getAmount(Block block) {
        String value = StorageCacheUtils.getData(block.getLocation(), AMOUNT_KEY);
        try {
            return value == null ? 0 : Math.max(0L, Long.parseLong(value));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void setAmount(Block block, long amount) {
        StorageCacheUtils.setData(block.getLocation(), AMOUNT_KEY, String.valueOf(Math.max(0L, amount)));
    }

    private static class CellEntry {
        final UUID diskUuid;
        final ItemKey itemKey;
        final long amount;
        final MEStorageCellCache cache;

        CellEntry(UUID diskUuid, ItemKey itemKey, long amount, MEStorageCellCache cache) {
            this.diskUuid = diskUuid;
            this.itemKey = itemKey;
            this.amount = amount;
            this.cache = cache;
        }
    }
}
