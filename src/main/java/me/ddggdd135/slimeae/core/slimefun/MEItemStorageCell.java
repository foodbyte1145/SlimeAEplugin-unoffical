package me.ddggdd135.slimeae.core.slimefun;

import static me.ddggdd135.slimeae.core.slimefun.terminals.METerminal.ALPHABETICAL_SORT;

import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.attributes.NotPlaceable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;
import me.ddggdd135.slimeae.utils.ColorService;
import de.tr7zw.changeme.nbtapi.NBT;
import de.tr7zw.changeme.nbtapi.NBTType;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.utils.ItemUtils;
import org.bukkit.inventory.ItemStack;

/**
 * ME物品存储元件类
 * 用于存储物品的基本单元
 */
public class MEItemStorageCell extends SlimefunItem implements NotPlaceable {
    public static final String UUID_KEY = "uuid";
    public static final String SERVER_UUID_KEY = "server_uuid";
    private static String lorePrefix = "<#EEDC82>";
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
                || MEStorageCellCache.preload(itemStack);
    }

    /** 冷加载完成后在主线程执行回调（用于刷新工作台等等待中的界面）。 */
    public static void whenStorageReady(@Nonnull ItemStack itemStack, @Nonnull Runnable callback) {
        UUID uuid = NBT.get(itemStack, x -> x.hasTag(UUID_KEY, NBTType.NBTTagIntArray)
                ? x.getUUID(UUID_KEY)
                : null);
        MEStorageCellCache.whenReady(uuid, callback);
    }

    @Nullable public static MEStorageCellCache getStorageFast(@Nonnull ItemStack itemStack) {
        if (isCreativeCellItem(itemStack)) return MEStorageCellCache.getCreativeInstance();
        if (!isStorageCell(itemStack)) return null;
        if (!isCurrentServer(itemStack)) return null;
        return MEStorageCellCache.getMEStorageCellCache(itemStack);
    }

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
        if (meStorageCellCache == null) return;
        if (isCreativeCell(meStorageCellCache)) return;
        MEStorageCellCache.LoreSnapshot snapshot = meStorageCellCache.snapshotForLore();
        List<String> lores = new ArrayList<>();
        lores.add(ColorService.asLegacyString("&e已存储 " + snapshot.stored() + "/" + snapshot.size()));
        lores.add("");
        List<Map.Entry<ItemStack, Long>> visible = firstEight(snapshot.entries(), ALPHABETICAL_SORT);
        for (Map.Entry<ItemStack, Long> entry : visible) {
            lores.add(ColorService.asLegacyString(
                    lorePrefix + ItemUtils.getItemName(entry.getKey()) + " - " + entry.getValue() + "&r"));
        }
        int remaining = snapshot.entries().size() - visible.size();
        if (remaining > 0) lores.add(ColorService.asLegacyString("&e------还有" + remaining + "项------"));
        itemStack.setLore(lores);
    }

    /** 等价于稳定排序后取前八项。相同名称的后到条目排在已有条目之后。 */
    static <T> List<T> firstEight(List<T> entries, Comparator<? super T> order) {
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

    @Nonnull
    public static UUID getServerUUID(@Nonnull ItemStack itemStack) {
        UUID uuid = NBT.get(itemStack, x -> {
            return x.getUUID(SERVER_UUID_KEY);
        });
        if (uuid == null) {
            NBT.modify(itemStack, x -> {
                x.setUUID(SERVER_UUID_KEY, GuguLibSupport.getServerUUID());
            });
            return GuguLibSupport.getServerUUID();
        }

        return uuid;
    }

    public static boolean isCurrentServer(@Nonnull ItemStack itemStack) {
        return GuguLibSupport.isServerUUID(getServerUUID(itemStack));
    }
}
