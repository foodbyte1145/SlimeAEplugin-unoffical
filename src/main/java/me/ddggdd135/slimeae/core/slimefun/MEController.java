package me.ddggdd135.slimeae.core.slimefun;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.libs.gugulib.api.abstracts.TickingBlock;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IMEController;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.api.power.NetworkPower;
import me.ddggdd135.slimeae.api.power.PowerConfig;
import me.ddggdd135.slimeae.core.NetworkData;
import me.ddggdd135.slimeae.core.NetworkInfo;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

public class MEController extends TickingBlock implements IMEController {
    private static final int RESTORE_CHECK_INTERVAL_TICKS = 20;

    private final Map<Location, Integer> ticks = new ConcurrentHashMap<>();
    /** 断电禁用中的控制器；网络对象保留在 AllNetworkData，仅拓扑刷新继续运行以发现新增能源元件。 */
    private static final Set<Location> POWER_DISABLED = ConcurrentHashMap.newKeySet();

    @Override
    public boolean isSynchronized() {
        return false;
    }

    @Override
    protected void tick(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        me.ddggdd135.slimeae.utils.ItemUtils.runOnMainThread(block, () -> tickOnMainThread(block, item, data));
    }

    protected void tickOnMainThread(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        // 该方块可能已被多控制器合并逻辑拆除（数据 removeBlock + 置空）；残留 tick 不得重新注册，
        // 否则被拆控制器会复活并与 root 互相拆除。
        Location loc = block.getLocation();
        if (!loc.isChunkLoaded() || data.isPendingRemove() || StorageCacheUtils.getBlock(loc) != data) return;

        NetworkData networkData = SlimeAEPlugin.getNetworkData();
        int tick = ticks.getOrDefault(loc, 0) + 1;
        ticks.put(loc, tick);

        long controllerCost = PowerConfig.isEnabled()
                ? PowerConfig.getConsumption(PowerConfig.CONTROLLER_ID)
                : 0L;

        // 断电禁用中：不注册控制器、不重建存储/配方，仅保留网络构造供拓扑刷新检测新增能源元件。
        // 恢复主要由 EnergyCell 充电 >5J 事件触发，这里每 20 tick 做一次低频兜底，避免事件丢失导致永久离线。
        if (POWER_DISABLED.contains(loc)) {
            if (tick % RESTORE_CHECK_INTERVAL_TICKS == 0 && controllerCost > 0) {
                NetworkInfo offline = networkData.locationToNetwork.get(loc);
                if (offline != null && !offline.isDisposed() && !offline.isPowered()) {
                    long available = NetworkPower.getAvailablePower(offline);
                    offline.setCurrentPower(available);
                    if (available >= controllerCost && NetworkPower.consume(offline, controllerCost)) {
                        restorePoweredNetwork(offline);
                    }
                }
            }
            return;
        }

        networkData.AllControllers.put(loc, (IMEController) item);
        networkData.AllNetworkBlocks.put(loc, (IMEObject) item);

        NetworkInfo info = networkData.getNetworkInfo(loc);
        if (info == null) {
            info = networkData.refreshNetwork(loc);
        }
        if (info == null) return;

        // 耗电按粘液刻计：每个 Slimefun ticker 周期扣一次电；无电时禁用整网功能但保留网络骨架。
        if (PowerConfig.isEnabled()) {
            if (controllerCost > 0 && !NetworkPower.consume(info, controllerCost)) {
                enterPowerDisabled(loc, info, networkData);
                return;
            }
            info.setCurrentPower(NetworkPower.getAvailablePower(info));
        }
        info.setPowered(true);

        // 拓扑派发仍为每 4 个粘液刻一次
        if (tick % 4 != 0) return;
        int updated = networkData.dispatchUpdates(info);
        var metrics = SlimeAEPlugin.getNetworkTicker().getMetrics();
        if (metrics != null) metrics.controllerUpdated(info.getChildren().size(), updated);
    }

    /** 进入亏电休眠：取消终端物品展示、暂停驱动器读写与合成任务，保留网络对象与拓扑刷新。 */
    private static void enterPowerDisabled(@Nonnull Location controller, @Nonnull NetworkInfo info,
                                           @Nonnull NetworkData networkData) {
        info.setPowered(false);
        info.setCurrentPower(NetworkPower.getAvailablePower(info));
        // 空存储视图：终端展示为空且 pushItem 不接收任何物品，不会在断电期间吞料
        info.setStorage(new StorageCollection());
        info.setNeedsStorageUpdate(false);
        info.setNeedsRecipeUpdate(false);
        networkData.AllControllers.remove(controller);
        POWER_DISABLED.add(controller);
        SlimeAEPlugin.getInstance()
                .getLogger()
                .info("[Power] ME 网络 " + controller + " 电量不足，已暂停终端/驱动器/合成，保留拓扑检测");
    }

    /** 能源元件充电事件入口：优先从触发事件的能源元件扣除控制器耗电，成功则恢复整网功能。 */
    public static void tryRestoreFromCell(@Nonnull Location cellLocation, @Nonnull NetworkInfo info) {
        if (info.isDisposed() || info.isPowered() || !POWER_DISABLED.contains(info.getController())) return;
        long cost = PowerConfig.getConsumption(PowerConfig.CONTROLLER_ID);
        if (cost <= 0) {
            restorePoweredNetwork(info);
            return;
        }
        EnergyCell cell = SlimeAEPlugin.getNetworkData().AllEnergyCells.get(cellLocation);
        if (cell == null) return;
        if (NetworkPower.consumeFromCell(cell, cellLocation, cost)) {
            restorePoweredNetwork(info);
        }
    }

    /** 恢复终端展示、驱动器读写、存储/配方刷新与合成任务。 */
    private static void restorePoweredNetwork(@Nonnull NetworkInfo info) {
        if (info.isDisposed() || info.isPowered()) return;
        Location controller = info.getController();
        if (!POWER_DISABLED.remove(controller)) return;

        NetworkData networkData = SlimeAEPlugin.getNetworkData();
        IMEObject object = networkData.AllNetworkBlocks.get(controller);
        if (object instanceof IMEController imeController) {
            networkData.AllControllers.put(controller, imeController);
        }
        info.setPowered(true);
        info.setCurrentPower(NetworkPower.getAvailablePower(info));
        info.setNeedsStorageUpdate(true);
        info.setNeedsRecipeUpdate(true);
        info.markTopologyDirty();
        SlimeAEPlugin.getInstance().getLogger().info("[Power] ME 网络 " + controller + " 供电恢复，已重启全部功能");
    }

    public MEController(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
        addItemHandler(new SimpleBlockBreakHandler() {
            @Override
            public void onBlockBreak(@Nonnull Block block) {
                Location loc = block.getLocation();
                ticks.remove(loc);
                POWER_DISABLED.remove(loc);
                NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(loc);
                if (info != null) {
                    info.dispose();
                }
            }
        });
    }

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}
}
