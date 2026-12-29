package me.ddggdd135.slimeae.api;

import java.util.*;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashSet;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemType;
import de.tr7zw.changeme.nbtapi.NBT;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import org.bukkit.inventory.ItemStack;

public class MEStorageCellFilterData {
    private volatile UUID uuid;
    private volatile ItemHashSet filters = new ItemHashSet();
    private volatile Set<ItemType> filterItemTypes = new HashSet<>();
    private volatile boolean isReversed;
    private volatile boolean isFuzzy;

    public MEStorageCellFilterData() {}

    public MEStorageCellFilterData(@Nonnull ItemStack itemStack) {
        if (MEItemStorageCell.getSize(itemStack) == 0) throw new RuntimeException("ItemStack is not MEItemStorageCell");

        UUID tmp = NBT.get(itemStack, x -> {
            return x.getUUID(MEItemStorageCell.UUID_KEY);
        });
        if (tmp == null) {
            tmp = UUID.randomUUID();
            UUID finalTmp = tmp;
            NBT.modify(itemStack, x -> {
                x.setUUID(MEItemStorageCell.UUID_KEY, finalTmp);
            });
        }
        uuid = tmp;
        // 仅在完整加载成功后由缓存入口发布，避免冷加载失败留下默认过滤状态。
    }

    /*
     * 允许存入则返回true
     */
    public boolean matches(@Nonnull ItemKey itemKey) {
        ItemHashSet currentFilters = filters;
        if (currentFilters.isEmpty()) return true;

        boolean reversed = isReversed;
        if (!isFuzzy) {
            boolean contains = currentFilters.contains(itemKey);
            return reversed != contains;
        }

        boolean contains = filterItemTypes.contains(itemKey.getType());
        return reversed != contains;
    }

    @Nonnull
    public ItemKey[] matches(@Nonnull ItemKey[] itemKeys) {
        List<ItemKey> result = new ArrayList<>(itemKeys.length);

        for (ItemKey itemKey : itemKeys) {
            if (matches(itemKey)) result.add(itemKey);
        }

        return result.toArray(ItemKey[]::new);
    }

    @Nonnull
    public UUID getUuid() {
        return uuid;
    }

    public void setUuid(@Nonnull UUID uuid) {
        this.uuid = uuid;
    }

    public boolean isReversed() {
        return isReversed;
    }

    @Nonnull
    public ItemHashSet getFilters() {
        return filters;
    }

    public void setFilters(@Nonnull ItemHashSet filters) {
        this.filters = filters;
    }

    @Nonnull
    public Set<ItemType> getFilterItemTypes() {
        return filterItemTypes;
    }

    public void setFilterItemTypes(@Nonnull Set<ItemType> filterItemTypes) {
        this.filterItemTypes = filterItemTypes;
    }

    public void setReversed(boolean reversed) {
        isReversed = reversed;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof MEStorageCellFilterData that)) return false;
        return Objects.equals(uuid, that.uuid);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(uuid);
    }

    @Nullable public static MEStorageCellFilterData getMEStorageCellFilterData(@Nonnull UUID uuid) {
        MEStorageCellCache cell = MEStorageCellCache.getMEStorageCellCache(uuid);
        return cell == null ? null : cell.getFilterData();
    }

    @Nullable public static MEStorageCellFilterData getMEStorageCellFilterData(@Nonnull ItemStack itemStack) {
        MEStorageCellCache cell = MEStorageCellCache.preloadAsync(itemStack);
        return cell == null ? null : cell.getFilterData();
    }

    public boolean isFuzzy() {
        return isFuzzy;
    }

    public void setFuzzy(boolean fuzzy) {
        isFuzzy = fuzzy;
    }

    public void updateItemTypes() {
        Set<ItemType> updated = new HashSet<>();
        for (ItemKey itemKey : filters) {
            updated.add(itemKey.getType());
        }
        filterItemTypes = updated;
    }
}
