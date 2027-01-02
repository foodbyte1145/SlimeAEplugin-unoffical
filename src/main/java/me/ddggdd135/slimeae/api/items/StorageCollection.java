package me.ddggdd135.slimeae.api.items;

import it.unimi.dsi.fastutil.objects.ObjectIntImmutablePair;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToLongFunction;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemStackCache;
import me.ddggdd135.slimeae.api.ConcurrentHashSet;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.interfaces.IVoidStorage;
import org.bukkit.inventory.ItemStack;

public class StorageCollection implements IStorage {
    private final Set<IStorage> storages;
    private final Map<ItemKey, IStorage> takeCache;
    private final Map<ItemKey, IStorage> pushCache;
    private final Set<StorageCollection> peers = ConcurrentHashMap.newKeySet();

    private volatile ItemHashMap<Long> cachedStorage = null;
    private volatile Map<ItemKey, List<IStorage>> itemToStorageIndex = null;
    private volatile long lastCacheTime = 0;
    /** 定时重读仅兜底绕过 StorageCollection 直接改底层存储的情况；正常写入均由 changeVersion 即时失效。 */
    private static final long STORAGE_CACHE_INTERVAL = 2000;
    private final AtomicLong changeVersion = new AtomicLong();
    private volatile long cachedVersion = -1;
    private long cachedDigest = Long.MIN_VALUE;

    // 新建的网络快照不能与旧快照复用同一个版本，哪怕键数和总量相同。
    private static final AtomicLong NEXT_REVISION = new AtomicLong();
    private long contentRevision = NEXT_REVISION.incrementAndGet();
    /** 同一份聚合缓存只为后台规划复制一次，调用方只能按键读取，不能修改或枚举底层库存。 */
    private ToLongFunction<ItemKey> planningInventory;

    /** 仅关联同一网络同时发布的视图。没有全局引用，整组会随旧网络一起回收。 */
    public static void linkViews(StorageCollection... views) {
        for (StorageCollection view : views) {
            for (StorageCollection other : views) {
                if (other != view) view.peers.add(other);
            }
        }
    }

    public StorageCollection(@Nonnull IStorage... storages) {
        this.storages = new ConcurrentHashSet<>();
        this.takeCache = new ConcurrentHashMap<>();
        this.pushCache = new ConcurrentHashMap<>();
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
        if (removed) {
            // 取货快速路径也会读取索引，不能继续向已经拔掉的盘发请求。
            itemToStorageIndex = null;
            invalidateStorageCache();
        }
        return removed;
    }

    /** 推送单个存储并返回因满载清空而销毁的数量，避免上层把销毁量计入库存缓存。 */
    private static long pushToStorage(@Nonnull IStorage storage, @Nonnull ItemStackCache itemStackCache) {
        if (storage instanceof IVoidStorage voidStorage) return voidStorage.pushAndGetVoided(itemStackCache);
        storage.pushItem(itemStackCache);
        return 0L;
    }

    private static long pushToStorage(@Nonnull IStorage storage, @Nonnull ItemInfo itemInfo, boolean refund) {
        if (storage instanceof IVoidStorage voidStorage) {
            if (!refund) return voidStorage.pushAndGetVoided(itemInfo);
            voidStorage.returnItem(itemInfo);
            return 0L;
        }
        storage.pushItem(itemInfo);
        return 0L;
    }

    public void pushItem(@Nonnull ItemStackCache itemStackCache) {
        ItemStack itemStack = itemStackCache.getItemStack();
        ItemKey key = itemStackCache.getItemKey();


        int amountBefore = itemStack.getAmount();
        IStorage pushStorage = pushCache.get(key);
        if (pushStorage != null) {
            long voided = pushToStorage(pushStorage, itemStackCache);
            int pushed = amountBefore - itemStack.getAmount() - (int) voided;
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
            long voided = pushToStorage(storage.left(), itemStackCache);
            int pushed = beforeAmount - itemStack.getAmount() - (int) voided;
            if (pushed > 0) {
                pushCache.put(key, storage.left());
                adjustCache(key, pushed);
            }
            if (itemStack.getType().isAir() || itemStack.getAmount() == 0) return;
        }
    }

    @Override
    public void pushItem(@Nonnull ItemInfo itemInfo) {
        pushItem(itemInfo, false);
    }

    public void returnItem(@Nonnull ItemInfo itemInfo) {
        pushItem(itemInfo, true);
    }

    private void pushItem(ItemInfo itemInfo, boolean refund) {
        ItemKey key = itemInfo.getItemKey();

        long amountBefore = itemInfo.getAmount();
        IStorage pushStorage = pushCache.get(key);
        if (pushStorage != null) {
            long voided = pushToStorage(pushStorage, itemInfo, refund);
            long pushed = amountBefore - itemInfo.getAmount() - voided;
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
            long voided = pushToStorage(storage.left(), itemInfo, refund);
            long pushed = beforeAmount - itemInfo.getAmount() - voided;
            if (pushed > 0) {
                pushCache.put(key, storage.left());
                adjustCache(key, pushed);
            }
            if (itemInfo.isEmpty()) return;
        }
    }

    private static ItemRequest[] mergeRequests(ItemRequest[] requests) {
        if (requests.length == 1 && requests[0].getAmount() > 0) return requests;
        // 下层按键返回数量，逐请求回填会把同一份结果计算多次。溢出必须在扣货前失败。
        Map<ItemKey, Long> amounts = new LinkedHashMap<>();
        for (ItemRequest request : requests) {
            if (request.getAmount() > 0) {
                amounts.merge(request.getKey(), request.getAmount(), Math::addExact);
            }
        }
        ItemRequest[] merged = new ItemRequest[amounts.size()];
        int i = 0;
        for (var entry : amounts.entrySet()) merged[i++] = new ItemRequest(entry.getKey(), entry.getValue());
        return merged;
    }

    @Override
    public boolean contains(@Nonnull ItemRequest[] requests) {
        ItemRequest[] merged = mergeRequests(requests);
        if (merged.length == 0) return false;
        ItemHashMap<Long> snapshot = getStorageUnsafe();
        for (ItemRequest request : merged) {
            if (snapshot.getOrDefault(request.getKey(), 0L) < request.getAmount()) return false;
        }
        return true;
    }

    @Override
    @Nonnull
    public ItemStorage takeItem(@Nonnull ItemRequest[] requests) {
        ItemStorage found = new ItemStorage();
        takeInto(requests, found);
        return found;
    }

    /** 将每个底层存储已交付的物品直接放进接收方。后续存储异常时调用方仍可退回已收到的部分。 */
    public void takeInto(@Nonnull ItemRequest[] requests, @Nonnull ItemStorage found) {
        if (!found.getStorageUnsafe().isEmpty()) throw new IllegalArgumentException("接收库存必须为空");
        requests = mergeRequests(requests);
        if (requests.length == 0) return;
        try {
            collectItems(requests, found);
        } catch (RuntimeException | Error e) {
            invalidateStorageCache();
            throw e;
        }
    }

    private void collectItems(ItemRequest[] requests, ItemStorage found) {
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

        ItemHashMap<Long> foundStorage = found.getStorageUnsafe();
        for (ItemKey key : foundStorage.sourceKeySet()) {
            Long takenAmount = foundStorage.getKey(key);
            if (takenAmount != null && takenAmount > 0) {
                adjustCache(key, -takenAmount);
            }
        }

    }

    public void invalidateStorageCache() {
        changeVersion.incrementAndGet();
        invalidatePeers();
    }

    private void invalidatePeers() {
        for (StorageCollection peer : peers) peer.changeVersion.incrementAndGet();
    }

    @Nonnull
    public String getContentFingerprint() {
        synchronized (cacheLock) {
            getStorageUnsafe();
            return Long.toString(contentRevision);
        }
    }

    /** 与迭代顺序无关的内容摘要，用二次项避免「一减一增」互相抵消，替代逐条 ItemStack.isSimilar。 */
    private static long contentDigest(ItemHashMap<Long> map) {
        long digest = map.size();
        for (Map.Entry<ItemKey, Long> entry : map.keyEntrySet()) {
            long k = entry.getKey().hashCode();
            Long value = entry.getValue();
            long v = value == null ? 0L : value;
            digest += (k * 0x9E3779B97F4A7C15L)
                    ^ (v * 0xBF58476D1CE4E5B9L)
                    ^ ((k + v) * (k + v));
        }
        return digest;
    }

    private void updateRevision(ItemHashMap<Long> refreshed) {
        // 过期重读时也要识别总线等直接修改底层存储的情况。摘要变化即视为内容变化，
        // 摘要碰撞最多导致一次多余重排，绝不会漏掉真实变化。
        long digest = contentDigest(refreshed);
        if (cachedStorage == null || digest != cachedDigest) {
            contentRevision = NEXT_REVISION.incrementAndGet();
        }
        cachedDigest = digest;
    }

    private final Object cacheLock = new Object();

    public ToLongFunction<ItemKey> snapshotForPlanning() {
        synchronized (cacheLock) {
            ItemHashMap<Long> current = getStorageUnsafe();
            if (planningInventory == null) {
                if (current instanceof CreativeItemMap) {
                    planningInventory = key -> CreativeItemMap.amount;
                } else {
                    Map<ItemKey, Long> amounts = HashMap.newHashMap(current.size());
                    for (var entry : current.keyEntrySet()) amounts.put(entry.getKey(), entry.getValue());
                    planningInventory = key -> amounts.getOrDefault(key, 0L);
                }
            }
            return planningInventory;
        }
    }

    /** 主线程只复核本次规划涉及的物品。总线可直接改底层容器，不能只看聚合缓存版本。 */
    public Map<ItemKey, Long> readCurrentAmounts(Set<ItemKey> keys) {
        if (keys.isEmpty()) return Map.of();
        Map<ItemKey, Long> amounts = HashMap.newHashMap(keys.size());
        for (IStorage storage : storages) {
            var items = storage.getStorageUnsafe();
            if (items instanceof CreativeItemMap) {
                for (ItemKey key : keys) amounts.put(key, CreativeItemMap.amount);
                break;
            }
            if (items.size() < keys.size()) {
                for (var entry : items.keyEntrySet()) {
                    if (keys.contains(entry.getKey())) amounts.merge(entry.getKey(), entry.getValue(), StorageCollection::visibleTotal);
                }
            } else {
                for (ItemKey key : keys) {
                    Long value = items.getKey(key);
                    if (value != null) amounts.merge(key, value, StorageCollection::visibleTotal);
                }
            }
        }
        ItemHashMap<Long> cached = getStorageUnsafeIfCached();
        if (cached != null) {
            for (ItemKey key : keys) {
                if (!Objects.equals(cached.getOrDefault(key, 0L), amounts.getOrDefault(key, 0L))) {
                    invalidateStorageCache();
                    break;
                }
            }
        }
        return amounts;
    }

    // 多个超大外置存储的总数只在展示和查询时饱和，底层存量仍由各存储分别保管。
    private static long visibleTotal(long current, long additional) {
        return additional > 0 && current > Long.MAX_VALUE - additional ? Long.MAX_VALUE : current + additional;
    }

    private void adjustCache(@Nonnull ItemKey key, long delta) {
        invalidatePeers();
        synchronized (cacheLock) {
            ItemHashMap<Long> cached = cachedStorage;
            if (cached == null || cached instanceof CreativeItemMap) return;
            if (cachedVersion != changeVersion.get()) return;
            Long current = cached.getKey(key);
            long oldValue = current != null ? current : 0L;
            if (oldValue == Long.MAX_VALUE && delta < 0) {
                // 饱和值背后可能仍有余量，扣减后重新聚合。
                invalidateStorageCache();
                return;
            }
            long newValue = visibleTotal(oldValue, delta);
            if (newValue <= 0) {
                cached.removeKey(key);
            } else {
                cached.putKey(key, newValue);
            }
            planningInventory = null;
            contentRevision = NEXT_REVISION.incrementAndGet();
        }
    }

    /** 兼容已有调用方。库存不足不会再按物品键缓存为缺货。 */
    public void clearNotIncluded() {}

    public void clearTakeAndPushCache() {
        takeCache.clear();
        pushCache.clear();
    }

    /**
     * 仅返回已构建且版本一致的缓存，不触发全量重建。
     * 供 NetworksExpansion 的异步事件线程读取 AE 存储视图，避免跨线程重建缓存与操作底层 ItemStack。
     */
    @Nullable public ItemHashMap<Long> getStorageUnsafeIfCached() {
        // 版本由 adjustCache / invalidateStorageCache 在关联视图间同步递增，
        // 内容变化会立即令缓存失效；不需要按时间过期（否则联动事件线程会频繁读到 null 并清空 barrel 列表）。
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
        planningInventory = null;
        List<IStorage> snapshot = new ArrayList<>(storages);
        List<ItemHashMap<Long>> maps = new ArrayList<>(snapshot.size());
        for (IStorage storage : snapshot) {
            ItemHashMap<Long> tmp = storage.getStorageUnsafe();
            if (tmp instanceof CreativeItemMap) {
                itemToStorageIndex = null;
                updateRevision(tmp);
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
                    result.putKey(itemKey, visibleTotal(existingValue, currentValue));
                } else {
                    result.putKey(itemKey, currentValue);
                }
            }
        }
        updateRevision(result);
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
