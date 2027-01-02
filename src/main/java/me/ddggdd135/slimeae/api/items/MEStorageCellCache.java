package me.ddggdd135.slimeae.api.items;

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.utils.ColorService;
import de.tr7zw.changeme.nbtapi.NBT;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.MEStorageCellFilterData;
import me.ddggdd135.slimeae.api.database.v3.V3StorageCellController;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.api.MEStorageCellStorageData;
import me.ddggdd135.slimeae.api.annotation.Unsafe;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import me.ddggdd135.slimeae.core.slimefun.terminals.METerminal;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.ShulkerBoxUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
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
    // 最多两次并行读取，避免占满默认三连接读池。逐批释放名额，不跨批占用连接。
    private static final ColdLoadAdmission loads = new ColdLoadAdmission(2);
    private static final long LOAD_BATCH_NANOS = TimeUnit.MILLISECONDS.toNanos(8);
    private static final Map<UUID, List<Runnable>> readyCallbacks = BoundedCache.create(4096);
    private static final long LOAD_RETRY_BACKOFF_MS = 1000L;
    /** tpl_id 解析失败的熔断器：连续失败后停止自动重试，仅定期半开探测。 */
    private static final int TEMPLATE_FAILURE_THRESHOLD = 3;
    private static final long CIRCUIT_PROBE_INTERVAL_MS = TimeUnit.MINUTES.toMillis(5);
    private static final ColdLoadCircuitBreaker templateCircuitBreaker =
            new ColdLoadCircuitBreaker(TEMPLATE_FAILURE_THRESHOLD, CIRCUIT_PROBE_INTERVAL_MS);
    private static final ColdLoadDiagnostics diagnostics =
            new ColdLoadDiagnostics(loads, templateCircuitBreaker, LOAD_RETRY_BACKOFF_MS);
    private static volatile MEStorageCellCache creativeInstance;
    private static volatile boolean readinessTaskStarted;
    /** 兼容旧版本已经写入元件的超限提示。 */
    public static final String OVERSIZE_LORE =
            "&c该元件存储数据过大，请联系管理手持该元件运行/ae clean customdata以修复！";
    private static final String OVERSIZE_LORE_PLAIN = ColorService.stripColor(OVERSIZE_LORE);
    private static final String FAILURE_LORE = "&c元件状态异常，请联系管理。";
    private static final Component FAILURE_HEADER = ColorService.component(FAILURE_LORE);
    private static final String FAILURE_PLAIN = ColorService.stripColor(FAILURE_LORE);
    /** 后台预计算的 Lore 展示数据：仅含前 8 项，主线程读取为 O(1)。 */
    public record LorePreview(
            long stored, long size, long unresolvedKinds, long unresolvedAmount,
            int totalKinds, List<Map.Entry<ItemStack, Long>> top) {}

    private static final Comparator<Map.Entry<ItemKey, Long>> LORE_SORT = (a, b) -> METerminal.ALPHABETICAL_SORT.compare(
            Map.entry(a.getKey().getItemStack(), a.getValue()),
            Map.entry(b.getKey().getItemStack(), b.getValue()));

    private final ReentrantReadWriteLock rwLock;
    private final MEStorageCellStorageData storageData;
    private final MEStorageCellFilterData filterData;
    private volatile LorePreview lorePreview;
    private final AtomicLong loreRevision = new AtomicLong();
    private final AtomicBoolean loreTaskScheduled = new AtomicBoolean();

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

    /** 主线程只读 O(1) 预览；冷加载完成时已由后台计算好。 */
    @Nullable public LorePreview lorePreview() {
        return lorePreview;
    }

    /** 供驱动器检测后台预览是否已更新，以便刷新 Lore。 */
    public long loreRevision() {
        return loreRevision.get();
    }

    private void setLorePreview(@Nonnull LorePreview preview) {
        lorePreview = preview;
        loreRevision.set(1);
    }

    /** 库存变更后标记预览过期并在后台重算，连续变更合并为一次异步计算。 */
    private void markLoreDirty() {
        long version = loreRevision.incrementAndGet();
        if (!loreTaskScheduled.compareAndSet(false, true)) return;
        try {
            Bukkit.getScheduler().runTaskAsynchronously(SlimeAEPlugin.getInstance(), () -> {
                try {
                    LorePreview computed;
                    rwLock.readLock().lock();
                    try {
                        computed = computeLorePreview(storageData.getStorage(), storageData.getStored(),
                                storageData.getSize(), storageData.getUnresolvedKinds(),
                                storageData.getUnresolvedAmount());
                    } finally {
                        rwLock.readLock().unlock();
                    }
                    if (loreRevision.get() == version) lorePreview = computed;
                } catch (RuntimeException | LinkageError ignored) {
                    // 插件停用或单测无 Bukkit 环境时忽略，由下一次修改重试。
                } finally {
                    loreTaskScheduled.set(false);
                    if (loreRevision.get() != version) markLoreDirty();
                }
            });
        } catch (RuntimeException | LinkageError e) {
            loreTaskScheduled.set(false);
        }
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
        if (!loads.canEnqueue(uuid) || diagnostics.inBackoff(uuid, now)) return null;
        var plugin = SlimeAEPlugin.getInstance();
        if (!plugin.isEnabled() || !templateCircuitBreaker.allowAttempt(uuid, now)) return null;
        var ticket = new ColdLoadAdmission.Ticket(uuid, NetworkInfo.getStorageLoadBatchSize(), onReady);
        try {
            ticket.size = MEItemStorageCell.getSize(stack);
            if (ticket.size <= 0) {
                reportFailure(uuid, ticket, "元件类型无法识别或容量无效，容量=" + ticket.size, null);
                return null;
            }
        } catch (RuntimeException | LinkageError e) {
            reportFailure(uuid, ticket, ticket.stage, e);
            return null;
        }
        if (loads.enqueue(ticket)) dispatchReads(plugin);
        return null;
    }

    /** 主线程只入队和发布。尚未完成的元件从后台重新排队，无需每批回主线程。 */
    private static void dispatchReads(SlimeAEPlugin plugin) {
        while (plugin.isEnabled()) {
            var ticket = loads.poll();
            if (ticket == null) return;
            try {
                Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> runBatch(plugin, ticket));
            } catch (RuntimeException | LinkageError e) {
                schedulePublication(plugin, ticket, new LoadResult(null, null, "提交异步读取", e, null));
            }
        }
    }

    private static void runBatch(SlimeAEPlugin plugin, ColdLoadAdmission.Ticket ticket) {
        try {
            if (loads.current(ticket.cell) != ticket || !plugin.isEnabled()) {
                loads.finish(ticket);
            } else {
                LoadResult result;
                ticket.readingSince = System.nanoTime();
                try {
                    result = readBatch(ticket);
                } finally {
                    ticket.readingSince = 0;
                }
                if (result == null) loads.pause(ticket);
                else schedulePublication(plugin, ticket, result);
            }
        } catch (Error fatal) {
            // 未预期的 JVM 错误仍向调度器传播，不让一张作废票据永久占用名额。
            loads.finish(ticket);
            throw fatal;
        } finally {
            dispatchReads(plugin);
        }
    }

    private static void schedulePublication(SlimeAEPlugin plugin, ColdLoadAdmission.Ticket ticket, LoadResult result) {
        ticket.stage = "等待主线程发布";
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                boolean valid = loads.finish(ticket);
                try {
                    if (valid && plugin.isEnabled() && publish(ticket.cell, ticket, result) && ticket.onReady != null) {
                        ticket.onReady.run();
                    }
                } finally {
                    dispatchReads(plugin);
                }
            });
        } catch (RuntimeException | LinkageError e) {
            // 关闭时调度器可能已停止。后台只释放票据，绝不直接发布。
            if (loads.finish(ticket)) {
                if (result.failure() != null && result.failure() != e) e.addSuppressed(result.failure());
                plugin.getLogger().log(Level.WARNING, "无法调度元件发布 UUID=" + ticket.cell, e);
            }
        }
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
        // 已有但无法解析的标识不能当作新盘，否则原库存将与实物脱离。
        if (NBT.get(stack, x -> { return x.hasTag(MEItemStorageCell.UUID_KEY); })) {
            return null;
        }
        UUID created = UUID.randomUUID();
        NBT.modify(stack, x -> { x.setUUID(MEItemStorageCell.UUID_KEY, created); });
        return created;
    }

    /** 兼容旧的库存和过滤器构造入口，两者必须与异步读取使用相同的标识判定。 */
    @Nonnull public static UUID requireUuid(@Nonnull ItemStack stack) {
        UUID uuid = ensureUuid(stack);
        if (uuid == null) throw new IllegalArgumentException("Invalid storage cell UUID");
        return uuid;
    }

    private record LoadResult(
            MEStorageCellStorageData storage, MEStorageCellFilterData filter, String failedStage, Throwable failure,
            @Nullable LorePreview preview) {}

    /** 返回 null 表示仍有待处理行，完整库存与过滤器在同一次主线程回调中发布。 */
    @Nullable private static LoadResult readBatch(ColdLoadAdmission.Ticket ticket) {
        UUID uuid = ticket.cell;
        try {
            if (ticket.load == null) {
                // 先校验小得多的过滤器，避免它损坏时每次重试都重新解码整个大盘。
                ticket.stage = "读取过滤器";
                ticket.filter = SlimeAEPlugin.getStorageCellFilterDataController().loadDataByUuid(uuid);
                if (!uuid.equals(ticket.filter.getUuid())) throw new IllegalStateException("Inconsistent filter UUID");
                ticket.stage = "读取库存快照";
                ticket.load = SlimeAEPlugin.getStorageCellStorageDataController().beginLoad(uuid, ticket.size);
            }
            ticket.stage = "分批解析模板";
            if (!ticket.load.advance(ticket.batchSize, LOAD_BATCH_NANOS)) return null;
            var data = ticket.load.result();
            ticket.stage = "校验元件 UUID";
            if (!uuid.equals(data.getUuid())) throw new IllegalStateException("Inconsistent cell UUID");
            LorePreview preview = null;
            try {
                preview = computeLorePreview(
                        data.getStorage(), data.getStored(), data.getSize(),
                        data.getUnresolvedKinds(), data.getUnresolvedAmount());
            } catch (RuntimeException | LinkageError ignored) {
                // Lore 预览只影响展示，不得因名称解析异常阻塞元件上线。
            }
            return new LoadResult(data, ticket.filter, null, null, preview);
        } catch (Exception | LinkageError | AssertionError | StackOverflowError e) {
            // 正常读取不为统计再扫描一次库存，也不让诊断失败掩盖原始异常。
            if (e instanceof V3StorageCellController.UnresolvableTemplateException) {
                try {
                    ticket.customCount = SlimeAEPlugin.getStorageCellStorageDataController()
                            .countCustomTemplates(uuid.toString());
                } catch (RuntimeException | LinkageError | AssertionError | StackOverflowError countError) {
                    if (countError != e) e.addSuppressed(countError);
                }
            }
            return new LoadResult(null, null, ticket.stage, e, null);
        }
    }

    /** 后台计算 Lore 前 8 项，避免主线程为展示复制和排序整盘物品。 */
    static LorePreview computeLorePreview(ItemHashMap<Long> items, long stored, long size,
                                          long unresolvedKinds, long unresolvedAmount) {
        return computeLorePreview(items, stored, size, unresolvedKinds, unresolvedAmount, LORE_SORT);
    }

    static LorePreview computeLorePreview(ItemHashMap<Long> items, long stored, long size,
                                          long unresolvedKinds, long unresolvedAmount,
                                          Comparator<Map.Entry<ItemKey, Long>> order) {
        List<Map.Entry<ItemKey, Long>> top = MEItemStorageCell.firstEight(
                new ArrayList<>(items.keyEntrySet()), order);
        List<Map.Entry<ItemStack, Long>> visible = new ArrayList<>(top.size());
        for (Map.Entry<ItemKey, Long> entry : top) {
            visible.add(Map.entry(entry.getKey().getItemStack(), entry.getValue()));
        }
        return new LorePreview(stored, size, unresolvedKinds, unresolvedAmount, items.size(), visible);
    }

    private static boolean publish(UUID uuid, ColdLoadAdmission.Ticket ticket, LoadResult result) {
        if (!cache.containsKey(uuid)) {
            if (result.failedStage() != null) {
                reportFailure(uuid, ticket, result.failedStage(), result.failure());
                return false;
            }
            MEStorageCellCache cell = new MEStorageCellCache(result.storage(), result.filter());
            if (result.preview() != null) cell.setLorePreview(result.preview());
        }
        diagnostics.clear(uuid);
        templateCircuitBreaker.recordSuccess(uuid);
        fireReadyCallbacks(uuid);
        return true;
    }

    /** 只有有效票据才可记录失败。模板不可解析才触发熔断，普通 SQL 异常仍走短退避。 */
    private static void reportFailure(UUID uuid, ColdLoadAdmission.Ticket ticket, String stage, @Nullable Throwable cause) {
        long now = System.currentTimeMillis();
        ColdLoadCircuitBreaker.FailureOutcome outcome = null;
        String reason = stage;
        for (Throwable t = cause; t != null; t = t.getCause()) {
            if (t instanceof V3StorageCellController.UnresolvableTemplateException ex) {
                reason = ex.getReason();
                outcome = templateCircuitBreaker.recordTemplateFailure(uuid, ex.getTplId(), now);
                break;
            }
            if (t instanceof V3StorageCellController.TemplateReadException ex) {
                stage = "读取模板 tpl_id=" + ex.getTplId();
            }
            reason = stage + " (" + t.getClass().getSimpleName() + ")";
        }
        if (diagnostics.recordFailure(uuid, ticket, reason, now)) {
            SlimeAEPlugin.getInstance().getLogger().log(outcome == null ? Level.WARNING : Level.SEVERE,
                    "元件冷加载失败 UUID=" + uuid + "，本次耗时=" + Math.max(0, now - ticket.startedAt)
                            + "ms，" + diagnostics.describe(uuid, now), cause);
        }
        if (outcome != null && outcome.firstReport()) notifyAdmins(uuid, outcome.tplId());
    }

    /** 只读内存摘要，不触发重试或数据库读取。 */
    public static String describeLoad(@Nullable UUID uuid) {
        return diagnostics.describe(uuid, System.currentTimeMillis());
    }

    public static boolean hasLoadFailure(@Nonnull UUID uuid) {
        return diagnostics.hasFailed(uuid);
    }

    public static boolean isLoadPending(@Nonnull UUID uuid) {
        return loads.current(uuid) != null;
    }

    public static boolean isReadStalled(@Nonnull UUID uuid) {
        return loads.isStalled(uuid, System.nanoTime());
    }

    public static boolean isAwaitingProbe(@Nonnull UUID uuid) {
        return templateCircuitBreaker.isOpen(uuid) && !isLoadPending(uuid);
    }

    public static int loadProgress(@Nonnull UUID uuid) {
        var ticket = loads.current(uuid);
        return ticket == null ? 0 : ticket.processedRows();
    }

    public static void logViewFailure(@Nonnull UUID uuid, long elapsedMillis) {
        if (!diagnostics.shouldReportView(uuid, System.currentTimeMillis())) return;
        SlimeAEPlugin.getInstance().getLogger().warning("/ae viewitems 元件读取"
                + (isAwaitingProbe(uuid) ? "等待熔断探测" : "超时") + " UUID=" + uuid
                + "，等待=" + elapsedMillis + "ms，" + describeLoad(uuid));
    }

    private static void notifyAdmins(@Nonnull UUID uuid, long tplId) {
        try {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (player.isOp()
                        || player.hasPermission("slimeae.admin")
                        || player.hasPermission("slimeae.cleardata")) {
                    player.sendMessage(ColorService.component("&c[SlimeAE] 问题存储元件 &e" + uuid
                            + " &c模板 tpl_id=&e" + tplId + " &c解析失败，已拒绝加载，请查看后台日志"));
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
        return NBT.get(itemStack, x -> { return MEItemStorageCell.readUuid(x, MEItemStorageCell.UUID_KEY); });
    }

    /** 兼容旧调用方。元件不再因 CUSTOM 数量被拒读。 */
    @Deprecated
    public static boolean isOversized(@Nonnull ItemStack itemStack) {
        return false;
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
        diagnostics.clearAll();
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
        diagnostics.clear(uuid);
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

    /** 只处理主线程刚复核的实物。排队期间移除旧版清盘建议，真实故障提示保留到读取成功。 */
    public static boolean syncLoadLore(@Nonnull ItemStack itemStack, boolean ready) {
        if (!ready) {
            UUID uuid = uuidOf(itemStack);
            if (uuid == null) {
                if (!MEItemStorageCell.isStorageCell(itemStack) || !MEItemStorageCell.isCurrentServer(itemStack)
                        || MEItemStorageCell.isCreativeCellItem(itemStack)) return false;
            } else if (!hasLoadFailure(uuid)) {
                return updateFailureHeader(itemStack, HeaderAction.CLEAR_LEGACY);
            }
        }
        return updateFailureHeader(itemStack, ready ? HeaderAction.CLEAR : HeaderAction.SHOW);
    }

    /** 兼容既有调用方，超限和其他读取异常使用同一条提示。 */
    public static boolean applyOversizeLore(@Nonnull ItemStack itemStack) {
        return updateFailureHeader(itemStack, HeaderAction.SHOW);
    }

    public static boolean removeOversizeLore(@Nonnull ItemStack itemStack) {
        return updateFailureHeader(itemStack, HeaderAction.CLEAR);
    }

    /** 旧提示包含清理命令。清理时只替换已有提示，不给正常元件添加警告。 */
    public static boolean replaceLegacyOversizeLore(@Nonnull ItemStack itemStack) {
        return updateFailureHeader(itemStack, HeaderAction.REPLACE_LEGACY);
    }

    private enum HeaderAction { SHOW, REPLACE_LEGACY, CLEAR_LEGACY, CLEAR }

    /** 直接保留其他 Adventure 组件，只替换插件自己的提示，避免反复转换颜色或丢失样式。 */
    private static boolean updateFailureHeader(ItemStack itemStack, HeaderAction action) {
        ItemMeta meta = itemStack.getItemMeta();
        if (meta == null) return false;
        List<Component> lore = meta.lore();
        if (lore == null) lore = List.of();
        // 新旧版本均将状态写在最上方。正常元件和已有正确提示的元件无需复制整份 Lore。
        if (action != HeaderAction.SHOW && (lore.isEmpty() || !isFailureHeader(lore.getFirst()))) return false;
        boolean show = action == HeaderAction.SHOW || action == HeaderAction.REPLACE_LEGACY;
        if (show && !lore.isEmpty() && FAILURE_HEADER.equals(lore.getFirst())
                && (lore.size() == 1 || !isFailureHeader(lore.get(1)))) return false;
        List<Component> updated = new ArrayList<>(lore);
        if (action == HeaderAction.CLEAR_LEGACY) {
            updated.removeIf(line -> OVERSIZE_LORE_PLAIN.equals(PlainTextComponentSerializer.plainText().serialize(line)));
        } else {
            updated.removeIf(MEStorageCellCache::isFailureHeader);
        }
        if (show) updated.addFirst(FAILURE_HEADER);
        if (updated.equals(lore)) return false;
        meta.lore(updated.isEmpty() ? null : updated);
        return itemStack.setItemMeta(meta);
    }

    private static boolean isFailureHeader(Component line) {
        String text = PlainTextComponentSerializer.plainText().serialize(line);
        return text.equals(FAILURE_PLAIN) || text.equals(OVERSIZE_LORE_PLAIN);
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
                storageData.clearItems();
            }
            filterData.getFilters().clear();
            filterData.setFilterItemTypes(new java.util.HashSet<>());
            filterData.setReversed(false);
            filterData.setFuzzy(false);
            lorePreview = null;
            loreRevision.incrementAndGet();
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

            if (stored < 0 || stored >= size) return;
            if (!filterData.matches(key)) return;

            if (SlimefunItem.getById(itemStackCache.getItemKey().getType().getId()) instanceof MEItemStorageCell
                    || (ShulkerBoxUtils.isShulkerBox(itemStack) && !ShulkerBoxUtils.isEmpty(itemStack))) return;

            long amount = storages.getOrDefault(key, 0L);
            long toAdd = Math.min(size - stored, itemStack.getAmount());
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
            markLoreDirty();
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    @Override
    public void pushItem(@Nonnull ItemInfo itemInfo) {
        pushItem(itemInfo, false);
    }

    /** 仅用于本次 IO 从同一元件取出后的余量，原库存可能已不符合后来设置的过滤器。 */
    public void returnItem(@Nonnull ItemInfo itemInfo) {
        pushItem(itemInfo, true);
    }

    private void pushItem(ItemInfo itemInfo, boolean refund) {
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

            if (stored < 0 || stored >= size) return;
            ItemStack itemStack = key.getItemStack();

            if (!refund && !filterData.matches(key)) return;

            if (SlimefunItem.getById(key.getType().getId()) instanceof MEItemStorageCell
                    || (ShulkerBoxUtils.isShulkerBox(itemStack) && !ShulkerBoxUtils.isEmpty(itemStack))) return;

            long amount = storages.getOrDefault(key, 0L);
            long toAdd = Math.min(size - stored, itemInfo.getAmount());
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
            markLoreDirty();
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
                markLoreDirty();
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
