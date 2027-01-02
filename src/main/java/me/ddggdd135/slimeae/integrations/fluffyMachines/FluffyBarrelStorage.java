package me.ddggdd135.slimeae.integrations.fluffyMachines;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.LocationUtils;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import io.ncbpfluffybear.fluffymachines.items.Barrel;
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
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

public class FluffyBarrelStorage implements IStorage {
    private Barrel barrel;
    private BlockMenu blockMenu;
    private Block block;
    private boolean isReadOnly;
    private final SlimefunBlockData originalBlockData;

    public FluffyBarrelStorage(@Nonnull Block block) {
        this(block, false);
    }

    public FluffyBarrelStorage(@Nonnull Block block, boolean isReadOnly) {
        if (!SlimeAEPlugin.getFluffyMachinesIntegration().isLoaded())
            throw new RuntimeException("FluffyMachines is not loaded");
        this.block = block;
        SlimefunBlockData blockData = StorageCacheUtils.getBlock(block.getLocation());
        this.originalBlockData = blockData;
        if (blockData != null && SlimefunItem.getById(blockData.getSfId()) instanceof Barrel barrel) {
            blockMenu = blockData.getBlockMenu();
            this.barrel = barrel;
        }
        this.isReadOnly = isReadOnly;
    }

    private boolean isBlockValid() {
        return originalBlockData != null && StorageCacheUtils.getBlock(block.getLocation()) == originalBlockData;
    }

    @Override
    public void pushItem(@Nonnull ItemStackCache itemStackCache) {
        ItemStack itemStack = itemStackCache.getItemStack();

        if (!isReadOnly && blockMenu != null && barrel != null && isBlockValid() && barrel.getStored(block) > 0) {
            int stored = barrel.getStored(block);
            int size = barrel.getCapacity(block);
            if (stored >= size) return;
            ItemStack storedItem = barrel.getStoredItem(block);
            if (SlimefunUtils.isItemSimilar(itemStack, storedItem, true, false)) {
                int toAdd = Math.min(size - stored, itemStack.getAmount());
                if (toAdd <= 0) return;
                barrel.setStored(block, stored + toAdd);
                itemStack.setAmount(itemStack.getAmount() - toAdd);
            }
        }
    }

    /** 与库存快照一致，保留一件样品。先提升到 long 再减，避免损坏的负数回绕。 */
    private long available() {
        return Math.max(0L, (long) barrel.getStored(block) - 1L);
    }

    @Override
    public boolean contains(@Nonnull ItemRequest[] requests) {
        if (blockMenu == null || barrel == null || !isBlockValid()) return false;
        long remaining = available();
        ItemStack storedItem = barrel.getStoredItem(block);
        for (ItemRequest request : requests) {
            if (request.getAmount() <= 0) continue;
            if (remaining < request.getAmount() || !SlimefunUtils.isItemSimilar(request.getKey().getItemStack(), storedItem, true, false)) return false;
            remaining -= request.getAmount();
        }
        return true;
    }

    @Nonnull
    @Override
    public ItemStorage takeItem(@Nonnull ItemRequest[] requests) {
        ItemStorage result = new ItemStorage();
        if (blockMenu == null || barrel == null || !isBlockValid()) return result;
        long before = available();
        long remaining = before;
        ItemStack storedItem = barrel.getStoredItem(block);
        for (ItemRequest request : requests) {
            if (remaining == 0) break;
            if (request.getAmount() > 0 && SlimefunUtils.isItemSimilar(request.getKey().getItemStack(), storedItem, true, false)) {
                long taken = Math.min(remaining, request.getAmount());
                result.addItem(request.getKey(), taken);
                remaining -= taken;
            }
        }
        if (remaining != before) barrel.setStored(block, Math.toIntExact(remaining + 1L));
        return result;
    }

    @Override
    public @Nonnull ItemHashMap<Long> getStorageUnsafe() {
        ItemHashMap<Long> storage = new ItemHashMap<>();
        if (blockMenu == null || barrel == null || !isBlockValid() || barrel.getStored(block) <= 0) return storage;
        long available = available();
        if (available > 0) storage.put(barrel.getStoredItem(block).asOne(), available);
        return storage;
    }

    @Override
    public int getTier(@Nonnull ItemKey itemStack) {
        try {
            if (blockMenu == null || barrel == null || !isBlockValid() || barrel.getStored(block) <= 0) return -1;
            ItemStack storedItem = barrel.getStoredItem(block);
            if (storedItem == null || storedItem.getType().isAir()) return -1;
            if (itemStack.getItemStack().getType() == storedItem.getType()) return 2000;
        } catch (Exception e) {
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .log(Level.SEVERE, "在操作蓬松桶时发生了错误 方块位置 " + LocationUtils.locationToString(block.getLocation()), e);
        }

        return -1;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof FluffyBarrelStorage that)) return false;
        return Objects.equals(block.getLocation(), that.block.getLocation());
    }

    @Override
    public int hashCode() {
        return block.getLocation().hashCode();
    }
}
