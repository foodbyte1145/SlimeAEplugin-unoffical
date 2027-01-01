package me.ddggdd135.slimeae.core;

import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.libs.gugulib.api.AEMenu;
import me.ddggdd135.slimeae.api.items.ItemInfo;
import me.ddggdd135.slimeae.libs.gugulib.items.AdvancedCustomItemStack;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.ConcurrentHashSet;
import me.ddggdd135.slimeae.api.autocraft.AutoCraftingTask;
import me.ddggdd135.slimeae.api.autocraft.CraftInterruption;
import me.ddggdd135.slimeae.api.autocraft.CraftType;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.enums.NetworkNodeType;
import me.ddggdd135.slimeae.api.interfaces.IDisposable;
import me.ddggdd135.slimeae.api.interfaces.IMERealCraftDevice;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.integrations.networks.QuantumStorage;
import me.ddggdd135.slimeae.utils.ItemUtils;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

public class NetworkInfo implements IDisposable {
    private final Location controller;
    private final int cachedHashCode;
    // volatile：replaceChildren 会换引用，读方（异步 ticker/终端）需立即看到新集合
    private volatile Set<Location> children = new ConcurrentHashSet<>();
    // 以下三者为不可变快照，由 replaceXxx 在 volatile 写入中整体替换发布：
    // 异步 ticker 重建与终端读取并发时，读方只会看到完整旧快照或完整新快照，
    // 不会撞上 clear() 之后 addAll()/putAll() 之前的空窗口。
    private volatile Set<Location> craftingHolders = Collections.emptySet();
    private volatile Map<Location, Set<CraftingRecipe>> recipeMap = Collections.emptyMap();
    /** 网络中存在样板但缺少可用装配室/设备、因而无法下单的配方快照（不可变）。 */
    private volatile Set<CraftingRecipe> recipesWithoutDevice = Collections.emptySet();
    private volatile Map<CraftType, Integer> virtualCraftingDeviceSpeeds = Collections.emptyMap();
    /** 每种 CraftType 每完成 1 次合成所需电量 = Σ(装配室速度 × 配置的每次合成耗电量)。 */
    private volatile Map<CraftType, Long> craftPowerPerCraft = Collections.emptyMap();
    private final Map<CraftType, Integer> virtualCraftingDeviceUsed = new ConcurrentHashMap<>();
    /** 网络当前可用电量与控制器供电状态；无电时整网自动禁用。 */
    private volatile long currentPower = 0;
    private volatile boolean powered = true;
    private volatile StorageCollection storage = new StorageCollection();
    private List<QuantumStorage> quantumStorages = List.of();
    private volatile StorageCollection storageCells = new StorageCollection();
    private volatile IStorage storageNoNetworks = new StorageCollection();
    private final ConcurrentHashSet<AutoCraftingTask> autoCraftingTasks = new ConcurrentHashSet<>();
    /** 主线程去重范围是本网络实例的目标物品，原址重建的网络互不影响。 */
    private final Set<ItemKey> pendingRestocks = new HashSet<>();
    /** 合成任务优先级队列的写锁；读方走 volatile 不可变快照，无需加锁。 */
    private final Object autoCraftingTaskLock = new Object();
    /** 合成任务优先级顺序快照：索引 0 优先级最高、最先执行。 */
    private volatile List<AutoCraftingTask> autoCraftingTaskOrder = Collections.emptyList();
    private final AEMenu autoCraftingMenu = new AEMenu("&e自动合成任务");
    private final ItemStorage tempStorage = new ItemStorage();

    // === F9: 配方缓存 ===
    private volatile Set<CraftingRecipe> cachedRecipes = null;

    /** 主线程一次发布，异步规划只读取同一代配方、索引与设备能力。 */
    public record PlanningSnapshot(
            long revision,
            Set<CraftingRecipe> recipes,
            Map<ItemKey, CraftingRecipe> byOutput,
            Map<CraftType, Integer> speeds,
            Map<CraftingRecipe, List<Location>> recipeToHolders,
            Map<Location, Block[]> devicesCache,
            int parallelProcessorCount,
            Map<ItemKey, List<CraftingRecipe>> candidates,
            Set<ItemKey> unavailableOutputs,
            Map<CraftingRecipe, Integer> realDeviceCounts,
            int deviceLimit) {
        public PlanningSnapshot(
                long revision, Set<CraftingRecipe> recipes, Map<ItemKey, CraftingRecipe> byOutput,
                Map<CraftType, Integer> speeds) {
            this(revision, recipes, byOutput, speeds, Map.of(), Map.of(), 0);
        }

        public PlanningSnapshot(
                long revision, Set<CraftingRecipe> recipes, Map<ItemKey, CraftingRecipe> byOutput,
                Map<CraftType, Integer> speeds, Map<CraftingRecipe, List<Location>> recipeToHolders,
                Map<Location, Block[]> devicesCache, int parallelProcessorCount) {
            this(revision, recipes, byOutput, speeds, recipeToHolders, devicesCache, parallelProcessorCount,
                    indexRecipes(recipes), Set.of());
        }

        public PlanningSnapshot(
                long revision, Set<CraftingRecipe> recipes, Map<ItemKey, CraftingRecipe> byOutput,
                Map<CraftType, Integer> speeds, Map<CraftingRecipe, List<Location>> recipeToHolders,
                Map<Location, Block[]> devicesCache, int parallelProcessorCount,
                Map<ItemKey, List<CraftingRecipe>> candidates, Set<ItemKey> unavailableOutputs) {
            this(revision, recipes, byOutput, speeds, recipeToHolders, devicesCache, parallelProcessorCount,
                    candidates, unavailableOutputs, Map.of(), Integer.MAX_VALUE);
        }

        /** 仅用同代快照估算可同时投料的批数，后台不访问方块或设备。 */
        public int parallelBatches(CraftingRecipe recipe) {
            int real = realDeviceCounts.getOrDefault(recipe, 0);
            CraftType type = recipe.getCraftType();
            int virtual = type == null ? 0 : Math.ceilDiv(speeds.getOrDefault(type, 0), 4);
            return Math.min(deviceLimit, real > 0 ? real : virtual);
        }

        static Map<ItemKey, List<CraftingRecipe>> indexRecipes(Set<CraftingRecipe> recipes) {
            Map<ItemKey, List<CraftingRecipe>> index = new HashMap<>();
            for (CraftingRecipe recipe : recipes) indexRecipe(index, recipe);
            return index;
        }

        static void indexRecipe(Map<ItemKey, List<CraftingRecipe>> index, CraftingRecipe recipe) {
            for (ItemKey key : recipe.getOutputAmounts().sourceKeySet()) {
                if (recipe.netOutput(key) > 0) index.computeIfAbsent(key, k -> new ArrayList<>()).add(recipe);
            }
        }

        public PlanningSnapshot {
            recipes = Set.copyOf(recipes);
            Map<ItemKey, List<CraftingRecipe>> ordered = new HashMap<>();
            Map<ItemKey, CraftingRecipe> first = new HashMap<>();
            for (var entry : candidates.entrySet()) {
                ItemKey key = entry.getKey();
                List<CraftingRecipe> choices = entry.getValue();
                if (choices.isEmpty()) continue;
                // 保留旧构造器明确指定的首选样板，不能让它覆盖其余候选或引入不可用样板。
                CraftingRecipe preferred = byOutput.get(key);
                int position = preferred == null ? -1 : choices.indexOf(preferred);
                if (position > 0) {
                    choices = new ArrayList<>(choices);
                    choices.addFirst(choices.remove(position));
                }
                ordered.put(key, List.copyOf(choices));
                first.put(key, choices.getFirst());
            }
            candidates = Collections.unmodifiableMap(ordered);
            byOutput = Collections.unmodifiableMap(first);
            Set<ItemKey> unavailable = new HashSet<>(unavailableOutputs);
            unavailable.removeAll(candidates.keySet());
            unavailableOutputs = Set.copyOf(unavailable);
            speeds = Map.copyOf(speeds);
            realDeviceCounts = Map.copyOf(realDeviceCounts);
            Map<CraftingRecipe, List<Location>> holders = new HashMap<>();
            recipeToHolders.forEach((recipe, locations) -> holders.put(recipe, List.copyOf(locations)));
            recipeToHolders = Collections.unmodifiableMap(holders);
            devicesCache = copyDevices(devicesCache);
        }

        /** 兼容旧调用方的数组接口，不能让调用者通过数组改写已经发布的设备快照。 */
        @Override
        public Map<Location, Block[]> devicesCache() {
            return copyDevices(devicesCache);
        }

        private static Map<Location, Block[]> copyDevices(Map<Location, Block[]> source) {
            if (source.isEmpty()) return Map.of();
            Map<Location, Block[]> result = new HashMap<>();
            source.forEach((location, blocks) -> result.put(location, blocks.clone()));
            return Collections.unmodifiableMap(result);
        }
    }

    private volatile PlanningSnapshot planning = new PlanningSnapshot(0, Set.of(), Map.of(), Map.of());

    public void publishPlanningSnapshot() {
        Set<ItemKey> unavailable = new HashSet<>();
        for (CraftingRecipe recipe : recipesWithoutDevice) {
            for (ItemKey key : recipe.getOutputAmounts().sourceKeySet()) {
                if (recipe.netOutput(key) > 0) unavailable.add(key);
            }
        }
        publishPlanningSnapshot(PlanningSnapshot.indexRecipes(getRecipes()), unavailable, Map.of());
    }

    void publishPlanningSnapshot(Map<ItemKey, List<CraftingRecipe>> candidates, Set<ItemKey> unavailable,
                                 Map<CraftingRecipe, Integer> realDeviceCounts) {
        planning = new PlanningSnapshot(
                planning.revision() + 1,
                getRecipes(),
                outputIndex,
                virtualCraftingDeviceSpeeds,
                recipeToHolders,
                cachedCraftingDevices,
                parallelProcessorCount,
                candidates,
                unavailable,
                realDeviceCounts,
                genesisComputationUnit ? Integer.MAX_VALUE : maxDevicesPerTick);
    }

    public PlanningSnapshot getPlanningSnapshot() {
        return planning;
    }

    public long getRecipeRevision() {
        return planning.revision();
    }

    /** NetworkInfo.equals 按坐标比较，原址重建后仍须核验对象身份。 */
    public boolean isCurrentNetwork() {
        return !disposed && SlimeAEPlugin.getNetworkData().locationToNetwork.get(controller) == this;
    }

    /** 脏标志置位后、下一代快照发布前，也不能再根据旧样板启动订单。 */
    public boolean isReadyForPlanning() {
        return isCurrentNetwork() && isPowered() && !needsChildrenUpdate()
                && !needsStorageUpdate() && !isStorageRefreshPending()
                && !needsRecipeUpdate() && !isRecipeRefreshPending();
    }

    private volatile Map<ItemKey, CraftingRecipe> outputIndex = Map.of();

    private volatile Map<CraftingRecipe, List<Location>> recipeToHolders = new ConcurrentHashMap<>();

    private volatile Map<Location, Block[]> cachedCraftingDevices = Collections.emptyMap();

    private volatile Set<Location> tickableChildren = Collections.emptySet();
    private volatile Set<Location> updateChildren = Set.of();
    private volatile Set<Location> timeConsumingChildren = Set.of();

    Set<Location> getUpdateChildren() {
        return updateChildren;
    }

    void setUpdateChildren(Set<Location> locations) {
        updateChildren = Collections.unmodifiableSet(locations);
    }

    public Set<Location> getTimeConsumingChildren() {
        return timeConsumingChildren;
    }

    void setTimeConsumingChildren(Set<Location> locations) {
        timeConsumingChildren = Collections.unmodifiableSet(locations);
    }

    /** 按节点角色索引的子节点集合，参考 NetworksExpansion.NetworkRoot.NodeIndex。 */
    private volatile Map<NetworkNodeType, Set<Location>> nodeIndexes = new EnumMap<>(NetworkNodeType.class);

    private volatile boolean disposed = false;

    NetworkData.TopologyRefresh topologyRefresh;

    public boolean isTopologyCheckPending() {
        return topologyRefresh != null;
    }

    private volatile boolean needsChildrenUpdate = false;
    private volatile boolean needsStorageUpdate = false;
    private volatile boolean needsRecipeUpdate = false;
    private volatile String autoCraftingMenuSignature = "";
    private volatile boolean restoreAttempted = false;
    private final AtomicInteger controllerUnavailableTicks = new AtomicInteger();

    private volatile int parallelProcessorCount = 0;
    private volatile boolean infiniteParallelProcessor = false;
    private volatile boolean genesisComputationUnit = false;

    /**
     * 配方重建分帧状态。非 null 表示存在尚未完成的分帧重建。
     * 仅在 Bukkit 主线程由 NetworkTickerTask / NetworkData 访问，不需并发集合。
     */
    private volatile RecipeRefreshState recipeRefreshState = null;

    /**
     * 存储重建分帧状态。非 null 表示存在尚未完成的分帧重建。
     * 仅在 Bukkit 主线程由 NetworkTickerTask / NetworkData 访问，不需并发集合。
     */
    private volatile StorageRefreshState storageRefreshState = null;

    // 终端重开会作废扫描游标。等待计时跟随网络，避免同一槽位的告警被不断推迟。
    final DriveWait driveWait = new DriveWait();

    /** 只跟踪当前阻止发布的首个驱动器菜单或元件槽，不持有菜单和物品引用。 */
    static final class DriveWait {
        private Location drive;
        private int slot;
        private UUID cell;
        private long started;
        private long nextWarning;

        /** 到达告警时间时返回累计等待秒数，其他时候返回 0。 */
        long warningSeconds(Location location, int slot, @Nullable UUID cell, long nowNanos) {
            if (!location.equals(drive) || slot != this.slot || !Objects.equals(cell, this.cell)) {
                drive = location;
                this.slot = slot;
                this.cell = cell;
                started = nowNanos;
                nextWarning = TimeUnit.SECONDS.toNanos(10);
            }
            long elapsed = nowNanos - started;
            if (elapsed < nextWarning) return 0;
            nextWarning = elapsed + TimeUnit.SECONDS.toNanos(60);
            return TimeUnit.NANOSECONDS.toSeconds(elapsed);
        }

        void clear() {
            drive = null;
            cell = null;
        }
    }

    /** 只记槽位身份，后续帧在主线程重新取得方块、菜单和实物。 */
    record DriveSlot(Location drive, int slot, @Nullable UUID uuid) {}

    record ScannedCell(DriveSlot slot, MEStorageCellCache cell) {}

    /** 只复查上次发布时已隔离的槽位。遍历到一半耗尽预算时，下帧接着检查。 */
    static final class DriveRecovery {
        final List<DriveSlot> slots;
        int index;
        long nextCheck;

        DriveRecovery(List<DriveSlot> slots) {
            this.slots = slots;
            defer();
        }

        void defer() {
            index = 0;
            nextCheck = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        }
    }

    @Nullable DriveRecovery driveRecovery;

    public boolean needsDriveRecovery() {
        return driveRecovery != null && System.nanoTime() - driveRecovery.nextCheck >= 0;
    }

    /** updateStorage 的可恢复中间状态；每个 tick 推进一段，全部完成后一次性发布快照。 */
    public static final class StorageRefreshState {
        /** 本轮重建开始时的 children 快照，保证分帧期间拓扑视图一致。 */
        public final List<Location> children;
        public int index = 0;
        /** 当前正在分槽处理的 MEDrive 位置；null 表示当前不在 MEDrive 内。 */
        public Location currentDrive = null;
        public int[] currentSlots = null;
        public int slotIndex = 0;
        public final StorageCollection storageNoNetworks = new StorageCollection();
        public IStorage networksStorage = null;
        final Deque<DriveSlot> waiting = new ArrayDeque<>();
        final Deque<DriveSlot> deferred = new ArrayDeque<>();
        @Nullable DriveSlot warningSlot;
        final List<ScannedCell> scanned = new ArrayList<>();
        int waitingCheckIndex;
        int verified;
        final List<DriveSlot> isolated = new ArrayList<>();

        public StorageRefreshState(Collection<Location> children) {
            this.children = new ArrayList<>(children);
        }
    }

    @Nullable public StorageRefreshState getStorageRefreshState() {
        return storageRefreshState;
    }

    public void setStorageRefreshState(@Nullable StorageRefreshState state) {
        // 换盘、拓扑变化、断电或销毁后旧槽位失效。仅在发布完整快照后重新登记。
        driveRecovery = null;
        if (storageRefreshState != null && storageRefreshState != state) {
            MEStorageCellCache.releaseCells(storageRefreshState);
        }
        this.storageRefreshState = state;
    }

    /** 是否存在尚未完成的分帧存储重建。 */
    public boolean isStorageRefreshPending() {
        return storageRefreshState != null;
    }

    /** updateAutoCraft 的可恢复中间状态；每个 tick 推进一段，全部完成后一次性发布快照。 */
    public static final class RecipeRefreshState {
        public enum Phase { SCAN, HOLDERS, FINALIZE }

        public Phase phase = Phase.SCAN;
        /** 本轮重建开始时的 children 快照，保证分帧期间拓扑视图一致。 */
        public final List<Location> children;
        // 同一网络的接口位于同一世界。按坐标分帧出队，避免刷新时依赖散列表顺序或集中排序。
        public final Queue<Location> holders = new PriorityQueue<>(Comparator.comparingInt(Location::getBlockX)
                .thenComparingInt(Location::getBlockY).thenComparingInt(Location::getBlockZ));
        public int scanIndex = 0;
        /** 当前 holder 的样板槽游标：单个接口可能有 54 槽，需继续细分以免单帧超时。 */
        public int slotIndex = 0;
        final Set<CraftingRecipe> currentHolderRecipes = new LinkedHashSet<>();
        final Map<Block, IMERealCraftDevice> realDevices = new LinkedHashMap<>();
        // 同一分配器可能贴着多台样板接口，借用模具时只算一个实际投料位置。
        final Map<CraftingRecipe, Set<Block>> toolDevices = new HashMap<>();
        final Map<CraftingRecipe, Integer> realDeviceCounts = new HashMap<>();
        Iterator<CraftingRecipe> indexing;
        public final Set<Location> newCraftingHolders = new HashSet<>();
        public final Map<Location, Set<CraftingRecipe>> newRecipeMap = new HashMap<>();
        final Map<CraftingRecipe, List<Location>> recipeHolders = new LinkedHashMap<>();
        final Map<ItemKey, List<CraftingRecipe>> candidates = new HashMap<>();
        final Set<ItemKey> unavailableOutputs = new HashSet<>();
        public final Map<Location, Block[]> devicesCache = new HashMap<>();
        final Set<CraftingRecipe> withoutDevice = new HashSet<>();
        public final Map<CraftType, Integer> newSpeeds = new HashMap<>();
        /** 每 tick 可执行合成数与总耗电预算，发布时折算出加权平均的单次合成耗电。 */
        public final Map<CraftType, Long> newCraftsPerTick = new HashMap<>();
        public final Map<CraftType, Long> newCraftPowerBudget = new HashMap<>();
        public int totalParallelProcessors = 0;
        public boolean infiniteParallelProcessor = false;
        public boolean genesisComputationUnit = false;

        public RecipeRefreshState(Collection<Location> children) {
            this.children = new ArrayList<>(children);
        }

        /** 按接口坐标、样板槽的顺序追加候选。相同样板只索引一次，保留其全部可用接口。 */
        void index(Location holder, CraftingRecipe recipe) {
            boolean supported = newSpeeds.containsKey(recipe.getCraftType());
            boolean countDevices = !realDevices.isEmpty() && recipe.getCraftType().isProcess()
                    && recipe.getInputAmounts().sourceKeySet().stream().anyMatch(key -> recipe.netOutput(key) == 0);
            if (!supported || countDevices) {
                for (var entry : realDevices.entrySet()) {
                    if (!entry.getValue().isSupport(entry.getKey(), recipe)) continue;
                    supported = true;
                    if (!countDevices) break;
                    Set<Block> devices = toolDevices.computeIfAbsent(recipe, ignored -> new HashSet<>());
                    if (devices.add(entry.getKey())) realDeviceCounts.put(recipe, devices.size());
                }
            }
            if (!supported) {
                if (!recipeHolders.containsKey(recipe)) {
                    for (ItemKey key : recipe.getOutputAmounts().sourceKeySet()) {
                        if (recipe.netOutput(key) > 0) unavailableOutputs.add(key);
                    }
                    // 流程配方缺分配器时仍不在终端展示，但在子配方规划中明确报告设备不可用。
                    if (recipe.getCraftType() != CraftType.COOKING) withoutDevice.add(recipe);
                }
                return;
            }
            newRecipeMap.get(holder).add(recipe);
            List<Location> locations = recipeHolders.computeIfAbsent(recipe, ignored -> new ArrayList<>());
            if (locations.isEmpty()) {
                PlanningSnapshot.indexRecipe(candidates, recipe);
                withoutDevice.remove(recipe);
            }
            locations.add(holder);
        }
    }

    @Nullable public RecipeRefreshState getRecipeRefreshState() {
        return recipeRefreshState;
    }

    public void setRecipeRefreshState(@Nullable RecipeRefreshState state) {
        this.recipeRefreshState = state;
    }

    /** 是否存在尚未完成的分帧配方重建。 */
    public boolean isRecipeRefreshPending() {
        return recipeRefreshState != null;
    }

    private static int maxCraftingSessions;
    private static int maxCraftingAmount;
    private static int maxDevicesPerTick;
    private static boolean parallelEnabled;
    private static int maxParallelism;
    private static int topologyVerifyIntervalTicks;
    private static int topologyVerifyMaxPerPass;
    private static int storageLoadBatchSize;

    public static int getMaxCraftingSessions() {
        return maxCraftingSessions;
    }

    public static int getMaxCraftingAmount() {
        return maxCraftingAmount;
    }

    public static int getMaxDevicesPerTick() {
        return maxDevicesPerTick;
    }

    public static boolean isParallelEnabled() {
        return parallelEnabled;
    }

    public static int getMaxParallelism() {
        return maxParallelism;
    }

    public static int getTopologyVerifyIntervalTicks() {
        return topologyVerifyIntervalTicks;
    }

    public static int getTopologyVerifyMaxPerPass() {
        return topologyVerifyMaxPerPass;
    }

    /** 兼容旧调用方。CUSTOM 模板数量不再限制元件读取。 */
    @Deprecated
    public static int getStorageMaxCustomTemplatesPerCell() {
        return 0;
    }

    public static int getStorageLoadBatchSize() {
        return storageLoadBatchSize;
    }

    // 重载配置
    public static void reloadConfig() {
        maxCraftingSessions = SlimeAEPlugin.getInstance().getConfig().getInt("auto-crafting.max-tasks", 32);
        maxCraftingAmount = SlimeAEPlugin.getInstance().getConfig().getInt("auto-crafting.max-amount", 100000);
        maxDevicesPerTick = SlimeAEPlugin.getInstance().getConfig().getInt("auto-crafting.max-devices-per-tick", 16384);
        parallelEnabled = SlimeAEPlugin.getInstance().getConfig().getBoolean("auto-crafting.parallel.enabled", true);
        maxParallelism = SlimeAEPlugin.getInstance().getConfig().getInt("auto-crafting.parallel.max-parallelism", 16);
        topologyVerifyIntervalTicks =
                Math.max(20, SlimeAEPlugin.getInstance().getConfig().getInt("network.topology-verify-interval-ticks", 160));
        topologyVerifyMaxPerPass =
                Math.max(1, SlimeAEPlugin.getInstance().getConfig().getInt("network.topology-verify-max-per-pass", 8));
        storageLoadBatchSize = Math.clamp(SlimeAEPlugin.getInstance()
                .getConfig().getInt("network.storage-load-batch-size", 128), 1, 512);
    }

    // 静态初始化块,在类加载时加载配置
    static {
        reloadConfig();
    }

    @Nonnull
    public Location getController() {
        return controller;
    }

    @Nonnull
    public Set<Location> getChildren() {
        return children;
    }

    public void clearChildren() {
        NetworkData networkData = SlimeAEPlugin.getNetworkData();
        for (Location loc : children) {
            networkData.locationToNetwork.remove(loc, this);
        }
        children.clear();
        updateChildren = Set.of();
    }

    public void replaceChildren(@Nonnull Set<Location> newChildren) {
        NetworkData networkData = SlimeAEPlugin.getNetworkData();
        ConcurrentHashSet<Location> newSet = new ConcurrentHashSet<>();
        newSet.addAll(newChildren);
        for (Location loc : newChildren) {
            networkData.locationToNetwork.put(loc, this);
        }
        networkData.locationToNetwork.put(controller, this);
        Set<Location> oldChildren = this.children;
        this.children = newSet;
        for (Location loc : oldChildren) {
            if (!newChildren.contains(loc)) {
                networkData.locationToNetwork.remove(loc, this);
            }
        }
    }

    public NetworkInfo(@Nonnull Location controller) {
        this.controller = controller;
        this.cachedHashCode = controller.hashCode();
        autoCraftingMenu.setSize(54);
        tempStorage.setReadonly(true);
    }

    public NetworkInfo(@Nonnull Location controller, @Nonnull Set<Location> children) {
        this.controller = controller;
        this.cachedHashCode = controller.hashCode();
        this.children = children;
        autoCraftingMenu.setSize(54);
        tempStorage.setReadonly(true);
    }

    @Nonnull
    public StorageCollection getStorage() {
        return storage;
    }

    public void setStorage(@Nonnull StorageCollection storage) {
        this.storage = storage;
        quantumStorages = storage.getStorages().stream()
                .filter(QuantumStorage.class::isInstance)
                .map(QuantumStorage.class::cast)
                .toList();
    }

    public List<QuantumStorage> getQuantumStorages() {
        return quantumStorages;
    }

    @Nonnull
    public StorageCollection getStorageCells() {
        return storageCells;
    }

    public void setStorageCells(@Nonnull StorageCollection storageCells) {
        this.storageCells = storageCells;
    }

    @Nonnull
    public IStorage getStorageNoNetworks() {
        return storageNoNetworks;
    }

    public void setStorageNoNetworks(@Nonnull IStorage storage) {
        this.storageNoNetworks = storage;
    }

    /** 槽位已改变时，旧快照也必须立即停止向该元件读写。 */
    public void detachStorageCell(@Nonnull MEStorageCellCache cell) {
        storage.removeStorage(cell);
        storageCells.removeStorage(cell);
        if (storageNoNetworks instanceof StorageCollection local) local.removeStorage(cell);
    }

    @Override
    public synchronized void dispose() {
        if (disposed) return;

        // 网络销毁后丢弃未完成的分帧重建，避免残留状态被后续误用
        topologyRefresh = null;
        recipeRefreshState = null;
        setStorageRefreshState(null);
        driveWait.clear();

        pendingRestocks.clear();

        List<AutoCraftingTask> tasks = new ArrayList<>(autoCraftingTasks);
        for (AutoCraftingTask task : tasks) {
            if (!task.suspend()) {
                // 挂起落盘失败时网络即将销毁，改为直接退还任务私有原料，防止吞料。
                SlimeAEPlugin.getInstance()
                        .getLogger()
                        .warning("Falling back to material refund for unsuspended craft task " + task.getTaskId());
                task.dispose(CraftInterruption.SUSPEND_FAILED);
            }
        }

        // 挂起对象由持久化队列保留至数据库确认，防止网络销毁先释放未落盘的任务。

        updateTempStorage();
        // 仍有放不回网络的余量时持久化为待领取记录，供重建或重启后回填。
        if (SlimeAEPlugin.getCraftTaskPersistence() != null) {
            SlimeAEPlugin.getCraftTaskPersistence().saveTemporaryItems(this);
        }

        disposed = true;
        MEStorageCellCache.releaseCells(this);

        NetworkData networkData = SlimeAEPlugin.getNetworkData();
        networkData.AllNetworkData.remove(this);

        for (Location loc : children) {
            networkData.locationToNetwork.remove(loc, this);
        }
        networkData.locationToNetwork.remove(controller, this);
    }

    public boolean isDisposed() {
        return disposed;
    }

    public boolean isRestoreAttempted() {
        return restoreAttempted;
    }

    public void setRestoreAttempted(boolean restoreAttempted) {
        this.restoreAttempted = restoreAttempted;
    }

    public boolean needsChildrenUpdate() {
        return needsChildrenUpdate;
    }

    public void setNeedsChildrenUpdate(boolean value) {
        if (value) topologyRefresh = null;
        this.needsChildrenUpdate = value;
    }

    /** 放置/破坏节点后统一置脏：拓扑、存储、配方三阶段按需重建。 */
    public void markTopologyDirty() {
        setNeedsChildrenUpdate(true);
        this.needsStorageUpdate = true;
        this.needsRecipeUpdate = true;
        // 拓扑变化后正在进行的分帧快照的 children/holder 列表已失效，丢弃重来
        this.recipeRefreshState = null;
        setStorageRefreshState(null);
    }

    public boolean needsStorageUpdate() {
        return needsStorageUpdate;
    }

    public void setNeedsStorageUpdate(boolean value) {
        // 扫描开始后槽位仍可能变化，旧的分帧快照不能发布。
        if (value) setStorageRefreshState(null);
        this.needsStorageUpdate = value;
    }

    public boolean needsRecipeUpdate() {
        return needsRecipeUpdate;
    }

    public void setNeedsRecipeUpdate(boolean value) {
        if (value) recipeRefreshState = null;
        this.needsRecipeUpdate = value;
    }

    public int getParallelProcessorCount() {
        return parallelProcessorCount;
    }

    public void setParallelProcessorCount(int count) {
        this.parallelProcessorCount = count;
    }

    public boolean hasInfiniteParallelProcessor() {
        return infiniteParallelProcessor;
    }

    public void setInfiniteParallelProcessor(boolean value) {
        this.infiniteParallelProcessor = value;
    }

    public boolean hasGenesisComputationUnit() {
        return genesisComputationUnit;
    }

    public void setGenesisComputationUnit(boolean value) {
        this.genesisComputationUnit = value;
    }

    public void clearDirtyFlags() {
        this.needsChildrenUpdate = false;
        this.needsStorageUpdate = false;
        this.needsRecipeUpdate = false;
    }

    public int markControllerUnavailable() {
        return controllerUnavailableTicks.incrementAndGet();
    }

    public void markControllerAvailable() {
        controllerUnavailableTicks.set(0);
    }

    @Override
    public int hashCode() {
        return cachedHashCode;
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        NetworkInfo that = (NetworkInfo) o;
        return controller.equals(that.controller);
    }

    @Nonnull
    public Set<Location> getCraftingHolders() {
        return craftingHolders;
    }

    /** 以不可变快照整体替换样板接口集合，避免 clear()+addAll() 的并发空窗口。 */
    public void replaceCraftingHolders(@Nonnull Set<Location> holders) {
        this.craftingHolders = Collections.unmodifiableSet(new HashSet<>(holders));
    }

    @Nonnull
    public Set<CraftingRecipe> getRecipes(@Nonnull Block holder) {
        return recipeMap.get(holder.getLocation());
    }

    @Nonnull
    public Map<Location, Set<CraftingRecipe>> getRecipeMap() {
        return recipeMap;
    }

    /** 以不可变快照整体替换配方表（每个接口的配方集合也做防御性拷贝），避免 clear()+putAll() 的并发空窗口。 */
    public void replaceRecipeMap(@Nonnull Map<Location, Set<CraftingRecipe>> map) {
        Map<Location, Set<CraftingRecipe>> snapshot = new HashMap<>();
        for (Map.Entry<Location, Set<CraftingRecipe>> entry : map.entrySet()) {
            snapshot.put(entry.getKey(), Collections.unmodifiableSet(new HashSet<>(entry.getValue())));
        }
        this.recipeMap = Collections.unmodifiableMap(snapshot);
    }

    /** 网络中存在样板但缺少可用装配室/设备、无法下单的配方集合（不可变快照）。 */
    @Nonnull
    public Set<CraftingRecipe> getRecipesWithoutDevice() {
        return recipesWithoutDevice;
    }

    /** 以不可变快照整体替换"缺少装配室"配方集合。 */
    public void replaceRecipesWithoutDevice(@Nonnull Set<CraftingRecipe> recipes) {
        this.recipesWithoutDevice = Collections.unmodifiableSet(new HashSet<>(recipes));
    }

    @Nonnull
    public Map<CraftType, Integer> getVirtualCraftingDeviceSpeeds() {
        return virtualCraftingDeviceSpeeds;
    }

    /** 以不可变快照整体替换各配方类型的虚拟设备总速度，避免 clear()+putAll() 的并发空窗口。 */
    public void replaceVirtualCraftingDeviceSpeeds(@Nonnull Map<CraftType, Integer> speeds) {
        this.virtualCraftingDeviceSpeeds = Collections.unmodifiableMap(new HashMap<>(speeds));
    }

    @Nonnull
    public Map<CraftType, Long> getCraftPowerPerCraft() {
        return craftPowerPerCraft;
    }

    public void replaceCraftPowerPerCraft(@Nonnull Map<CraftType, Long> power) {
        this.craftPowerPerCraft = Collections.unmodifiableMap(new HashMap<>(power));
    }

    public long getCurrentPower() {
        return currentPower;
    }

    public void setCurrentPower(long currentPower) {
        this.currentPower = currentPower;
    }

    public boolean isPowered() {
        return powered;
    }

    public void setPowered(boolean powered) {
        if (!powered) {
            setStorageRefreshState(null);
            driveWait.clear();
        } else if (!this.powered) {
            setNeedsStorageUpdate(true);
        }
        this.powered = powered;
    }

    @Nonnull
    public Map<CraftType, Integer> getVirtualCraftingDeviceUsed() {
        return virtualCraftingDeviceUsed;
    }

    @Nonnull
    public Set<CraftingRecipe> getRecipes() {
        // F9: 使用缓存的配方集合
        Set<CraftingRecipe> cached = cachedRecipes;
        if (cached != null) return cached;

        Set<CraftingRecipe> recipes = new HashSet<>();
        for (Location location : craftingHolders) {
            // fix NullPointException in here
            Set<CraftingRecipe> recipes1 = recipeMap.get(location);
            if (null != recipes1) {
                recipes.addAll(recipes1);
            }
        }
        Set<CraftingRecipe> result = Collections.unmodifiableSet(recipes);
        cachedRecipes = result;
        return result;
    }

    /**
     * 使配方缓存失效，当 recipeMap 或 craftingHolders 发生变化时调用
     */
    public void invalidateRecipeCache() {
        cachedRecipes = null;
    }

    /**
     * 直接设置配方缓存快照。
     * 用于分帧重建全部完成后一次性发布，确保 getRecipes() 不会看到 clear()+putAll() 的中间空集合。
     */
    public void setRecipeCache(@Nonnull Set<CraftingRecipe> cache) {
        cachedRecipes = cache;
    }

    @Nullable public CraftingRecipe getRecipeFor(@Nonnull ItemStack output) {
        return getRecipeFor(new ItemKey(output));
    }

    @Nullable public CraftingRecipe getRecipeFor(@Nonnull ItemKey key) {
        return planning.byOutput().get(key);
    }

    @Nonnull
    public Map<CraftingRecipe, List<Location>> getRecipeToHolders() {
        return recipeToHolders;
    }

    /** 兼容手工发布者，首选样板在下一次 publishPlanningSnapshot 时生效。 */
    public void setOutputIndex(@Nonnull Map<ItemKey, CraftingRecipe> index) {
        this.outputIndex = Map.copyOf(index);
    }

    public void setRecipeToHolders(@Nonnull Map<CraftingRecipe, List<Location>> map) {
        this.recipeToHolders = map;
    }

    @Nonnull
    public Map<Location, Block[]> getCachedCraftingDevices() {
        return cachedCraftingDevices;
    }

    public void setCachedCraftingDevices(@Nonnull Map<Location, Block[]> map) {
        this.cachedCraftingDevices = map;
    }

    @Nonnull
    public Set<Location> getTickableChildren() {
        return tickableChildren;
    }

    public void setTickableChildren(@Nonnull Set<Location> set) {
        this.tickableChildren = set;
    }

    /** 按角色取节点位置；返回的是内部只读引用，调用方不得修改。 */
    @Nonnull
    public Set<Location> getNodes(@Nonnull NetworkNodeType type) {
        Set<Location> nodes = nodeIndexes.get(type);
        return nodes == null ? Collections.emptySet() : nodes;
    }

    /** 原子替换角色索引，避免 clear()+putAll() 之间被异步 ticker 看到空索引。 */
    public void replaceNodeIndexes(@Nonnull Map<NetworkNodeType, Set<Location>> newIndexes) {
        Map<NetworkNodeType, Set<Location>> snapshot = new EnumMap<>(NetworkNodeType.class);
        for (Map.Entry<NetworkNodeType, Set<Location>> entry : newIndexes.entrySet()) {
            snapshot.put(entry.getKey(), new HashSet<>(entry.getValue()));
        }
        this.nodeIndexes = snapshot;
    }

    @Nonnull
    public ConcurrentHashSet<AutoCraftingTask> getAutoCraftingSessions() {
        return autoCraftingTasks;
    }

    public boolean beginRestock(ItemKey key) {
        return pendingRestocks.add(key);
    }

    public void endRestock(ItemKey key) {
        pendingRestocks.remove(key);
    }

    /**
     * 登记合成任务并追加到优先级队列末尾（优先级最低）。
     * 与 {@link #getAutoCraftingSessions()} 的集合保持同步，替代直接 add。
     */
    public boolean addAutoCraftingTask(@Nonnull AutoCraftingTask task) {
        synchronized (autoCraftingTaskLock) {
            if (!autoCraftingTasks.add(task)) return false;
            List<AutoCraftingTask> next = new ArrayList<>(autoCraftingTaskOrder.size() + 1);
            next.addAll(autoCraftingTaskOrder);
            next.add(task);
            autoCraftingTaskOrder = Collections.unmodifiableList(next);
            return true;
        }
    }

    /** 从集合与优先级队列中同时移除合成任务。 */
    public void removeAutoCraftingTask(@Nonnull AutoCraftingTask task) {
        synchronized (autoCraftingTaskLock) {
            autoCraftingTasks.remove(task);
            if (autoCraftingTaskOrder.contains(task)) {
                List<AutoCraftingTask> next = new ArrayList<>(autoCraftingTaskOrder);
                next.remove(task);
                autoCraftingTaskOrder = Collections.unmodifiableList(next);
            }
        }
    }

    /**
     * 把任务在优先级队列中前移一位。
     * 仅调整调度顺序，不挂起、不销毁、不重建任务，也不触碰其步骤/设备/在制物品状态，
     * 因此流程配方（含真实设备在制与虚拟在制步骤）不会被中断或丢料。
     *
     * @return true 表示已前移；false 表示任务不在队列中或已在首位
     */
    public boolean moveAutoCraftingTaskForward(@Nonnull AutoCraftingTask task) {
        synchronized (autoCraftingTaskLock) {
            List<AutoCraftingTask> current = autoCraftingTaskOrder;
            int index = current.indexOf(task);
            if (index <= 0) return false;
            List<AutoCraftingTask> next = new ArrayList<>(current);
            next.set(index, current.get(index - 1));
            next.set(index - 1, task);
            autoCraftingTaskOrder = Collections.unmodifiableList(next);
            return true;
        }
    }

    /** 当前合成任务的优先级顺序快照：索引 0 最先执行。 */
    @Nonnull
    public List<AutoCraftingTask> getOrderedAutoCraftingTasks() {
        return autoCraftingTaskOrder;
    }

    public void openAutoCraftingSessionsMenu(@Nonnull Player player) {
        // 打开前菜单还没有 viewer，必须强制刷新一次，否则玩家会看到旧内容
        updateAutoCraftingMenu(true);
        autoCraftingMenu.open(player);
    }

    public void updateAutoCraftingMenu() {
        updateAutoCraftingMenu(false);
    }

    public void updateAutoCraftingMenu(boolean force) {
        // 每个网络 tick 都会调用；没有玩家查看时跳过整轮 ItemStack/Lore/NBT 重建
        if (!force && autoCraftingMenu.getInventory().getViewers().isEmpty()) return;

        // 按优先级顺序展示：索引 0（最高优先级）显示在最前
        List<AutoCraftingTask> ordered = getOrderedAutoCraftingTasks();
        List<AutoCraftingTask> tasks = ordered.size() > 53 ? ordered.subList(0, 53) : ordered;

        StringBuilder signatureBuilder = new StringBuilder();
        for (AutoCraftingTask task : tasks) {
            signatureBuilder.append(task.getTaskId()).append(':').append(task.getCount()).append(';');
        }
        String signature = signatureBuilder.toString();
        if (!force && signature.equals(autoCraftingMenuSignature)) return;
        autoCraftingMenuSignature = signature;

        int i = 0;
        for (AutoCraftingTask task : tasks) {
            ItemKey target = task.getTarget();
            ItemStack[] itemStacks = target == null ? task.getRecipe().getOutput() : new ItemStack[] {target.getItemStack()};
            ItemStack itemStack;
            if (itemStacks.length == 1) {
                itemStack = itemStacks[0].clone();
                itemStack.setAmount((int) Math.min(64, task.getCount()));
                if (itemStack.isEmpty()) continue;
            } else {
                itemStack = new AdvancedCustomItemStack(
                        Material.BARREL,
                        "&e&l多物品",
                        Arrays.stream(itemStacks)
                                .map(x -> "  &e- &f" + ItemUtils.getItemName(x) + "&f x " + x.getAmount())
                                .toArray(String[]::new));
                itemStack.setAmount((int) Math.min(64, task.getCount()));
            }

            if (itemStack.isEmpty()) continue;
            List<String> lore = itemStack.getLore();
            if (lore == null) lore = new ArrayList<>();
            lore.add("");
            lore.add(target == null ? "&7合成批次 &f" + task.getCount() : "&7自动补货目标 &f+" + task.getCount() + " 个");
            lore.add("&e点击查看");
            lore.add("&eshift+左键以提高该任务优先级");
            itemStack.setLore(ColorService.asLegacyString(lore));

            autoCraftingMenu.replaceExistingItem(i, itemStack);
            autoCraftingMenu.addMenuClickHandler(i, (player, i1, itemStack1, clickAction) -> {
                if (clickAction.isShiftClicked() && !clickAction.isRightClicked()) {
                    if (getOrderedAutoCraftingTasks().indexOf(task) <= 0) {
                        player.sendMessage(ColorService.component("&e该任务已处于最高优先级"));
                        return false;
                    }
                    // NetworkTickerTask 下一轮直接读取新顺序，无需中断设备或重新扣料。
                    if (moveAutoCraftingTaskForward(task)) {
                        updateAutoCraftingMenu(true);
                    }
                    return false;
                }
                task.showGUI(player);
                return false;
            });
            i++;
        }

        for (int j = i; j < 54; j++) {
            autoCraftingMenu.replaceExistingItem(j, null);
            autoCraftingMenu.addMenuClickHandler(j, ChestMenuUtils.getEmptyClickHandler());
        }
        autoCraftingMenu.getContents();
    }

    @Nonnull
    public ItemStorage getTempStorage() {
        return tempStorage;
    }

    public synchronized Iterator<ItemKey> tempStorageKeys() {
        Set<ItemKey> keys = tempStorage.getStorageUnsafe().sourceKeySet();
        return keys.isEmpty() ? Collections.emptyIterator() : new ArrayList<>(keys).iterator();
    }

    public synchronized void updateTempStorage() {
        tempStorageKeys().forEachRemaining(this::pushTempItem);
    }

    /** 每次完成一次取出、推入和余量回填，跨帧不持有已扣除的物品。 */
    public synchronized void pushTempItem(ItemKey key) {
        long taken = tempStorage
                .takeItem(new ItemRequest(key, Integer.MAX_VALUE))
                .getStorageUnsafe().getOrDefault(key, 0L);
        if (taken == 0) return;
        ItemInfo item = new ItemInfo(key, taken);
        try {
            storage.pushItem(item);
        } catch (RuntimeException | Error e) {
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .log(java.util.logging.Level.SEVERE, "Failed to push temp storage items into network storage", e);
        } finally {
            if (!item.isEmpty()) tempStorage.addItem(key, item.getAmount(), true);
            // 临时库存已包含在聚合视图中。直接从它取出不会更新缓存，转入元件后不能重复计入。
            if (item.getAmount() != taken) storage.invalidateStorageCache();
        }
    }
}
