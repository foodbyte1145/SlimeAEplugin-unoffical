package me.ddggdd135.slimeae.core.slimefun.terminals;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import me.ddggdd135.slimeae.utils.NetworkUtils;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.core.slimefun.CookingAllocator;
import me.ddggdd135.slimeae.core.slimefun.MEInterface;
import me.ddggdd135.slimeae.core.slimefun.MEPatternInterface;
import me.ddggdd135.slimeae.core.slimefun.Pattern;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ChestMenu;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ClickAction;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

public class MEPatternManagementTerminal extends METerminal {

    private static final int PATTERN_INPUT_SLOT = 8;
    private static final long CHECK_COOLDOWN_MS = 30_000L;

    /** 每个终端当前展示的检查结果（命中该集合的样板才显示），null 表示正常展示。 */
    private static final Map<Location, Set<String>> checkResults = new ConcurrentHashMap<>();

    /**
     * 样板列表缓存：collectPatterns 每 tick 遍历全部 holder × 54 槽并逐个 Pattern.getRecipe
     * （NBT 解析 + 反查），样板多时占用主线程。按「holder 槽位内容指纹 + 配方快照身份」缓存，
     * 只有样板槽位或配方集合实际变化时才重新解析。
     */
    private static final Map<Location, PatternListCache> PATTERN_LIST_CACHE = new ConcurrentHashMap<>();

    /**
     * 样板分发槽位缓存：参考 MEUnitStorage 的增量槽位思想，缓存每个样板接口各槽位的哈希与"是否空/占位"，
     * 避免放置时重复执行昂贵的 SlimefunUtils.isItemSimilar 与 NBT 比较。
     */
    private static final Map<Location, HolderPatternSlots> HOLDER_SLOTS_CACHE = BoundedCache.create(4096);

    static {
        addCacheClearHook(loc -> {
            if (loc == null) {
                PATTERN_LIST_CACHE.clear();
                HOLDER_SLOTS_CACHE.clear();
            } else {
                PATTERN_LIST_CACHE.remove(loc);
            }
        });
    }

    private static final class PatternListCache {
        final long signature;
        final List<PatternEntry> patterns;

        PatternListCache(long signature, List<PatternEntry> patterns) {
            this.signature = signature;
            this.patterns = patterns;
        }
    }

    /** 重复检查与无效检查的独立冷却：UUID → 上次使用时间(ms)。 */
    private static final Map<UUID, Long> duplicateCooldowns = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> invalidCooldowns = new ConcurrentHashMap<>();

    public MEPatternManagementTerminal(
            ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    @Override
    public int getInputSlot() {
        return PATTERN_INPUT_SLOT;
    }

    @Override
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

    @Override
    protected void tickMenu(Block block, BlockMenu blockMenu) {
        super.tickMenu(block, blockMenu);
        distributePatternFromInput(block, blockMenu);
    }

    @Override
    public void updateGui(@Nonnull Block block) {
        BlockMenu blockMenu = StorageCacheUtils.getMenu(block.getLocation());
        if (blockMenu == null) return;
        if (!blockMenu.hasViewer()) return;

        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
        if (info == null || !info.isPowered()) {
            for (int slot : getDisplaySlots()) {
                ItemUtils.replaceMenuItem(blockMenu, slot, MenuItems.EMPTY);
                blockMenu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
            }
            return;
        }

        List<?> viewers = blockMenu.getInventory().getViewers();
        if (viewers.isEmpty()) return;
        Player player = (Player) viewers.get(0);

        String filter = getFilter(block).toLowerCase(Locale.ROOT);
        updateFilterButton(blockMenu, filter);

        List<PatternEntry> allPatterns = getPatternEntries(info, block.getLocation());

        // 检查结果展示：只保留命中结果集的样板（类似过滤器，但基于检查结果）
        Set<String> resultKeys = checkResults.get(block.getLocation());
        if (resultKeys != null) {
            allPatterns.removeIf(entry -> !resultKeys.contains(entryKey(entry)));
        }

        if (!filter.isEmpty()) {
            allPatterns.removeIf(entry -> {
                String name = ColorService.stripColor(ItemUtils.getItemName(entry.outputDisplay));
                return name == null || !name.toLowerCase(Locale.ROOT).contains(filter);
            });
        }

        int page = getPage(block);
        int maxPage = (int) Math.max(0, Math.ceil(allPatterns.size() / (double) getDisplaySlots().length) - 1);
        if (page > maxPage) {
            page = maxPage;
            setPage(block, page);
        }
        updatePageButtons(blockMenu, page, maxPage);

        int startIndex = page * getDisplaySlots().length;
        int endIndex = startIndex + getDisplaySlots().length;

        for (int i = 0; i < getDisplaySlots().length; i++) {
            int slot = getDisplaySlots()[i];
            int idx = i + startIndex;
            if (idx >= allPatterns.size() || idx >= endIndex) {
                ItemUtils.replaceMenuItem(blockMenu, slot, MenuItems.EMPTY);
                blockMenu.addMenuClickHandler(slot, ChestMenuUtils.getEmptyClickHandler());
                continue;
            }
            PatternEntry entry = allPatterns.get(idx);
            ItemUtils.replaceMenuItem(blockMenu, slot, createPatternDisplayItem(entry));
            blockMenu.addMenuClickHandler(slot, handlePatternClick(entry, info));
        }
    }

    /** 返回可修改的样板列表副本；命中缓存时跳过全部 Pattern.getRecipe 解析。 */
    @Nonnull private List<PatternEntry> getPatternEntries(@Nonnull NetworkInfo info, @Nonnull Location loc) {
        long signature = computePatternSignature(info);
        PatternListCache cached = PATTERN_LIST_CACHE.get(loc);
        if (cached != null && cached.signature == signature) {
            return new ArrayList<>(cached.patterns);
        }
        List<PatternEntry> built = collectPatterns(info);
        PATTERN_LIST_CACHE.put(loc, new PatternListCache(signature, built));
        return new ArrayList<>(built);
    }

    /** 廉价签名：holder 槽位哈希 + 配方快照身份，不调用 Pattern.getRecipe。 */
    private long computePatternSignature(@Nonnull NetworkInfo info) {
        long sig = 0x9E3779B97F4A7C15L;
        sig = sig * 31 + info.getCraftingHolders().size();
        sig = sig * 31 + System.identityHashCode(info.getRecipes());
        for (Location holderLoc : info.getCraftingHolders()) {
            SlimefunBlockData blockData = NetworkUtils.loadedBlock(holderLoc);
            int[] slots = blockData == null ? null : patternSlotsOf(SlimefunItem.getById(blockData.getSfId()));
            if (slots == null) {
                sig = sig * 31 + 1;
                continue;
            }
            BlockMenu holderMenu = blockData.getBlockMenu();
            if (holderMenu == null) {
                sig = sig * 31 + 2;
                continue;
            }
            sig = sig * 31 + holderLoc.hashCode() + slots.length;
            for (int slot : slots) {
                ItemStack item = holderMenu.getInventory().getItem(slot);
                sig = sig * 31 + (item == null ? 0 : item.hashCode());
            }
        }
        return sig;
    }

    /** 仅样板接口持有样板槽位（绑定流程分配器的接口同样纳入读取/检查）。 */
    @Nullable private int[] patternSlotsOf(@Nullable SlimefunItem sfItem) {
        if (sfItem instanceof MEPatternInterface mpi) return mpi.getPatternSlots();
        if (sfItem instanceof MEInterface mi) return mi.getPatternSlots();
        return null;
    }

    private List<PatternEntry> collectPatterns(NetworkInfo info) {
        List<PatternEntry> result = new ArrayList<>();
        for (Location holderLoc : info.getCraftingHolders()) {
            SlimefunBlockData blockData = NetworkUtils.loadedBlock(holderLoc);
            if (blockData == null) continue;
            int[] patternSlots = patternSlotsOf(SlimefunItem.getById(blockData.getSfId()));
            if (patternSlots == null) continue;

            BlockMenu holderMenu = blockData.getBlockMenu();
            if (holderMenu == null) continue;

            for (int slot : patternSlots) {
                ItemStack patternItem = holderMenu.getInventory().getItem(slot);
                if (patternItem == null || patternItem.getType().isAir()) continue;
                if (SlimefunUtils.isItemSimilar(patternItem, MenuItems.PATTERN, true, false)) continue;
                if (ItemUtils.getSlimefunItemFast(patternItem, Pattern.class) == null) continue;
                try {
                    CraftingRecipe recipe = Pattern.getRecipe(patternItem);
                    if (recipe == null) {
                        // 已废弃样板同样纳入列表展示与无效检查；产物展示直接用样板本体（lore 保留原配方）
                        if (!Pattern.isDeprecated(patternItem)) continue;
                        result.add(new PatternEntry(holderLoc, slot, patternItem, patternItem.clone(), null));
                        continue;
                    }
                    ItemStack output = recipe.getOutput()[0];
                    result.add(new PatternEntry(holderLoc, slot, patternItem, output, recipe));
                } catch (Exception error) {
                    SlimeAEPlugin.getInstance().getLogger().log(java.util.logging.Level.WARNING,
                            "无法读取样板 " + holderLoc + " 槽位 " + slot, error);
                }
            }
        }
        result.sort((a, b) -> {
            String na = ColorService.stripColor(ItemUtils.getItemName(a.outputDisplay));
            String nb = ColorService.stripColor(ItemUtils.getItemName(b.outputDisplay));
            if (na == null) na = "";
            if (nb == null) nb = "";
            return na.compareToIgnoreCase(nb);
        });
        return result;
    }

    /**
     * 判断样板接口是否绑定了流程分配器：其六个相邻面中任意一个是 CookingAllocator 即视为绑定。
     * 绑定的接口专用于流程配方，仅禁止"自动放入"（样板管理终端输入槽自动分发 / 编码后自动载入）；
     * 样板管理器仍会读取、展示并允许玩家点击取出，也纳入重复/无效检查。
     *
     * 采用实时邻接检测而非"放置时打标记"，天然覆盖：先放接口后放分配器、分配器被拆除/移动、
     * 活塞推动、爆炸等所有变更，无需维护标记的持久化与失效清理。
     */
    private boolean isAllocatorBoundInterface(Block block) {
        for (BlockFace face : MEInterface.VaildBlockFace) {
            Block relative = block.getRelative(face);
            SlimefunBlockData data = StorageCacheUtils.getBlock(relative.getLocation());
            if (data == null) continue;
            SlimefunItem item = SlimefunItem.getById(data.getSfId());
            if (item instanceof CookingAllocator) return true;
        }
        return false;
    }

    private ItemStack createPatternDisplayItem(PatternEntry entry) {
        ItemStack display = entry.outputDisplay.clone();
        List<String> lore = display.getLore();
        if (lore == null) lore = new ArrayList<>();
        lore.add("");
        if (entry.recipe == null) {
            lore.add(ColorService.asLegacyString("&c该样板已废弃，无法用于自动合成"));
        }
        lore.add(ColorService.asLegacyString("&7样板位置: &f" + formatLocation(entry.holderLocation)));
        lore.add(ColorService.asLegacyString("&e左键: 取出样板"));
        lore.add(ColorService.asLegacyString("&e右键: 高亮该样板接口"));
        display.setLore(lore);
        return display;
    }

    private String formatLocation(Location loc) {
        return loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ();
    }

    private ChestMenu.MenuClickHandler handlePatternClick(PatternEntry entry, NetworkInfo info) {
        return (player, slot, itemStack, action) -> {
            if (action.isRightClicked()) {
                me.ddggdd135.slimeae.utils.ParticleGuide.show(player, entry.holderLocation);
                return false;
            }

            if (!info.isCurrentNetwork() || !info.isPowered()
                    || SlimeAEPlugin.getNetworkData().getNetworkInfo(entry.holderLocation) != info) return false;
            SlimefunBlockData blockData = NetworkUtils.loadedBlock(entry.holderLocation);
            if (blockData == null) return false;
            int[] slots = patternSlotsOf(SlimefunItem.getById(blockData.getSfId()));
            if (slots == null || java.util.Arrays.stream(slots).noneMatch(i -> i == entry.slotInHolder)) return false;
            BlockMenu holderMenu = blockData.getBlockMenu();
            if (holderMenu == null || holderMenu.locked()) return false;

            ItemStack patternItem = holderMenu.getInventory().getItem(entry.slotInHolder);
            if (patternItem == null
                    || patternItem.getType().isAir()
                    || ItemUtils.getSlimefunItemFast(patternItem, Pattern.class) == null) {
                // 展示条目构建后样板可能已被移除，接口槽位此时是 _AE_MN_PATTERN_ 占位玻璃：
                // 不能把占位物品 clone 给玩家，必须按"已移除"拦截（与 collectPatterns 的过滤判定一致）
                player.sendMessage(ColorService.component("&c该样板已被移除"));
                return false;
            }

            if (!TerminalTransfer.tryInsert(player.getInventory(), patternItem)) {
                player.sendMessage(ColorService.component("&c背包已满"));
                return false;
            }

            ItemUtils.replaceMenuItem(holderMenu, entry.slotInHolder, MenuItems.PATTERN);
            info.setNeedsRecipeUpdate(true);
            player.sendMessage(ColorService.component("&a成功取出样板"));
            return false;
        };
    }

    private void distributePatternFromInput(Block block, BlockMenu blockMenu) {
        ItemStack inputItem = blockMenu.getInventory().getItem(getInputSlot());
        if (inputItem == null || inputItem.getType().isAir()) return;
        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
        if (info == null) return;

        int originalAmount = inputItem.getAmount();
        while (inputItem.getAmount() > 0 && insertPattern(info, inputItem)) {
            inputItem.subtract();
        }
        if (inputItem.getAmount() != originalAmount) blockMenu.markDirty();
    }

    /**
     * 将一个样板放入网络中第一个可用的样板接口空槽，成功返回 true。
     * Shift+左键滑动快速插入与输入槽分发共用同一条路径。
     */
    private boolean insertPattern(@Nonnull NetworkInfo info, @Nonnull ItemStack pattern) {
        if (ItemUtils.getSlimefunItemFast(pattern, Pattern.class) == null) return false;
        try {
            if (Pattern.getRecipe(pattern) == null) return false;
        } catch (Exception e) {
            SlimeAEPlugin.getInstance().getLogger().log(java.util.logging.Level.WARNING, "无法读取待分发样板", e);
            return false;
        }

        for (Location holderLoc : info.getCraftingHolders()) {
            // 流程接口不接收样板管理器的分发（ME_INTERFACE 与 ME_PATTERN_INTERFACE 统一覆盖）
            SlimefunBlockData blockData = NetworkUtils.loadedBlock(holderLoc);
            if (blockData == null || isAllocatorBoundInterface(holderLoc.getBlock())) continue;
            SlimefunItem sfItem = SlimefunItem.getById(blockData.getSfId());
            int[] patternSlots = patternSlotsOf(sfItem);
            if (patternSlots == null || sfItem == null) continue;

            HolderPatternSlots slots = HOLDER_SLOTS_CACHE.get(holderLoc);
            if (slots == null) {
                slots = new HolderPatternSlots(sfItem, patternSlots);
                HOLDER_SLOTS_CACHE.put(holderLoc, slots);
            }
            if (!slots.sync(blockData)) {
                HOLDER_SLOTS_CACHE.remove(holderLoc, slots);
                continue;
            }
            int freeIndex = slots.firstFreeIndex();
            if (freeIndex < 0) continue;
            ItemStack toPlace = pattern.asOne();
            ItemUtils.replaceMenuItem(slots.getMenu(), slots.getSlot(freeIndex), toPlace);
            slots.markFilled(freeIndex, toPlace);
            info.setNeedsRecipeUpdate(true);
            return true;
        }
        return false;
    }

    @Override
    public void newInstance(@Nonnull BlockMenu menu, @Nonnull Block block) {
        super.newInstance(menu, block);
        menu.addMenuClickHandler(getInputSlot(), (player, slot, cursor, clickAction) -> true);

        // 17 槽位：覆盖父类安装的 JEG 高级搜索按钮，改为样板检查按钮
        menu.replaceExistingItem(getJEGFindingButtonSlot(), MenuItems.PATTERN_CHECK_BUTTON);
        menu.addMenuClickHandler(getJEGFindingButtonSlot(), (player, slot, cursor, clickAction) -> {
            Location loc = block.getLocation();

            // shift+左键：取消结果展示，恢复正常界面
            if (clickAction.isShiftClicked() && !clickAction.isRightClicked()) {
                checkResults.remove(loc);
                updateGui(block);
                player.sendMessage(ColorService.component("&a已取消结果展示"));
                return false;
            }

            NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(loc);
            if (info == null) return false;

            if (clickAction.isRightClicked()) {
                // 右键：检查无效（无法下单）样板，独立冷却
                if (!tryConsumeCooldown(player, invalidCooldowns)) {
                    player.sendMessage(ColorService.component("&c冷却中..."));
                    return false;
                }
                Set<String> keys = checkInvalidPatterns(info);
                checkResults.put(loc, keys);
                player.sendMessage(ColorService.component(
                        "&a检查完成，发现 &e" + keys.size() + " &a个无效样板"));
            } else {
                // 左键：检查产物重复样板，独立冷却
                if (!tryConsumeCooldown(player, duplicateCooldowns)) {
                    player.sendMessage(ColorService.component("&c冷却中..."));
                    return false;
                }
                Set<String> keys = checkDuplicatePatterns(info);
                checkResults.put(loc, keys);
                player.sendMessage(ColorService.component(
                        "&a检查完成，发现 &e" + keys.size() + " &a个重复样板"));
            }
            setPage(block, 0);
            updateGui(block);
            return false;
        });
    }

    /** 消耗一次冷却：距上次使用不足 300s 返回 false，否则更新时间返回 true。 */
    private static boolean tryConsumeCooldown(Player player, Map<UUID, Long> cooldowns) {
        long now = System.currentTimeMillis();
        UUID uuid = player.getUniqueId();
        Long last = cooldowns.get(uuid);
        if (last != null && now - last < CHECK_COOLDOWN_MS) return false;
        cooldowns.put(uuid, now);
        return true;
    }

    /** 检查网络中产物相同的样板：返回所有属于重复组（同产物出现 >1 次）的样板标识。 */
    private Set<String> checkDuplicatePatterns(NetworkInfo info) {
        List<PatternEntry> patterns = collectPatterns(info);
        Map<ItemKey, List<PatternEntry>> byOutput = new HashMap<>();
        for (PatternEntry entry : patterns) {
            ItemKey key = new ItemKey(entry.outputDisplay.asOne());
            byOutput.computeIfAbsent(key, k -> new ArrayList<>()).add(entry);
        }
        Set<String> result = new HashSet<>();
        for (List<PatternEntry> group : byOutput.values()) {
            if (group.size() > 1) {
                for (PatternEntry entry : group) result.add(entryKey(entry));
            }
        }
        return result;
    }

    /** 检查网络中无法被正常下单的样板：配方不在网络可下单配方集合中；已废弃样板（recipe=null）必然无效。 */
    private Set<String> checkInvalidPatterns(NetworkInfo info) {
        Set<CraftingRecipe> craftable = info.getRecipes();
        List<PatternEntry> patterns = collectPatterns(info);
        Set<String> result = new HashSet<>();
        for (PatternEntry entry : patterns) {
            if (entry.recipe == null || !craftable.contains(entry.recipe)) result.add(entryKey(entry));
        }
        return result;
    }

    /** 样板的唯一标识：所在方块坐标 + 槽位。 */
    private static String entryKey(PatternEntry entry) {
        Location loc = entry.holderLocation;
        return loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ() + ":" + entry.slotInHolder;
    }

    @Override
    public boolean fastInsert() {
        return true;
    }

    /**
     * Shift+左键滑动玩家背包时，仅样板分发到样板接口空槽；非样板物品一律拦截，
     * 既不推入网络存储，也不允许经原版移动落进展示槽或输入槽。
     */
    @Override
    protected void installFastInsertHandler(@Nonnull BlockMenu menu, @Nonnull Block block) {
        menu.addPlayerInventoryClickHandler(new ChestMenu.AdvancedMenuClickHandler() {
            @Override
            public boolean onClick(
                    InventoryClickEvent event,
                    Player player,
                    int slot,
                    ItemStack cursor,
                    ClickAction action) {
                if (!action.isShiftClicked() || action.isRightClicked()) return true;
                ItemStack clicked = event.getCurrentItem();
                if (clicked == null || clicked.getType().isAir()) return true;
                if (ItemUtils.getSlimefunItemFast(clicked, Pattern.class) == null) return false;

                NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
                if (info == null) return false;

                // 每种样板通常只有一份，一次点击只放入一个空槽
                if (insertPattern(info, clicked)) {
                    clicked.subtract();
                    player.getInventory().setItem(slot, clicked.getAmount() <= 0 ? null : clicked);
                }
                return false;
            }

            @Override
            public boolean onClick(Player player, int slot, ItemStack itemStack, ClickAction clickAction) {
                return true;
            }
        });
    }

    /** 输入槽的样板由 distributePatternFromInput 直接分发到样板接口，不进入网络存储。 */
    @Override
    protected boolean pushInputToNetwork() {
        return false;
    }

    /**
     * 单个样板接口的槽位状态缓存。未变化槽位只做一次廉价 hashCode 比较，
     * 仅当槽位内容变化时才调用 SlimefunUtils.isItemSimilar 判定是否空/占位。
     */
    private static final class HolderPatternSlots {
        private final SlimefunItem sfItem;
        private final int[] patternSlots;
        private final int[] slotHashes;
        private final boolean[] free;
        private BlockMenu menu;
        private int freeCount;
        private boolean initialized;

        HolderPatternSlots(@Nonnull SlimefunItem sfItem, @Nonnull int[] patternSlots) {
            this.sfItem = sfItem;
            this.patternSlots = patternSlots;
            this.slotHashes = new int[patternSlots.length];
            this.free = new boolean[patternSlots.length];
        }

        /** @return 当前接口是否仍可分发（菜单与方块身份一致），否则返回 false。 */
        boolean sync(@Nonnull SlimefunBlockData blockData) {
            BlockMenu live = blockData.getBlockMenu();
            if (live == null || SlimefunItem.getById(blockData.getSfId()) != sfItem) {
                initialized = false;
                return false;
            }
            if (live != menu) {
                menu = live;
                initialized = false;
            }
            if (!initialized) {
                freeCount = 0;
                for (int i = 0; i < patternSlots.length; i++) {
                    ItemStack item = menu.getInventory().getItem(patternSlots[i]);
                    slotHashes[i] = item == null || item.getType().isAir() ? 0 : item.hashCode();
                    free[i] = isFreeSlot(item);
                    if (free[i]) freeCount++;
                }
                initialized = true;
                return true;
            }
            for (int i = 0; i < patternSlots.length; i++) {
                ItemStack item = menu.getInventory().getItem(patternSlots[i]);
                int hash = item == null || item.getType().isAir() ? 0 : item.hashCode();
                if (hash == slotHashes[i]) continue;
                slotHashes[i] = hash;
                boolean nowFree = isFreeSlot(item);
                if (nowFree != free[i]) {
                    free[i] = nowFree;
                    freeCount += nowFree ? 1 : -1;
                }
            }
            return true;
        }

        /** @return 第一个空/占位槽在 patternSlots 中的下标，无空槽返回 -1。 */
        int firstFreeIndex() {
            if (freeCount <= 0) return -1;
            for (int i = 0; i < free.length; i++) {
                if (free[i]) return i;
            }
            return -1;
        }

        void markFilled(int index, @Nonnull ItemStack placed) {
            free[index] = false;
            freeCount--;
            slotHashes[index] = placed.hashCode();
        }

        @Nonnull BlockMenu getMenu() {
            return menu;
        }

        int getSlot(int index) {
            return patternSlots[index];
        }

        private static boolean isFreeSlot(@Nullable ItemStack item) {
            if (item == null || item.getType().isAir()) return true;
            return SlimefunUtils.isItemSimilar(item, MenuItems.PATTERN, true, false);
        }
    }

    private static class PatternEntry {
        final Location holderLocation;
        final int slotInHolder;
        final ItemStack patternItem;
        final ItemStack outputDisplay;
        final CraftingRecipe recipe;

        PatternEntry(
                Location holderLocation,
                int slotInHolder,
                ItemStack patternItem,
                ItemStack outputDisplay,
                CraftingRecipe recipe) {
            this.holderLocation = holderLocation;
            this.slotInHolder = slotInHolder;
            this.patternItem = patternItem;
            this.outputDisplay = outputDisplay;
            this.recipe = recipe;
        }
    }
}
