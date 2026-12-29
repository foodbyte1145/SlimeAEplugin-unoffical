package me.ddggdd135.slimeae.utils;

import static me.ddggdd135.slimeae.api.interfaces.IMEObject.Valid_Faces;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;
import java.util.Stack;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.AutoCraftingTask;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.interfaces.*;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.inventory.ItemStack;

public class NetworkUtils {
    /** 防止加速卡/触发器在同一配方计算期间重复提交异步合成任务。 */
    private static final Set<PendingCraft> PENDING_CRAFTS = ConcurrentHashMap.newKeySet();

    private record PendingCraft(NetworkInfo info, CraftingRecipe recipe) {}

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

    /** 按补货目标向上取整，避免 amount + output - 1 的 long 溢出。 */
    static long craftCount(long amount, long output) {
        if (amount <= 0 || output <= 0) return 0;
        return 1 + (amount - 1) / output;
    }

    public static void doCraft(@Nonnull NetworkInfo networkInfo, @Nonnull ItemStack itemStack, long amount) {
        doCraft(networkInfo, itemStack, amount, null);
    }

    public static void doCraft(@Nonnull NetworkInfo networkInfo, @Nonnull ItemKey key, long amount) {
        doCraft(networkInfo, key.getItemStack(), amount, key);
    }

    private static void doCraft(
            NetworkInfo networkInfo, ItemStack itemStack, long amount, @Nullable ItemKey existingKey) {
        if (amount <= 0) return;
        // 检查是否已有相同的合成任务
        boolean hasExistingTask = false;
        for (AutoCraftingTask task : networkInfo.getAutoCraftingSessions()) {
            // 检查配方的所有输出物品
            for (ItemStack output : task.getRecipe().getOutput()) {
                if (SlimefunUtils.isItemSimilar(output, itemStack, true, false)) {
                    hasExistingTask = true;
                    break;
                }
            }
            if (hasExistingTask) break;
        }

        // 如果没有现有任务且未达到最大任务数，则创建新的合成任务
        if (!hasExistingTask
                && networkInfo.getAutoCraftingSessions().size() < NetworkInfo.getMaxCraftingSessions()) {
            ItemKey key = existingKey != null ? existingKey : new ItemKey(itemStack);
            CraftingRecipe recipe = networkInfo.getRecipeFor(key);
            PendingCraft pending = recipe == null ? null : new PendingCraft(networkInfo, recipe);
            if (recipe != null && pending != null && !PENDING_CRAFTS.contains(pending)) {
                long output = recipe.getOutputAmounts().getOrDefault(key, 0L);
                long count = craftCount(amount, output);
                if (count > 0 && PENDING_CRAFTS.add(pending)) {
                    try {
                        // 异步计算配方步骤，避免加速卡/触发器高密度触发时卡死主线程
                        AutoCraftingTask.createAsync(
                                networkInfo,
                                recipe,
                                count,
                                task -> {
                                    PENDING_CRAFTS.remove(pending);
                                    if (networkInfo.getAutoCraftingSessions().size()
                                            >= NetworkInfo.getMaxCraftingSessions()) {
                                        task.dispose();
                                        return;
                                    }
                                    if (!task.start()) task.dispose();
                                },
                                ignored -> PENDING_CRAFTS.remove(pending));
                    } catch (Exception e) {
                        PENDING_CRAFTS.remove(pending);
                        SlimeAEPlugin.getInstance().getLogger()
                                .log(java.util.logging.Level.WARNING, "Failed to schedule automatic craft", e);
                    }
                }
            }
        }
    }
}
