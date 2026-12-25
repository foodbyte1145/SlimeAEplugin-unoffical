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
        if (StorageCacheUtils.getBlock(block.getLocation()) == null) return;

        SlimeAEPlugin.getNetworkData().AllControllers.put(block.getLocation(), (IMEController) item);
        SlimeAEPlugin.getNetworkData().AllNetworkBlocks.put(block.getLocation(), (IMEObject) item);

        int tick = ticks.getOrDefault(block.getLocation(), 0);
        tick++;
        ticks.put(block.getLocation(), tick);
        if (tick % 4 != 0) return;

        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
        if (info == null) {
            info = SlimeAEPlugin.getNetworkData().refreshNetwork(block.getLocation());
        }

        if (info == null) return;
        NetworkInfo finalInfo = info;
        info.getChildren().forEach(x -> {
            IMEObject slimefunItem =
                    SlimeAEPlugin.getNetworkData().AllNetworkBlocks.get(x);
            if (slimefunItem == null) return;
            slimefunItem.onNetworkUpdate(x.getBlock(), finalInfo);
        });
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
    public void onNetworkUpdate(Block block, NetworkInfo networkInfo) {}

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}
}
