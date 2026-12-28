package me.ddggdd135.slimeae.core.slimefun;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.libs.gugulib.api.abstracts.TickingBlock;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IMEController;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.core.NetworkInfo;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

public class MEController extends TickingBlock implements IMEController {
    private final Map<Location, Integer> ticks = new ConcurrentHashMap<>();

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

        SlimeAEPlugin.getNetworkData().AllControllers.put(loc, (IMEController) item);
        SlimeAEPlugin.getNetworkData().AllNetworkBlocks.put(loc, (IMEObject) item);

        int tick = ticks.getOrDefault(loc, 0) + 1;
        ticks.put(loc, tick);

        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(loc);
        if (info == null) {
            info = SlimeAEPlugin.getNetworkData().refreshNetwork(loc);
        }
        if (info == null) return;

        // 耗电按粘液刻计：每个 Slimefun ticker 周期扣一次电，无电时立即禁用整网
        if (me.ddggdd135.slimeae.api.power.PowerConfig.isEnabled()) {
            long cost = me.ddggdd135.slimeae.api.power.PowerConfig.getConsumption(
                    me.ddggdd135.slimeae.api.power.PowerConfig.CONTROLLER_ID);
            if (cost > 0 && !me.ddggdd135.slimeae.api.power.NetworkPower.consume(info, cost)) {
                info.setPowered(false);
                info.setCurrentPower(me.ddggdd135.slimeae.api.power.NetworkPower.getAvailablePower(info));
                return;
            }
            info.setCurrentPower(me.ddggdd135.slimeae.api.power.NetworkPower.getAvailablePower(info));
        }
        info.setPowered(true);

        // 拓扑派发仍为每 4 个粘液刻一次
        if (tick % 4 != 0) return;
        int updated = SlimeAEPlugin.getNetworkData().dispatchUpdates(info);
        var metrics = SlimeAEPlugin.getNetworkTicker().getMetrics();
        if (metrics != null) metrics.controllerUpdated(info.getChildren().size(), updated);
    }

    public MEController(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
        addItemHandler(new SimpleBlockBreakHandler() {
            @Override
            public void onBlockBreak(@Nonnull Block block) {
                ticks.remove(block.getLocation());
                NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
                if (info != null) {
                    info.dispose();
                }
            }
        });
    }

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}
}
