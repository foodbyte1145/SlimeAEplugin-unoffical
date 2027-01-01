package me.ddggdd135.slimeae.utils;

import static me.ddggdd135.slimeae.api.interfaces.IMEObject.Valid_Faces;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;
import java.util.Stack;
import java.util.function.BooleanSupplier;
import java.util.function.ToLongFunction;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.AutoCraftingTask;
import me.ddggdd135.slimeae.api.autocraft.CraftPlanningException;
import me.ddggdd135.slimeae.api.exceptions.NoEnoughMaterialsException;
import me.ddggdd135.slimeae.api.interfaces.*;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.inventory.ItemStack;

public class NetworkUtils {
    /** 只访问已加载区块的 Slimefun 缓存。数据尚未就绪时交由 Slimefun 合并请求，调用者下次再复核。 */
    @Nullable public static SlimefunBlockData loadedBlock(@Nonnull Location location) {
        if (!location.isChunkLoaded()) return null;
        SlimefunBlockData data = StorageCacheUtils.getBlock(location);
        if (data == null || data.isPendingRemove()) return null;
        if (!data.isDataLoaded()) {
            StorageCacheUtils.requestLoad(data);
            return null;
        }
        return data;
    }

    private static boolean loadNetworkObject(@Nonnull Location location) {
        if (!location.isChunkLoaded()) return false;
        SlimefunBlockData blockData = StorageCacheUtils.getBlock(location);
        if (blockData == null) {
            removeNetworkObject(location);
            return false;
        }
        SlimefunItem slimefunItem = SlimefunItem.getById(blockData.getSfId());
        if (!(slimefunItem instanceof IMEObject imeObject)) {
            removeNetworkObject(location);
            return false;
        }
        SlimeAEPlugin.getNetworkData().AllNetworkBlocks.put(location, imeObject);
        if (slimefunItem instanceof IMEController controller) {
            SlimeAEPlugin.getNetworkData().AllControllers.put(location, controller);
        } else {
            SlimeAEPlugin.getNetworkData().AllControllers.remove(location);
        }
        if (slimefunItem instanceof IMEStorageObject storageObject) {
            SlimeAEPlugin.getNetworkData().AllStorageObjects.put(location, storageObject);
        } else {
            SlimeAEPlugin.getNetworkData().AllStorageObjects.remove(location);
        }
        if (slimefunItem instanceof IMECraftHolder craftHolder) {
            SlimeAEPlugin.getNetworkData().AllCraftHolders.put(location, craftHolder);
        } else {
            SlimeAEPlugin.getNetworkData().AllCraftHolders.remove(location);
        }
        if (slimefunItem instanceof me.ddggdd135.slimeae.core.slimefun.EnergyCell energyCell) {
            SlimeAEPlugin.getNetworkData().AllEnergyCells.put(location, energyCell);
        } else {
            SlimeAEPlugin.getNetworkData().AllEnergyCells.remove(location);
        }
        return true;
    }

    private static void removeNetworkObject(@Nonnull Location location) {
        SlimeAEPlugin.getNetworkData().AllNetworkBlocks.remove(location);
        SlimeAEPlugin.getNetworkData().AllControllers.remove(location);
        SlimeAEPlugin.getNetworkData().AllStorageObjects.remove(location);
        SlimeAEPlugin.getNetworkData().AllCraftHolders.remove(location);
        SlimeAEPlugin.getNetworkData().AllEnergyCells.remove(location);
    }

    /** 主线程增量遍历，每次检查完一个方块的相邻位置后可以让出。 */
    public static final class Scan {
        private final Deque<Location> pending = new ArrayDeque<>();
        private final Set<Location> blocks;

        public Scan(Location root, Set<Location> blocks) {
            pending.push(root);
            this.blocks = blocks;
        }

        public boolean advance(long deadline) {
            while (!pending.isEmpty()) {
                if (System.nanoTime() >= deadline) return false;
                Location next = pending.pop();
                for (BlockFace face : Valid_Faces) {
                    Location adjacent = next.clone().add(face.getDirection());
                    if (blocks.contains(adjacent) || !loadNetworkObject(adjacent)) continue;
                    blocks.add(adjacent);
                    pending.push(adjacent);
                }
            }
            return true;
        }
    }

    public static void scan(Block block, Set<Location> blocks) {
        new Scan(block.getLocation(), blocks).advance(Long.MAX_VALUE);
    }

    public static Set<Location> scan(Block block) {
        Set<Location> result = new HashSet<>();
        scan(block, result);
        return result;
    }

    @Nullable public static NetworkInfo findNetworkByBFS(Location start) {
        Set<Location> visited = new HashSet<>();
        Stack<Location> stack = new Stack<>();
        stack.push(start);
        visited.add(start);
        while (!stack.empty()) {
            Location next = stack.pop();
            for (BlockFace blockFace : Valid_Faces) {
                Location testLocation = next.clone().add(blockFace.getDirection());
                if (visited.contains(testLocation)) continue;
                if (!SlimeAEPlugin.getNetworkData().AllNetworkBlocks.containsKey(testLocation)) continue;
                if (!loadNetworkObject(testLocation)) continue;
                visited.add(testLocation);
                NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(testLocation);
                if (info != null) return info;
                stack.push(testLocation);
            }
        }
        return null;
    }

    public static void doCraft(@Nonnull NetworkInfo networkInfo, @Nonnull ItemStack itemStack, long amount) {
        if (amount > 0) doCraft(networkInfo, new ItemKey(itemStack), amount);
    }

    /** 主线程提交补货缺口。规划器可组合多个根样板，按各自的净产量决定执行次数。 */
    public static void doCraft(@Nonnull NetworkInfo info, @Nonnull ItemKey key, long amount) {
        doCraft(info, key, amount, () -> true);
    }

    /** 设备发起的补货在主线程回调里复核来源及缺口。旧单过大时留给下次设备 tick 重新下单。 */
    public static void requestRestock(@Nonnull NetworkInfo info, @Nonnull ItemKey key, long amount,
                                      @Nonnull BlockMenu source, @Nonnull ToLongFunction<SlimefunBlockData> deficit) {
        Location location = source.getLocation();
        doCraft(info, key, amount, () -> {
            SlimefunBlockData data = loadedBlock(location);
            return data != null && data.getBlockMenu() == source && !source.locked()
                    && SlimeAEPlugin.getNetworkData().getNetworkInfo(location) == info
                    && deficit.applyAsLong(data) >= amount;
        });
    }

    private static void doCraft(NetworkInfo info, ItemKey key, long amount, BooleanSupplier stillNeeded) {
        if (amount <= 0 || !canRestock(info, key) || !info.beginRestock(key)) return;
        try {
            AutoCraftingTask.createForOutputAsync(info, key, amount, task -> {
                try {
                    // 等待期间玩家可能已提交同一物品的任务，或者其他任务已占满名额。
                    if (!canRestock(info, key) || !stillNeeded.getAsBoolean() || !task.start()) task.dispose();
                } finally {
                    info.endRestock(key);
                }
            }, failure -> {
                info.endRestock(key);
                if (!(failure instanceof NoEnoughMaterialsException || failure instanceof CraftPlanningException)) {
                    SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "Failed to plan automatic craft", failure);
                }
            });
        } catch (RuntimeException e) {
            info.endRestock(key);
            SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "Failed to schedule automatic craft", e);
        }
    }

    private static boolean canRestock(NetworkInfo info, ItemKey key) {
        if (!info.isReadyForPlanning() || info.getRecipeFor(key) == null
                || info.getAutoCraftingSessions().size() >= NetworkInfo.getMaxCraftingSessions()) return false;
        for (AutoCraftingTask task : info.getAutoCraftingSessions()) {
            // 手动任务和旧存档也可供货。仅返还原有物品的样板不构成补货。
            if (key.equals(task.getTarget()) || task.getRecipe().netOutput(key) > 0) return false;
        }
        return true;
    }
}
