package me.ddggdd135.slimeae.api.database.v3;

import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemKey;
import org.bukkit.inventory.ItemStack;

/**
 * ItemKey 与模板 tplId 的双向缓存桥。
 *
 * <p>并发约定（原实现的双 Map 非原子写入问题）：
 * <ul>
 *   <li>{@code keyToTplId} / {@code tplIdToKey} 的写入统一在 {@code writeLock} 内成对完成，
 *       保证任一时刻两个方向指向同一映射；</li>
 *   <li>读取只走 ConcurrentHashMap，无锁；</li>
 *   <li>{@code getOrResolve} 在锁内二次检查，保证同一 ItemKey 只向 registry 注册一次；</li>
 *   <li>{@code resolveKey} 对不存在的 tplId 做有上限的负缓存，避免上层反复查库；</li>
 *   <li>两个方向都有容量上限，防止带随机 NBT 的物品导致无界增长。</li>
 * </ul>
 */
public class ItemKeyTplIdBridge {
    private static final int MAX_ENTRIES = 20000;
    private static final int MAX_MISSING = 4096;

    private final ConcurrentHashMap<ItemKey, Long> keyToTplId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ItemKey> tplIdToKey = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Boolean> missingTplIds = new ConcurrentHashMap<>();
    private final Object writeLock = new Object();
    private final ItemTemplateRegistry registry;

    public ItemKeyTplIdBridge(ItemTemplateRegistry registry) {
        this.registry = registry;
    }

    /** 仅查内存缓存，不触发注册/查库；供异步注册队列快速判断使用。 */
    @Nullable public Long getCachedTplId(@Nonnull ItemKey itemKey) {
        return keyToTplId.get(itemKey);
    }

    /** 取 ItemKey 对应的 tplId，不存在则注册。注册在锁内完成，避免并发重复注册。 */
    public long getOrResolve(@Nonnull ItemKey itemKey) {
        Long cached = keyToTplId.get(itemKey);
        if (cached != null) return cached;

        synchronized (writeLock) {
            cached = keyToTplId.get(itemKey);
            if (cached != null) return cached;

            long tplId = registry.getOrRegister(itemKey.getItemStack());
            putBoth(itemKey, tplId);
            return tplId;
        }
    }

    /**
     * 用原始 ItemStack 注册模板的重载。
     *
     * <p>{@link ItemKey#getItemStack()} 在构造时可能已把非 DistinctiveItem 的 Slimefun 物品
     * canonical 化成模板（丢弃实例 NBT）；直接传原始 ItemStack 才能让 registry 正确识别
     * "带额外 NBT" 并走 CUSTOM 完整序列化。
     */
    public long getOrResolve(@Nonnull ItemKey itemKey, @Nonnull ItemStack originalItem) {
        Long cached = keyToTplId.get(itemKey);
        if (cached != null) return cached;

        synchronized (writeLock) {
            cached = keyToTplId.get(itemKey);
            if (cached != null) return cached;

            long tplId = registry.getOrRegister(originalItem);
            putBoth(itemKey, tplId);
            return tplId;
        }
    }

    /** 取 tplId 对应的 ItemKey，不存在则从 registry 解析并回填；负结果有上限缓存。 */
    @Nullable public ItemKey resolveKey(long tplId) {
        ItemKey cached = tplIdToKey.get(tplId);
        if (cached != null) return cached;
        if (missingTplIds.containsKey(tplId)) return null;

        ItemStack itemStack = registry.resolveItem(tplId);
        if (itemStack == null) {
            if (missingTplIds.size() < MAX_MISSING) missingTplIds.put(tplId, Boolean.TRUE);
            return null;
        }

        ItemKey key = new ItemKey(itemStack);
        synchronized (writeLock) {
            ItemKey existing = tplIdToKey.get(tplId);
            if (existing != null) return existing;
            putBoth(key, tplId);
            return key;
        }
    }

    /** 直接调用 resolveKey，其内部已做命中判断，不需要额外的 containsKey。 */
    public void preload(Collection<Long> tplIds) {
        for (Long tplId : tplIds) {
            if (tplId != null) resolveKey(tplId);
        }
    }

    /** registry 重载/重置后清理全部缓存，避免命中已不存在的 tplId。 */
    public void clear() {
        synchronized (writeLock) {
            keyToTplId.clear();
            tplIdToKey.clear();
            missingTplIds.clear();
        }
    }

    public void invalidate(@Nonnull ItemKey itemKey) {
        synchronized (writeLock) {
            Long tplId = keyToTplId.remove(itemKey);
            if (tplId != null) tplIdToKey.remove(tplId, itemKey);
        }
    }

    public void invalidate(long tplId) {
        synchronized (writeLock) {
            ItemKey key = tplIdToKey.remove(tplId);
            if (key != null) keyToTplId.remove(key, tplId);
            missingTplIds.remove(tplId);
        }
    }

    /** 成对写入两个方向；达到容量上限时清空双向缓存（可由 DB 惰性重建）。 */
    private void putBoth(@Nonnull ItemKey key, long tplId) {
        if (keyToTplId.size() >= MAX_ENTRIES || tplIdToKey.size() >= MAX_ENTRIES) {
            keyToTplId.clear();
            tplIdToKey.clear();
        }
        keyToTplId.put(key, tplId);
        tplIdToKey.put(tplId, key);
        missingTplIds.remove(tplId);
    }
}
