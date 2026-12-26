package me.ddggdd135.slimeae.integrations.networks;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.sefiraat.networks.network.stackcaches.QuantumCache;
import io.github.sefiraat.networks.slimefun.network.NetworkQuantumStorage;
import io.github.sefiraat.networks.utils.StackUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemStackCache;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.ItemInfo;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.utils.QuantumCacheUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

public class QuantumStorage implements IStorage {
    private QuantumCache quantumCache;
    private final boolean isReadOnly;
    private final Location location;
    private final SlimefunBlockData originalBlockData;

    /** 上次同步到 Slimefun blockData 的量子缓存状态，避免每 tick 无条件写盘调度。 */
    private final QuantumSyncState syncState = new QuantumSyncState();

    public QuantumStorage(@Nonnull Block block) {
        this(block, false);
    }

    public QuantumStorage(@Nonnull Block block, boolean isReadOnly) {
        this(block, isReadOnly, StorageCacheUtils.getBlock(block.getLocation()));
    }

    public QuantumStorage(@Nonnull Block block, boolean isReadOnly, SlimefunBlockData blockData) {
        if (!(SlimeAEPlugin.getNetworksIntegration().isLoaded()
                || SlimeAEPlugin.getNetworksExpansionIntegration().isLoaded()))
            throw new RuntimeException("Networks is not loaded");

        this.location = block.getLocation();
        this.originalBlockData = blockData;
        if (blockData != null && SlimefunItem.getById(blockData.getSfId()) instanceof NetworkQuantumStorage) {
            quantumCache = NetworkQuantumStorage.getCaches().get(location);
        }

        this.isReadOnly = isReadOnly;
    }

    private boolean isBlockValid() {
        return originalBlockData != null && !originalBlockData.isPendingRemove()
                && location.isChunkLoaded() && StorageCacheUtils.getBlock(location) == originalBlockData
                && NetworkQuantumStorage.getCaches().get(location) == quantumCache;
    }

    @Override
    public void pushItem(@Nonnull ItemStackCache itemStackCache) {
        if (isReadOnly || quantumCache == null || !isBlockValid()) return;
        ItemStack itemStack = itemStackCache.getItemStack();

        if (quantumCache.getItemStack() == null) {
            return;
        }

        if (NetworkQuantumStorage.isBlacklisted(itemStack)) {
            return;
        }
        if (StackUtils.itemsMatch(quantumCache, itemStack)) {
            long space = Math.max(0L, QuantumCacheUtils.getLimit(quantumCache) - QuantumCacheUtils.getAmount(quantumCache));
            long toAdd = Math.min(itemStack.getAmount(), space);
            if (toAdd > 0) {
                QuantumCacheUtils.setAmount(quantumCache, QuantumCacheUtils.getAmount(quantumCache) + toAdd);
                itemStack.setAmount(itemStack.getAmount() - (int) toAdd);
            }
        }
    }

    @Override
    public void pushItem(@Nonnull ItemInfo itemInfo) {
        if (isReadOnly || quantumCache == null || !isBlockValid()) return;

        ItemKey itemKey = itemInfo.getItemKey();
        ItemStack itemStack = itemKey.getItemStack();

        if (quantumCache.getItemStack() == null) {
            return;
        }

        if (NetworkQuantumStorage.isBlacklisted(itemStack)) {
            return;
        }
        if (StackUtils.itemsMatch(quantumCache, itemStack)) {
            long deposited = QuantumCacheUtils.add(quantumCache, itemInfo.getAmount());
            itemInfo.setAmount(itemInfo.getAmount() - deposited);
        }
    }

    @Override
    public boolean contains(@Nonnull ItemRequest[] requests) {
        if (quantumCache == null || !isBlockValid()) return false;
        long stored = quantumCache.getAmount();
        if (stored <= 0) return false;

        ItemStack storedItem = quantumCache.getItemStack();
        boolean toReturn = true;
        for (ItemRequest request : requests) {
            if (StackUtils.itemsMatch(request.getKey().getItemStack(), storedItem, true, false)) {
                toReturn = toReturn && stored >= request.getAmount();
            }
        }
        return toReturn;
    }

    @Override
    @Nonnull
    public ItemStorage takeItem(@Nonnull ItemRequest[] requests) {
        ItemStorage toReturn = new ItemStorage();
        if (quantumCache == null || quantumCache.getAmount() <= 0 || !isBlockValid()) return toReturn;
        ItemStack storedItem = quantumCache.getItemStack();
        if (storedItem == null || storedItem.getType().isAir()) return toReturn;

        long stored = quantumCache.getAmount();
        for (ItemRequest request : requests) {
            if (!StackUtils.itemsMatch(storedItem, request.getKey().getItemStack())) continue;
            long toTake = Math.min(stored, request.getAmount());
            if (toTake <= 0) continue;
            stored -= toTake;
            toReturn.addItem(new ItemKey(storedItem), toTake);
        }
        QuantumCacheUtils.setAmount(quantumCache, stored);

        return toReturn;
    }

    @Override
    @Nonnull
    public ItemHashMap<Long> getStorageUnsafe() {
        ItemHashMap<Long> storage = new ItemHashMap<>();
        if (quantumCache == null || !isBlockValid()) return storage;
        long amount = quantumCache.getAmount();

        if (amount <= 0) return storage;
        ItemStack itemStack = quantumCache.getItemStack();
        if (itemStack != null && !itemStack.getType().isAir()) storage.put(itemStack, amount);
        return storage;
    }

    @Override
    public int getTier(@Nonnull ItemKey itemStack) {
        if (quantumCache == null || quantumCache.getAmount() < 0 || !isBlockValid()) return -1;
        ItemStack storedItem = quantumCache.getItemStack();
        if (storedItem == null || storedItem.getType().isAir()) return -1;
        if (storedItem.getType() == itemStack.getItemStack().getType()) return 2000;

        return 0;
    }

    /** 仅当 amount / voidExcess / customMaxAmount 变化时写回 Slimefun blockData。 */
    public void sync() {
        if (quantumCache == null || originalBlockData.isPendingRemove()) return;
        BlockMenu blockMenu = originalBlockData.getBlockMenu();
        if (blockMenu == null || blockMenu.locked() || NetworkQuantumStorage.getCaches().get(location) != quantumCache) return;
        long amount = quantumCache.getAmountLong();
        boolean voidExcess = quantumCache.isVoidExcess();
        long customMax =
                quantumCache.supportsCustomMaxAmount() ? quantumCache.getLimitLong() : Long.MIN_VALUE;
        boolean changed = syncState.changed(amount, voidExcess, customMax);
        int tick = org.bukkit.Bukkit.getCurrentTick();
        if (!changed && !syncState.recheckDue(tick)) return;
        if (!isBlockValid() || originalBlockData.getBlockMenu() != blockMenu) return;
        if (changed) NetworkQuantumStorage.syncBlock(location, quantumCache);
        syncState.confirm(tick, amount, voidExcess, customMax);
    }
}
