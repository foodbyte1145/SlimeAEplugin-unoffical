package me.ddggdd135.slimeae.api.items;

import it.unimi.dsi.fastutil.objects.ObjectIntImmutablePair;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemHashSet;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemStackCache;
import me.ddggdd135.slimeae.api.ConcurrentHashSet;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.utils.ItemUtils;
import org.bukkit.inventory.ItemStack;

public class StorageCollection implements IStorage {
    private final Set<IStorage> storages;
    private final Map<ItemKey, IStorage> takeCache;
    private final Map<ItemKey, IStorage> pushCache;
    private final ItemHashSet notIncluded;

    private volatile ItemHashMap<Long> cachedStorage = null;
    private volatile Map<ItemKey, List<IStorage>> itemToStorageIndex = null;
    private volatile long lastCacheTime = 0;
    private static final long STORAGE_CACHE_INTERVAL = 200;
    private final AtomicLong changeVersion = new AtomicLong();
    private volatile long cachedVersion = -1;

    // 终端 GUI 用的 O(1) 内容指纹：缓存重建时全量计算，adjustCache 时增量维护。
    // 避免 MEAllInOneTerminal.buildSignature 每次点击都 O(n) 遍历全网存储。
    private volatile long fpAmountSum = 0;
    private volatile int fpTypeHash = 0;
    private volatile int fpKeyCount = 0;

    public StorageCollection(@Nonnull IStorage... storages) {
        this.storages = new ConcurrentHashSet<>();
        this.takeCache = new ConcurrentHashMap<>();
        this.pushCache = new ConcurrentHashMap<>();
        this.notIncluded = new ItemHashSet();
        for (IStorage storage : storages) {
            addStorage(storage);
        }
    }

    public Set<IStorage> getStorages() {
        return storages;
    }

    public void addStorage(@Nullable IStorage storage) {
        if (storage == null) return;
        if (storage instanceof StorageCollection storageCollection) {
            storages.addAll(storageCollection.getStorages());
            invalidateStorageCache();
            return;
        }
        storages.add(storage);
        notIncluded.clear();
        invalidateStorageCache();
    }

    public boolean removeStorage(@Nonnull IStorage storage) {
        if (storage instanceof StorageCollection storageCollection) {
            boolean result = false;
            for (IStorage iStorage : storageCollection.getStorages()) {
                result |= removeStorage(iStorage);
            }

            return result;
        }
        takeCache.values().removeIf(v -> v == storage);
        pushCache.values().removeIf(v -> v == storage);

        boolean removed = storages.remove(storage);
        if (removed) invalidateStorageCache();
        return removed;
    }

    public void pushItem(@Nonnull ItemStackCache itemStackCache) {
        ItemStack itemStack = itemStackCache.getItemStack();
        ItemKey key = itemStackCache.getItemKey();

        if (notIncluded.contains(key)) notIncluded.remove(key);

        int amountBefore = itemStack.getAmount();
        IStorage pushStorage = pushCache.get(key);
        if (pushStorage != null) {
            pushStorage.pushItem(itemStackCache);
            int pushed = amountBefore - itemStack.getAmount();
            if (pushed > 0) adjustCache(key, pushed);
        }

        if (itemStack.getType().isAir() || itemStack.getAmount() == 0) return;

        List<IStorage> tmp = new ArrayList<>(storages);
        List<ObjectIntImmutablePair<IStorage>> sorted = new ArrayList<>(tmp.size());

        // 计算每个 storage 的 tier 并缓存结果
        for (IStorage storage : tmp) {
            int totalTier = storage.getTier(key);
            if (totalTier < 0) continue;
            sorted.add(new ObjectIntImmutablePair<>(storage, totalTier));
        }

        // 根据缓存的 tier 排序
        sorted.sort(Comparator.<ObjectIntImmutablePair<IStorage>>comparingInt(ObjectIntImmutablePair::rightInt)
                .reversed());

        for (ObjectIntImmutablePair<IStorage> storage : sorted) {
            int beforeAmount = itemStack.getAmount();
            storage.left().pushItem(itemStackCache);
            int pushed = beforeAmount - itemStack.getAmount();
            if (pushed > 0) {
                pushCache.put(key, storage.left());
                adjustCache(key, pushed);
            }
            if (itemStack.getType().isAir() || itemStack.getAmount() == 0) return;
        }
    }

    public void pushItem(@Nonnull ItemInfo itemInfo) {
        ItemKey key = itemInfo.getItemKey();

        if (notIncluded.contains(key)) notIncluded.remove(key);

        long amountBefore = itemInfo.getAmount();
        IStorage pushStorage = pushCache.get(key);
        if (pushStorage != null) {
            pushStorage.pushItem(itemInfo);
            long pushed = amountBefore - itemInfo.getAmount();
            if (pushed > 0) adjustCache(key, pushed);
        }

        if (itemInfo.isEmpty()) return;

        List<IStorage> tmp = new ArrayList<>(storages);
        List<ObjectIntImmutablePair<IStorage>> sorted = new ArrayList<>(tmp.size());

        // 计算每个 storage 的 tier 并缓存结果
        for (IStorage storage : tmp) {
            int totalTier = storage.getTier(key);
            if (totalTier < 0) continue;
            sorted.add(new ObjectIntImmutablePair<>(storage, totalTier));
        }

        // 根据缓存的 tier 排序
        sorted.sort(Comparator.<ObjectIntImmutablePair<IStorage>>comparingInt(ObjectIntImmutablePair::rightInt)
                .reversed());

        for (ObjectIntImmutablePair<IStorage> storage : sorted) {
            long beforeAmount = itemInfo.getAmount();
            storage.left().pushItem(itemInfo);
            long pushed = beforeAmount - itemInfo.getAmount();
            if (pushed > 0) {
                pushCache.put(key, storage.left());
                adjustCache(key, pushed);
            }
            if (itemInfo.isEmpty()) return;
        }
    }

    public boolean contains(@Nonnull ItemRequest[] requests) {
        ItemHashMap<Long> storage = getStorageUnsafe();
        for (ItemRequest request : requests) {
            if (notIncluded.contains(request.getKey())) return false;
            if (!ItemUtils.contains(storage, request)) {
                notIncluded.add(request.getKey());
                return false;
            }
        }
        return requests.length != 0;
    }

    @Nonnull
    public ItemStorage takeItem(@Nonnull ItemRequest[] requests) {
        ItemStorage found = new ItemStorage();

        long[] remaining = new long[requests.length];
        for (int i = 0; i < requests.length; i++) {
            remaining[i] = requests[i].getAmount();
        }

        Map<IStorage, List<int[]>> cacheGroups = new HashMap<>();
        for (int i = 0; i < requests.length; i++) {
            if (remaining[i] <= 0) continue;
            IStorage cached = takeCache.get(requests[i].getKey());
            if (cached == null) continue;
            cacheGroups.computeIfAbsent(cached, k -> new ArrayList<>()).add(new int[] {i});
        }
        for (Map.Entry<IStorage, List<int[]>> group : cacheGroups.entrySet()) {
            List<int[]> idxList = group.getValue();
            ItemRequest[] subReqs = new ItemRequest[idxList.size()];
            for (int j = 0; j < idxList.size(); j++) {
                int idx = idxList.get(j)[0];
                subReqs[j] = new ItemRequest(requests[idx].getKey(), remaining[idx]);
            }
            ItemStorage result = group.getKey().takeItem(subReqs);
            ItemHashMap<Long> resultMap = result.getStorageUnsafe();
            for (int j = 0; j < idxList.size(); j++) {
                int idx = idxList.get(j)[0];
                long takenAmount = resultMap.getOrDefault(requests[idx].getKey(), 0L);
                if (takenAmount > 0) {
                    found.addItem(requests[idx].getKey(), takenAmount);
                    remaining[idx] -= takenAmount;
                }
            }
        }

        boolean allSatisfied = true;
        for (long r : remaining) {
            if (r > 0) {
                allSatisfied = false;
                break;
            }
        }

        if (!allSatisfied) {
            Map<ItemKey, List<IStorage>> index = itemToStorageIndex;
            Set<IStorage> relevantStorages = null;
            if (index != null) {
                relevantStorages = new LinkedHashSet<>();
                for (int i = 0; i < requests.length; i++) {
                    if (remaining[i] <= 0) continue;
                    List<IStorage> candidates = index.get(requests[i].getKey());
                    if (candidates != null) relevantStorages.addAll(candidates);
                }
            }
            Iterable<IStorage> toScan = relevantStorages != null ? relevantStorages : storages;
            for (IStorage storage : toScan) {
                List<ItemRequest> subRequests = new ArrayList<>();
                int[] indices = new int[requests.length];
                int subCount = 0;
                for (int i = 0; i < requests.length; i++) {
                    if (remaining[i] > 0) {
                        indices[subCount] = i;
                        subRequests.add(new ItemRequest(requests[i].getKey(), remaining[i]));
                        subCount++;
                    }
                }
                if (subRequests.isEmpty()) break;

                ItemStorage result = storage.takeItem(subRequests.toArray(new ItemRequest[0]));
                ItemHashMap<Long> resultStorage = result.getStorageUnsafe();

                for (int j = 0; j < subCount; j++) {
                    int idx = indices[j];
                    Long takenAmount = resultStorage.getKey(requests[idx].getKey());
                    if (takenAmount != null && takenAmount > 0) {
                        found.addItem(requests[idx].getKey(), takenAmount);
                        remaining[idx] -= takenAmount;
                        takeCache.put(requests[idx].getKey(), storage);
                    }
                }

                allSatisfied = true;
                for (long r : remaining) {
                    if (r > 0) {
                        allSatisfied = false;
                        break;
                    }
                }
                if (allSatisfied) break;
            }

            if (!allSatisfied && relevantStorages != null) {
                for (IStorage storage : storages) {
                    if (relevantStorages.contains(storage)) continue;
                    List<ItemRequest> subRequests = new ArrayList<>();
                    int[] indices = new int[requests.length];
                    int subCount = 0;
                    for (int i = 0; i < requests.length; i++) {
                        if (remaining[i] > 0) {
                            indices[subCount] = i;
                            subRequests.add(new ItemRequest(requests[i].getKey(), remaining[i]));
                            subCount++;
                        }
                    }
                    if (subRequests.isEmpty()) break;

                    ItemStorage result = storage.takeItem(subRequests.toArray(new ItemRequest[0]));
                    ItemHashMap<Long> resultStorage = result.getStorageUnsafe();

                    for (int j = 0; j < subCount; j++) {
                        int idx = indices[j];
                        Long takenAmount = resultStorage.getKey(requests[idx].getKey());
                        if (takenAmount != null && takenAmount > 0) {
                            found.addItem(requests[idx].getKey(), takenAmount);
                            remaining[idx] -= takenAmount;
                            takeCache.put(requests[idx].getKey(), storage);
                        }
                    }

                    allSatisfied = true;
                    for (long r : remaining) {
                        if (r > 0) {
                            allSatisfied = false;
                            break;
                        }
                    }
                    if (allSatisfied) break;
                }
            }
        }

        for (int i = 0; i < requests.length; i++) {
            if (remaining[i] > 0) {
                notIncluded.add(requests[i].getKey());
            } else {
                notIncluded.remove(requests[i].getKey());
            }
        }

        ItemHashMap<Long> foundStorage = found.getStorageUnsafe();
        for (ItemKey key : foundStorage.sourceKeySet()) {
            Long takenAmount = foundStorage.getKey(key);
            if (takenAmount != null && takenAmount > 0) {
                adjustCache(key, -takenAmount);
            }
        }

        return found;
    }

    public void invalidateStorageCache() {
        changeVersion.incrementAndGet();
    }

    /**
     * 供终端 GUI 签名使用的 O(1) 内容指纹（物品种类数 + 数量总和 + 类型哈希聚合）。
     * 会先确保缓存为最新（内部 push/take 经 adjustCache 增量维护，外部变更经 200ms 缓存重建全量重算）。
     */
    @Nonnull
    public String getContentFingerprint() {
        synchronized (cacheLock) {
            getStorageUnsafe();
            return fpKeyCount + "|" + fpAmountSum + "|" + fpTypeHash;
        }
    }

    private static int typeHashOf(@Nonnull ItemStack item) {
        org.bukkit.Material type = item.getType();
        return type == null ? 0 : type.hashCode();
    }

    /**
     * 缓存重建时全量重算指纹（此时本来就要遍历，无额外 O(n) 成本）。
     * 聚合顺序无关（求和），与 adjustCache 的增量维护保持一致，避免签名抖动。
     */
    private void recomputeFingerprint(@Nonnull ItemHashMap<Long> storage) {
        long amountSum = 0;
        int typeHash = 0;
        int count = 0;
        for (Map.Entry<ItemStack, Long> entry : storage.entrySet()) {
            amountSum += entry.getValue();
            typeHash += typeHashOf(entry.getKey());
            count++;
        }
        fpKeyCount = count;
        fpAmountSum = amountSum;
        fpTypeHash = typeHash;
    }

    private final Object cacheLock = new Object();

    private void adjustCache(@Nonnull ItemKey key, long delta) {
        synchronized (cacheLock) {
            ItemHashMap<Long> cached = cachedStorage;
            if (cached == null || cached instanceof CreativeItemMap) return;
            if (cachedVersion != changeVersion.get()) return;
            Long current = cached.getKey(key);
            long oldValue = current != null ? current : 0L;
            long newValue = oldValue + delta;
            if (newValue <= 0) {
                cached.removeKey(key);
            } else {
                cached.putKey(key, newValue);
            }
            // 增量维护指纹（顺序无关求和，与 recomputeFingerprint 一致）
            fpAmountSum += delta;
            if (oldValue <= 0 && newValue > 0) {
                fpKeyCount++;
                fpTypeHash += typeHashOf(key.getItemStack());
            } else if (oldValue > 0 && newValue <= 0) {
                fpKeyCount--;
                fpTypeHash -= typeHashOf(key.getItemStack());
            }
        }
    }

    public void clearNotIncluded() {
        notIncluded.clear();
    }

    public void clearTakeAndPushCache() {
        takeCache.clear();
        pushCache.clear();
    }

    /**
     * 仅返回已构建且版本一致的缓存，不触发全量重建。
     * 供 NetworksExpansion 的异步事件线程读取 AE 存储视图，避免跨线程重建缓存与操作底层 ItemStack。
     */
    @Nullable public ItemHashMap<Long> getStorageUnsafeIfCached() {
        ItemHashMap<Long> cached = cachedStorage;
        if (cached != null && cachedVersion == changeVersion.get()) {
            return cached;
        }
        return null;
    }

    @Override
    public @Nonnull ItemHashMap<Long> getStorageUnsafe() {
        long currentVersion = changeVersion.get();
        ItemHashMap<Long> cached = cachedStorage;
        if (cached != null && cachedVersion == currentVersion) {
            long now = System.currentTimeMillis();
            if ((now - lastCacheTime) < STORAGE_CACHE_INTERVAL) {
                return cached;
            }
        }

        synchronized (cacheLock) {
            currentVersion = changeVersion.get();
            cached = cachedStorage;
            if (cached != null && cachedVersion == currentVersion) {
                long now = System.currentTimeMillis();
                if ((now - lastCacheTime) < STORAGE_CACHE_INTERVAL) {
                    return cached;
                }
            }
            return rebuildStorageCacheLocked(currentVersion);
        }
    }

    @Nonnull
    private ItemHashMap<Long> rebuildStorageCacheLocked(long currentVersion) {
        List<IStorage> snapshot = new ArrayList<>(storages);
        List<ItemHashMap<Long>> maps = new ArrayList<>(snapshot.size());
        for (IStorage storage : snapshot) {
            ItemHashMap<Long> tmp = storage.getStorageUnsafe();
            if (tmp instanceof CreativeItemMap) {
                itemToStorageIndex = null;
                recomputeFingerprint(tmp);
                cachedStorage = tmp;
                lastCacheTime = System.currentTimeMillis();
                cachedVersion = currentVersion;
                return tmp;
            }
            maps.add(tmp);
        }

        ItemHashMap<Long> result = new ItemHashMap<>();
        Map<ItemKey, List<IStorage>> newIndex = new HashMap<>();
        for (int i = 0; i < snapshot.size(); i++) {
            IStorage storage = snapshot.get(i);
            ItemHashMap<Long> tmp = maps.get(i);
            for (ItemKey itemKey : tmp.sourceKeySet()) {
                Long currentValue = tmp.getKey(itemKey);
                if (currentValue == null) {
                    continue;
                }
                newIndex.computeIfAbsent(itemKey, k -> new ArrayList<>()).add(storage);
                Long existingValue = result.getKey(itemKey);
                if (existingValue != null) {
                    result.putKey(itemKey, existingValue + currentValue);
                } else {
                    result.putKey(itemKey, currentValue);
                }
            }
        }
        recomputeFingerprint(result);
        itemToStorageIndex = newIndex;
        cachedStorage = result;
        lastCacheTime = System.currentTimeMillis();
        cachedVersion = currentVersion;
        return result;
    }

    @Override
    public int getTier(@Nonnull ItemKey itemStack) {
        int tier = Integer.MIN_VALUE;
        for (IStorage storage : storages) {
            tier = Math.max(tier, storage.getTier(itemStack));
        }

        return tier;
    }
}
