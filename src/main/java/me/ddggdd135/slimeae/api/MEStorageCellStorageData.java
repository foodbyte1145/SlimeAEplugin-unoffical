package me.ddggdd135.slimeae.api;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.CreativeItemMap;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import org.bukkit.inventory.ItemStack;

public class MEStorageCellStorageData {
    private volatile UUID uuid;
    private volatile ItemHashMap<Long> storages;
    // 历史模板可能按不同堆叠数量序列化。同一物品在不同元件上的原始行号不能互相覆盖。
    private final Map<ItemKey, TemplateRef> templates = new ConcurrentHashMap<>();

    /** 未登记的变更跨越冷读时，新旧库存共享同一引用，登记完成后都能沿用该行。 */
    public static final class TemplateRef {
        private volatile Long id;

        public TemplateRef(@Nullable Long id) {
            this.id = id;
        }

        @Nullable public Long id() {
            return id;
        }

        public void resolve(long tplId) {
            id = tplId;
        }
    }
    private volatile long stored;
    private volatile long size;
    /** 本服无法解析而跳过显示的物品种类数与数量（保留在数据库，仍计入 stored）。 */
    private volatile long unresolvedKinds;
    private volatile long unresolvedAmount;
    // 强制失效并重载同一 UUID 后，新实例的写入也必须晚于上一实例尚未落盘的记录。
    private static final AtomicLong DIRTY_SEQUENCE = new AtomicLong();

    public MEStorageCellStorageData() {}

    public MEStorageCellStorageData(@Nonnull ItemStack itemStack) {
        long cellSize = MEItemStorageCell.getSize(itemStack);
        if (cellSize == 0) throw new RuntimeException("ItemStack is not MEItemStorageCell");
        size = cellSize;
        // 使用 size == Integer.MAX_VALUE 判断创造元件，避免昂贵的 getByItem 调用
        if (size == Integer.MAX_VALUE) storages = new CreativeItemMap();
        else {
            storages = new ItemHashMap<>();
        }
        uuid = MEStorageCellCache.requireUuid(itemStack);
        // 仅在完整加载成功后由缓存入口发布，避免冷加载失败留下空库存对象。
    }

    public UUID getUuid() {
        return uuid;
    }

    public void setUuid(@Nonnull UUID uuid) {
        this.uuid = uuid;
    }

    public long getSize() {
        return size;
    }

    public void setSize(long size) {
        this.size = size;
    }

    @Nonnull
    public ItemHashMap<Long> getStorage() {
        return storages;
    }

    public void setStorages(@Nonnull ItemHashMap<Long> storages) {
        templates.clear();
        this.storages = storages;
    }

    @Nullable public TemplateRef getTemplateRef(@Nonnull ItemKey key) {
        return templates.get(key);
    }

    public void setTemplateRef(@Nonnull ItemKey key, @Nullable TemplateRef ref) {
        if (ref == null) templates.remove(key);
        else templates.put(key, ref);
    }

    public void clearItems() {
        storages.clear();
        templates.clear();
        stored = 0;
        setUnresolved(0, 0);
    }

    public long getStored() {
        return stored;
    }

    public void setStored(long stored) {
        this.stored = stored;
    }

    public long getUnresolvedKinds() {
        return unresolvedKinds;
    }

    public long getUnresolvedAmount() {
        return unresolvedAmount;
    }

    public void setUnresolved(long kinds, long amount) {
        this.unresolvedKinds = kinds;
        this.unresolvedAmount = amount;
    }

    public long nextDirtySequence() {
        return DIRTY_SEQUENCE.incrementAndGet();
    }

    @Nullable public static MEStorageCellStorageData getMEStorageCellStorageData(@Nonnull UUID uuid) {
        MEStorageCellCache cell = MEStorageCellCache.getMEStorageCellCache(uuid);
        return cell == null ? null : cell.getStorageData();
    }

    public static void clearCache(@Nonnull UUID uuid) {
        MEStorageCellCache.clearCache(uuid);
    }

    @Nullable public static MEStorageCellStorageData getMEStorageCellStorageData(@Nonnull ItemStack itemStack) {
        MEStorageCellCache cell = MEStorageCellCache.preloadAsync(itemStack);
        return cell == null ? null : cell.getStorageData();
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof MEStorageCellStorageData that)) return false;
        return Objects.equals(uuid, that.uuid);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(uuid);
    }
}
