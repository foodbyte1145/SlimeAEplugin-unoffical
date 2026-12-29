package me.ddggdd135.slimeae.api.autocraft;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.libs.gugulib.api.AEMenu;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.libs.gugulib.items.AdvancedCustomItemStack;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.utils.ColorService;
import de.tr7zw.changeme.nbtapi.NBT;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.events.AutoCraftingTaskDisposingEvent;
import me.ddggdd135.slimeae.api.events.AutoCraftingTaskStartingEvent;
import me.ddggdd135.slimeae.api.exceptions.NoEnoughMaterialsException;
import me.ddggdd135.slimeae.api.interfaces.*;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.MaterialUtils;
import me.ddggdd135.slimeae.utils.ToastUtils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

public class AutoCraftingTask implements IDisposable {
    private static final int MAX_LORE_LINES = 15;
    private static final String MORE_ITEMS_INDICATOR = "&7... 还有%d项未显示";

    public enum StepProcessResult {
        PROGRESSED,
        WAITING,
        BLOCKED
    }

    public static final String CRAFTING_KEY = "auto_crafting";
    /** 限制后台配方计算并发，防止大量自动触发同时打满 CPU 拖低 TPS。 */
    private static final Semaphore ASYNC_PLAN_PERMITS = new Semaphore(
            Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
    /** 主线程复制整网库存前先申请名额：限制排队中的规划数，避免等待者各自持有整网库存副本。 */
    private static final int MAX_PENDING_PLANS = 64;
    private static final Semaphore PLAN_ADMISSION = new Semaphore(MAX_PENDING_PLANS);

    private record ComputationResult(
            List<CraftStep> steps,
            Map<CraftStep, Set<CraftStep>> stepDependencies,
            boolean newAlgorithm) {}

    private final UUID taskId;
    private final CraftingRecipe recipe;
    private final NetworkInfo info;
    private final long count;
    private final List<CraftStep> craftingSteps;
    private final Map<CraftStep, Set<CraftStep>> stepDependencies;
    private final Set<CraftStep> completedSteps = new HashSet<>();
    private int globalFailTimes;
    private int cancelFailTimes;
    private volatile List<CraftStep> lastActiveSteps = Collections.emptyList();
    private final AEMenu menu;
    private boolean isCancelling = false;
    private ItemStorage storage;
    private volatile TaskState taskState = TaskState.RUNNING;
    private final long createdAt;
    /** 提交（确认启动）该任务的玩家 UUID；自动触发（加速卡/触发器）创建的任务为 null。 */
    private volatile UUID ownerPlayer;
    /** 玩家确认提交任务的时间戳，用于计算完成耗时；0 表示未记录，回退到 createdAt。 */
    private volatile long submittedAt;
    private boolean completionNotified = false;
    private String lastGuiSignature = null;

    public static boolean shouldIncrementGlobalFail(@Nonnull List<StepProcessResult> results) {
        return !results.isEmpty() && results.stream().allMatch(result -> result == StepProcessResult.BLOCKED);
    }

    public AutoCraftingTask(@Nonnull NetworkInfo info, @Nonnull CraftingRecipe recipe, long count) {
        this(info, recipe, count, computeRecipeSteps(info, recipe, count, captureSnapshot(info)));
    }

    /**
     * 异步创建合成任务：配方计算（快照、迭代计算、依赖图）在后台线程执行，
     * AEMenu 构造与网络扣料回到主线程完成。onSuccess/onFailure 均在主线程回调。
     * 调用方必须处于主线程。
     */
    public static void createAsync(
            @Nonnull NetworkInfo info,
            @Nonnull CraftingRecipe recipe,
            long count,
            @Nonnull Consumer<AutoCraftingTask> onSuccess,
            @Nonnull Consumer<Throwable> onFailure) {
        createAsync(info, recipe, count, onSuccess, onFailure, 0);
    }

    private static void createAsync(
            @Nonnull NetworkInfo info,
            @Nonnull CraftingRecipe recipe,
            long count,
            @Nonnull Consumer<AutoCraftingTask> onSuccess,
            @Nonnull Consumer<Throwable> onFailure,
            int attempt) {
        if (!PLAN_ADMISSION.tryAcquire()) {
            onFailure.accept(new IllegalStateException("合成规划队列已满，请稍后重试"));
            return;
        }
        java.util.concurrent.atomic.AtomicBoolean released = new java.util.concurrent.atomic.AtomicBoolean(false);
        Runnable releaseSlot = () -> {
            if (released.compareAndSet(false, true)) PLAN_ADMISSION.release();
        };
        if (info.isDisposed() || !SlimeAEPlugin.getNetworkData().AllNetworkData.contains(info)) {
            releaseSlot.run();
            onFailure.accept(new IllegalStateException("网络状态已变化"));
            return;
        }
        ItemHashMap<Long> snapshot;
        String fingerprint;
        NetworkInfo.PlanningSnapshot plan;
        try {
            snapshot = captureSnapshot(info);
            fingerprint = info.getStorage().getContentFingerprint();
            plan = info.getPlanningSnapshot();
        } catch (Throwable t) {
            releaseSlot.run();
            onFailure.accept(t);
            return;
        }
        try {
            Bukkit.getScheduler().runTaskAsynchronously(SlimeAEPlugin.getInstance(), () -> {
                try {
                    ASYNC_PLAN_PERMITS.acquire();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                        releaseSlot.run();
                        onFailure.accept(e);
                    });
                    return;
                }
                ComputationResult computed;
                try {
                    computed = computeRecipeSteps(info, plan, recipe, count, snapshot);
                } catch (Throwable t) {
                    ASYNC_PLAN_PERMITS.release();
                    Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                        releaseSlot.run();
                        onFailure.accept(t);
                    });
                    return;
                }
                ASYNC_PLAN_PERMITS.release();
                Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                    try {
                        if (info.isDisposed() || !SlimeAEPlugin.getNetworkData().AllNetworkData.contains(info)) {
                            onFailure.accept(new IllegalStateException("网络状态已变化"));
                            return;
                        }
                        // 计算期间存储或配方/设备能力可能变化；任一不一致时最多重算一次
                        info.getStorage().invalidateStorageCache();
                        if ((plan.revision() != info.getRecipeRevision()
                                        || !fingerprint.equals(info.getStorage().getContentFingerprint()))
                                && attempt < 1) {
                            releaseSlot.run();
                            createAsync(info, recipe, count, onSuccess, onFailure, attempt + 1);
                            return;
                        }
                        AutoCraftingTask created = null;
                        try {
                            created = new AutoCraftingTask(info, recipe, count, computed);
                            onSuccess.accept(created);
                        } catch (Throwable t) {
                            // 回调异常时归还预扣原料，避免未注册的任务把物品带走
                            if (created != null) created.dispose();
                            onFailure.accept(t);
                        }
                    } finally {
                        releaseSlot.run();
                    }
                });
            });
        } catch (IllegalStateException e) {
            // 关服阶段调度器已停止，退回同步执行以保留原有行为
            try {
                AutoCraftingTask created = null;
                try {
                    created = new AutoCraftingTask(
                            info, recipe, count, computeRecipeSteps(info, recipe, count, snapshot));
                    onSuccess.accept(created);
                } catch (Throwable t) {
                    if (created != null) created.dispose();
                    onFailure.accept(t);
                }
            } finally {
                releaseSlot.run();
            }
        }
    }

    /** 主线程强制刷新存储缓存并拷贝一份独立快照，避免后台计算与共享缓存竞争。 */
    private static ItemHashMap<Long> captureSnapshot(@Nonnull NetworkInfo info) {
        // 强制使存储缓存失效，确保获取最新数据快照
        // （防止 dispose 归还物品后 F3 缓存仍保存旧数据）
        info.getStorage().invalidateStorageCache();
        info.getStorage().clearNotIncluded();
        return new ItemHashMap<>(info.getStorage().getStorageUnsafe());
    }

    /** 纯计算阶段：只依赖主线程捕获的存储快照与网络配方快照，可在异步线程执行。 */
    private static ComputationResult computeRecipeSteps(
            @Nonnull NetworkInfo info,
            @Nonnull CraftingRecipe recipe,
            long count,
            @Nonnull ItemHashMap<Long> baseSnapshot) {
        return computeRecipeSteps(info, info.getPlanningSnapshot(), recipe, count, baseSnapshot);
    }

    private static ComputationResult computeRecipeSteps(
            @Nonnull NetworkInfo info,
            @Nonnull NetworkInfo.PlanningSnapshot plan,
            @Nonnull CraftingRecipe recipe,
            long count,
            @Nonnull ItemHashMap<Long> baseSnapshot) {
        List<CraftStep> newSteps = null;
        IterativeCraftCalculator successCalculator = null;

        List<CraftStep> usingSteps;

        // === 调试日志 ===
        java.util.logging.Logger debugLog = SlimeAEPlugin.getInstance().getLogger();
        if (SlimeAEPlugin.isDebug()) {
            debugLog.info("[AutoCraft-Debug] === 开始创建合成任务 ===");
            debugLog.info("[AutoCraft-Debug] 配方输出: " + ItemUtils.getItemName(recipe.getOutput()[0]) + " x" + count);
            debugLog.info(
                    "[AutoCraft-Debug] recipe在getRecipes中: " + info.getRecipes().contains(recipe));
            debugLog.info("[AutoCraft-Debug] getRecipes大小: " + info.getRecipes().size());
            for (Map.Entry<ItemKey, Long> de : baseSnapshot.keyEntrySet()) {
                if (de.getValue() > 0) {
                    debugLog.info("[AutoCraft-Debug] 存储内容: "
                            + ItemUtils.getItemName(de.getKey().getItemStack()) + " = " + de.getValue());
                }
            }
        }
        // === 调试日志结束 ===

        try {
            ItemStorage calcStorage = new ItemStorage(baseSnapshot);
            IterativeCraftCalculator calculator = new IterativeCraftCalculator(plan, recipe, count, calcStorage);
            calculator.processAll();
            if (calculator.getState() == IterativeCraftCalculator.State.COMPLETED) {
                newSteps = calculator.getResult();
                if (!checkCraftStepsValid(newSteps, new ItemStorage(baseSnapshot)))
                    throw new IllegalStateException("新版算法出错，退回旧版算法");
                usingSteps = newSteps;
                successCalculator = calculator;
            } else if (calculator.getFailureException() != null) {
                throw calculator.getFailureException();
            } else {
                throw new IllegalStateException("新版算法出错，退回旧版算法");
            }
        } catch (Exception ignored) {
            // 新版算法出错，退回旧版算法
            if (SlimeAEPlugin.isDebug()) {
                debugLog.info("[AutoCraft-Debug] 新版算法异常: " + ignored.getClass().getSimpleName() + " - "
                        + ignored.getMessage());
                if (ignored instanceof NoEnoughMaterialsException nee) {
                    debugLog.info("[AutoCraft-Debug] 新版算法缺失材料:");
                    for (Map.Entry<ItemStack, Long> me :
                            nee.getMissingMaterials().entrySet()) {
                        debugLog.info(
                                "[AutoCraft-Debug]   " + ItemUtils.getItemName(me.getKey()) + " x " + me.getValue());
                    }
                }
                debugLog.info("[AutoCraft-Debug] 回退到旧版算法 match()");
            }
            try {
                usingSteps = match(plan, recipe, count, new ItemStorage(baseSnapshot), new HashSet<>());
                if (SlimeAEPlugin.isDebug()) {
                    debugLog.info("[AutoCraft-Debug] 旧版算法成功，步骤数: " + usingSteps.size());
                }
            } catch (NoEnoughMaterialsException matchEx) {
                if (SlimeAEPlugin.isDebug()) {
                    debugLog.info("[AutoCraft-Debug] 旧版算法也失败了! 缺失材料:");
                    for (Map.Entry<ItemStack, Long> me :
                            matchEx.getMissingMaterials().entrySet()) {
                        debugLog.info(
                                "[AutoCraft-Debug]   " + ItemUtils.getItemName(me.getKey()) + " x " + me.getValue());
                    }
                }
                throw matchEx;
            }
        }

        Map<CraftStep, Set<CraftStep>> deps = Collections.emptyMap();
        if (successCalculator != null) {
            Map<CraftingRecipe, Set<CraftingRecipe>> recipeDeps = successCalculator.getDependencyMap();
            Map<CraftingRecipe, CraftStep> recipeToStep = new HashMap<>();
            for (CraftStep step : usingSteps) {
                recipeToStep.put(step.getRecipe(), step);
            }
            Map<CraftStep, Set<CraftStep>> stepDeps = new HashMap<>();
            for (CraftStep step : usingSteps) {
                Set<CraftingRecipe> recipeDep = recipeDeps.get(step.getRecipe());
                if (recipeDep != null) {
                    Set<CraftStep> stepDep = new HashSet<>();
                    for (CraftingRecipe r : recipeDep) {
                        CraftStep depStep = recipeToStep.get(r);
                        if (depStep != null) {
                            stepDep.add(depStep);
                        }
                    }
                    if (!stepDep.isEmpty()) {
                        stepDeps.put(step, stepDep);
                    }
                }
            }
            deps = stepDeps;
        }

        return new ComputationResult(usingSteps, deps, successCalculator != null);
    }

    /** 计算完成后的主线程构造：创建 GUI 并从网络实际预扣原料。 */
    private AutoCraftingTask(
            @Nonnull NetworkInfo info,
            @Nonnull CraftingRecipe recipe,
            long count,
            @Nonnull ComputationResult computed) {
        this.taskId = UUID.randomUUID();
        this.createdAt = System.currentTimeMillis();
        this.info = info;
        this.recipe = recipe;
        this.count = count;
        this.craftingSteps = computed.steps();
        this.stepDependencies = computed.stepDependencies();

        String TitleInfo = computed.newAlgorithm() ? "&2(新版算法)" : "&7(旧版算法)";
        menu = new AEMenu("&e合成任务" + TitleInfo);
        menu.setSize(54);
        menu.addMenuCloseHandler(player -> dispose());

        this.storage = new ItemStorage();

        try {
            // 所有材料都能拿到
            for (CraftStep step : craftingSteps) {
                for (Map.Entry<ItemKey, Long> entry :
                        step.getRecipe().getInputAmounts().keyEntrySet()) {
                    storage.addItem(entry.getKey(), entry.getValue() * step.getAmount());
                }
            }

            for (int i = 0; i < craftingSteps.size() - 1; i++) {
                CraftStep step = craftingSteps.get(i);
                for (Map.Entry<ItemKey, Long> entry :
                        step.getRecipe().getOutputAmounts().keyEntrySet()) {
                    storage.takeItem(new ItemRequest(entry.getKey(), entry.getValue() * step.getAmount()));
                }
            }

            ItemHashMap<Long> requested = storage.copyStorage();
            storage = info.getStorage().takeItem(ItemUtils.createRequests(requested));

            ItemHashMap<Long> actual = storage.getStorageUnsafe();
            ItemStorage missingStorage = new ItemStorage();
            for (Map.Entry<ItemKey, Long> entry : requested.keyEntrySet()) {
                long need = entry.getValue();
                long got = actual.getOrDefault(entry.getKey(), 0L);
                if (got < need) {
                    missingStorage.addItem(entry.getKey(), need - got);
                }
            }
            if (!missingStorage.getStorageUnsafe().isEmpty()) {
                ItemHashMap<Long> toReturn = new ItemHashMap<>(actual);
                info.getStorage().pushItem(toReturn);
                ItemUtils.trim(toReturn);
                if (!toReturn.isEmpty()) {
                    synchronized (info) {
                        info.getTempStorage().addItem(toReturn, true);
                    }
                }
                storage = new ItemStorage();
                throw new NoEnoughMaterialsException(missingStorage.getStorageUnsafe());
            }
        } catch (RuntimeException | Error e) {
            // 构造期间任何异常都必须把已经从网络取出的原料退还，
            // 否则任务对象未注册、不会走 dispose()，物品会随 GC 永久丢失。
            ItemHashMap<Long> remaining = new ItemHashMap<>(storage.getStorageUnsafe());
            if (!remaining.isEmpty()) {
                StorageCollection currentStorage = info.getStorage();
                currentStorage.clearNotIncluded();
                currentStorage.clearTakeAndPushCache();
                currentStorage.pushItem(remaining);
                ItemUtils.trim(remaining);
                if (!remaining.isEmpty()) {
                    synchronized (info) {
                        info.getTempStorage().addItem(remaining, true);
                    }
                }
                currentStorage.invalidateStorageCache();
            }
            throw e;
        }
    }

    private AutoCraftingTask(
            UUID taskId,
            NetworkInfo info,
            CraftingRecipe recipe,
            long count,
            List<CraftStep> steps,
            Map<CraftStep, Set<CraftStep>> deps,
            Set<CraftStep> completed,
            ItemStorage storage,
            int globalFailTimes,
            int cancelFailTimes,
            boolean isCancelling,
            long createdAt,
            @Nullable UUID ownerPlayer,
            long submittedAt) {
        this.taskId = taskId;
        this.info = info;
        this.recipe = recipe;
        this.count = count;
        this.craftingSteps = steps;
        this.stepDependencies = deps;
        this.completedSteps.addAll(completed);
        this.storage = storage;
        this.globalFailTimes = globalFailTimes;
        this.cancelFailTimes = cancelFailTimes;
        this.isCancelling = isCancelling;
        this.createdAt = createdAt;
        this.ownerPlayer = ownerPlayer;
        this.submittedAt = submittedAt > 0 ? submittedAt : createdAt;
        this.menu = new AEMenu("&e合成任务 &d(恢复)");
        this.menu.setSize(54);
        this.menu.addMenuCloseHandler(player -> dispose());
    }

    public static AutoCraftingTask restore(
            UUID taskId,
            NetworkInfo info,
            CraftingRecipe recipe,
            long count,
            List<CraftStep> steps,
            Map<CraftStep, Set<CraftStep>> deps,
            Set<CraftStep> completed,
            ItemStorage storage,
            int globalFailTimes,
            int cancelFailTimes,
            boolean isCancelling,
            long createdAt,
            @Nullable UUID ownerPlayer,
            long submittedAt) {
        return new AutoCraftingTask(
                taskId,
                info,
                recipe,
                count,
                steps,
                deps,
                completed,
                storage,
                globalFailTimes,
                cancelFailTimes,
                isCancelling,
                createdAt,
                ownerPlayer,
                submittedAt);
    }

    /** @return true 表示已挂起并移交快照，false 表示快照未入队，调用方仍负责任务及原料。 */
    public synchronized boolean suspend() {
        if (taskState != TaskState.RUNNING && taskState != TaskState.CANCELLING) return true;

        // 先结算在制进度，提交期间持锁排除备份。写入失败由队列重试，避免晚到的写入和退款并存。
        settleInProgress();
        if (SlimeAEPlugin.getCraftTaskPersistence() == null
                || !SlimeAEPlugin.getCraftTaskPersistence().saveSuspended(this)) {
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .warning("Suspend persistence failed for craft task " + taskId + "; keeping it running");
            return false;
        }
        taskState = TaskState.SUSPENDED;
        info.removeAutoCraftingTask(this);
        return true;
    }

    /**
     * 已通过 suspend() 移交快照后，仅释放内存对象与菜单，
     * 不删除挂起记录、也不把挂起记录里保存的 task storage 再次退回网络（否则形成复制）。
     */
    public synchronized void discardSuspended() {
        if (taskState == TaskState.DISPOSED) return;
        taskState = TaskState.DISPOSED;
        AutoCraftingTaskDisposingEvent e = new AutoCraftingTaskDisposingEvent(this);
        Bukkit.getPluginManager().callEvent(e);
        info.removeAutoCraftingTask(this);
        Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> menu.getInventory().close());
    }

    /**
     * 优先级调位后的软重启：与 {@link #suspend()} 一样结算在制进度，但保持 RUNNING、
     * 不写挂起存档、不改为 SUSPENDED——仅把任务从队列中摘下，由调用方按新优先级顺序
     * 重新 {@link #start()}。这样流程配方的在制原料/设备与虚拟合成进度都不会丢失。
     */
    public synchronized void restartForPriority() {
        if (taskState != TaskState.RUNNING) return;
        settleInProgress();
        info.removeAutoCraftingTask(this);
        // 菜单签名会随步骤进度变化而重建，无需强制刷新
    }

    /** 结算所有步骤的在制进度：虚拟在途原料退还、流程配方设备的在制原料回收/产物收取。 */
    private void settleInProgress() {
        pass = null;
        for (CraftStep step : craftingSteps) {
            if (step.getVirtualRunning() > 0) {
                ItemHashMap<Long> refund = new ItemHashMap<>();
                for (Map.Entry<ItemKey, Long> entry :
                        step.getRecipe().getInputAmounts().keyEntrySet()) {
                    refund.putKey(entry.getKey(), entry.getValue() * step.getVirtualRunning());
                }
                storage.addItem(refund);
                step.setAmount(step.getAmount() + step.getVirtualRunning());
                step.setVirtualRunning(0);
                step.setVirtualProcess(0);
            }

            if (step.getRecipe().getCraftType().isProcess()) {
                Set<Location> toRemove = new HashSet<>();
                for (Location deviceLoc : step.getRunningDevices()) {
                    if (!deviceLoc.isChunkLoaded()) continue;
                    Block deviceBlock = deviceLoc.getBlock();
                    var blockData = StorageCacheUtils.getBlock(deviceLoc);
                    if (blockData == null) {
                        // 区块已加载但分配器已失联，原料可能已投进外部机器；不得按配方整份退款，否则复制物品。
                        SlimeAEPlugin.getInstance()
                                .getLogger()
                                .warning("Process allocator at " + deviceLoc
                                        + " is gone; input remains in the external machine (no refund)");
                        toRemove.add(deviceLoc);
                        continue;
                    }
                    SlimefunItem sfItem = SlimefunItem.getById(blockData.getSfId());
                    if (!(sfItem instanceof IMERealCraftDevice device)) {
                        // 方块已被替换为非分配器：同样不能据此判定外部原料已收回。
                        SlimeAEPlugin.getInstance()
                                .getLogger()
                                .warning("Process allocator at " + deviceLoc
                                        + " is no longer a crafting device; skipping refund");
                        toRemove.add(deviceLoc);
                        continue;
                    }
                    if (device.isFinished(deviceBlock)) {
                        CraftingRecipe finished = device.getFinishedCraftingRecipe(deviceBlock);
                        if (finished != null && finished.equals(step.getRecipe())) {
                            if (collectFinishedOutput(device, deviceBlock, step.getRecipe())) {
                                toRemove.add(deviceLoc);
                            }
                        }
                    }
                }
                for (Location loc : toRemove) {
                    step.removeRunningDevice(loc);
                }
            }
        }
    }

    @Nonnull
    public CraftingRecipe getRecipe() {
        return recipe;
    }

    @Nonnull
    public NetworkInfo getNetworkInfo() {
        return info;
    }

    public long getCount() {
        return count;
    }

    public UUID getTaskId() {
        return taskId;
    }

    public TaskState getTaskState() {
        return taskState;
    }

    public Map<CraftStep, Set<CraftStep>> getStepDependencies() {
        return stepDependencies;
    }

    public Set<CraftStep> getCompletedSteps() {
        return completedSteps;
    }

    public ItemStorage getStorage() {
        return storage;
    }

    public int getGlobalFailTimes() {
        return globalFailTimes;
    }

    public int getCancelFailTimes() {
        return cancelFailTimes;
    }

    public boolean isCancelling() {
        return isCancelling;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    /** 记录确认提交该合成任务的玩家，并开始计入完成耗时。 */
    public synchronized void setOwnerPlayer(@Nullable UUID ownerPlayer) {
        this.ownerPlayer = ownerPlayer;
        if (ownerPlayer != null) {
            this.submittedAt = System.currentTimeMillis();
        }
    }

    @Nullable public UUID getOwnerPlayer() {
        return ownerPlayer;
    }

    /** 仅用于任务内部失败重建时继承提交者信息（同实例私有字段访问）。 */
    private void copySubmitterFrom(@Nonnull AutoCraftingTask other) {
        this.ownerPlayer = other.ownerPlayer;
        this.submittedAt = other.submittedAt;
    }

    public long getSubmittedAt() {
        return submittedAt > 0 ? submittedAt : createdAt;
    }

    /**
     * 任务正常完成：向提交任务的玩家弹出成就 toast 并播放提示音，然后销毁任务（等价的结算/归还逻辑走 dispose）。
     * 取消、挂起、失败重建等非正常结束路径不会调用此方法。
     */
    public synchronized void complete() {
        if (taskState == TaskState.DISPOSED || taskState == TaskState.SUSPENDED) return;
        if (!completionNotified) {
            completionNotified = true;
            try {
                notifyCompletion();
            } catch (Exception e) {
                SlimeAEPlugin.getInstance()
                        .getLogger()
                        .log(java.util.logging.Level.WARNING, "Failed to notify craft task completion " + taskId, e);
            }
        }
        dispose();
    }

    private void notifyCompletion() {
        UUID uuid = ownerPlayer;
        if (uuid == null) return;
        Player player = Bukkit.getPlayer(uuid);
        if (player == null || !player.isOnline()) return;

        long elapsedSeconds = Math.max(0L, (System.currentTimeMillis() - getSubmittedAt()) / 1000L);
        long hours = elapsedSeconds / 3600L;
        long minutes = (elapsedSeconds % 3600L) / 60L;
        long seconds = elapsedSeconds % 60L;
        String time = String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds);

        ItemStack[] outputs = recipe.getOutput();
        ItemStack icon = outputs.length > 0 && outputs[0] != null ? outputs[0] : new ItemStack(Material.PAPER);
        ToastUtils.sendToast(player, icon, "&a任务已完成！耗时" + time);
        player.playSound(player.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 1.0f, 1.0f);
    }

    @Nonnull
    public List<CraftStep> getCraftingSteps() {
        return craftingSteps;
    }

    private static boolean checkCraftStepsValid(List<CraftStep> steps, ItemStorage storage) {
        for (CraftStep step : steps) {
            for (Map.Entry<ItemKey, Long> input :
                    step.getRecipe().getInputAmounts().keyEntrySet()) {
                long amount = input.getValue() * step.getAmount();
                if (amount > storage.getStorageUnsafe().getOrDefault(input.getKey(), 0L)) return false;
                storage.takeItem(new ItemRequest(input.getKey(), amount));
            }
            for (Map.Entry<ItemKey, Long> output :
                    step.getRecipe().getOutputAmounts().keyEntrySet()) {
                storage.addItem(output.getKey(), output.getValue() * step.getAmount());
            }
        }
        return true;
    }

    private static List<CraftStep> match(
            @Nonnull NetworkInfo.PlanningSnapshot plan,
            CraftingRecipe recipe,
            long count,
            ItemStorage storage,
            @Nonnull Set<CraftingRecipe> craftingPath) {
        if (!craftingPath.add(recipe)) {
            throw new IllegalStateException("检测到循环依赖的合成配方");
        }

        try {
            if (!plan.recipes().contains(recipe)) {
                // 配方不可用，记录所有所需材料作为缺失
                ItemStorage missing = new ItemStorage();
                ItemHashMap<Long> in = recipe.getInputAmounts();
                for (ItemKey key : in.sourceKeySet()) {
                    long amount = storage.getStorageUnsafe().getOrDefault(key, 0L);
                    long need = in.getKey(key) * count;
                    if (amount < need) {
                        missing.addItem(key, need - amount);
                    }
                }
                // 如果所有材料够用但配方不可用，仍然报告所有输入为缺失
                if (missing.getStorageUnsafe().isEmpty()) {
                    for (ItemKey key : in.sourceKeySet()) {
                        missing.addItem(key, in.getKey(key) * count);
                    }
                }
                throw new NoEnoughMaterialsException(missing.getStorageUnsafe());
            }

            List<CraftStep> result = new ArrayList<>();
            ItemStorage missing = new ItemStorage();
            ItemHashMap<Long> in = recipe.getInputAmounts();

            // 遍历所需材料
            for (ItemKey key : in.sourceKeySet()) {
                long amount = storage.getStorageUnsafe().getOrDefault(key, 0L);
                long need = in.getKey(key) * count;

                if (amount >= need) {
                    storage.takeItem(new ItemRequest(key, need));
                } else {
                    long remainingNeed = need - amount;
                    if (amount > 0) {
                        storage.takeItem(new ItemRequest(key, amount));
                    }

                    // 尝试合成缺少的材料
                    CraftingRecipe craftingRecipe = plan.byOutput().get(key);
                    if (craftingRecipe == null) {
                        missing.addItem(key, remainingNeed);
                        continue;
                    }

                    ItemHashMap<Long> output = craftingRecipe.getOutputAmounts();
                    ItemHashMap<Long> input = craftingRecipe.getInputAmounts();

                    // 计算需要合成多少次
                    long out = output.getOrDefault(key, 0L) - input.getOrDefault(key, 0L);
                    if (out <= 0) {
                        // 配方对该物品没有净产出（输出即输入或净消耗），无法用它补齐缺口，
                        // 否则 countToCraft 会变成负数或 Infinity(Long.MAX_VALUE) 导致复制/异常
                        missing.addItem(key, remainingNeed);
                        continue;
                    }
                    long countToCraft = (long) Math.ceil(remainingNeed / (double) out);
                    if (countToCraft <= 0) {
                        missing.addItem(key, remainingNeed);
                        continue;
                    }

                    try {
                        result.addAll(match(plan, craftingRecipe, countToCraft, storage, craftingPath));
                        for (Map.Entry<ItemKey, Long> o : output.keyEntrySet()) {
                            storage.addItem(o.getKey(), o.getValue() * countToCraft);
                        }
                        storage.takeItem(new ItemRequest(key, remainingNeed));
                    } catch (NoEnoughMaterialsException e) {
                        // 合并子合成缺少的材料
                        for (Map.Entry<ItemKey, Long> entry :
                                e.getMissingMaterials().keyEntrySet()) {
                            missing.addItem(entry.getKey(), entry.getValue());
                        }
                    }
                }
            }

            // 如果有缺少的材料就抛出异常
            if (!missing.getStorageUnsafe().isEmpty()) {
                throw new NoEnoughMaterialsException(missing.getStorageUnsafe());
            }

            result.add(new CraftStep(recipe, count));
            return result;
        } finally {
            // 无论是否成功,都要从路径中移除当前配方
            craftingPath.remove(recipe);
        }
    }

    public synchronized boolean hasNext() {
        if (pass != null) return true;
        if (craftingSteps.isEmpty()) return false;
        for (CraftStep step : craftingSteps) {
            if (!step.isCompleted()) return true;
        }
        return false;
    }

    @Nonnull
    public List<CraftStep> getActiveSteps() {
        return lastActiveSteps;
    }

    /** 仅保留主线程游标。每个切片结束时扣料、启动、收取均已结算，持久化仍只保存步骤和库存。 */
    private static final class CraftPass {
        final List<CraftStep> ready;
        final List<StepProcessResult> results = new ArrayList<>();
        DeviceCursor devices;

        CraftPass(List<CraftStep> ready) {
            this.ready = ready;
        }
    }

    private static final class DeviceCursor {
        final Iterator<Location> running;
        final long revision;
        int holder;
        int device;
        boolean hasReal;
        boolean progressed;
        boolean waiting;

        DeviceCursor(CraftStep step, long revision) {
            this.running = step.getRunningDevices().iterator();
            this.revision = revision;
        }
    }

    private CraftPass pass;

    public synchronized void moveNext(int maxDevices) {
        moveNextUntil(maxDevices, Long.MAX_VALUE);
    }

    /** 只在整轮完成后统计阻塞次数，预算耗尽不能触发失败重试。 */
    public synchronized boolean moveNextUntil(int maxDevices, long deadline) {
        if (taskState == TaskState.DISPOSED || taskState == TaskState.SUSPENDED) return true;
        if (isCancelling) {
            pass = null;
            handleCancellation();
            if (!menu.getInventory().getViewers().isEmpty()) refreshGUI(54);
            return true;
        }
        if (pass == null) {
            int parallelism = 1;
            if (!stepDependencies.isEmpty() && NetworkInfo.isParallelEnabled()) {
                parallelism = resolveParallelism(
                        info.getParallelProcessorCount(),
                        NetworkInfo.getMaxParallelism(),
                        info.hasInfiniteParallelProcessor());
            }
            List<CraftStep> ready = getReadySteps(parallelism);
            if (ready.isEmpty()) {
                cleanupCompletedSteps();
                return true;
            }
            lastActiveSteps = List.copyOf(ready);
            pass = new CraftPass(ready);
        }

        while (pass.results.size() < pass.ready.size()) {
            if (System.nanoTime() >= deadline) return false;
            CraftStep step = pass.ready.get(pass.results.size());
            if (step.getRecipe().getCraftType().isProcess()) {
                if (pass.devices == null || pass.devices.revision != info.getRecipeRevision()) {
                    // 配方快照变化后按当前在制设备重新定位，已完成的步骤不再重复分配虚拟速度。
                    pass.devices = new DeviceCursor(step, info.getRecipeRevision());
                }
                if (!advanceDevices(step, pass.devices, maxDevices, deadline)) return false;
            }
            pass.results.add(processStep(step, maxDevices, pass.devices));
            pass.devices = null;
        }
        List<StepProcessResult> results = pass.results;
        pass = null;

        if (results.contains(StepProcessResult.PROGRESSED)) {
            globalFailTimes = 0;
        } else if (shouldIncrementGlobalFail(results)) {
            globalFailTimes++;
        }

        cleanupCompletedSteps();

        if (globalFailTimes >= 32) {
            dispose();
            AutoCraftingTask failed = this;
            // 异步重建，避免 tick 线程同步执行配方计算
            createAsync(
                    info,
                    recipe,
                    count,
                    retry -> {
                        // 失败自动重建的新任务继承提交者与原始提交时间，避免完成后提示丢失/耗时被重置
                        retry.copySubmitterFrom(failed);
                        retry.start();
                    },
                    ignored -> {});
            return true;
        }

        if (!menu.getInventory().getViewers().isEmpty()) refreshGUI(54);
        return true;
    }

    /**
     * 与普通并行处理器使用同一条“处理器数量 + 1”的调度路径。无限元件只把配置上限替换为 int 可表示的最大并行度；
     * 普通处理器计数不承载哨兵值，配置上限仍对普通处理器生效。
     */
    static int resolveParallelism(int processorCount, int maxParallelism, boolean infiniteParallelProcessor) {
        if (infiniteParallelProcessor) {
            return Integer.MAX_VALUE;
        }
        long requested = (long) Math.max(0, processorCount) + 1L;
        return (int) Math.min(requested, Math.max(1, maxParallelism));
    }

    private List<CraftStep> getReadySteps(int maxParallelism) {
        List<CraftStep> ready = new ArrayList<>();
        for (CraftStep step : craftingSteps) {
            if (completedSteps.contains(step)) continue;
            if (step.isCompleted()) {
                completedSteps.add(step);
                continue;
            }

            Set<CraftStep> deps = stepDependencies.get(step);
            if (deps == null || completedSteps.containsAll(deps)) {
                ready.add(step);
                if (ready.size() >= maxParallelism) break;
            }
        }
        return ready;
    }

    private void cleanupCompletedSteps() {
        Iterator<CraftStep> it = craftingSteps.iterator();
        while (it.hasNext()) {
            CraftStep step = it.next();
            if (step.isCompleted()) {
                completedSteps.add(step);
                it.remove();
            }
        }
    }

    private boolean collectFinishedOutput(
            @Nonnull IMERealCraftDevice device, @Nonnull Block deviceBlock, @Nonnull CraftingRecipe recipe) {
        ItemStorage output = device.finishCrafting(deviceBlock);
        ItemRequest[] outputRequests = ItemUtils.createRequests(recipe.getOutputAmounts());
        if (!output.contains(outputRequests)) return false;
        storage.addItem(output.getStorageUnsafe());
        return true;
    }

    private void handleCancellation() {
        boolean anyRunning = false;
        for (CraftStep step : craftingSteps) {
            if (step.getRunning() > 0 || step.getVirtualRunning() > 0) {
                anyRunning = true;
                CraftingRecipe nextRecipe = step.getRecipe();
                CraftType craftType = nextRecipe.getCraftType();

                if (craftType.isProcess()) {
                    Set<Location> toRemove = new HashSet<>();
                    for (Location deviceLoc : step.getRunningDevices()) {
                        if (!deviceLoc.isChunkLoaded()) continue;
                        Block deviceBlock = deviceLoc.getBlock();
                        var blockData = StorageCacheUtils.getBlock(deviceLoc);
                        if (blockData == null) {
                            // 原料已投料到外部目标机器；只解除跟踪，不按配方退款。
                            SlimeAEPlugin.getInstance()
                                    .getLogger()
                                    .warning("Process allocator at " + deviceLoc
                                            + " unavailable; skipping input refund");
                            toRemove.add(deviceLoc);
                            continue;
                        }
                        if (!(SlimefunItem.getById(blockData.getSfId())
                                instanceof IMERealCraftDevice device)) {
                            SlimeAEPlugin.getInstance()
                                    .getLogger()
                                    .warning("Process allocator at " + deviceLoc
                                            + " is no longer a crafting device; skipping input refund");
                            toRemove.add(deviceLoc);
                            continue;
                        }
                        if (device.isFinished(deviceBlock)) {
                            CraftingRecipe finished = device.getFinishedCraftingRecipe(deviceBlock);
                            if (finished != null && finished.equals(nextRecipe)) {
                                if (collectFinishedOutput(device, deviceBlock, nextRecipe)) {
                                    toRemove.add(deviceLoc);
                                }
                            }
                        }
                    }
                    for (Location loc : toRemove) {
                        step.removeRunningDevice(loc);
                    }
                }

                if (step.getVirtualRunning() > 0) {
                    ItemHashMap<Long> resultItems = new ItemHashMap<>();
                    for (Map.Entry<ItemKey, Long> entry :
                            nextRecipe.getInputAmounts().keyEntrySet()) {
                        resultItems.putKey(entry.getKey(), entry.getValue() * step.getVirtualRunning());
                    }
                    storage.addItem(resultItems);
                    step.setVirtualRunning(0);
                }
            }
        }

        if (!anyRunning) {
            dispose();
            return;
        }

        cancelFailTimes++;
        if (cancelFailTimes >= 64) {
            // 只要还有未加载区块中的在制设备，就必须继续等待其重载，不能清理跟踪或销毁任务
            boolean anyUnloadedDevice = false;
            for (CraftStep step : craftingSteps) {
                if (step.getRunning() > 0 || !step.getRunningDevices().isEmpty()) {
                    CraftingRecipe nextRecipe = step.getRecipe();
                    if (nextRecipe.getCraftType().isProcess()) {
                        // 真实机器内仍持有原料，不能退款（否则与机器内原料/产物形成复制）；
                        // 仅解除任务对已加载设备的占用并清理分配器状态，物品保留在目标机器中。
                        for (Location loc : new HashSet<>(step.getRunningDevices())) {
                            if (!loc.isChunkLoaded()) {
                                anyUnloadedDevice = true;
                                continue;
                            }
                            SlimefunBlockData blockData = StorageCacheUtils.getBlock(loc);
                            if (blockData != null) {
                                SlimefunItem sfItem = SlimefunItem.getById(blockData.getSfId());
                                if (sfItem instanceof IMERealCraftDevice device) {
                                    device.cancelCrafting(loc.getBlock());
                                }
                            }
                            step.removeRunningDevice(loc);
                        }
                    } else {
                        int remaining = step.getRunning();
                        if (remaining > 0) {
                            ItemHashMap<Long> refund = new ItemHashMap<>();
                            for (Map.Entry<ItemKey, Long> entry :
                                    nextRecipe.getInputAmounts().keyEntrySet()) {
                                refund.putKey(entry.getKey(), entry.getValue() * remaining);
                            }
                            storage.addItem(refund);
                        }
                        for (Location loc : new HashSet<>(step.getRunningDevices())) {
                            step.removeRunningDevice(loc);
                        }
                    }
                }
            }
            if (!anyUnloadedDevice) dispose();
        }
    }

    private boolean advanceDevices(CraftStep step, DeviceCursor cursor, int maxDevices, long deadline) {
        CraftingRecipe recipe = step.getRecipe();
        // runningDevices 来自 ConcurrentHashMap；单个设备结算后立即解除跟踪，不跨帧保存待删除列表。
        while (cursor.running.hasNext()) {
            if (System.nanoTime() >= deadline) return false;
            Location loc = cursor.running.next();
            if (!loc.isChunkLoaded()) {
                cursor.waiting = true;
                continue;
            }
            SlimefunBlockData data = StorageCacheUtils.getBlock(loc);
            if (data == null || !(SlimefunItem.getById(data.getSfId()) instanceof IMERealCraftDevice device)) {
                step.removeRunningDevice(loc);
                continue;
            }
            Block block = loc.getBlock();
            if (device.isFinished(block) && recipe.equals(device.getFinishedCraftingRecipe(block))
                    && collectFinishedOutput(device, block, recipe)) {
                step.removeRunningDevice(loc);
                cursor.progressed = true;
            } else {
                cursor.waiting = true;
            }
        }
        if (step.getAmount() <= 0) return true;

        List<Location> holders = info.getRecipeToHolders().getOrDefault(recipe, Collections.emptyList());
        Map<Location, Block[]> cache = info.getCachedCraftingDevices();
        ItemRequest[] requests = null;
        while (cursor.holder < holders.size() && step.getAmount() > 0) {
            if (System.nanoTime() >= deadline) return false;
            Location loc = holders.get(cursor.holder);
            IMECraftHolder holder = SlimeAEPlugin.getNetworkData().AllCraftHolders.get(loc);
            if (holder == null || !loc.isChunkLoaded()) {
                if (holder != null) cursor.waiting = true;
                cursor.holder++;
                cursor.device = 0;
                continue;
            }
            Block[] devices = cache.get(loc);
            if (devices == null) devices = holder.getCraftingDevices(loc.getBlock());
            while (cursor.device < devices.length) {
                if (step.getAmount() <= 0 || step.getRunning() >= maxDevices) {
                    cursor.hasReal = true;
                    return true;
                }
                if (System.nanoTime() >= deadline) return false;
                Block block = devices[cursor.device++];
                Location target = block.getLocation();
                if (!target.isChunkLoaded()) {
                    cursor.waiting = true;
                    continue;
                }
                SlimefunBlockData data = StorageCacheUtils.getBlock(target);
                if (data == null || !(SlimefunItem.getById(data.getSfId()) instanceof IMERealCraftDevice device)) {
                    continue;
                }
                cursor.hasReal = true;
                if (!device.isSupport(block, recipe) || !device.canStartCrafting(block, recipe)) continue;
                if (requests == null) requests = ItemUtils.createRequests(recipe.getInputAmounts());
                if (!storage.contains(requests)) return true;

                // 不在扣料和启动/回填之间让出。
                storage.takeItem(requests);
                if (device.startCrafting(block, recipe)) {
                    step.addRunningDevice(target);
                    step.decreaseAmount(1);
                    cursor.progressed = true;
                } else {
                    storage.addItem(new ItemHashMap<>(recipe.getInputAmounts()));
                }
            }
            cursor.holder++;
            cursor.device = 0;
        }
        return true;
    }

    private StepProcessResult processStep(CraftStep step, int maxDevices, @Nullable DeviceCursor devices) {
        CraftingRecipe nextRecipe = step.getRecipe();
        CraftType craftType = nextRecipe.getCraftType();
        boolean hasProgress = devices != null && devices.progressed;
        boolean hasWaiting = devices != null && devices.waiting;
        boolean hasRealDevices = devices != null && devices.hasReal;

        int totalSpeed = info.getVirtualCraftingDeviceSpeeds().getOrDefault(craftType, 0);
        int used = info.getVirtualCraftingDeviceUsed().getOrDefault(craftType, 0);
        int available = totalSpeed - used;
        if (available > 0) {
            // 使用 long 计算并饱和到 int，避免创世计算单元(Integer.MAX_VALUE)与绕过设备预算时溢出
            long neededSpeed =
                    Math.min(Math.max(0, step.getVirtualRunning()) * 4L, (long) maxDevices * 4L);
            long speed = Math.min(Math.min((long) totalSpeed, neededSpeed), (long) available);
            if (speed > 0) {
                int granted = (int) Math.min(speed, Integer.MAX_VALUE);
                step.addVirtualProcess(granted);
                info.getVirtualCraftingDeviceUsed()
                        .put(craftType, (int) Math.min((long) used + granted, Integer.MAX_VALUE));
            }
        }

        int result = Math.min(step.getVirtualProcess() / 4, step.getVirtualRunning());
        if (result > 0 && me.ddggdd135.slimeae.api.power.PowerConfig.isEnabled()) {
            long perCraft = info.getCraftPowerPerCraft().getOrDefault(craftType, 0L);
            if (perCraft > 0) {
                long affordable = me.ddggdd135.slimeae.api.power.NetworkPower.getAvailablePower(info) / perCraft;
                result = (int) Math.min(result, affordable);
                if (result > 0) {
                    me.ddggdd135.slimeae.api.power.NetworkPower.consume(info, perCraft * result);
                }
            }
        }
        step.setVirtualProcess(step.getVirtualProcess() - result * 4);

        step.setVirtualRunning(step.getVirtualRunning() - result);
        if (result > 0) {
            for (Map.Entry<ItemKey, Long> entry : nextRecipe.getOutputAmounts().keyEntrySet()) {
                storage.addItem(entry.getKey(), entry.getValue() * result);
            }
            hasProgress = true;
        }

        long actualAmount = Math.min(maxDevices - step.getVirtualRunning(), step.getAmount());
        // 等待区块重载时不能把暂时不可见的真实设备当成缺失，改走虚拟合成。
        if (actualAmount > 0 && !isCancelling && totalSpeed > 0 && !hasRealDevices && !hasWaiting) {
            ItemHashMap<Long> inputAmounts = nextRecipe.getInputAmounts();
            ItemHashMap<Long> neededItems = new ItemHashMap<>();
            for (Map.Entry<ItemKey, Long> entry : inputAmounts.keyEntrySet()) {
                neededItems.putKey(entry.getKey(), entry.getValue() * actualAmount);
            }

            ItemRequest[] requests = ItemUtils.createRequests(neededItems);
            if (storage.contains(requests)) {
                storage.takeItem(requests);
                step.setVirtualRunning(step.getVirtualRunning() + (int) actualAmount);
                step.decreaseAmount(actualAmount);
                return StepProcessResult.PROGRESSED;
            }
        }

        if (hasProgress) return StepProcessResult.PROGRESSED;
        if (hasWaiting || step.getVirtualRunning() > 0) return StepProcessResult.WAITING;
        return StepProcessResult.BLOCKED;
    }

    public void showGUI(Player player) {
        refreshGUI(54);
        menu.open(player);
    }

    public void refreshGUI(int maxSize) {
        refreshGUI(maxSize, true);
    }

    public void refreshGUI(int maxSize, boolean cancelButton) {
        if (cancelButton) maxSize--;

        // 该方法每个网络 tick 都可能被调用；步骤进度未变化时跳过整轮 ItemStack/Lore/NBT 重建
        StringBuilder signature = new StringBuilder(64);
        for (CraftStep step : getCraftingSteps()) {
            signature.append(step.getRecipe().hashCode())
                    .append(':')
                    .append(step.getAmount())
                    .append(':')
                    .append(step.getRunning())
                    .append(':')
                    .append(step.getVirtualRunning())
                    .append(';');
        }
        signature.append('|').append(maxSize).append('|').append(cancelButton);
        String currentSignature = signature.toString();
        if (currentSignature.equals(lastGuiSignature)) return;
        lastGuiSignature = currentSignature;

        List<CraftStep> process = getCraftingSteps();
        List<CraftStep> process2 = new ArrayList<>();
        if (process.size() > maxSize - 1) {
            process2 = process.subList(maxSize, process.size());
            process = process.subList(0, maxSize);
        }

        int filledUpTo = -1;

        for (int i = 0; i < process.size(); i++) {
            CraftStep item = process.get(i);
            ItemStack[] itemStacks = item.getRecipe().getOutput();
            ItemStack itemStack;
            if (itemStacks.length == 1) {
                itemStack = itemStacks[0].clone();
            } else {
                itemStack = new AdvancedCustomItemStack(
                        Material.BARREL,
                        "&e&l多物品",
                        Arrays.stream(itemStacks)
                                .map(x -> "  &e- &f" + ItemUtils.getItemName(x) + "&f x " + x.getAmount() + "次")
                                .toArray(String[]::new));
            }
            ItemMeta meta = itemStack.getItemMeta();
            List<String> lore = meta.getLore();
            if (lore == null) lore = new ArrayList<>();
            lore.add("");
            lore.add("&a计划合成 &e" + item.getAmount() + "&a次");
            if (item.getRunning() + item.getVirtualRunning() != 0)
                lore.add("&a合成中 &e" + (item.getRunning() + item.getVirtualRunning()));
            meta.setLore(ColorService.asLegacyString(lore));
            itemStack.setItemMeta(meta);
            NBT.modify(itemStack, x -> {
                x.setBoolean(CRAFTING_KEY, true);
            });
            menu.replaceExistingItem(i, itemStack);
            menu.addMenuClickHandler(i, ChestMenuUtils.getEmptyClickHandler());
            filledUpTo = i;
        }
        // 优化，防止任务依赖配方过多时 lore 超限
        if (!process2.isEmpty()) {
            ItemStack itemStack = new AdvancedCustomItemStack(Material.BARREL, "&e&l省略" + process2.size() + "项");

            ArrayList<String> lore = new ArrayList<>();
            int maxLines = MAX_LORE_LINES - 1;
            int displayCount = Math.min(process2.size(), maxLines);
            int remaining = process2.size() - displayCount;

            for (CraftStep item : process2.subList(0, displayCount)) {
                CraftingRecipe craftingRecipe = item.getRecipe();
                SlimefunItem slimefunItem =
                        SlimefunItem.getByItem(craftingRecipe.getOutput()[0]);
                if (slimefunItem != null) {
                    lore.add("  - " + ColorService.stripColor(slimefunItem.getItemName()) + " x "
                            + craftingRecipe.getOutput()[0].getAmount());
                } else {
                    lore.add("  - " + MaterialUtils.getDisplayName(craftingRecipe.getOutput()[0].getType()) + " x "
                            + craftingRecipe.getOutput()[0].getAmount());
                }
            }
            if (remaining > 0) {
                lore.add(ColorService.asLegacyString(String.format(MORE_ITEMS_INDICATOR, remaining)));
            }
            ItemMeta meta = itemStack.getItemMeta();
            meta.setLore(ColorService.asLegacyString(lore));
            itemStack.setItemMeta(meta);
            NBT.modify(itemStack, x -> {
                x.setBoolean(CRAFTING_KEY, true);
            });
            menu.replaceExistingItem(maxSize - 1, itemStack);
            menu.addMenuClickHandler(maxSize - 1, ChestMenuUtils.getEmptyClickHandler());
            filledUpTo = maxSize - 1;
        }

        // 只清空多余的槽位（之前有内容但现在不再需要的位置），避免闪烁
        for (int i = filledUpTo + 1; i < maxSize; i++) {
            menu.replaceExistingItem(i, null);
            menu.addMenuClickHandler(i, ChestMenuUtils.getEmptyClickHandler());
        }

        if (cancelButton) {
            menu.replaceExistingItem(maxSize, MenuItems.CANCEL);
            menu.addMenuClickHandler(maxSize, (player, i1, itemStack, clickAction) -> {
                if (taskState == TaskState.DISPOSED || taskState == TaskState.SUSPENDED) return false;
                if (isCancelling) {
                    dispose();
                    player.sendMessage(ColorService.component("&a&l成功强制取消了合成任务"));
                    player.closeInventory();
                    return false;
                }

                isCancelling = true;
                player.sendMessage(ColorService.component("&a&l开始取消合成任务"));
                player.closeInventory();
                return false;
            });
        }
        // build inventory
        menu.getContents();
    }

    public boolean start() {
        if (taskState == TaskState.DISPOSED || taskState == TaskState.SUSPENDED) return false;
        // NetworkInfo.equals 按坐标比较，原址重建后仍须核验是否是当前实例。
        if (!info.isCurrentNetwork()) return false;

        if (info.getAutoCraftingSessions().contains(this)) return true;

        AutoCraftingTaskStartingEvent e = new AutoCraftingTaskStartingEvent(this);
        Bukkit.getPluginManager().callEvent(e);

        menu.addMenuCloseHandler(player -> {});

        info.addAutoCraftingTask(this);
        return true;
    }

    public AEMenu getMenu() {
        return menu;
    }

    @Override
    public synchronized void dispose() {
        if (taskState == TaskState.DISPOSED || taskState == TaskState.SUSPENDED) return;
        taskState = TaskState.DISPOSED;
        pass = null;

        if (SlimeAEPlugin.getCraftTaskPersistence() != null) {
            SlimeAEPlugin.getCraftTaskPersistence().delete(taskId);
        }

        AutoCraftingTaskDisposingEvent e = new AutoCraftingTaskDisposingEvent(this);
        Bukkit.getPluginManager().callEvent(e);

        info.removeAutoCraftingTask(this);

        // 退还虚拟合成的在途原料：processStep 启动虚拟合成时已从 storage 扣掉
        // input×virtualRunning，原料既不在 storage 里也不会产出。任何带着 virtualRunning
        // 进入 dispose 的路径（菜单关闭、事件取消、外部强制结束）都必须先归还这部分，
        // 否则物品永久丢失。与 suspend()/handleCancellation() 的虚拟退款语义一致。
        // 注意：process 类型设备的在途原料由设备自身持有，不计入 virtualRunning，不在此处退还。
        for (CraftStep step : craftingSteps) {
            if (step.getVirtualRunning() > 0) {
                ItemHashMap<Long> refund = new ItemHashMap<>();
                for (Map.Entry<ItemKey, Long> entry :
                        step.getRecipe().getInputAmounts().keyEntrySet()) {
                    refund.putKey(entry.getKey(), entry.getValue() * step.getVirtualRunning());
                }
                storage.addItem(refund);
                step.setVirtualRunning(0);
                step.setVirtualProcess(0);
            }
            if (!step.getRunningDevices().isEmpty() && step.getRecipe().getCraftType().isProcess()) {
                // 真实设备仍在运行时取消任务：只清理分配器状态，不退还机器内原料，避免复制
                for (Location loc : new HashSet<>(step.getRunningDevices())) {
                    SlimefunBlockData blockData = StorageCacheUtils.getBlock(loc);
                    if (blockData != null) {
                        SlimefunItem sfItem = SlimefunItem.getById(blockData.getSfId());
                        if (sfItem instanceof IMERealCraftDevice device) {
                            device.cancelCrafting(loc.getBlock());
                        }
                    }
                    step.removeRunningDevice(loc);
                }
            }
        }

        // 把材料直接推回 StorageCollection（而非通过 tempStorage 间接转移），
        // 确保物品立即回到真实存储中，避免以下问题：
        // 1. tempStorage 的 addItem 与 updateTempStorage 的 takeItem 并发竞态导致物品丢失或不可见
        // 2. getStorageUnsafe() 缓存 (F3) 过期导致快照中不含已归还物品
        // 3. notIncluded 负面缓存导致 takeItem/contains 错误跳过已归还物品
        ItemHashMap<Long> toReturn = new ItemHashMap<>(storage.getStorageUnsafe());

        // === 调试日志 ===
        java.util.logging.Logger debugLog = SlimeAEPlugin.getInstance().getLogger();
        if (SlimeAEPlugin.isDebug()) {
            debugLog.info("[AutoCraft-Debug] === dispose() 开始归还物品 ===");
            for (Map.Entry<ItemKey, Long> de : toReturn.keyEntrySet()) {
                if (de.getValue() > 0) {
                    debugLog.info("[AutoCraft-Debug] 待归还: "
                            + ItemUtils.getItemName(de.getKey().getItemStack()) + " = " + de.getValue());
                }
            }
        }
        // === 调试日志结束 ===

        StorageCollection currentStorage = info.getStorage();
        currentStorage.clearNotIncluded();
        currentStorage.clearTakeAndPushCache();
        currentStorage.pushItem(toReturn);
        // pushItem 会将剩余量写回 toReturn 的 entry 中，
        // 推不进去的物品放入 tempStorage 作为后备
        ItemUtils.trim(toReturn);

        // === 调试日志 ===
        if (!toReturn.isEmpty()) {
            if (SlimeAEPlugin.isDebug()) {
                debugLog.info("[AutoCraft-Debug] pushItem后仍有剩余（将放入tempStorage）:");
                for (Map.Entry<ItemKey, Long> de : toReturn.keyEntrySet()) {
                    debugLog.info("[AutoCraft-Debug]   剩余: "
                            + ItemUtils.getItemName(de.getKey().getItemStack()) + " = " + de.getValue());
                }
            }
            synchronized (info) {
                info.getTempStorage().addItem(toReturn, true);
            }
        } else {
            if (SlimeAEPlugin.isDebug()) {
                debugLog.info("[AutoCraft-Debug] 所有物品已成功推回存储");
            }
        }
        // === 调试日志结束 ===

        currentStorage.invalidateStorageCache();

        // === 调试日志: 验证归还后存储 ===
        if (SlimeAEPlugin.isDebug()) {
            currentStorage.invalidateStorageCache();
            ItemHashMap<Long> afterReturn = currentStorage.getStorageUnsafe();
            debugLog.info("[AutoCraft-Debug] 归还后存储快照:");
            for (Map.Entry<ItemKey, Long> de : afterReturn.keyEntrySet()) {
                if (de.getValue() > 0) {
                    debugLog.info("[AutoCraft-Debug]   "
                            + ItemUtils.getItemName(de.getKey().getItemStack()) + " = " + de.getValue());
                }
            }
            debugLog.info("[AutoCraft-Debug] === dispose() 完成 ===");
        }

        try {
            Bukkit.getScheduler()
                    .runTask(SlimeAEPlugin.getInstance(), () -> menu.getInventory().close());
        } catch (IllegalStateException ignored) {
            // 关服阶段调度器已停止，忽略菜单关闭
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AutoCraftingTask other)) return false;
        return taskId.equals(other.taskId);
    }

    @Override
    public int hashCode() {
        return taskId.hashCode();
    }
}
