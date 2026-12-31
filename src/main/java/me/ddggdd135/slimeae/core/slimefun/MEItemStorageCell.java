package me.ddggdd135.slimeae.core.slimefun;

import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.attributes.NotPlaceable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;
import me.ddggdd135.slimeae.utils.ColorService;
import de.tr7zw.changeme.nbtapi.NBT;
import de.tr7zw.changeme.nbtapi.NBTType;
import de.tr7zw.changeme.nbtapi.iface.ReadableNBT;
import de.tr7zw.changeme.nbtapi.utils.UUIDUtil;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;

/**
 * ME物品存储元件类
 * 用于存储物品的基本单元
 */
public class MEItemStorageCell extends SlimefunItem implements NotPlaceable {
    public static final String UUID_KEY = "uuid";
    public static final String SERVER_UUID_KEY = "server_uuid";
    private static String lorePrefix = "<#EEDC82>";
    private static final Map<Object, BukkitRunnable> waiters = new IdentityHashMap<>();
    private long size;

    public static void reloadConfig() {
        lorePrefix = SlimeAEPlugin.getInstance().getConfig().getString("storage-cell-lore-prefix", "<#EEDC82>");
    }

    public MEItemStorageCell(
            ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe, long size) {
        super(itemGroup, item, recipeType, recipe);
        this.size = size;
    }

    public long getSize() {
        return size;
    }

    public void setSize(long size) {
        this.size = size;
    }

    public static boolean isCreativeCellItem(@Nullable ItemStack itemStack) {
        if (itemStack == null || itemStack.getType().isAir()) return false;
        String sfId = ItemUtils.getSlimefunId(itemStack);
        if (sfId == null) return false;
        SlimefunItem sfItem = SlimefunItem.getById(sfId);
        return sfItem instanceof MECreativeItemStorageCell;
    }

    public static boolean isStorageCell(@Nullable ItemStack itemStack) {
        if (itemStack == null || itemStack.getType().isAir()) return false;
        boolean hasTag = NBT.get(itemStack, x -> {
            return x.hasTag(SERVER_UUID_KEY, NBTType.NBTTagIntArray);
        });
        if (hasTag) return true;
        String sfId = ItemUtils.getSlimefunId(itemStack);
        if (sfId == null) return false;
        SlimefunItem sfItem = SlimefunItem.getById(sfId);
        if (sfItem instanceof MEItemStorageCell) {
            getServerUUID(itemStack);
            return true;
        }
        return false;
    }

    public static boolean isCreativeCell(@Nonnull MEStorageCellCache cellCache) {
        return cellCache.getSize() == Integer.MAX_VALUE;
    }

    public static long getSize(@Nonnull ItemStack itemStack) {
        SlimefunItem slimefunItem = SlimefunItem.getByItem(itemStack);
        if (!(slimefunItem instanceof MEItemStorageCell meItemStorageCell)) {
            return 0;
        } else return meItemStorageCell.getSize();
    }

    /** 返回 false 时驱动器应在后续 tick 复核同一槽位，期间不要发布残缺的网络快照。 */
    public static boolean preloadStorage(@Nonnull ItemStack itemStack) {
        return isCreativeCellItem(itemStack) || !isStorageCell(itemStack) || !isCurrentServer(itemStack)
                || MEStorageCellCache.preloadAsync(itemStack) != null;
    }

    /** 冷加载完成后在主线程执行回调（用于刷新工作台等等待中的界面）。 */
    public static void whenStorageReady(@Nonnull ItemStack itemStack, @Nonnull Runnable callback) {
        MEStorageCellCache.whenReady(MEStorageCellCache.uuidOf(itemStack), callback);
    }

    /**
     * 工作台和手持菜单没有固定的网络 tick。每个菜单/玩家仅保留一个等待任务，重试时先复核槽位。
     * 命令连续 30 秒无进度或已熔断才结束等待，工作台只要仍有人查看就继续等待数据库恢复。
     */
    public static void awaitStorage(
            @Nonnull Object owner, @Nonnull UUID uuid, @Nonnull Supplier<ItemStack> current,
            @Nonnull Consumer<MEStorageCellCache> ready, @Nullable Runnable timeout) {
        awaitStorage(owner, uuid, current, ready, timeout, null);
    }

    /** 每次重试先复核当前实物，再按需保存变更的状态提示。 */
    public static void awaitStorage(
            @Nonnull Object owner, @Nonnull UUID uuid, @Nonnull Supplier<ItemStack> current,
            @Nonnull Consumer<MEStorageCellCache> ready, @Nullable Runnable timeout,
            @Nullable Consumer<ItemStack> onLoreChanged) {
        cancelWait(owner);
        BukkitRunnable waiter = new BukkitRunnable() {
            private int idleChecks;
            private int lastProgress;

            @Override
            public void run() {
                try {
                    ItemStack stack = current.get();
                    if (!isStorageCell(stack) || !isCurrentServer(stack) || isCreativeCellItem(stack)
                            || !uuid.equals(MEStorageCellCache.uuidOf(stack))) {
                        cancelWait(owner);
                        return;
                    }
                    MEStorageCellCache cell = getStorageFast(stack);
                    if (onLoreChanged != null && MEStorageCellCache.syncLoadLore(stack, cell != null)) {
                        onLoreChanged.accept(stack);
                    }
                    if (cell != null) {
                        cancelWait(owner);
                        ready.accept(cell);
                    } else if (timeout != null) {
                        int progress = MEStorageCellCache.loadProgress(uuid);
                        if (progress > lastProgress) {
                            lastProgress = progress;
                            idleChecks = 0;
                        } else {
                            idleChecks++;
                        }
                        if (idleChecks >= 120 || MEStorageCellCache.isAwaitingProbe(uuid)) {
                            cancelWait(owner);
                            timeout.run();
                        }
                    }
                } catch (RuntimeException | LinkageError e) {
                    cancelWait(owner);
                    SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "Cell waiter failed for " + uuid, e);
                }
            }
        };
        waiter.runTaskTimer(SlimeAEPlugin.getInstance(), 1L, 5L);
        waiters.put(owner, waiter);
    }

    public static void cancelWait(@Nonnull Object owner) {
        BukkitRunnable waiter = waiters.remove(owner);
        if (waiter != null) waiter.cancel();
    }

    public static void cancelAllWaits() {
        waiters.values().forEach(BukkitRunnable::cancel);
        waiters.clear();
    }

    @Nullable public static MEStorageCellCache getStorageFast(@Nonnull ItemStack itemStack) {
        return MEStorageCellCache.preloadAsync(itemStack);
    }

    /** 用于已确认属于本服的菜单元件，保留原有的冷加载重试行为。 */
    @Nullable static MEStorageCellCache getStorageForMenu(@Nonnull BlockMenu menu, @Nonnull ItemStack stack) {
        MEStorageCellCache cell = getStorageFast(stack);
        if (Bukkit.isPrimaryThread() && MEStorageCellCache.syncLoadLore(stack, cell != null)) menu.markDirty();
        return cell;
    }

    /** 冷盘返回 null，后续 tick 再读，禁止在主线程同步回退。 */
    @Nullable public static MEStorageCellCache getStorage(@Nonnull ItemStack itemStack) {
        return getStorageFast(itemStack);
    }

    public static void saveStorage(@Nonnull ItemStack itemStack) {
        MEStorageCellCache cache = getStorageFast(itemStack);
        if (cache == null) return;
        if (isCreativeCell(cache)) return;

        SlimeAEPlugin.getStorageCellStorageDataController().markDirtyAll(cache.getStorageData());
        SlimeAEPlugin.getStorageCellFilterDataController().markDirty(cache.getFilterData());
    }

    /**
     * 更新存储元件的物品列表
     *
     * @param itemStack 存储元件物品
     */
    public static void updateLore(@Nonnull ItemStack itemStack) {
        MEStorageCellCache meStorageCellCache = getStorageFast(itemStack);
        if (meStorageCellCache == null) {
            if (isStorageCell(itemStack) && isCurrentServer(itemStack)) MEStorageCellCache.syncLoadLore(itemStack, false);
            return;
        }
        if (isCreativeCell(meStorageCellCache)) return;
        // 前 8 项由后台预计算，主线程只做 O(1) 读取与少量字符串格式化。
        MEStorageCellCache.LorePreview preview = meStorageCellCache.lorePreview();
        List<String> lores = new ArrayList<>();
        lores.add(ColorService.asLegacyString("&e已存储 " + meStorageCellCache.getStored() + "/"
                + meStorageCellCache.getSize()));
        if (preview != null && preview.unresolvedKinds() > 0) {
            lores.add(ColorService.asLegacyString("&c有 " + preview.unresolvedKinds() + " 种物品本地缺失（占用 "
                    + preview.unresolvedAmount() + "），补装对应附属后重启恢复"));
        }
        lores.add("");
        List<Map.Entry<ItemStack, Long>> visible = preview == null ? List.of() : preview.top();
        for (Map.Entry<ItemStack, Long> entry : visible) {
            lores.add(ColorService.asLegacyString(
                    lorePrefix + ItemUtils.getItemName(entry.getKey()) + " - " + entry.getValue() + "&r"));
        }
        int remaining = preview == null ? 0 : preview.totalKinds() - visible.size();
        if (remaining > 0) lores.add(ColorService.asLegacyString("&e------还有" + remaining + "项------"));
        itemStack.setLore(lores);
    }

    /** 等价于稳定排序后取前八项。相同名称的后到条目排在已有条目之后。 */
    public static <T> List<T> firstEight(List<T> entries, Comparator<? super T> order) {
        List<T> top = new ArrayList<>(8);
        for (T item : entries) {
            int index = top.size();
            while (index > 0 && order.compare(item, top.get(index - 1)) < 0) index--;
            if (index == 8) continue;
            if (top.size() == 8) top.remove(7);
            top.add(index, item);
        }
        return top;
    }

    /** 新版 NBT-API 会直接读取数组前四项。损坏的标识不能截断、补齐或绑定到新盘。 */
    @Nullable public static UUID readUuid(@Nonnull ReadableNBT nbt, @Nonnull String key) {
        if (nbt.hasTag(key, NBTType.NBTTagIntArray)) {
            int[] parts = nbt.getIntArray(key);
            return parts != null && parts.length == 4 ? UUIDUtil.uuidFromIntArray(parts) : null;
        }
        if (!nbt.hasTag(key, NBTType.NBTTagString)) return null;
        UUID legacy = nbt.getUUID(key);
        return legacy != null && legacy.toString().equalsIgnoreCase(nbt.getString(key)) ? legacy : null;
    }

    @Nullable public static UUID getServerUUID(@Nonnull ItemStack itemStack) {
        UUID uuid = NBT.get(itemStack, x -> { return readUuid(x, SERVER_UUID_KEY); });
        if (uuid != null || NBT.get(itemStack, x -> { return x.hasTag(SERVER_UUID_KEY); })) return uuid;
        UUID current = GuguLibSupport.getServerUUID();
        NBT.modify(itemStack, x -> { x.setUUID(SERVER_UUID_KEY, current); });
        return current;
    }

    public static boolean isCurrentServer(@Nonnull ItemStack itemStack) {
        return GuguLibSupport.isServerUUID(getServerUUID(itemStack));
    }
}
