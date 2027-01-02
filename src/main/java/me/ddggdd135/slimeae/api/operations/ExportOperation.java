package me.ddggdd135.slimeae.api.operations;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.libraries.dough.collections.Pair;
import io.github.thebusybiscuit.slimefun4.libraries.paperlib.PaperLib;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.ObjIntConsumer;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.abstracts.BusTickContext;
import me.ddggdd135.slimeae.api.interfaces.ISettingSlotHolder;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.item_transport.ItemTransportFlow;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

public final class ExportOperation {

    private ExportOperation() {}

    /** 每槽写入后读回，预设拒收、只接收一部分或写完抛错时均只扣实际增量。 */
    static void place(ItemHashMap<Long> held, ItemKey key, long limit, int[] slots,
                      IntFunction<ItemStack> read, ObjIntConsumer<ItemStack> write) {
        long remaining = held.getOrDefault(key, 0L);
        long budget = Math.min(remaining, limit);
        ItemStack template = key.getItemStack();
        for (int slot : slots) {
            if (budget <= 0) break;
            ItemStack existing = read.apply(slot);
            boolean empty = existing == null || existing.getType().isAir();
            if (!empty && !key.matches(existing)) continue;
            int before = empty ? 0 : existing.getAmount();
            int offered = (int) Math.min(budget, template.getMaxStackSize() - before);
            if (offered <= 0) continue;
            ItemStack next = (empty ? template : existing).asQuantity(before + offered);
            try {
                write.accept(next, slot);
            } finally {
                ItemStack after = read.apply(slot);
                if (after != null && key.matches(after)) {
                    int added = Math.clamp(after.getAmount() - before, 0, offered);
                    remaining -= added;
                    budget -= added;
                    held.putKey(key, remaining);
                }
            }
        }
    }

    private static void placeInMenu(ItemHashMap<Long> held, ItemKey key, long limit, int[] slots, BlockMenu menu) {
        place(held, key, limit, slots, menu::getItemInSlot, (next, slot) -> menu.replaceExistingItem(slot, next));
    }

    // 两个输出数组按设置槽首次出现的顺序对齐，返回有效条目数。
    private static int mergeSettings(
            List<Pair<ItemKey, Integer>> settings, int tickMultiplier, ItemKey[] uniqueKeys, long[] amounts) {
        int uniqueCount = 0;
        for (int i = 0; i < uniqueKeys.length; i++) {
            Pair<ItemKey, Integer> setting = settings.get(i);
            if (setting == null) continue;
            ItemKey key = setting.getFirstValue();
            ItemStack item = key.getItemStack();
            if (item == null || item.getType().isAir()) continue;

            int index = 0;
            while (index < uniqueCount && !uniqueKeys[index].equals(key)) index++;
            if (index == uniqueCount) uniqueKeys[uniqueCount++] = key;
            amounts[index] = Math.addExact(amounts[index], (long) setting.getSecondValue() * tickMultiplier);
        }
        return uniqueCount;
    }

    public static void executeToBlockMenu(
            @Nonnull BusTickContext context,
            @Nonnull Block busBlock,
            @Nonnull ISettingSlotHolder settingHolder,
            @Nonnull Block target) {
        if (!context.isValid()) return;
        BlockMenu targetInv = StorageCacheUtils.getMenu(target.getLocation());
        if (targetInv == null || targetInv.locked()) return;

        IStorage networkStorage = context.getNetworkStorage();
        List<Pair<ItemKey, Integer>> settings = ensureSettingsCache(busBlock, settingHolder);
        if (settings == null) return;

        int tickMultiplier = context.getTickMultiplier();

        int slotCount = settingHolder.getSettingSlots().length;
        ItemKey[] uniqueKeys = new ItemKey[slotCount];
        long[] mergedAmounts = new long[slotCount];
        int uniqueCount = mergeSettings(settings, tickMultiplier, uniqueKeys, mergedAmounts);
        if (uniqueCount == 0) return;

        ItemHashMap<Long> storageSnapshot = networkStorage.getStorageUnsafe();
        int reqCount = 0;
        int[] reqIndices = new int[uniqueCount];
        ItemRequest[] batchReqs = new ItemRequest[uniqueCount];
        int[][] slotArrays = new int[uniqueCount][];

        for (int i = 0; i < uniqueCount; i++) {
            Long available = storageSnapshot.getKey(uniqueKeys[i]);
            if (available == null || available <= 0) continue;
            int[] inputSlots;
            try {
                inputSlots = targetInv
                        .getPreset()
                        .getSlotsAccessedByItemTransport(
                                targetInv, ItemTransportFlow.INSERT, uniqueKeys[i].getItemStack());
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (inputSlots == null || inputSlots.length == 0) continue;

            long actualAmount = Math.min(mergedAmounts[i], available);
            if (actualAmount <= 0) continue;
            slotArrays[i] = inputSlots;
            reqIndices[reqCount] = i;
            batchReqs[reqCount] = new ItemRequest(uniqueKeys[i], actualAmount);
            reqCount++;
        }
        if (reqCount == 0) return;

        ItemRequest[] finalReqs =
                reqCount == batchReqs.length ? batchReqs : java.util.Arrays.copyOf(batchReqs, reqCount);
        StorageTransfer.deliver(networkStorage, context.getNetworkInfo(), finalReqs, held -> {
            for (int r = 0; r < finalReqs.length; r++) {
                int idx = reqIndices[r];
                placeInMenu(held, uniqueKeys[idx], mergedAmounts[idx], slotArrays[idx], targetInv);
            }
        });
    }

    public static void executeToVanillaContainer(
            @Nonnull BusTickContext context,
            @Nonnull Block busBlock,
            @Nonnull ISettingSlotHolder settingHolder,
            @Nonnull Block target) {
        if (!context.isValid()) return;
        if (!(PaperLib.getBlockState(target, false).getState() instanceof Container container)) return;

        IStorage networkStorage = context.getNetworkStorage();
        List<Pair<ItemKey, Integer>> settings = ensureSettingsCache(busBlock, settingHolder);
        if (settings == null) return;

        Inventory inventory = container.getInventory();
        int invSize = inventory.getSize();
        int[] inputSlots = new int[invSize];
        for (int s = 0; s < invSize; s++) inputSlots[s] = s;

        int tickMultiplier = context.getTickMultiplier();

        int slotCount = settingHolder.getSettingSlots().length;
        ItemKey[] uniqueKeys = new ItemKey[slotCount];
        long[] mergedAmounts = new long[slotCount];
        int uniqueCount = mergeSettings(settings, tickMultiplier, uniqueKeys, mergedAmounts);
        if (uniqueCount == 0) return;

        ItemHashMap<Long> storageSnapshot = networkStorage.getStorageUnsafe();
        int reqCount = 0;
        int[] reqIndices = new int[uniqueCount];
        ItemRequest[] batchReqs = new ItemRequest[uniqueCount];

        for (int i = 0; i < uniqueCount; i++) {
            Long available = storageSnapshot.getKey(uniqueKeys[i]);
            if (available == null || available <= 0) continue;
            long actualAmount = Math.min(mergedAmounts[i], available);
            if (actualAmount <= 0) continue;
            reqIndices[reqCount] = i;
            batchReqs[reqCount] = new ItemRequest(uniqueKeys[i], actualAmount);
            reqCount++;
        }
        if (reqCount == 0) return;

        ItemRequest[] finalReqs =
                reqCount == batchReqs.length ? batchReqs : java.util.Arrays.copyOf(batchReqs, reqCount);
        StorageTransfer.deliver(networkStorage, context.getNetworkInfo(), finalReqs, held -> {
            for (int r = 0; r < finalReqs.length; r++) {
                int idx = reqIndices[r];
                place(held, uniqueKeys[idx], mergedAmounts[idx], inputSlots, inventory::getItem,
                        (stack, slot) -> inventory.setItem(slot, stack));
            }
        });
    }

    public static void executeSingleDirection(
            @Nonnull BusTickContext context,
            @Nonnull Block busBlock,
            @Nonnull ISettingSlotHolder settingHolder,
            boolean allowVanilla) {
        if (context.getDirection() == BlockFace.SELF) return;
        Block target = context.getBlock().getRelative(context.getDirection());

        if (allowVanilla) {
            BlockMenu targetMenu = StorageCacheUtils.getMenu(target.getLocation());
            if (targetMenu != null) {
                executeToBlockMenu(context, busBlock, settingHolder, target);
            } else {
                executeToVanillaContainer(context, busBlock, settingHolder, target);
            }
        } else {
            executeToBlockMenu(context, busBlock, settingHolder, target);
        }
    }

    public static void executeMultiDirection(
            @Nonnull BusTickContext context,
            @Nonnull Block busBlock,
            @Nonnull ISettingSlotHolder settingHolder,
            boolean allowVanilla) {
        if (context.getDirections() == null || context.getDirections().isEmpty()) return;
        for (BlockFace face : context.getDirections()) {
            if (face == BlockFace.SELF) continue;
            Block target = context.getBlock().getRelative(face);
            if (allowVanilla) {
                BlockMenu targetMenu = StorageCacheUtils.getMenu(target.getLocation());
                if (targetMenu != null) {
                    executeToBlockMenu(context, busBlock, settingHolder, target);
                } else {
                    executeToVanillaContainer(context, busBlock, settingHolder, target);
                }
            } else {
                executeToBlockMenu(context, busBlock, settingHolder, target);
            }
        }
    }

    public static void executeChained(
            @Nonnull BusTickContext context, @Nonnull Block busBlock, @Nonnull ISettingSlotHolder settingHolder) {
        if (context.getDirection() == BlockFace.SELF) return;
        if (!context.isValid()) return;

        List<Pair<ItemKey, Integer>> settings = ensureSettingsCache(busBlock, settingHolder);
        if (settings == null) return;

        IStorage networkStorage = context.getNetworkStorage();
        int tickMultiplier = context.getTickMultiplier();

        int slotCount = settingHolder.getSettingSlots().length;
        ItemKey[] uniqueKeys = new ItemKey[slotCount];
        long[] baseAmounts = new long[slotCount];
        int uniqueCount = mergeSettings(settings, tickMultiplier, uniqueKeys, baseAmounts);
        if (uniqueCount == 0) return;

        BlockFace dir = context.getDirection();
        int dx = dir.getModX();
        int dy = dir.getModY();
        int dz = dir.getModZ();
        Block origin = context.getBlock();
        World world = origin.getWorld();
        int bx = origin.getX() + dx;
        int by = origin.getY() + dy;
        int bz = origin.getZ() + dz;
        int chainDist = context.getChainDistance();

        int validCount = 0;
        BlockMenu[] validMenus = new BlockMenu[chainDist];
        int[][][] validSlotArrays = new int[chainDist][uniqueCount][];

        for (int i = 0; i < chainDist; i++) {
            Block target = world.getBlockAt(bx + dx * i, by + dy * i, bz + dz * i);
            BlockMenu targetInv = StorageCacheUtils.getMenu(target.getLocation());
            if (targetInv == null || targetInv.locked()) continue;

            int[][] slotsForTarget = new int[uniqueCount][];
            boolean hasAnySlot = false;
            for (int j = 0; j < uniqueCount; j++) {
                try {
                    slotsForTarget[j] = targetInv
                            .getPreset()
                            .getSlotsAccessedByItemTransport(
                                    targetInv, ItemTransportFlow.INSERT, uniqueKeys[j].getItemStack());
                } catch (IllegalArgumentException e) {
                    slotsForTarget[j] = null;
                }
                if (slotsForTarget[j] != null && slotsForTarget[j].length > 0) hasAnySlot = true;
            }
            if (!hasAnySlot) continue;

            validMenus[validCount] = targetInv;
            validSlotArrays[validCount] = slotsForTarget;
            validCount++;
        }
        if (validCount == 0) return;

        ItemHashMap<Long> storageSnapshot = networkStorage.getStorageUnsafe();
        long[] totalDemand = new long[uniqueCount];
        for (int j = 0; j < uniqueCount; j++) {
            totalDemand[j] = Math.multiplyExact(baseAmounts[j], validCount);
        }

        int reqCount = 0;
        int[] reqIndices = new int[uniqueCount];
        ItemRequest[] batchReqs = new ItemRequest[uniqueCount];

        for (int j = 0; j < uniqueCount; j++) {
            Long available = storageSnapshot.getKey(uniqueKeys[j]);
            if (available == null || available <= 0) continue;
            long actualAmount = Math.min(totalDemand[j], available);
            if (actualAmount <= 0) continue;
            reqIndices[reqCount] = j;
            batchReqs[reqCount] = new ItemRequest(uniqueKeys[j], actualAmount);
            reqCount++;
        }
        if (reqCount == 0) return;

        ItemRequest[] finalReqs =
                reqCount == batchReqs.length ? batchReqs : java.util.Arrays.copyOf(batchReqs, reqCount);
        int targets = validCount;
        StorageTransfer.deliver(networkStorage, context.getNetworkInfo(), finalReqs, held -> {
            for (int t = 0; t < targets; t++) {
                for (int r = 0; r < finalReqs.length; r++) {
                    int idx = reqIndices[r];
                    int[] slots = validSlotArrays[t][idx];
                    if (slots == null || slots.length == 0) continue;
                    placeInMenu(held, uniqueKeys[idx], baseAmounts[idx], slots, validMenus[t]);
                }
            }
        });
    }

    @Nullable private static List<Pair<ItemKey, Integer>> ensureSettingsCache(
            @Nonnull Block busBlock, @Nonnull ISettingSlotHolder settingHolder) {
        if (!ISettingSlotHolder.cache.containsKey(busBlock.getLocation())) {
            SlimefunBlockData data = StorageCacheUtils.getBlock(busBlock.getLocation());
            if (data == null) return null;
            ISettingSlotHolder.updateCache(busBlock, settingHolder, data);
        }
        return ISettingSlotHolder.getCache(busBlock.getLocation());
    }
}
