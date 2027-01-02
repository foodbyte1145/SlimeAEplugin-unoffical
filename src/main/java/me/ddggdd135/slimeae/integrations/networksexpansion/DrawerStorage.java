package me.ddggdd135.slimeae.integrations.networksexpansion;

import com.balugaq.netex.api.data.ItemContainer;
import com.balugaq.netex.api.data.StorageUnitData;
import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import com.ytdd9527.networksexpansion.implementation.machines.unit.NetworksDrawer;
import com.ytdd9527.networksexpansion.utils.databases.DataStorage;
import java.util.*;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemStackCache;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.ItemInfo;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

public class DrawerStorage implements IStorage {
    private StorageUnitData data;
    private boolean isReadOnly;
    private final Location location;
    private final SlimefunBlockData originalBlockData;

    public DrawerStorage(@Nonnull Block block) {
        this(block, false);
    }

    public DrawerStorage(@Nonnull Block block, boolean isReadOnly) {
        if (!SlimeAEPlugin.getNetworksExpansionIntegration().isLoaded())
            throw new RuntimeException("NetworksExpansion is not loaded");
        this.location = block.getLocation();
        SlimefunBlockData blockData = StorageCacheUtils.getBlock(block.getLocation());
        this.originalBlockData = blockData;
        data = NetworksDrawer.getStorageData(block.getLocation());
        this.isReadOnly = isReadOnly;
    }

    private boolean isBlockValid() {
        return originalBlockData != null && StorageCacheUtils.getBlock(location) == originalBlockData;
    }

    @Override
    public void pushItem(@Nonnull ItemStackCache itemStackCache) {
        if (!isReadOnly && data != null && isBlockValid()) data.depositItemStack(itemStackCache.getItemStack(), true);
    }

    @Override
    public void pushItem(@Nonnull ItemInfo itemInfo) {
        if (isReadOnly || data == null || !isBlockValid()) return;
        // Networks 抽屉的 deposit API 只接受 int，这里按 int 上限分批，避免 long 强转后变负数
        long remaining = Math.max(0L, itemInfo.getAmount());
        while (remaining > 0) {
            int batch = (int) Math.min(remaining, (long) Integer.MAX_VALUE);
            if (batch <= 0) break;
            Map.Entry<ItemStack, Integer> entry =
                    new AbstractMap.SimpleEntry<>(itemInfo.getItemKey().getItemStack(), batch);
            try {
                data.depositItemStack(entry, true);
            } finally {
                remaining -= batch - Math.clamp(entry.getValue(), 0, batch);
                itemInfo.setAmount(remaining);
            }
            if (entry.getValue() != 0) break;
        }
    }

    @Override
    public boolean contains(@Nonnull ItemRequest[] requests) {
        if (data == null || !isBlockValid()) return false;
        ItemHashMap<Long> available = getStorageUnsafe();
        for (ItemRequest request : requests) {
            if (request.getAmount() <= 0) continue;
            long stored = available.getOrDefault(request.getKey(), 0L);
            if (stored < request.getAmount()) return false;
            available.putKey(request.getKey(), stored - request.getAmount());
        }
        return true;
    }

    @Nonnull
    @Override
    public ItemStorage takeItem(@Nonnull ItemRequest[] requests) {
        if (data == null || !isBlockValid()) return new ItemStorage();

        ItemStorage storage = new ItemStorage();
        for (ItemRequest request : requests) {
            long amount = Math.max(0L, request.getAmount());

            for (ItemContainer itemContainer : data.getStoredItemsDirectly()) {
                if (amount == 0) break;
                int containerAmount = Math.max(0, itemContainer.getAmount());
                if (itemContainer.getSampleDirectly().isSimilar(request.getKey().getItemStack())) {
                    int take = (int) Math.min(amount, containerAmount);
                    if (take > 0) {
                        itemContainer.removeAmount(take);
                        DataStorage.setStoredAmount(data.getId(), itemContainer.getId(), itemContainer.getAmount());

                        storage.addItem(request.getKey(), take);
                        amount -= take;
                    }
                }
            }
        }
        return storage;
    }

    @Override
    @Nonnull
    public ItemHashMap<Long> getStorageUnsafe() {
        ItemHashMap<Long> storage = new ItemHashMap<>();
        if (data == null || !isBlockValid()) return storage;
        for (ItemContainer itemContainer : data.getStoredItemsDirectly()) {
            long amount = itemContainer.getAmount();
            if (amount <= 0) continue;
            ItemKey key = new ItemKey(itemContainer.getSampleDirectly());
            storage.putKey(key, storage.getOrDefault(key, 0L) + amount);
        }

        return storage;
    }

    @Override
    public int getTier(@Nonnull ItemKey itemStack) {
        if (data == null || !isBlockValid()) return -1;

        for (ItemContainer itemContainer : data.getStoredItemsDirectly()) {
            if (itemStack.getItemStack().getType()
                    == itemContainer.getSampleDirectly().getType()) {
                return 3000;
            }
        }

        return 0;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DrawerStorage that)) return false;
        return Objects.equals(data.getId(), that.data.getId());
    }

    @Override
    public int hashCode() {
        if (data == null) return 0;
        return data.getId();
    }
}
