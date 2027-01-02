package me.ddggdd135.slimeae.api.operations;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.libraries.paperlib.PaperLib;
import java.util.function.IntFunction;
import java.util.function.ObjIntConsumer;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.api.abstracts.BusTickContext;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.item_transport.ItemTransportFlow;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.block.Furnace;
import org.bukkit.inventory.FurnaceInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

public final class ImportOperation {

    private ImportOperation() {}

    /** 先从源槽实际取出，再交付网络。剩余量优先还回原槽，避免从网络回滚时误取其它库存。 */
    static int moveToNetwork(BusTickContext context, int slot, ItemStack source, int requested,
                             IntFunction<ItemStack> read, ObjIntConsumer<ItemStack> write) {
        int before = source.getAmount();
        int offered = Math.min(before, requested);
        if (offered <= 0) return 0;
        ItemKey key = new ItemKey(source);
        ItemStack moving = source.asQuantity(offered);
        int removed = 0;
        try {
            try {
                write.accept(before == offered ? null : source.asQuantity(before - offered), slot);
            } finally {
                ItemStack after = read.apply(slot);
                int left = after != null && key.matches(after) ? after.getAmount() : 0;
                removed = Math.clamp(before - left, 0, offered);
                moving.setAmount(removed);
            }
            if (removed == 0) return 0;
            context.getNetworkStorage().pushItem(moving);
            return removed - Math.clamp(moving.getAmount(), 0, removed);
        } finally {
            int remainder = Math.clamp(moving.getAmount(), 0, removed);
            if (remainder > 0) restore(context, slot, key, remainder, read, write);
        }
    }

    private static void restore(BusTickContext context, int slot, ItemKey key, int remainder,
                                IntFunction<ItemStack> read, ObjIntConsumer<ItemStack> write) {
        ItemStack current = read.apply(slot);
        boolean empty = current == null || current.getType().isAir();
        int before = empty ? 0 : current.getAmount();
        try {
            if (empty || key.matches(current)) {
                write.accept(key.getItemStack().asQuantity(before + remainder), slot);
            }
        } finally {
            ItemStack after = read.apply(slot);
            int restored = after != null && key.matches(after) ? Math.clamp(after.getAmount() - before, 0, remainder) : 0;
            if (restored < remainder) {
                StorageTransfer.holdRemainder(context.getNetworkInfo(), key, remainder - restored);
            }
        }
    }

    private static void importSlots(BusTickContext context, boolean advanced, int count, int[] slots,
                                    IntFunction<ItemStack> read, ObjIntConsumer<ItemStack> write) {
        long remaining = 0;
        for (int i = 0; i < count; i++) {
            int slot = slots == null ? i : slots[i];
            ItemStack item = read.apply(slot);
            if (item == null || item.getType().isAir() || item.getAmount() <= 0) continue;
            if (remaining == 0) {
                remaining = (advanced ? (long) item.getMaxStackSize() : 1L) * context.getTickMultiplier();
            }
            int requested = (int) Math.min(remaining, item.getAmount());
            int moved = moveToNetwork(context, slot, item, requested, read, write);
            remaining -= moved;
            if (!advanced || remaining <= 0 || moved < requested) break;
        }
    }

    public static void execute(
            @Nonnull BusTickContext context,
            @Nonnull Block target,
            boolean checkNetwork,
            boolean allowVanilla,
            boolean advanced) {
        if (!context.isValid()) return;

        SlimefunBlockData slimefunBlockData = StorageCacheUtils.getBlock(target.getLocation());
        if (checkNetwork
                && slimefunBlockData != null
                && SlimefunItem.getById(slimefunBlockData.getSfId()) instanceof IMEObject) {
            return;
        }

        BlockMenu inv = StorageCacheUtils.getMenu(target.getLocation());
        if (inv != null) {
            executeFromBlockMenu(context, inv, advanced);
        } else if (allowVanilla && PaperLib.getBlockState(target, false).getState() instanceof Container container) {
            executeFromVanillaContainer(context, container, advanced);
        }
    }

    private static void executeFromBlockMenu(
            @Nonnull BusTickContext context, @Nonnull BlockMenu inv, boolean advanced) {
        if (inv.locked()) return;
        int[] outputSlots;
        try {
            outputSlots = inv.getPreset().getSlotsAccessedByItemTransport(inv, ItemTransportFlow.WITHDRAW, null);
        } catch (IllegalArgumentException e) {
            outputSlots = inv.getPreset().getSlotsAccessedByItemTransport(ItemTransportFlow.WITHDRAW);
        }
        if (outputSlots == null || outputSlots.length == 0) return;

        importSlots(context, advanced, outputSlots.length, outputSlots, inv::getItemInSlot,
                (stack, slot) -> inv.replaceExistingItem(slot, stack, false));
    }

    private static void executeFromVanillaContainer(
            @Nonnull BusTickContext context, @Nonnull Container container, boolean advanced) {
        if (container instanceof Furnace furnace) {
            FurnaceInventory inventory = furnace.getInventory();
            importSlots(context, advanced, 1, null, slot -> inventory.getResult(),
                    (stack, slot) -> inventory.setResult(stack));
            return;
        }
        Inventory inventory = container.getInventory();
        importSlots(context, advanced, inventory.getSize(), null, inventory::getItem,
                (stack, slot) -> inventory.setItem(slot, stack));
    }

    public static void executeSingleDirection(
            @Nonnull BusTickContext context, boolean checkNetwork, boolean allowVanilla) {
        if (context.getDirection() == BlockFace.SELF) return;
        Block target = context.getBlock().getRelative(context.getDirection());
        execute(context, target, checkNetwork, allowVanilla, false);
    }

    public static void executeMultiDirection(
            @Nonnull BusTickContext context, boolean checkNetwork, boolean allowVanilla) {
        if (context.getDirections() == null || context.getDirections().isEmpty()) return;
        for (BlockFace face : context.getDirections()) {
            if (face == BlockFace.SELF) continue;
            Block target = context.getBlock().getRelative(face);
            execute(context, target, checkNetwork, allowVanilla, true);
        }
    }

    public static void executeChained(@Nonnull BusTickContext context, boolean checkNetwork, boolean allowVanilla) {
        if (context.getDirection() == BlockFace.SELF) return;
        if (!context.isValid()) return;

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

        for (int i = 0; i < chainDist; i++) {
            Block target = world.getBlockAt(bx + dx * i, by + dy * i, bz + dz * i);
            execute(context, target, checkNetwork, allowVanilla, true);
        }
    }
}
