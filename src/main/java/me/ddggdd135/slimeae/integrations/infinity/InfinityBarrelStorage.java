package me.ddggdd135.slimeae.integrations.infinity;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.LocationUtils;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.mooy1.infinityexpansion.items.storage.StorageCache;
import io.github.mooy1.infinityexpansion.items.storage.StorageUnit;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.util.Objects;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemStackCache;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

public class InfinityBarrelStorage implements IStorage {
    private StorageCache cache;
    private Location location;
    private boolean isReadOnly;
    private final SlimefunBlockData originalBlockData;

    public InfinityBarrelStorage(@Nonnull Block block) {
        this(block, false);
    }

    public InfinityBarrelStorage(@Nonnull Block block, boolean isReadOnly) {
        if (!SlimeAEPlugin.getInfinityIntegration().isLoaded()) throw new RuntimeException("Infinity is not loaded");
        SlimefunBlockData blockData = StorageCacheUtils.getBlock(block.getLocation());
        this.originalBlockData = blockData;
        if (blockData != null && SlimefunItem.getById(blockData.getSfId()) instanceof StorageUnit storageUnit) {
            cache = storageUnit.getCache(block.getLocation());
        }
        this.isReadOnly = isReadOnly;
        this.location = block.getLocation();
    }

    private boolean isBlockValid() {
        return originalBlockData != null && StorageCacheUtils.getBlock(location) == originalBlockData;
    }

    @Override
    public void pushItem(@Nonnull ItemStackCache itemStackCache) {
        if (!isReadOnly && cache != null && isBlockValid())
            cache.depositAll(new ItemStack[] {itemStackCache.getItemStack()}, true);
    }

    /** 与库存快照一致，保留一件样品。先提升到 long 再减，避免损坏的负数回绕。 */
    private long available() {
        return Math.max(0L, (long) cache.amount() - 1L);
    }

    @Override
    public boolean contains(@Nonnull ItemRequest[] requests) {
        if (cache == null || !isBlockValid()) return false;
        long remaining = available();
        for (ItemRequest request : requests) {
            if (request.getAmount() <= 0) continue;
            if (remaining < request.getAmount() || !cache.matches(request.getKey().getItemStack())) return false;
            remaining -= request.getAmount();
        }
        return true;
    }

    @Nonnull
    @Override
    public ItemStorage takeItem(@Nonnull ItemRequest[] requests) {
        ItemStorage result = new ItemStorage();
        if (cache == null || !isBlockValid()) return result;
        long before = available();
        long remaining = before;
        for (ItemRequest request : requests) {
            if (remaining == 0) break;
            if (request.getAmount() > 0 && cache.matches(request.getKey().getItemStack())) {
                long taken = Math.min(remaining, request.getAmount());
                result.addItem(request.getKey(), taken);
                remaining -= taken;
            }
        }
        if (remaining != before) cache.amount(Math.toIntExact(remaining + 1L));
        return result;
    }

    @Override
    public @Nonnull ItemHashMap<Long> getStorageUnsafe() {
        ItemHashMap<Long> storage = new ItemHashMap<>();
        if (cache == null || !isBlockValid()) return storage;
        Material material = cache.material();
        ItemMeta meta = cache.meta();

        long available = available();
        if (material == null || available == 0) return storage;
        ItemStack itemStack = new ItemStack(material);
        if (meta != null) itemStack.setItemMeta(meta);

        storage.put(itemStack.asOne(), available);
        return storage;
    }

    @Override
    public int getTier(@Nonnull ItemKey itemStack) {
        try {
            if (cache == null || !isBlockValid() || cache.amount() <= 0) return -1;
            if (cache.material() == itemStack.getItemStack().getType()) return 2000;
        } catch (Exception e) {
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .log(Level.SEVERE, "在操作无尽存储时发生了错误 方块位置 " + LocationUtils.locationToString(location), e);
        }

        return -1;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof InfinityBarrelStorage that)) return false;
        return Objects.equals(location, that.location);
    }

    @Override
    public int hashCode() {
        return location.hashCode();
    }
}
