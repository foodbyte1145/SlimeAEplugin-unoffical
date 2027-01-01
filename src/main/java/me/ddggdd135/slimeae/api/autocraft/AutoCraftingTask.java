package me.ddggdd135.slimeae.api.autocraft;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.ToLongFunction;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.libs.gugulib.api.AEMenu;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.libs.gugulib.items.AdvancedCustomItemStack;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemInfo;
import me.ddggdd135.slimeae.utils.ColorService;
import de.tr7zw.changeme.nbtapi.NBT;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.database.v3.CraftTaskPersistence;
import me.ddggdd135.slimeae.api.events.AutoCraftingTaskDisposingEvent;
import me.ddggdd135.slimeae.api.events.AutoCraftingTaskStartingEvent;
import me.ddggdd135.slimeae.api.exceptions.NoEnoughMaterialsException;
import me.ddggdd135.slimeae.api.interfaces.*;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.managers.PlayerSoundManager;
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
    /** 获取共享库存快照前先申请名额，限制排队中的规划数。 */
    private static final int MAX_PENDING_PLANS = 64;
    private static final Semaphore PLAN_ADMISSION = new Semaphore(MAX_PENDING_PLANS);

    private final ItemKey target;
    private final long plannedRevision;
    /** 仅未提交的预览持有需求清单，真实库存始终只包含已取出的物品。 */
    private ItemHashMap<Long> requiredMaterials;
    private ItemHashMap<Long> requestedMaterials;
    private ItemHashMap<Long> previewOutputs;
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
    /** 进入取消流程时记下原因，真正停止并结算时才通知下单者。 */
    @Nullable private CraftInterruption cancellation;
    private final ItemStorage storage;
    private volatile TaskState taskState = TaskState.RUNNING;
    private final long createdAt;
    /** 提交（确认启动）该任务的玩家 UUID；自动触发（加速卡/触发器）创建的任务为 null。 */
    private volatile UUID ownerPlayer;
    /** 玩家确认提交任务的时间戳，用于计算完成耗时；0 表示未记录，回退到 createdAt。 */
    private volatile long submittedAt;
    private String lastGuiSignature = null;

    public static boolean shouldIncrementGlobalFail(@Nonnull List<StepProcessResult> results) {
        return !results.isEmpty() && results.stream().allMatch(result -> result == StepProcessResult.BLOCKED);
    }

    public AutoCraftingTask(@Nonnull NetworkInfo info, @Nonnull CraftingRecipe recipe, long count) {
        this(info, new Order(recipe, null, count),
                new CraftPlanner(info.getPlanningSnapshot(), info.getStorage().snapshotForPlanning(), new PlanningBudget())
                        .plan(recipe, count, false));
    }

    /** 手动订单锁定根样板，缺料时额外试算可执行的批次。创建预览不会扣料。 */
    public static void createAsync(
            @Nonnull NetworkInfo info, @Nonnull CraftingRecipe recipe, long count,
            @Nonnull Consumer<AutoCraftingTask> onSuccess, @Nonnull Consumer<Throwable> onFailure) {
        createAsync(info, new Order(recipe, null, count), onSuccess, onFailure, false);
    }

    /** 自动补货指定需要新增的物品数量，允许多个根样板共同满足。 */
    public static void createForOutputAsync(
            @Nonnull NetworkInfo info, @Nonnull ItemKey target, long netAmount,
            @Nonnull Consumer<AutoCraftingTask> onSuccess, @Nonnull Consumer<Throwable> onFailure) {
        createAsync(info, new Order(null, target, netAmount), onSuccess, onFailure, false);
    }

    /** 玩家指定成品数量。锁定选择的根样板，预览和持久化仍使用实际执行批次。 */
    public static void createForOutputAsync(
            @Nonnull NetworkInfo info, @Nonnull CraftingRecipe recipe, @Nonnull ItemKey target, long netAmount,
            @Nonnull Consumer<AutoCraftingTask> onSuccess, @Nonnull Consumer<Throwable> onFailure) {
        createAsync(info, new Order(recipe, target, netAmount), onSuccess, onFailure, false);
    }

    private record Order(@Nullable CraftingRecipe recipe, @Nullable ItemKey target, long count) {
        ItemKey restockTarget() {
            return recipe == null ? target : null;
        }

        CraftPlan calculate(NetworkInfo.PlanningSnapshot snapshot, ToLongFunction<ItemKey> inventory) {
            CraftPlanner planner = new CraftPlanner(snapshot, inventory, new PlanningBudget());
            if (target == null) return planner.plan(recipe, count, true);
            if (recipe == null) return planner.planOutput(target, count);
            return planner.planOutput(recipe, target, count, true);
        }
    }

    /** 成功只复核实际预扣量，失败还要检查可能改变结论的候选材料。 */
    private record Outcome(@Nullable CraftPlan plan, @Nullable Throwable failure, Set<ItemKey> checked) {
        static Outcome calculate(Order order, NetworkInfo.PlanningSnapshot snapshot, ToLongFunction<ItemKey> inventory) {
            Set<ItemKey> checked = new HashSet<>();
            try {
                ASYNC_PLAN_PERMITS.acquire();
                try {
                    CraftPlan plan = order.calculate(snapshot, key -> {
                        checked.add(key);
                        return inventory.applyAsLong(key);
                    });
                    checked.clear();
                    checked.addAll(plan.requiredMaterials().sourceKeySet());
                    return new Outcome(plan, null, checked);
                } finally {
                    ASYNC_PLAN_PERMITS.release();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new Outcome(null, new CraftPlanningException(
                        CraftPlanningException.Reason.INTERRUPTED, "合成规划已中断"), Set.of());
            } catch (Throwable e) {
                return new Outcome(null, e, checked);
            }
        }

        boolean needsRetry(StorageCollection storage, ToLongFunction<ItemKey> inventory, @Nullable ItemKey restock) {
            if (failure instanceof CraftPlanningException e
                    && e.getReason() != CraftPlanningException.Reason.CYCLE
                    && e.getReason() != CraftPlanningException.Reason.UNAVAILABLE) return false;
            if (restock != null) checked.add(restock);
            var current = storage.readCurrentAmounts(checked);
            // 自动补货的缺口由触发器/合成卡重新计算，不能带着旧缺口重试。
            if (restock != null && current.getOrDefault(restock, 0L) > inventory.applyAsLong(restock)) throw changed();
            for (ItemKey key : checked) {
                long available = current.getOrDefault(key, 0L);
                if (plan == null ? available != inventory.applyAsLong(key)
                        : available < plan.requiredMaterials().getOrDefault(key, 0L)) return true;
            }
            return false;
        }
    }

    private static CraftPlanningException changed() {
        return new CraftPlanningException(CraftPlanningException.Reason.CHANGED, "网络、库存或样板已变化，请稍后重新下单");
    }

    /** 在主线程申请名额并捕获一次快照。异步线程不读取实时网络，回调和扣料均在主线程。 */
    private static void createAsync(
            NetworkInfo info, Order order, Consumer<AutoCraftingTask> onSuccess,
            Consumer<Throwable> onFailure, boolean retried) {
        if (!PLAN_ADMISSION.tryAcquire()) {
            onFailure.accept(new CraftPlanningException(
                    CraftPlanningException.Reason.BUSY, "合成规划队列已满，请稍后重试"));
            return;
        }
        try {
            if (!info.isReadyForPlanning()) throw changed();
            NetworkInfo.PlanningSnapshot snapshot = info.getPlanningSnapshot();
            var inventory = info.getStorage().snapshotForPlanning();
            var plugin = SlimeAEPlugin.getInstance();
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                Outcome result = Outcome.calculate(order, snapshot, inventory);
                try {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        PLAN_ADMISSION.release();
                        finishPlanning(info, order, snapshot.revision(), inventory, result, onSuccess, onFailure, retried);
                    });
                } catch (RuntimeException e) {
                    // 关服时调度器可能拒绝回调，不能在异步线程操作网络或菜单。
                    PLAN_ADMISSION.release();
                    plugin.getLogger().log(java.util.logging.Level.WARNING, "无法调度合成规划回调", e);
                }
            });
        } catch (Throwable t) {
            PLAN_ADMISSION.release();
            onFailure.accept(t);
        }
    }

    private static void finishPlanning(
            NetworkInfo info, Order order, long revision, ToLongFunction<ItemKey> inventory, Outcome result,
            Consumer<AutoCraftingTask> onSuccess, Consumer<Throwable> onFailure, boolean retried) {
        AutoCraftingTask task = null;
        try {
            if (result.failure() != null && !(result.failure() instanceof NoEnoughMaterialsException
                    || result.failure() instanceof CraftPlanningException)) throw result.failure();
            if (!info.isReadyForPlanning()) throw changed();
            if (result.needsRetry(info.getStorage(), inventory, order.restockTarget()) || revision != info.getRecipeRevision()) {
                if (retried) throw changed();
                createAsync(info, order, onSuccess, onFailure, true);
                return;
            }
            if (result.failure() != null) throw result.failure();
            task = new AutoCraftingTask(info, order, result.plan());
            onSuccess.accept(task);
        } catch (Throwable t) {
            if (task != null && !task.submitted) task.dispose();
            onFailure.accept(t);
        }
    }

    private AutoCraftingTask(NetworkInfo info, Order order, CraftPlan plan) {
        this.taskId = UUID.randomUUID();
        this.createdAt = System.currentTimeMillis();
        this.info = info;
        this.recipe = order.recipe() != null ? order.recipe() : plan.steps().getLast().getRecipe();
        this.target = order.restockTarget();
        this.count = target == null ? plan.finalRecipeBatches() : order.count();
        this.craftingSteps = new ArrayList<>(plan.steps());
        this.stepDependencies = plan.dependencies();
        this.plannedRevision = plan.revision();
        this.requiredMaterials = plan.requiredMaterials();
        this.requestedMaterials = plan.requestedMaterials();
        this.previewOutputs = plan.remainingItems();
        this.storage = new ItemStorage();
        this.menu = new AEMenu("&e合成任务");
        menu.setSize(54);
        menu.addMenuCloseHandler(player -> {
            if (!submitted) dispose();
        });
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
            @Nullable CraftInterruption cancellation,
            long createdAt,
            @Nullable UUID ownerPlayer,
            long submittedAt,
            @Nullable ItemKey target) {
        this.target = target;
        this.plannedRevision = -1;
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
        this.cancellation = cancellation;
        this.createdAt = createdAt;
        this.ownerPlayer = ownerPlayer;
        this.submittedAt = submittedAt > 0 ? submittedAt : createdAt;
        this.menu = new AEMenu("&e合成任务 &d(恢复)");
        this.menu.setSize(54);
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
        return restore(taskId, info, recipe, count, steps, deps, completed, storage, globalFailTimes,
                cancelFailTimes, isCancelling, createdAt, ownerPlayer, submittedAt, null);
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
            long submittedAt,
            @Nullable ItemKey target) {
        return restore(taskId, info, recipe, count, steps, deps, completed, storage, globalFailTimes,
                cancelFailTimes, isCancelling ? CraftInterruption.CANCELLED : null, createdAt, ownerPlayer,
                submittedAt, target);
    }

    public static AutoCraftingTask restore(
            UUID taskId, NetworkInfo info, CraftingRecipe recipe, long count, List<CraftStep> steps,
            Map<CraftStep, Set<CraftStep>> deps, Set<CraftStep> completed, ItemStorage storage,
            int globalFailTimes, int cancelFailTimes, @Nullable CraftInterruption cancellation,
            long createdAt, @Nullable UUID ownerPlayer, long submittedAt, @Nullable ItemKey target) {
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
                cancellation,
                createdAt,
                ownerPlayer,
                submittedAt,
                target);
    }

    /** @return true 表示已挂起并移交快照，false 表示快照未入队，调用方仍负责任务及原料。 */
    public synchronized boolean suspend() {
        return suspend(SlimeAEPlugin.getCraftTaskPersistence());
    }

    private boolean suspend(@Nullable CraftTaskPersistence persistence) {
        if (!submitted || (taskState != TaskState.RUNNING && taskState != TaskState.CANCELLING)) return true;

        // 先结算在制进度，提交期间持锁排除备份。写入失败由队列重试，避免晚到的写入和退款并存。
        try {
            settleInProgress();
        } catch (RuntimeException | LinkageError e) {
            // 设备在卸载时可能无法访问。仍须移交任务库存和未结算的步骤，恢复时再检查设备归属。
            SlimeAEPlugin.getInstance().getLogger().log(java.util.logging.Level.WARNING,
                    "Failed to settle in-flight work, saving current craft task state " + taskId, e);
        }
        if (persistence == null || !persistence.saveSuspended(this)) {
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .warning("Suspend persistence failed for craft task " + taskId + "; keeping it running");
            return false;
        }
        taskState = TaskState.SUSPENDED;
        info.removeAutoCraftingTask(this);
        return true;
    }

    /** 停服时挂起失败，只移交已结算的私有库存。不能再走普通销毁路径向网络重复退料。 */
    public synchronized void suspendForShutdown(@Nonnull CraftTaskPersistence persistence) {
        if (suspend(persistence)) return;
        finish(CraftInterruption.SUSPEND_FAILED, () -> {
            persistence.savePendingRefund(info.getController(), storage.getStorageUnsafe());
            storage.getStorageUnsafe().clear();
            info.removeAutoCraftingTask(this);
        });
    }

    /**
     * 已通过 suspend() 移交快照后，仅释放内存对象与菜单，
     * 不删除挂起记录、也不把挂起记录里保存的 task storage 再次退回网络（否则形成复制）。
     */
    public synchronized void discardSuspended() {
        if (taskState != TaskState.SUSPENDED) return;
        taskState = TaskState.DISPOSED;
        Bukkit.getPluginManager().callEvent(new AutoCraftingTaskDisposingEvent(this));
        info.removeAutoCraftingTask(this);
        Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> menu.getInventory().close());
    }

    /**
     * 优先级调位后的软重启：与 {@link #suspend()} 一样结算在制进度，但保持 RUNNING、
     * 不写挂起存档、不改为 SUSPENDED——仅把任务从队列中摘下，由调用方按新优先级顺序
     * 重新 {@link #start()}。这样流程配方的在制原料/设备与虚拟合成进度都不会丢失。
     */
    public synchronized void restartForPriority() {
        if (!submitted || taskState != TaskState.RUNNING) return;
        settleInProgress();
        info.removeAutoCraftingTask(this);
        // 菜单签名会随步骤进度变化而重建，无需强制刷新
    }

    /** 结算所有步骤的在制进度：虚拟在途原料退还、流程配方设备的在制原料回收/产物收取。 */
    private void settleInProgress() {
        pass = null;
        for (CraftStep step : craftingSteps) {
            step.rewindVirtual(storage);

            if (!step.getRecipe().getCraftType().isProcess()) continue;
            for (Location loc : step.getRunningDevices()) pollDevice(step, loc);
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

    /** 自动补货返回目标物品，手动订单和旧存档返回 null。 */
    @Nullable public ItemKey getTarget() {
        return target;
    }

    public long getCount() {
        return count;
    }

    /** 仅在预览时可用。扣除借出的种子、模具等以及前置步骤消耗的目标物品。 */
    public long getPlannedNetOutput(@Nonnull ItemKey key) {
        if (previewOutputs == null) throw new IllegalStateException("任务已离开预览阶段");
        return previewOutputs.getOrDefault(key, 0L) - requiredMaterials.getOrDefault(key, 0L);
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
        return cancellation != null;
    }

    @Nullable public CraftInterruption getCancellationReason() {
        return cancellation;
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

    public long getSubmittedAt() {
        return submittedAt > 0 ? submittedAt : createdAt;
    }

    /** 最后一个真实设备失去占用也会令 hasNext() 为 false，必须保留中断原因。 */
    public synchronized void complete() {
        if (submitted) finish(null, this::settleAndClose);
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
        ToastUtils.sendToast(player, icon, "&a&o任务完成！耗时" + time);
        PlayerSoundManager manager = SlimeAEPlugin.getPlayerSoundManager();
        if (manager == null) {
            player.playSound(player.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 1.0f, 1.0f);
        } else {
            manager.playCompletionSound(player);
        }
    }

    @Nonnull
    public List<CraftStep> getCraftingSteps() {
        return craftingSteps;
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
    /** 恢复或调位时任务已经持有在制材料，不能当作刚确认的预览再次校验。 */
    private boolean submitted;
    private boolean starting;

    public synchronized void moveNext(int maxDevices) {
        moveNextUntil(maxDevices, Long.MAX_VALUE);
    }

    /** 只在整轮完成后统计阻塞次数，预算耗尽不能触发失败重试。 */
    public synchronized boolean moveNextUntil(int maxDevices, long deadline) {
        if (!submitted || taskState == TaskState.DISPOSED || taskState == TaskState.SUSPENDED) return true;
        if (isCancelling()) {
            pass = null;
            handleCancellation();
            if (!menu.getInventory().getViewers().isEmpty()) refreshGUI(54);
            return true;
        }
        if (pass == null) {
            int parallelism = 1;
            // 旧串行存档没有依赖图。新计划即使所有根步骤都独立也包含各自的空依赖集。
            if (!stepDependencies.isEmpty() && NetworkInfo.isParallelEnabled()) {
                parallelism = resolveParallelism(
                        info.getParallelProcessorCount(),
                        NetworkInfo.getMaxParallelism(),
                        info.hasInfiniteParallelProcessor());
            }
            List<CraftStep> ready = getReadySteps(parallelism);
            if (ready.isEmpty()) {
                cleanupCompletedSteps();
                if (!craftingSteps.isEmpty()) abortBlockedTask(CraftInterruption.DEPENDENCY_BLOCKED);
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
                if (isCancelling()) {
                    pass = null;
                    return true;
                }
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
            // 部分步骤可能已经交付，混合补货也可能有多个根步骤。不能按原始批次重下单。
            abortBlockedTask(CraftInterruption.STALLED);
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
        craftingSteps.removeIf(step -> {
            if (!step.isCompleted()) return false;
            completedSteps.add(step);
            return true;
        });
    }

    private void abortBlockedTask(CraftInterruption reason) {
        SlimeAEPlugin.getInstance().getLogger().warning("Stopping stalled craft task " + taskId);
        dispose(reason);
    }

    /** 推进、挂起和取消共用。外部设备丢失占用时不能按配方补造原料，也不能接收新订单的产物。 */
    private StepProcessResult pollDevice(CraftStep step, Location loc) {
        if (!loc.isChunkLoaded()) return StepProcessResult.WAITING;
        SlimefunBlockData data = StorageCacheUtils.getBlock(loc);
        if (data != null && !data.isPendingRemove()) {
            if (!data.isDataLoaded()) {
                StorageCacheUtils.requestLoad(data);
                return StepProcessResult.WAITING;
            }
            if (SlimefunItem.getById(data.getSfId()) instanceof IMERealCraftDevice device) {
                Block block = loc.getBlock();
                CraftingRecipe recipe = step.getRecipe();
                if (device.ownsCraft(block, recipe, taskId)) {
                    if (device.isFinished(block) && recipe.equals(device.getFinishedCraftingRecipe(block))
                            && collectFinishedOutput(device, block, recipe)) {
                        step.removeRunningDevice(loc);
                        return StepProcessResult.PROGRESSED;
                    }
                    // 检测或收取时也可能发现目标机器已拆除，从而解除占用。
                    if (device.ownsCraft(block, recipe, taskId)) return StepProcessResult.WAITING;
                }
            }
        }
        step.removeRunningDevice(loc);
        if (!isCancelling()) cancellation = CraftInterruption.DEVICE_LOST;
        SlimeAEPlugin.getInstance().getLogger().warning(
                "Lost process allocator ownership at " + loc + " for craft task " + taskId
                        + "; stopping without refunding external input");
        return StepProcessResult.BLOCKED;
    }

    private boolean collectFinishedOutput(
            @Nonnull IMERealCraftDevice device, @Nonnull Block deviceBlock, @Nonnull CraftingRecipe recipe) {
        // 真实设备完成交接前先检查容量，避免收取后才发现数量溢出。
        CraftStep.checkCredit(storage, recipe.getOutputAmounts(), 1);
        ItemStorage output = device.finishCrafting(deviceBlock);
        ItemRequest[] outputRequests = ItemUtils.createRequests(recipe.getOutputAmounts());
        if (!output.contains(outputRequests)) return false;
        CraftStep.credit(storage, output.getStorageUnsafe(), 1);
        return true;
    }

    private void handleCancellation() {
        // 取消与挂起在同一处收回虚拟投料、领取已完成的产物，避免重复补偿。
        settleInProgress();
        if (craftingSteps.stream().allMatch(CraftStep::isIdle)) {
            dispose();
            return;
        }
        if (cancelFailTimes < 64) cancelFailTimes++;
        if (cancelFailTimes < 64) return;

        // 已投进外部机器的物品留在机器中；未加载的区块先保留跟踪，等待可安全解除占用。
        for (CraftStep step : craftingSteps) {
            for (Location loc : new HashSet<>(step.getRunningDevices())) {
                if (step.getRecipe().getCraftType().isProcess() && !releaseDevice(step, loc)) continue;
                step.removeRunningDevice(loc);
            }
        }
        if (craftingSteps.stream().allMatch(CraftStep::isIdle)) dispose();
    }

    private boolean releaseDevice(CraftStep step, Location loc) {
        if (!loc.isChunkLoaded()) return false;
        SlimefunBlockData data = StorageCacheUtils.getBlock(loc);
        if (data == null || data.isPendingRemove()) return true;
        if (!data.isDataLoaded()) {
            StorageCacheUtils.requestLoad(data);
            return false;
        }
        if (SlimefunItem.getById(data.getSfId()) instanceof IMERealCraftDevice device) {
            Block block = loc.getBlock();
            if (device.ownsCraft(block, step.getRecipe(), taskId)) device.cancelCrafting(block);
        }
        return true;
    }

    private boolean advanceDevices(CraftStep step, DeviceCursor cursor, int maxDevices, long deadline) {
        CraftingRecipe recipe = step.getRecipe();
        // runningDevices 来自 ConcurrentHashMap；单个设备结算后立即解除跟踪，不跨帧保存待删除列表。
        while (cursor.running.hasNext()) {
            if (System.nanoTime() >= deadline) return false;
            switch (pollDevice(step, cursor.running.next())) {
                case PROGRESSED -> cursor.progressed = true;
                case WAITING -> cursor.waiting = true;
                case BLOCKED -> { return true; }
            }
        }
        if (step.getAmount() <= 0 || step.getVirtualRunning() > 0) return true;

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
                if (data == null || data.isPendingRemove()
                        || !(SlimefunItem.getById(data.getSfId()) instanceof IMERealCraftDevice device)) {
                    continue;
                }
                if (!device.isSupport(block, recipe)) continue;
                cursor.hasReal = true;
                if (!data.isDataLoaded()) {
                    StorageCacheUtils.requestLoad(data);
                    cursor.waiting = true;
                    continue;
                }
                if (step.getRunningDevices().contains(target) || !device.canStartCrafting(block, recipe)) continue;
                if (requests == null) requests = ItemUtils.createRequests(recipe.getInputAmounts());
                if (!storage.contains(requests)) return true;

                // 不在扣料和启动/回填之间让出。
                ItemStorage taken = storage.takeItem(requests);
                if (device.startCrafting(block, recipe, taken, taskId)) {
                    step.addRunningDevice(target);
                    step.decreaseAmount(1);
                    cursor.progressed = true;
                } else {
                    CraftStep.credit(storage, taken.getStorageUnsafe(), 1);
                    if (!taken.contains(requests)) {
                        // 目标机器保留了部分输入，不能补造原料或再次投放整批。
                        cancellation = CraftInterruption.INPUT_ROLLBACK;
                        SlimeAEPlugin.getInstance().getLogger().warning(
                                "Incomplete input rollback at " + target + " for craft task " + taskId);
                        return true;
                    }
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
        int granted = step.advanceVirtual(totalSpeed - used, maxDevices);
        if (granted > 0) info.getVirtualCraftingDeviceUsed().put(craftType, Math.addExact(used, granted));

        int result = Math.min(step.getVirtualProcess() / 4, step.getVirtualRunning());
        if (result > 0 && me.ddggdd135.slimeae.api.power.PowerConfig.isEnabled()) {
            long perCraft = info.getCraftPowerPerCraft().getOrDefault(craftType, 0L);
            if (perCraft > 0) {
                long affordable = me.ddggdd135.slimeae.api.power.NetworkPower.getAvailablePower(info) / perCraft;
                result = (int) Math.min(result, affordable);
                if (result > 0 && !me.ddggdd135.slimeae.api.power.NetworkPower.consume(
                        info, Math.multiplyExact(perCraft, result))) {
                    result = 0;
                }
            }
        }
        if (result > 0) {
            step.completeVirtual(storage, result);
            hasProgress = true;
        }

        // 未加载或在制的真实机器仍持有投料，不能将同一批次改走虚拟设备。
        if (!isCancelling() && totalSpeed > 0 && !hasRealDevices && !hasWaiting && step.getRunning() == 0
                && step.launchVirtual(storage, maxDevices)) {
            return StepProcessResult.PROGRESSED;
        }

        if (hasProgress) return StepProcessResult.PROGRESSED;
        if (hasWaiting || (step.getVirtualRunning() > 0 && totalSpeed > 0)) return StepProcessResult.WAITING;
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
        // 只显示首屏以及折叠摘要，深层配方不能每 tick 遍历所有步骤重建签名。
        List<CraftStep> process = getCraftingSteps();
        signature.append(process.size()).append('|');
        for (CraftStep step : process.subList(0, Math.min(process.size(), maxSize + MAX_LORE_LINES))) {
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

        List<CraftStep> process2 = List.of();
        if (process.size() > maxSize) {
            process2 = process.subList(maxSize - 1, process.size());
            process = process.subList(0, maxSize - 1);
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
            long running = (long) item.getRunning() + item.getVirtualRunning();
            if (running != 0) lore.add("&a合成中 &e" + running);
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
                requestCancellation(player);
                return false;
            });
        }
        // build inventory
        menu.getContents();
    }

    /** 操作者收到按钮反馈，任务最终停止时另行通知原下单者。 */
    synchronized void requestCancellation(Player player) {
        if (!submitted || taskState == TaskState.DISPOSED || taskState == TaskState.SUSPENDED) return;
        if (isCancelling()) {
            // 二次点击加速释放设备，但不要覆盖设备异常导致的中断原因。
            if (cancellation == CraftInterruption.MANUAL) cancellation = CraftInterruption.FORCED;
            cancelFailTimes = 64;
            handleCancellation();
            player.sendMessage(ColorService.component(taskState == TaskState.DISPOSED
                    ? "&a&l成功强制取消了合成任务" : "&e正在等待设备区块加载后解除占用"));
        } else if (!hasNext()) {
            // 最后一批已产出，旧菜单的点击不能把待交付的任务改为取消。
            complete();
            return;
        } else {
            cancellation = CraftInterruption.MANUAL;
            player.sendMessage(ColorService.component("&a&l开始取消合成任务"));
        }
        player.closeInventory();
    }

    private boolean canStart() {
        if (taskState != TaskState.RUNNING || !info.isCurrentNetwork()) return false;
        // 旧存档和调位任务已经持有材料。新订单须在事件前后检查网络和样板代次。
        return requiredMaterials == null || (info.isReadyForPlanning()
                && plannedRevision == info.getRecipeRevision()
                && info.getAutoCraftingSessions().size() < NetworkInfo.getMaxCraftingSessions());
    }

    public synchronized boolean start() {
        if (starting || !canStart()) return false;
        if (info.getAutoCraftingSessions().contains(this)) return submitted;
        starting = true;
        try {
            Bukkit.getPluginManager().callEvent(new AutoCraftingTaskStartingEvent(this));
            if (!canStart()) return false;
            if (requiredMaterials != null) {
                ItemRequest[] requests = ItemUtils.createRequests(requestedMaterials);
                info.getStorage().takeInto(requests, storage);
                ItemRequest[] minimum = requestedMaterials == requiredMaterials
                        ? requests : ItemUtils.createRequests(requiredMaterials);
                if (!storage.contains(minimum) || !canStart()) return false;
            }
            if (!info.addAutoCraftingTask(this)) return false;
            requiredMaterials = null;
            requestedMaterials = null;
            previewOutputs = null;
            submitted = true;
            return true;
        } catch (RuntimeException e) {
            SlimeAEPlugin.getInstance().getLogger().log(
                    java.util.logging.Level.SEVERE, "启动合成任务失败 " + taskId, e);
            return false;
        } finally {
            starting = false;
            // 未登记的恢复任务仍由存档负责退款，不能在这里再退一次。
            if (requiredMaterials != null) returnHeldItems(info, storage);
        }
    }

    /** 只交付真实持有量。网络写入后逐项结清，满仓剩余进入临时存储。 */
    public static void returnHeldItems(NetworkInfo info, ItemStorage held) {
        ItemHashMap<Long> items = held.getStorageUnsafe();
        if (items.isEmpty()) return;
        StorageCollection network = info.getStorage();
        network.clearTakeAndPushCache();
        for (var entry : items.keyEntrySet()) {
            ItemInfo item = new ItemInfo(entry.getKey(), entry.getValue());
            try {
                network.pushItem(item);
            } catch (RuntimeException e) {
                SlimeAEPlugin.getInstance().getLogger().log(
                        java.util.logging.Level.SEVERE, "归还合成材料失败，剩余物品转入临时存储", e);
            }
            if (!item.isEmpty()) {
                synchronized (info) {
                    info.getTempStorage().addItem(entry.getKey(), item.getAmount(), true);
                }
            }
            items.removeKey(entry.getKey());
        }
        network.invalidateStorageCache();
    }

    public AEMenu getMenu() {
        return menu;
    }

    @Override
    public synchronized void dispose() {
        dispose(CraftInterruption.CANCELLED);
    }

    public synchronized void dispose(@Nonnull CraftInterruption reason) {
        finish(reason, this::settleAndClose);
    }

    /** 先标记终态防止事件重入，再结算。完成与中断共用同一个一次性出口。 */
    private void finish(@Nullable CraftInterruption interruption, Runnable settle) {
        if (taskState == TaskState.DISPOSED || taskState == TaskState.SUSPENDED) return;
        taskState = TaskState.DISPOSED;
        pass = null;
        // 预览不属于任务队列，也没有存档或物品。恢复任务在成功登记之前仍由原存档负责。
        if (!submitted) return;

        // 挂起时可能正好收走了最后一批成品。设备丢失等已记录的中断仍优先于空步骤。
        if (cancellation != null) interruption = cancellation;
        else if (interruption == CraftInterruption.SUSPEND_FAILED && !hasNext()) interruption = null;
        try {
            settle.run();
        } catch (RuntimeException | LinkageError e) {
            CraftInterruption.SETTLEMENT_FAILED.notifyOwner(taskId, ownerPlayer, recipe);
            throw e;
        }
        if (interruption != null) {
            interruption.notifyOwner(taskId, ownerPlayer, recipe);
        } else {
            try {
                notifyCompletion();
            } catch (RuntimeException | LinkageError e) {
                SlimeAEPlugin.getInstance().getLogger().log(
                        java.util.logging.Level.WARNING, "Failed to notify craft task completion " + taskId, e);
            }
        }
    }

    private void settleAndClose() {
        if (SlimeAEPlugin.getCraftTaskPersistence() != null) {
            SlimeAEPlugin.getCraftTaskPersistence().delete(taskId);
        }

        Bukkit.getPluginManager().callEvent(new AutoCraftingTaskDisposingEvent(this));

        info.removeAutoCraftingTask(this);

        // 退还虚拟合成的在途原料：processStep 启动虚拟合成时已从 storage 扣掉
        // input×virtualRunning，原料既不在 storage 里也不会产出。任何带着 virtualRunning
        // 进入 dispose 的路径（菜单关闭、事件取消、外部强制结束）都必须先归还这部分，
        // 否则物品永久丢失。与 suspend()/handleCancellation() 的虚拟退款语义一致。
        // 注意：process 类型设备的在途原料由设备自身持有，不计入 virtualRunning，不在此处退还。
        for (CraftStep step : craftingSteps) {
            step.rewindVirtual(storage);
            if (!step.getRunningDevices().isEmpty() && step.getRecipe().getCraftType().isProcess()) {
                // 真实设备仍在运行时取消任务：只清理分配器状态，不退还机器内原料，避免复制
                for (Location loc : new HashSet<>(step.getRunningDevices())) {
                    releaseDevice(step, loc);
                    step.removeRunningDevice(loc);
                }
            }
        }

        returnHeldItems(info, storage);

        try {
            Bukkit.getScheduler()
                    .runTask(SlimeAEPlugin.getInstance(), () -> menu.getInventory().close());
        } catch (IllegalStateException e) {
            SlimeAEPlugin.getInstance().getLogger().log(java.util.logging.Level.FINE, "关服时无法关闭任务菜单", e);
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
