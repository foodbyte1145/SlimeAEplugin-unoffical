package me.ddggdd135.slimeae.api.items;

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.utils.ColorService;
import de.tr7zw.changeme.nbtapi.NBT;
import de.tr7zw.changeme.nbtapi.NBTType;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.MEStorageCellFilterData;
import me.ddggdd135.slimeae.api.database.v3.V3StorageCellController;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.api.MEStorageCellStorageData;
import me.ddggdd135.slimeae.api.annotation.Unsafe;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.ShulkerBoxUtils;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

public class MEStorageCellCache implements IStorage {
    private static final int CACHE_LIMIT = 16384;
    /** 当前已发布到网络快照中的元件，不允许被内存上限淘汰。 */
    private static final ActiveCells activeCells = new ActiveCells();
    private static final Map<UUID, MEStorageCellCache> cache =
            BoundedCache.create(CACHE_LIMIT, MEStorageCellCache::isProtected);
    private static final Set<UUID> warnedCells = Collections.newSetFromMap(BoundedCache.create(4096));
    // 最多两次并行读取，避免占满默认三连接读池；队列饱和时由设备下次 tick 再试。
    private static final ColdLoadAdmission loads = new ColdLoadAdmission(2);
    private static final Map<UUID, Long> failedLoads =
            BoundedCache.create(4096);
    private static final Map<UUID, List<Runnable>> readyCallbacks = BoundedCache.create(4096);
    private static final long LOAD_RETRY_BACKOFF_MS = 1000L;
    /** tpl_id 解析失败的熔断器：连续失败后停止自动重试，仅定期半开探测。 */
    private static final int TEMPLATE_FAILURE_THRESHOLD = 3;
    private static final long CIRCUIT_PROBE_INTERVAL_MS = TimeUnit.MINUTES.toMillis(5);
    private static final ColdLoadCircuitBreaker templateCircuitBreaker =
            new ColdLoadCircuitBreaker(TEMPLATE_FAILURE_THRESHOLD, CIRCUIT_PROBE_INTERVAL_MS);
    private static volatile MEStorageCellCache creativeInstance;
    private static volatile boolean readinessTaskStarted;
    /** 超出 CUSTOM 模板上限时显示在元件 lore 最上行的修复提示。 */
    public static final String OVERSIZE_LORE =
            "&c该元件存储数据过大，请联系管理手持该元件运行/ae clean customdata以修复！";
    private static final String OVERSIZE_LORE_PLAIN = ColorService.stripColor(OVERSIZE_LORE);
    private final ReentrantReadWriteLock rwLock;
    private final MEStorageCellStorageData storageData;
    private final MEStorageCellFilterData filterData;

    /** 仅兼容已就绪的元件。冷盘应通过 preloadAsync 等待库存和过滤器一同发布。 */
    @Deprecated
    public MEStorageCellCache(ItemStack itemStack) {
        MEStorageCellCache current = preloadAsync(itemStack);
        if (current == null) throw new IllegalStateException("Storage cell is not ready");
        storageData = current.storageData;
        filterData = current.filterData;
        rwLock = current.rwLock;
    }

    public MEStorageCellCache(
            @Nonnull MEStorageCellStorageData storageData, @Nonnull MEStorageCellFilterData filterData) {
        rwLock = new ReentrantReadWriteLock();
        this.storageData = storageData;
        this.filterData = filterData;
        if (storageData.getUuid() != null) {
            cache.putIfAbsent(storageData.getUuid(), this);
        }
    }

    @Nonnull
    public MEStorageCellStorageData getStorageData() {
        return storageData;
    }

    @Nullable public static MEStorageCellCache getMEStorageCellCache(@Nonnull ItemStack itemStack) {
        return preloadAsync(itemStack);
    }

    /** 兼容已有调用方，冷盘始终交给后台。 */
    public static boolean preload(@Nonnull ItemStack stack) {
        return MEItemStorageCell.preloadStorage(stack);
    }

    /** 完成后重新读取槽位，不把旧菜单中的物品交给后台线程。 */
    public static boolean preloadAsync(
            @Nonnull ItemStack itemStack, @Nonnull java.util.function.Supplier<ItemStack> mainThreadSupplier,
            @Nonnull Runnable onReady) {
        if (MEItemStorageCell.isCreativeCellItem(itemStack)
                || !MEItemStorageCell.isStorageCell(itemStack)
                || !MEItemStorageCell.isCurrentServer(itemStack)) return true;
        UUID uuid = ensureUuid(itemStack);
        if (uuid == null) return false;
        return requestLoad(itemStack, uuid, () -> {
            ItemStack current = mainThreadSupplier.get();
            if (current != null && uuid.equals(uuidOf(current))) onReady.run();
        }) != null;
    }

    /** 机器入口。只读取缓存或发起后台查询，调用方在后续 tick 复核实物槽位。 */
    @Nullable public static MEStorageCellCache preloadAsync(@Nonnull ItemStack itemStack) {
        if (MEItemStorageCell.isCreativeCellItem(itemStack)) return getCreativeInstance();
        if (!MEItemStorageCell.isStorageCell(itemStack) || !MEItemStorageCell.isCurrentServer(itemStack)) return null;
        UUID uuid = ensureUuid(itemStack);
        return uuid == null ? null : requestLoad(itemStack, uuid, null);
    }

    @Nullable private static MEStorageCellCache requestLoad(
            @Nonnull ItemStack stack, @Nonnull UUID uuid, @Nullable Runnable onReady) {
        MEStorageCellCache existing = cache.get(uuid);
        if (existing != null) return existing;
        long now = System.currentTimeMillis();
        Long failedAt = failedLoads.get(uuid);
        if (failedAt != null && now - failedAt < LOAD_RETRY_BACKOFF_MS) return null;
        var ticket = loads.tryStart(uuid);
        if (ticket == null) return null;
        if (!templateCircuitBreaker.allowAttempt(uuid, now)) {
            loads.finish(ticket);
            return null;
        }
        try {
            long size = MEItemStorageCell.getSize(stack);
            int maxCustom = NetworkInfo.getStorageMaxCustomTemplatesPerCell();
            var plugin = SlimeAEPlugin.getInstance();
            if (size <= 0 || !plugin.isEnabled()) {
                loads.finish(ticket);
                return null;
            }
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                LoadResult result = readCell(uuid, size, maxCustom);
                try {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (!loads.finish(ticket) || !plugin.isEnabled()) return;
                        if (publish(uuid, result) && onReady != null) onReady.run();
                    });
                } catch (RuntimeException e) {
                    loads.finish(ticket);
                    plugin.getLogger().log(Level.WARNING, "Cannot schedule cell publication " + uuid, e);
                }
            });
        } catch (RuntimeException e) {
            loads.finish(ticket);
            failedLoads.put(uuid, now);
            SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "Cannot schedule cell load " + uuid, e);
        }
        return null;
    }

    /** 仅在主线程读取或分配元件标识，查询 UUID 无需加载整盘库存。 */
    @Nullable public static UUID identifyCell(@Nonnull ItemStack stack) {
        if (!MEItemStorageCell.isStorageCell(stack) || !MEItemStorageCell.isCurrentServer(stack)
                || MEItemStorageCell.isCreativeCellItem(stack) || MEItemStorageCell.getSize(stack) <= 0) return null;
        return ensureUuid(stack);
    }

    @Nullable private static UUID ensureUuid(ItemStack stack) {
        UUID uuid = uuidOf(stack);
        if (uuid != null) return uuid;
        if (NBT.get(stack, x -> { return x.hasTag(MEItemStorageCell.UUID_KEY, NBTType.NBTTagIntArray); })) {
            return null;
        }
        UUID created = UUID.randomUUID();
        NBT.modify(stack, x -> { x.setUUID(MEItemStorageCell.UUID_KEY, created); });
        return created;
    }

    private record LoadResult(
            MEStorageCellStorageData storage, MEStorageCellFilterData filter, boolean oversized, Throwable failure) {}

    private static LoadResult readCell(UUID uuid, long size, int maxCustom) {
        try {
            var storage = SlimeAEPlugin.getStorageCellStorageDataController();
            if (maxCustom > 0 && storage.countCustomTemplates(uuid.toString()) > maxCustom) {
                return new LoadResult(null, null, true, null);
            }
            var data = storage.loadDataByUuid(uuid, size);
            var filter = SlimeAEPlugin.getStorageCellFilterDataController().loadDataByUuid(uuid);
            if (!uuid.equals(data.getUuid()) || !uuid.equals(filter.getUuid())) {
                throw new IllegalStateException("Inconsistent cell UUID");
            }
            return new LoadResult(data, filter, false, null);
        } catch (Exception | LinkageError e) {
            return new LoadResult(null, null, false, e);
        }
    }

    private static boolean publish(UUID uuid, LoadResult result) {
        if (!cache.containsKey(uuid)) {
            if (result.oversized() || result.failure() != null) {
                failedLoads.put(uuid, System.currentTimeMillis());
                if (result.oversized()) {
                    if (warnedCells.add(uuid)) {
                        SlimeAEPlugin.getInstance().getLogger().warning("[SlimeAE] 存储元件 " + uuid
                                + " 超过 CUSTOM 模板上限，已跳过加载；请手持元件运行 /ae clean customdata");
                    }
                } else if (isUnresolvableTemplate(result.failure())) {
                    handleTemplateFailure(uuid, result.failure());
                } else {
                    SlimeAEPlugin.getInstance().getLogger().log(
                            Level.WARNING, "Async cold load failed for cell " + uuid + ", will retry", result.failure());
                }
                return false;
            }
            new MEStorageCellCache(result.storage(), result.filter());
        }
        warnedCells.remove(uuid);
        failedLoads.remove(uuid);
        templateCircuitBreaker.recordSuccess(uuid);
        fireReadyCallbacks(uuid);
        return true;
    }

    private static boolean isUnresolvableTemplate(@Nonnull Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof V3StorageCellController.UnresolvableTemplateException) return true;
        }
        return false;
    }

    /** 一次性报告问题存储元件 UUID 与 tpl_id，并在连续失败后打开熔断。仅在主线程调用。 */
    private static void handleTemplateFailure(@Nonnull UUID uuid, @Nonnull Throwable cause) {
        long tplId = -1;
        for (Throwable t = cause; t != null; t = t.getCause()) {
            if (t instanceof V3StorageCellController.UnresolvableTemplateException ex) {
                tplId = ex.getTplId();
                break;
            }
        }
        var outcome = templateCircuitBreaker.recordTemplateFailure(uuid, tplId, System.currentTimeMillis());
        if (!outcome.firstReport() && !outcome.newlyOpened()) return;

        StringBuilder message = new StringBuilder("[SlimeAE] 问题存储元件 UUID=")
                .append(uuid)
                .append("，模板 tpl_id=")
                .append(tplId)
                .append(" 解析失败，已拒绝不完整冷加载（连续失败 ")
                .append(outcome.failures())
                .append(" 次）");
        if (outcome.newlyOpened()) {
            message.append("；已触发熔断，暂停自动重试，每 ")
                    .append(TimeUnit.MILLISECONDS.toMinutes(CIRCUIT_PROBE_INTERVAL_MS))
                    .append(" 分钟探测一次");
        }
        message.append("。请检查 ae_v3_item_templates 中该模板，或使用 /ae repair、手持元件 /ae clean customdata、/ae cleardata ")
                .append(uuid)
                .append(" 修复后重载。");
        SlimeAEPlugin.getInstance().getLogger().log(Level.SEVERE, message.toString());
        if (outcome.firstReport()) notifyAdmins(uuid, tplId);
    }

    private static void notifyAdmins(@Nonnull UUID uuid, long tplId) {
        try {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (player.isOp()
                        || player.hasPermission("slimeae.admin")
                        || player.hasPermission("slimeae.cleardata")) {
                    player.sendMessage(ColorService.component("&c[SlimeAE] 问题存储元件 &e" + uuid
                            + " &c模板 tpl_id=&e" + tplId + " &c解析失败，冷加载已熔断，请查看后台日志"));
                }
            }
        } catch (RuntimeException e) {
            SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "Cannot notify admins about cell " + uuid, e);
        }
    }

    /** 冷加载成功后在主线程回调；元件不再可用或插件停用时自动清理。 */
    public static void whenReady(@Nullable UUID uuid, @Nonnull Runnable callback) {
        if (uuid == null) return;
        if (cache.containsKey(uuid)) {
            callback.run();
            return;
        }
        readyCallbacks.computeIfAbsent(uuid, k -> new ArrayList<>()).add(callback);
        ensureReadinessTask();
    }

    private static void fireReadyCallbacks(@Nullable UUID uuid) {
        if (uuid == null) return;
        List<Runnable> callbacks = readyCallbacks.remove(uuid);
        if (callbacks == null) return;
        for (Runnable callback : callbacks) {
            try {
                callback.run();
            } catch (RuntimeException e) {
                SlimeAEPlugin.getInstance()
                        .getLogger()
                        .log(java.util.logging.Level.WARNING, "Storage ready callback failed", e);
            }
        }
    }

    private static void ensureReadinessTask() {
        if (readinessTaskStarted) return;
        synchronized (MEStorageCellCache.class) {
            if (readinessTaskStarted) return;
            readinessTaskStarted = true;
            Bukkit.getScheduler()
                    .runTaskTimer(
                            SlimeAEPlugin.getInstance(),
                            () -> {
                                if (readyCallbacks.isEmpty()) return;
                                for (UUID uuid : List.copyOf(readyCallbacks.keySet())) {
                                    if (cache.containsKey(uuid)) fireReadyCallbacks(uuid);
                                }
                            },
                            20L,
                            20L);
        }
    }

    @Nullable public static UUID uuidOf(@Nonnull ItemStack itemStack) {
        return NBT.get(itemStack, x -> x.hasTag(MEItemStorageCell.UUID_KEY, NBTType.NBTTagIntArray)
                ? x.getUUID(MEItemStorageCell.UUID_KEY)
                : null);
    }

    /** 该元件是否因 CUSTOM 模板超限被加载护栏拦截。 */
    public static boolean isOversized(@Nonnull ItemStack itemStack) {
        UUID uuid = uuidOf(itemStack);
        return uuid != null && warnedCells.contains(uuid);
    }

    @Nullable public static MEStorageCellCache getMEStorageCellCache(@Nonnull UUID uuid) {
        return cache.getOrDefault(uuid, null);
    }

    /** 活跃或尚有未落盘变更的元件必须保留在缓存中，避免重载成旧值。 */
    public static boolean isProtected(@Nonnull UUID uuid) {
        if (activeCells.contains(uuid)) return true;
        var db = SlimeAEPlugin.getV3DatabaseManager();
        if (db == null) return false;
        var storageController = db.getStorageController();
        if (storageController != null && storageController.hasPendingChanges(uuid)) return true;
        var filterController = db.getFilterController();
        return filterController != null && filterController.hasPendingChanges(uuid);
    }

    /** 网络每次发布或销毁时，只更新它自身持有的活跃元件。 */
    public static void replaceActiveCells(@Nonnull NetworkInfo info, @Nonnull Collection<UUID> uuids) {
        activeCells.replace(info, uuids);
    }

    /** 分帧扫描和手持菜单也可能跨 tick 持有库存实例。 */
    public void retainFor(@Nonnull Object owner) {
        if (getUuid() != null) activeCells.retain(owner, getUuid());
    }

    public static void releaseCells(@Nonnull Object owner) {
        activeCells.replace(owner, Set.of());
    }

    public static void shutdown() {
        loads.reset();
        readyCallbacks.clear();
        readinessTaskStarted = false;
        activeCells.clear();
        failedLoads.clear();
        warnedCells.clear();
        templateCircuitBreaker.resetAll();
        cache.clear();
        creativeInstance = null;
    }

    /** 兼容旧 API。外部使用者维护的引用与插件自身的网络分开记录。 */
    public static void replaceActiveCells(@Nonnull Collection<UUID> uuids) {
        activeCells.replace(activeCells, uuids);
    }

    private static void invalidateLoad(UUID uuid) {
        loads.invalidate(uuid);
        failedLoads.remove(uuid);
        warnedCells.remove(uuid);
        readyCallbacks.remove(uuid);
        templateCircuitBreaker.reset(uuid);
    }

    public static void clearCache(@Nonnull UUID uuid) {
        invalidateLoad(uuid);
        cache.remove(uuid);
    }

    /** 清盘不重查旧库。原地清空，避免已发布的网络和查看菜单仍引用旧对象。 */
    public static void clearForDeletion(@Nonnull UUID uuid) {
        invalidateLoad(uuid);
        MEStorageCellCache cell = cache.get(uuid);
        if (cell != null) cell.clearAll();
    }

    /** 在元件 lore 最上行添加"数据过大"提示（幂等）；返回 true 表示本次实际修改了 lore。 */
    public static boolean applyOversizeLore(@Nonnull ItemStack itemStack) {
        ItemMeta meta = itemStack.getItemMeta();
        if (meta == null) return false;
        List<String> lore = meta.getLore() == null ? new ArrayList<>() : new ArrayList<>(meta.getLore());
        if (!lore.isEmpty() && ColorService.stripColor(lore.get(0)).contains(OVERSIZE_LORE_PLAIN)) return false;
        lore.add(0, ColorService.asLegacyString(OVERSIZE_LORE));
        meta.setLore(lore);
        itemStack.setItemMeta(meta);
        return true;
    }

    /** 移除元件 lore 中的"数据过大"提示（清理后调用）；返回 true 表示本次实际修改了 lore。 */
    public static boolean removeOversizeLore(@Nonnull ItemStack itemStack) {
        ItemMeta meta = itemStack.getItemMeta();
        if (meta == null || !meta.hasLore()) return false;
        List<String> lore = new ArrayList<>(meta.getLore());
        if (lore.removeIf(line -> ColorService.stripColor(line).contains(OVERSIZE_LORE_PLAIN))) {
            meta.setLore(lore.isEmpty() ? null : lore);
            itemStack.setItemMeta(meta);
            return true;
        }
        return false;
    }

    @Nonnull
    public static MEStorageCellCache getCreativeInstance() {
        MEStorageCellCache inst = creativeInstance;
        if (inst != null) return inst;
        synchronized (MEStorageCellCache.class) {
            inst = creativeInstance;
            if (inst != null) return inst;
            MEStorageCellStorageData data = new MEStorageCellStorageData();
            data.setSize(Integer.MAX_VALUE);
            data.setStorages(new CreativeItemMap());
            MEStorageCellFilterData filter = new MEStorageCellFilterData();
            inst = new MEStorageCellCache(data, filter);
            creativeInstance = inst;
            return inst;
        }
    }

    /** 持写锁清空库存、容量与过滤状态，保证清盘后立即可重新写入。 */
    public void clearAll() {
        rwLock.writeLock().lock();
        try {
            if (!(storageData.getStorage() instanceof CreativeItemMap)) {
                storageData.getStorage().clear();
                storageData.setStored(0);
                storageData.setUnresolved(0, 0);
            }
            filterData.getFilters().clear();
            filterData.setFilterItemTypes(new java.util.HashSet<>());
            filterData.setReversed(false);
            filterData.setFuzzy(false);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    public long getSize() {
        return storageData.getSize();
    }

    public long getStored() {
        return storageData.getStored();
    }

    /** 本地缺失而跳过显示的物品种类数（保留在数据库，仍计入 stored）。 */
    public long getUnresolvedKinds() {
        return storageData.getUnresolvedKinds();
    }

    public long getUnresolvedAmount() {
        return storageData.getUnresolvedAmount();
    }

    public record LoreSnapshot(
            long stored,
            long size,
            long unresolvedKinds,
            long unresolvedAmount,
            List<Map.Entry<ItemStack, Long>> entries) {}

    /** 总量和条目取自同一读锁区间。ItemKey 的单件模板只读共享，数量独立复制，锁外再查名称。 */
    public LoreSnapshot snapshotForLore() {
        rwLock.readLock().lock();
        try {
            ItemHashMap<Long> items = storageData.getStorage();
            List<Map.Entry<ItemStack, Long>> entries = new ArrayList<>(items.size());
            for (Map.Entry<ItemKey, Long> entry : items.keyEntrySet()) {
                entries.add(Map.entry(entry.getKey().getItemStack(), entry.getValue()));
            }
            return new LoreSnapshot(
                    getStored(),
                    getSize(),
                    getUnresolvedKinds(),
                    getUnresolvedAmount(),
                    Collections.unmodifiableList(entries));
        } finally {
            rwLock.readLock().unlock();
        }
    }

    private void trim(@Nonnull ItemKey key) {
        ItemHashMap<Long> storages = storageData.getStorage();

        if (storages.containsKey(key) && storages.getKey(key) == 0) {
            storages.removeKey(key);
        }
    }

    @Override
    public void pushItem(@Nonnull ItemStackCache itemStackCache) {
        rwLock.writeLock().lock();
        try {
            ItemStack itemStack = itemStackCache.getItemStack();
            // 模板注册用的原始物品快照（保留完整 NBT），不受下方 setAmount 修改影响
            ItemStack templateSource = itemStack.clone();
            ItemKey key = itemStackCache.getItemKey();
            ItemHashMap<Long> storages = storageData.getStorage();
            long stored = storageData.getStored();
            long size = storageData.getSize();

            if (storages instanceof CreativeItemMap) {
                itemStack.setAmount(0);
                return;
            }

            if (!filterData.matches(key)) return;

            if (SlimefunItem.getById(itemStackCache.getItemKey().getType().getId()) instanceof MEItemStorageCell
                    || (ShulkerBoxUtils.isShulkerBox(itemStack) && !ShulkerBoxUtils.isEmpty(itemStack))) return;

            long amount = storages.getOrDefault(key, 0L);
            long toAdd;
            if (stored + itemStack.getAmount() > size) toAdd = size - stored;
            else toAdd = itemStack.getAmount();
            if (toAdd <= 0) return;
            stored += toAdd;
            storageData.setStored(stored);
            storages.putKey(key, amount + toAdd);
            itemStack.setAmount((int) (itemStack.getAmount() - toAdd));
            trim(key);
            // 传入原始 ItemStack：ItemKey.getItemStack() 可能已被规范化，注册模板时用它保住自定义 NBT。
            SlimeAEPlugin.getStorageCellStorageDataController()
                    .markDirty(
                            storageData,
                            key,
                            templateSource,
                            amount + toAdd,
                            storageData.nextDirtySequence());
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    @Override
    public void pushItem(@Nonnull ItemInfo itemInfo) {
        rwLock.writeLock().lock();
        try {
            ItemKey key = itemInfo.getItemKey();
            ItemHashMap<Long> storages = storageData.getStorage();
            long stored = storageData.getStored();
            long size = storageData.getSize();

            if (storages instanceof CreativeItemMap) {
                itemInfo.setAmount(0);
                return;
            }

            ItemStack itemStack = key.getItemStack();

            if (!filterData.matches(key)) return;

            if (SlimefunItem.getById(key.getType().getId()) instanceof MEItemStorageCell
                    || (ShulkerBoxUtils.isShulkerBox(itemStack) && !ShulkerBoxUtils.isEmpty(itemStack))) return;

            long amount = storages.getOrDefault(key, 0L);
            long toAdd;
            if (stored + itemInfo.getAmount() > size) toAdd = size - stored;
            else toAdd = itemInfo.getAmount();
            if (toAdd <= 0) return;
            stored += toAdd;
            storageData.setStored(stored);
            storages.putKey(key, amount + toAdd);
            itemInfo.setAmount(itemInfo.getAmount() - toAdd);
            trim(key);
            SlimeAEPlugin.getStorageCellStorageDataController()
                    .markDirty(
                            storageData,
                            key,
                            itemStack,
                            amount + toAdd,
                            storageData.nextDirtySequence());
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    @Override
    public boolean contains(@Nonnull ItemRequest[] requests) {
        rwLock.readLock().lock();
        try {
            ItemHashMap<Long> storages = storageData.getStorage();

            if (storages instanceof CreativeItemMap) return true;

            for (ItemRequest request : requests) {
                if (!storages.containsKey(request.getKey())
                        || storages.getOrDefault(request.getKey(), 0L) < request.getAmount()) return false;
            }
            return true;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    @Nonnull
    @Override
    public ItemStorage takeItem(@Nonnull ItemRequest[] requests) {
        rwLock.readLock().lock();
        try {
            ItemHashMap<Long> storages = storageData.getStorage();
            if (storages instanceof CreativeItemMap) {
                return new ItemStorage(ItemUtils.getAmounts(requests));
            }
            boolean anyMatch = false;
            for (ItemRequest request : requests) {
                Long amount = storages.getKey(request.getKey());
                if (amount != null && amount > 0) {
                    anyMatch = true;
                    break;
                }
            }
            if (!anyMatch) return new ItemStorage();
        } finally {
            rwLock.readLock().unlock();
        }

        List<Map.Entry<ItemKey, Long>> dirtyBatch = null;
        ItemStorage itemStacks;

        rwLock.writeLock().lock();
        try {
            ItemHashMap<Long> storages = storageData.getStorage();
            long stored = storageData.getStored();

            if (storages instanceof CreativeItemMap) {
                return new ItemStorage(ItemUtils.getAmounts(requests));
            }

            itemStacks = new ItemStorage();
            dirtyBatch = new ArrayList<>();
            for (ItemRequest request : requests) {
                if (storages.containsKey(request.getKey())) {
                    long amount = storages.getKey(request.getKey());
                    if (amount >= request.getAmount()) {
                        itemStacks.addItem(request.getKey(), request.getAmount());
                        stored -= request.getAmount();
                        storages.putKey(request.getKey(), amount - request.getAmount());
                    } else if (amount > 0) {
                        itemStacks.addItem(request.getKey(), amount);
                        stored -= amount;
                        storages.removeKey(request.getKey());
                    }

                    long remaining = storages.getOrDefault(request.getKey(), 0L);
                    dirtyBatch.add(Map.entry(request.getKey(), remaining));
                    trim(request.getKey());
                }
            }
            storageData.setStored(stored);
            if (!dirtyBatch.isEmpty()) {
                SlimeAEPlugin.getStorageCellStorageDataController()
                        .markDirtyBatch(storageData, dirtyBatch, storageData.nextDirtySequence());
            }
        } finally {
            rwLock.writeLock().unlock();
        }

        return itemStacks;
    }

    @Nonnull
    @Unsafe
    public ItemHashMap<Long> getStorageUnsafe() {
        rwLock.readLock().lock();
        try {
            return storageData.getStorage();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        MEStorageCellCache cellCache = (MEStorageCellCache) o;
        return Objects.equals(storageData, cellCache.storageData);
    }

    @Override
    public int hashCode() {
        return Objects.hash(storageData);
    }

    @Override
    public int getTier(@Nonnull ItemKey key) {
        ItemHashMap<Long> storages = storageData.getStorage();
        if (storages != null && storages.containsKey(key)) return 1000;

        return 0;
    }

    public UUID getUuid() {
        return storageData.getUuid();
    }

    public void setStored(long stored) {
        storageData.setStored(stored);
    }

    @Nonnull
    public MEStorageCellFilterData getFilterData() {
        return filterData;
    }
}
