package me.ddggdd135.slimeae.integrations.networks;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.sefiraat.networks.network.stackcaches.QuantumCache;
import io.github.sefiraat.networks.slimefun.network.NetworkQuantumStorage;
import io.github.sefiraat.networks.utils.StackUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemStackCache;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.interfaces.IVoidStorage;
import me.ddggdd135.slimeae.api.items.ItemInfo;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.utils.QuantumCacheUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

public class QuantumStorage implements IStorage, IVoidStorage {
    private final boolean isReadOnly;
    private final Location location;
    private final String blockId;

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
        this.blockId = blockData == null ? null : blockData.getSfId();
        this.isReadOnly = isReadOnly;
    }

    /** Networks 会在区块重载或菜单操作后替换缓存，不能持有构造时的实例。 */
    @Nullable static SlimefunBlockData readyBlock(Location location) {
        if (!location.isChunkLoaded()) return null;
        SlimefunBlockData data = StorageCacheUtils.getBlock(location);
        if (data == null || data.isPendingRemove() || !data.isDataLoaded()
                || !(SlimefunItem.getById(data.getSfId()) instanceof NetworkQuantumStorage)) return null;
        BlockMenu menu = data.getBlockMenu();
        return menu == null || menu.locked() ? null : data;
    }

    @Nullable private QuantumCache liveCache() {
        SlimefunBlockData data = readyBlock(location);
        if (data == null || (blockId != null && !blockId.equals(data.getSfId()))) return null;
        return NetworkQuantumStorage.getCaches().get(location);
    }

    @Override
    public void pushItem(@Nonnull ItemStackCache itemStackCache) {
        pushAndGetVoided(itemStackCache);
    }

    @Override
    public void pushItem(@Nonnull ItemInfo itemInfo) {
        pushAndGetVoided(itemInfo);
    }

    @Override
    public long pushAndGetVoided(@Nonnull ItemStackCache stack) {
        ItemInfo incoming = new ItemInfo(stack.getItemKey(), stack.getItemStack().getAmount());
        long voided = pushAndGetVoided(incoming);
        stack.getItemStack().setAmount(Math.toIntExact(incoming.getAmount()));
        return voided;
    }

    @Override
    public long pushAndGetVoided(@Nonnull ItemInfo incoming) {
        return deposit(incoming, true);
    }

    @Override
    public void returnItem(@Nonnull ItemInfo incoming) {
        deposit(incoming, false);
    }

    private long deposit(ItemInfo incoming, boolean allowVoid) {
        if (isReadOnly || incoming.isEmpty()) return 0;
        QuantumCache cache = liveCache();
        if (cache == null || NetworkQuantumStorage.isBlacklisted(incoming.getItemKey().getItemStack())) return 0;
        long deposited;
        long voided;
        synchronized (cache) {
            if (cache.getAmountLong() < 0 || cache.getItemStack() == null
                    || !StackUtils.itemsMatch(cache, incoming.getItemKey().getItemStack())) return 0;
            deposited = QuantumCacheUtils.add(cache, incoming.getAmount());
            long remaining = incoming.getAmount() - deposited;
            voided = allowVoid && cache.isVoidExcess() ? remaining : 0;
            incoming.setAmount(remaining - voided);
        }
        if (deposited > 0) sync();
        return voided;
    }

    @Override
    public boolean contains(@Nonnull ItemRequest[] requests) {
        QuantumCache cache = liveCache();
        if (cache == null) return false;
        synchronized (cache) {
            ItemStack stored = cache.getItemStack();
            long available = QuantumCacheUtils.getAmount(cache);
            if (stored == null || stored.getType().isAir() || available == 0) return false;
            for (ItemRequest request : requests) {
                if (request.getAmount() <= 0) continue;
                if (!request.getKey().matches(stored) || available < request.getAmount()) return false;
                available -= request.getAmount();
            }
            return true;
        }
    }

    @Override
    @Nonnull
    public ItemStorage takeItem(@Nonnull ItemRequest[] requests) {
        QuantumCache cache = liveCache();
        if (cache == null) return new ItemStorage();
        ItemStorage taken = withdraw(cache, requests);
        if (!taken.getStorageUnsafe().isEmpty()) sync();
        return taken;
    }

    static ItemStorage withdraw(QuantumCache cache, ItemRequest[] requests) {
        ItemStorage result = new ItemStorage();
        synchronized (cache) {
            ItemStack stored = cache.getItemStack();
            if (stored == null || stored.getType().isAir()) return result;
            long before = QuantumCacheUtils.getAmount(cache);
            long remaining = before;
            for (ItemRequest request : requests) {
                if (remaining == 0) break;
                if (request.getAmount() > 0 && request.getKey().matches(stored)) {
                    remaining -= Math.min(remaining, request.getAmount());
                }
            }
            if (remaining < before) {
                ItemKey key = new ItemKey(stored);
                result.addItem(key, QuantumCacheUtils.take(cache, before - remaining));
            }
        }
        return result;
    }

    @Override
    @Nonnull
    public ItemHashMap<Long> getStorageUnsafe() {
        ItemHashMap<Long> storage = new ItemHashMap<>();
        QuantumCache cache = liveCache();
        if (cache == null) return storage;
        synchronized (cache) {
            long amount = QuantumCacheUtils.getAmount(cache);
            ItemStack item = cache.getItemStack();
            if (amount > 0 && item != null && !item.getType().isAir()) storage.put(item, amount);
        }
        return storage;
    }

    @Override
    public int getTier(@Nonnull ItemKey itemStack) {
        QuantumCache cache = liveCache();
        if (cache == null || cache.getAmountLong() < 0) return -1;
        ItemStack stored = cache.getItemStack();
        if (stored == null || stored.getType().isAir()) return -1;
        return stored.getType() == itemStack.getItemStack().getType() ? 2000 : 0;
    }

    /** 存取已结算，保存失败不能令调用方重复交付。全局巡检会再次核对。 */
    public void sync() {
        sync(location);
    }

    static void sync(Location location) {
        try {
            SlimefunBlockData data = readyBlock(location);
            if (data == null) return;
            QuantumCache cache = NetworkQuantumStorage.getCaches().get(location);
            if (cache == null) return;
            synchronized (cache) {
                if (cache.getAmountLong() < 0 || QuantumSyncState.matches(data, cache)) return;
                if (StorageCacheUtils.getBlock(location) == data && NetworkQuantumStorage.getCaches().get(location) == cache) {
                    NetworkQuantumStorage.syncBlock(location, cache);
                }
            }
        } catch (RuntimeException | LinkageError e) {
            SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "同步量子存储失败 " + location, e);
        }
    }
}
