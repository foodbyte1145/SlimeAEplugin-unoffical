package me.ddggdd135.slimeae.api;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import de.tr7zw.changeme.nbtapi.NBT;
import de.tr7zw.changeme.nbtapi.NBTType;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.items.CreativeItemMap;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import org.bukkit.inventory.ItemStack;

public class MEStorageCellStorageData {
    private static final Map<UUID, MEStorageCellStorageData> cache =
            me.ddggdd135.slimeae.core.slimefun.BoundedCache.create(
                    16384, me.ddggdd135.slimeae.api.items.MEStorageCellCache::isProtected);
    private volatile UUID uuid;
    private volatile ItemHashMap<Long> storages;
    private volatile long stored;
    private volatile long size;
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
        this.storages = storages;
    }

    public long getStored() {
        return stored;
    }

    public void setStored(long stored) {
        this.stored = stored;
    }

    public long nextDirtySequence() {
        return DIRTY_SEQUENCE.incrementAndGet();
    }

    @Nullable public static MEStorageCellStorageData getMEStorageCellStorageData(@Nonnull UUID uuid) {
        return cache.getOrDefault(uuid, null);
    }

    public static void clearCache(@Nonnull UUID uuid) {
        cache.remove(uuid);
    }

    @Nullable public static MEStorageCellStorageData getMEStorageCellStorageData(@Nonnull ItemStack itemStack) {
        if (!MEItemStorageCell.isCurrentServer(itemStack)) {
            return null;
        }

        UUID uuid = UUID.randomUUID();
        if (!NBT.get(itemStack, x -> {
            return x.hasTag(MEItemStorageCell.UUID_KEY, NBTType.NBTTagIntArray);
        })) {
            UUID finalUuid = uuid;
            NBT.modify(itemStack, x -> {
                x.setUUID(MEItemStorageCell.UUID_KEY, finalUuid);
            });
        } else {
            uuid = NBT.get(itemStack, x -> {
                return x.getUUID(MEItemStorageCell.UUID_KEY);
            });
            if (getMEStorageCellStorageData(uuid) != null) return getMEStorageCellStorageData(uuid);
        }

        MEStorageCellStorageData loaded = SlimeAEPlugin.getStorageCellStorageDataController().loadData(itemStack);
        if (loaded == null) return null;
        MEStorageCellStorageData canonical = cache.get(loaded.getUuid());
        if (canonical != null) return canonical;
        cache.putIfAbsent(loaded.getUuid(), loaded);
        return cache.getOrDefault(loaded.getUuid(), loaded);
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
