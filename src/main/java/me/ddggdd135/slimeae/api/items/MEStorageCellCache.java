package me.ddggdd135.slimeae.api.items;

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemStackCache;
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
    private static final Set<UUID> activeCells = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, MEStorageCellCache> cache =
            me.ddggdd135.slimeae.core.slimefun.BoundedCache.create(CACHE_LIMIT, MEStorageCellCache::isProtected);
    private static final Set<UUID> warnedCells = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> loadingCells = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, Long> failedLoads = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> asyncFailures = new ConcurrentHashMap<>();
    private static final Map<UUID, List<Runnable>> readyCallbacks = new ConcurrentHashMap<>();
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
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();
    private final MEStorageCellStorageData storageData;
    private final MEStorageCellFilterData filterData;

    public MEStorageCellCache(ItemStack itemStack) {
        storageData = MEStorageCellStorageData.getMEStorageCellStorageData(itemStack);
        filterData = MEStorageCellFilterData.getMEStorageCellFilterData(itemStack);
        cache.putIfAbsent(storageData.getUuid(), this);
    }

    public MEStorageCellCache(
            @Nonnull MEStorageCellStorageData storageData, @Nonnull MEStorageCellFilterData filterData) {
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
        if (!MEItemStorageCell.isCurrentServer(itemStack)) {
            return null;
        }

        UUID uuid;
        if (!NBT.get(itemStack, x -> {
            return x.hasTag(MEItemStorageCell.UUID_KEY, NBTType.NBTTagIntArray);
        })) {
            uuid = UUID.randomUUID();
            UUID finalUuid = uuid;
            NBT.modify(itemStack, x -> {
                x.setUUID(MEItemStorageCell.UUID_KEY, finalUuid);
            });
        } else {
            uuid = NBT.get(itemStack, x -> {
                return x.getUUID(MEItemStorageCell.UUID_KEY);
            });
            if (uuid == null) return null;
            MEStorageCellCache existing = cache.get(uuid);
            if (existing != null) return existing;
            // 熔断中的元件不允许被其他同步路径触发重复冷加载
            if (templateCircuitBreaker.isOpen(uuid)) return null;
        }

        // 加载前护栏：单个元件的 loadData 会逐个 Bukkit 反序列化 CUSTOM 模板，
        // 该过程不可中断；数量异常时会在单 tick 内拖垮主线程（10s watchdog）。
        // 仅在缓存未命中时检查，超限则跳过该元件并告警，避免拖累整个网络。
        int maxCustom = NetworkInfo.getStorageMaxCustomTemplatesPerCell();
        if (maxCustom > 0) {
            try {
                V3StorageCellController controller = SlimeAEPlugin.getStorageCellStorageDataController();
                if (controller != null) {
                    int customCount = controller.countCustomTemplates(uuid.toString());
                    if (customCount > maxCustom) {
                        if (warnedCells.add(uuid)) {
                            SlimeAEPlugin.getInstance()
                                    .getLogger()
                                    .warning("[SlimeAE] 存储元件 " + uuid + " 含 " + customCount
                                            + " 种 CUSTOM 模板，超过上限 " + maxCustom
                                            + "，已跳过加载以防止主线程卡死；请清理该元件异常数据后重启。");
                        }
                        return null;
                    }
                }
            } catch (Throwable ignored) {
                // 预检失败不应阻断正常加载
            }
        }

        // 库存与过滤必须全部加载成功，才允许发布缓存并参与网络快照。
        me.ddggdd135.slimeae.api.MEStorageCellStorageData storageData =
                me.ddggdd135.slimeae.api.MEStorageCellStorageData.getMEStorageCellStorageData(itemStack);
        if (storageData == null) return null;
        me.ddggdd135.slimeae.api.MEStorageCellFilterData filterData =
                me.ddggdd135.slimeae.api.MEStorageCellFilterData.getMEStorageCellFilterData(itemStack);
        if (filterData == null || !storageData.getUuid().equals(filterData.getUuid())) return null;

        MEStorageCellCache created = new MEStorageCellCache(storageData, filterData);
        MEStorageCellCache canonical = cache.get(created.getUuid());
        return canonical != null ? canonical : created;
    }

    /**
     * 冷加载探针：返回 false 表示当前不能发布该元件的网络快照，调用方应在后续 tick 复核。
     * 对瞬时失败施加短暂退避，避免每 tick 重复查询数据库，同时保留自动重试能力。
     */
    public static boolean preload(@Nonnull ItemStack itemStack) {
        UUID cachedUuid = uuidOf(itemStack);
        if (cachedUuid != null && cache.containsKey(cachedUuid)) {
            templateCircuitBreaker.recordSuccess(cachedUuid);
            fireReadyCallbacks(cachedUuid);
            return true;
        }
        UUID uuid = cachedUuid;
        if (uuid == null) return getMEStorageCellCache(itemStack) != null;
        if (!templateCircuitBreaker.allowAttempt(uuid, System.currentTimeMillis())) return false;
        Long failedAt = failedLoads.get(uuid);
        if (failedAt != null && System.currentTimeMillis() - failedAt < LOAD_RETRY_BACKOFF_MS) return false;
        try {
            MEStorageCellCache loaded = getMEStorageCellCache(itemStack);
            if (loaded == null) {
                failedLoads.put(uuid, System.currentTimeMillis());
                return false;
            }
            failedLoads.remove(uuid);
            templateCircuitBreaker.recordSuccess(uuid);
            fireReadyCallbacks(uuid);
            return true;
        } catch (RuntimeException e) {
            if (isUnresolvableTemplate(e)) {
                handleTemplateFailure(uuid, e);
                return false;
            }
            failedLoads.put(uuid, System.currentTimeMillis());
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .log(java.util.logging.Level.WARNING, "Cold load failed for cell " + uuid + ", will retry", e);
            return false;
        }
    }

    /**
     * 后台冷加载：主线程负责全部 ItemStack/NBT 读取，异步线程只按 UUID 做数据库查询与模板反序列化，
     * 完成后回主线程发布缓存并触发 onReady。返回 false 表示尚未就绪，调用方应保留刷新标记等待回调。
     */
    public static boolean preloadAsync(
            @Nonnull ItemStack itemStack, @Nonnull java.util.function.Supplier<ItemStack> mainThreadSupplier,
            @Nonnull Runnable onReady) {
        // 创造元件与普通终端同步预载规则保持一致，不能进入数据库冷加载流程。
        if (MEItemStorageCell.isCreativeCellItem(itemStack)
                || !MEItemStorageCell.isStorageCell(itemStack)
                || !MEItemStorageCell.isCurrentServer(itemStack)) return true;
        UUID uuid = uuidOf(itemStack);
        if (uuid == null) return getMEStorageCellCache(itemStack) != null;
        if (cache.containsKey(uuid)) {
            asyncFailures.remove(uuid);
            templateCircuitBreaker.recordSuccess(uuid);
            return true;
        }
        if (!templateCircuitBreaker.allowAttempt(uuid, System.currentTimeMillis())) return false;
        Long failedAt = failedLoads.get(uuid);
        if (failedAt != null && System.currentTimeMillis() - failedAt < LOAD_RETRY_BACKOFF_MS) return false;
        if (!loadingCells.add(uuid)) return false;
        whenReady(uuid, onReady);
        long size = MEItemStorageCell.getSize(itemStack);
        try {
            Bukkit.getScheduler().runTaskAsynchronously(SlimeAEPlugin.getInstance(), () -> {
                try {
                    var storageController = SlimeAEPlugin.getStorageCellStorageDataController();
                    var filterController = SlimeAEPlugin.getStorageCellFilterDataController();
                    int maxCustom = NetworkInfo.getStorageMaxCustomTemplatesPerCell();
                    if (maxCustom > 0 && storageController.countCustomTemplates(uuid.toString()) > maxCustom) {
                        Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                            loadingCells.remove(uuid);
                            warnedCells.add(uuid);
                            failedLoads.put(uuid, System.currentTimeMillis());
                            SlimeAEPlugin.getInstance()
                                    .getLogger()
                                    .warning("[SlimeAE] 存储元件 " + uuid + " 含超过上限 " + maxCustom
                                            + " 种 CUSTOM 模板，后台冷加载已跳过；请手持元件运行 /ae clean customdata");
                        });
                        return;
                    }
                    me.ddggdd135.slimeae.api.MEStorageCellStorageData storageData =
                            storageController.loadDataByUuid(uuid, size);
                    me.ddggdd135.slimeae.api.MEStorageCellFilterData filterData =
                            filterController.loadDataByUuid(uuid);
                    Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                        loadingCells.remove(uuid);
                        if (!uuid.equals(storageData.getUuid()) || !uuid.equals(filterData.getUuid())) {
                            failedLoads.put(uuid, System.currentTimeMillis());
                            return;
                        }
                        if (!cache.containsKey(uuid)) new MEStorageCellCache(storageData, filterData);
                        failedLoads.remove(uuid);
                        asyncFailures.remove(uuid);
                        templateCircuitBreaker.recordSuccess(uuid);
                        fireReadyCallbacks(uuid);
                    });
                } catch (Throwable e) {
                    if (isUnresolvableTemplate(e)) {
                        // 模板缺失不会随重试自愈：避免主线程同步回退放大刷屏，直接走熔断报告。
                        Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                            loadingCells.remove(uuid);
                            failedLoads.put(uuid, System.currentTimeMillis());
                            handleTemplateFailure(uuid, e);
                        });
                        return;
                    }
                    int failures = asyncFailures.merge(uuid, 1, Integer::sum);
                    Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                        loadingCells.remove(uuid);
                        failedLoads.put(uuid, System.currentTimeMillis());
                        SlimeAEPlugin.getInstance()
                                .getLogger()
                                .log(java.util.logging.Level.WARNING,
                                        "Async cold load failed for cell " + uuid + ", will retry", e);
                        // 连续两次后台失败时回退主线程同步加载，避免特定线程环境导致元件永久不可用。
                        if (failures >= 2) {
                            asyncFailures.remove(uuid);
                            failedLoads.remove(uuid);
                            ItemStack fresh = mainThreadSupplier.get();
                            if (fresh != null) preload(fresh);
                            fireReadyCallbacks(uuid);
                        }
                    });
                }
            });
        } catch (IllegalStateException e) {
            // 关服阶段调度器已停止，退回同步加载以保留行为
            loadingCells.remove(uuid);
            failedLoads.put(uuid, System.currentTimeMillis());
            return preload(itemStack);
        }
        return false;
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
        } catch (Throwable ignored) {
            // 通知失败不应影响熔断状态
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

    private static UUID uuidOf(@Nonnull ItemStack itemStack) {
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

    /** 网络发布新存储快照时同步活跃元件集合，供缓存淘汰器保护。 */
    public static void replaceActiveCells(@Nonnull Collection<UUID> uuids) {
        activeCells.clear();
        activeCells.addAll(uuids);
    }

    /** 清除指定元件的内存缓存、告警记录与熔断状态，供管理命令清理数据后即时恢复。 */
    public static void clearCache(@Nonnull UUID uuid) {
        cache.remove(uuid);
        warnedCells.remove(uuid);
        loadingCells.remove(uuid);
        failedLoads.remove(uuid);
        asyncFailures.remove(uuid);
        templateCircuitBreaker.reset(uuid);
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

    public record LoreSnapshot(long stored, long size, List<Map.Entry<ItemStack, Long>> entries) {}

    /** 总量和条目取自同一读锁区间。ItemKey 的单件模板只读共享，数量独立复制，锁外再查名称。 */
    public LoreSnapshot snapshotForLore() {
        rwLock.readLock().lock();
        try {
            ItemHashMap<Long> items = storageData.getStorage();
            List<Map.Entry<ItemStack, Long>> entries = new ArrayList<>(items.size());
            for (Map.Entry<ItemKey, Long> entry : items.keyEntrySet()) {
                entries.add(Map.entry(entry.getKey().getItemStack(), entry.getValue()));
            }
            return new LoreSnapshot(getStored(), getSize(), Collections.unmodifiableList(entries));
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
