package me.ddggdd135.slimeae.core.slimefun;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.handlers.BlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.Map;
import java.util.function.Predicate;
import javax.annotation.Nonnull;
import javax.annotation.OverridingMethodsMustInvokeSuper;
import me.ddggdd135.slimeae.libs.gugulib.api.abstracts.TickingBlock;
import me.ddggdd135.slimeae.libs.gugulib.api.interfaces.InventoryBlock;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.ICardHolder;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.api.operations.StorageTransfer;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

public class MEIOPort extends TickingBlock implements IMEObject, InventoryBlock, ICardHolder {

    @Override
    public boolean isSynchronized() {
        return false;
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    protected void tick(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {}

    public void onMEIOPortTick(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        // 加速卡会在同一帧多次调用，状态提示只在常规轮次同步一次。
        transfer(block, false);
    }

    private final Map<Location, Rotation> rotations = BoundedCache.create(4096);

    /** 同一端口每个输入槽、两个方向分别轮换，避免两个元件共用游标时跳过同一种物品。 */
    static final class Rotation {
        private final int[] cursors = new int[54 * 2];
        // 加速卡同一服务器 tick 可多次回调，失败额度按输入槽共享，成功搬运仍可继续加速。
        private final byte[] failures = new byte[54];
        private int frame;
        private int failedTicks;
        private int lastFailure;

        boolean waiting(int tick) {
            if (frame != tick) {
                frame = tick;
                java.util.Arrays.fill(failures, (byte) 0);
            }
            if (failedTicks < 20) return false;
            if (tick - lastFailure < 40) return true;
            failedTicks = 0;
            return false;
        }

        void record(int tick, boolean progress) {
            if (progress) failedTicks = 0;
            else if (failedTicks == 0 || tick != lastFailure) {
                lastFailure = tick;
                failedTicks++;
            }
        }

        boolean blocked(int slot) {
            return failures[slot] >= 4;
        }

        boolean advance(int slot, boolean upload, ItemKey[] keys, Predicate<ItemKey> move) {
            if (keys.length == 0) {
                failures[slot] = 4;
                return false;
            }
            int index = slot * 2 + (upload ? 0 : 1);
            int cursor = cursors[index] % keys.length;
            for (int i = 0; i < keys.length && !blocked(slot); i++) {
                ItemKey key = keys[cursor];
                cursor = (cursor + 1) % keys.length;
                cursors[index] = cursor;
                if (move.test(key)) return true;
                failures[slot]++;
            }
            failures[slot] = 4;
            return false;
        }
    }

    private void transfer(Block block, boolean syncLore) {
        Location location = block.getLocation();
        BlockMenu menu = StorageCacheUtils.getMenu(location);
        if (menu == null || menu.locked()) return;
        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(location);
        if (info == null || !info.isPowered()) return;
        ItemStack setting = menu.getItemInSlot(getSettingSlot());
        if (setting == null || setting.getType().isAir()) return;
        Rotation rotation = rotations.computeIfAbsent(location, ignored -> new Rotation());
        int tick = Bukkit.getCurrentTick();
        if (rotation.waiting(tick)) return;
        boolean upload = SlimefunUtils.isItemSimilar(setting, MenuItems.INPUT_MODE, true, false);
        boolean quantumEnabled = SlimeAEPlugin.getNetworksIntegration().isLoaded()
                || SlimeAEPlugin.getNetworksExpansionIntegration().isLoaded();
        boolean attempted = false;
        boolean changed = false;
        for (int slot : getMeStorageCellInputSlots()) {
            ItemStack stack = menu.getItemInSlot(slot);
            if (MEItemStorageCell.isStorageCell(stack) && MEItemStorageCell.isCurrentServer(stack)) {
                MEStorageCellCache cell = syncLore
                        ? MEItemStorageCell.getStorageForMenu(menu, stack)
                        : MEItemStorageCell.getStorageFast(stack);
                if (cell == null) continue;
                attempted = true;
                if (upload ? cell.getStorageUnsafe().isEmpty() : cell.getStored() >= cell.getSize()) {
                    MEItemStorageCell.updateLore(stack);
                    menu.replaceExistingItem(slot, null);
                    if (pushToOutputOrRestore(menu, slot, stack)) {
                        changed = true;
                        break;
                    }
                    continue;
                }
                if (rotation.blocked(slot)) continue;
                IStorage source = upload ? cell : info.getStorage();
                IStorage destination = upload ? info.getStorage() : cell;
                ItemKey[] keys = source.getStorageUnsafe().keyEntrySet().stream()
                        .filter(entry -> entry.getValue() > 0 && (upload || cell.getFilterData().matches(entry.getKey())))
                        .map(Map.Entry::getKey)
                        .toArray(ItemKey[]::new);
                long batch = 81920L + cell.getSize() / 100L;
                if (rotation.advance(slot, upload, keys, key -> moveBatch(source, destination, key, batch, info))) {
                    changed = true;
                    MEItemStorageCell.updateLore(stack);
                }
            } else if (quantumEnabled && QuantumPortTransfer.accepts(stack)) {
                attempted = true;
                switch (QuantumPortTransfer.transfer(stack, info, upload)) {
                    case FINISHED -> {
                        menu.replaceExistingItem(slot, null);
                        changed |= pushToOutputOrRestore(menu, slot, stack);
                    }
                    case MOVED -> changed = true;
                    case BLOCKED -> { }
                }
            }
        }
        if (attempted) rotation.record(tick, changed);
        if (changed) menu.markDirty();
    }

    static boolean moveBatch(IStorage source, IStorage destination, ItemKey key, long batch, NetworkInfo info) {
        boolean[] changed = {false};
        StorageTransfer.deliver(source, info, new ItemRequest[] {new ItemRequest(key, batch)}, held -> {
            long before = held.getOrDefault(key, 0L);
            if (before <= 0) return;
            destination.pushItem(held);
            changed[0] = held.getOrDefault(key, 0L) < before;
        });
        return changed[0];
    }

    /**
     * 将元件/量子存储推入输出槽；输出槽放不下时把剩余量放回原输入槽，避免物品直接消失。
     */
    private boolean pushToOutputOrRestore(@Nonnull BlockMenu blockMenu, int sourceSlot, @Nonnull ItemStack itemStack) {
        ItemStack leftover = blockMenu.pushItem(itemStack, getMeStorageCellOutputSlots());
        if (leftover != null && !leftover.getType().isAir() && leftover.getAmount() > 0) {
            blockMenu.replaceExistingItem(sourceSlot, leftover);
            return false;
        }
        return true;
    }

    public MEIOPort(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
        createPreset(this);
        addItemHandler(onBlockBreak());
    }

    @Nonnull
    private BlockBreakHandler onBlockBreak() {
        return new SimpleBlockBreakHandler() {

            @Override
            public void onBlockBreak(@Nonnull Block b) {
                rotations.remove(b.getLocation());
                BlockMenu blockMenu = StorageCacheUtils.getMenu(b.getLocation());
                if (blockMenu == null) return;

                blockMenu.dropItems(b.getLocation(), getMeStorageCellInputSlots());
                blockMenu.dropItems(b.getLocation(), getMeStorageCellOutputSlots());

                dropCards(blockMenu);
            }
        };
    }

    @Override
    public int[] getInputSlots() {
        return getMeStorageCellInputSlots();
    }

    @Override
    public int[] getOutputSlots() {
        return getMeStorageCellOutputSlots();
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    public void init(@Nonnull BlockMenuPreset preset) {
        preset.drawBackground(getBorderSlots());
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    public void newInstance(@Nonnull BlockMenu menu, @Nonnull Block block) {
        rotations.remove(block.getLocation());
        initCardSlots(menu);

        ItemStack setting = menu.getItemInSlot(getSettingSlot());
        if (setting == null || setting.getType().isAir()) {
            menu.replaceExistingItem(getSettingSlot(), MenuItems.INPUT_MODE);
        }

        menu.addMenuClickHandler(getSettingSlot(), (player, i, itemStack, clickAction) -> {
            rotations.remove(menu.getLocation());
            ItemStack setting1 = menu.getItemInSlot(getSettingSlot());
            if (SlimefunUtils.isItemSimilar(setting1, MenuItems.INPUT_MODE, true, false)) {
                menu.replaceExistingItem(getSettingSlot(), MenuItems.OUTPUT_MODE);
                return false;
            }

            menu.replaceExistingItem(getSettingSlot(), MenuItems.INPUT_MODE);
            return false;
        });
    }

    @Override
    public int[] getCardSlots() {
        return new int[] {45, 46, 47};
    }

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}

    public int getSettingSlot() {
        return 13;
    }

    @Override
    public void onNetworkTimeConsumingTick(Block block, NetworkInfo networkInfo) {
        if (!networkInfo.isPowered()) return;
        BlockMenu blockMenu = StorageCacheUtils.getMenu(block.getLocation());
        if (blockMenu == null) return;

        ItemStack setting = blockMenu.getItemInSlot(getSettingSlot());
        if (setting == null || setting.getType().isAir()) return;

        SlimefunBlockData data = StorageCacheUtils.getBlock(block.getLocation());
        if (data == null) return;
        SlimefunItem slimefunItem = SlimefunItem.getById(data.getSfId());
        if (slimefunItem == null) return;

        tickCards(block, slimefunItem, data);
        transfer(block, true);
    }

    public int[] getBorderSlots() {
        return new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 17, 18, 22, 26, 27, 31, 35, 36, 40, 44, 48, 49, 50, 51, 52, 53};
    }

    public int[] getMeStorageCellInputSlots() {
        return new int[] {10, 11, 12, 19, 20, 21, 28, 29, 30, 37, 38, 39};
    }

    public int[] getMeStorageCellOutputSlots() {
        return new int[] {14, 15, 16, 23, 24, 25, 32, 33, 34, 41, 42, 43};
    }
}
