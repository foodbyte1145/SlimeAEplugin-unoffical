package me.ddggdd135.slimeae.core.slimefun;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.handlers.BlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.OverridingMethodsMustInvokeSuper;
import me.ddggdd135.slimeae.libs.gugulib.api.interfaces.InventoryBlock;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IMEStorageObject;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ChestMenu;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ClickAction;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

public class MEDrive extends SlimefunItem implements IMEStorageObject, InventoryBlock {
    /** [0]=各槽 stored 快照，[1]=各槽后台 Lore 预览版本号。 */
    private static final Map<Location, long[][]> lastStoredSnapshot = new ConcurrentHashMap<>();

    public MEDrive(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
        createPreset(this);
        addItemHandler(onBlockBreak());
    }

    @Nonnull
    private BlockBreakHandler onBlockBreak() {
        return new SimpleBlockBreakHandler() {

            @Override
            public void onBlockBreak(@Nonnull Block b) {
                BlockMenu blockMenu = StorageCacheUtils.getMenu(b.getLocation());

                if (blockMenu != null) {
                    for (int slot : getMEItemStorageCellSlots()) {
                        ItemStack itemStack = blockMenu.getItemInSlot(slot);
                        if (MEItemStorageCell.isStorageCell(itemStack)
                                && MEItemStorageCell.isCurrentServer(itemStack)) {
                            detachCell(b.getLocation(), itemStack);
                        }
                    }
                    blockMenu.dropItems(b.getLocation(), getMEItemStorageCellSlots());
                }
                lastStoredSnapshot.remove(b.getLocation());
            }
        };
    }

    @Override
    @Nullable public IStorage getStorage(Block block) {
        BlockMenu blockMenu = StorageCacheUtils.getMenu(block.getLocation());
        if (blockMenu == null) return null;
        StorageCollection storageCollection = new StorageCollection();
        for (int slot : getMEItemStorageCellSlots()) {
            ItemStack itemStack = blockMenu.getItemInSlot(slot);
            if (!MEItemStorageCell.isStorageCell(itemStack)) continue;
            if (!MEItemStorageCell.isCurrentServer(itemStack)) continue;
            MEStorageCellCache result = loadSlot(blockMenu, slot, itemStack);
            if (result != null) storageCollection.addStorage(result);
        }
        return storageCollection;
    }

    /** 只处理主线程刚复核的槽位。新盘首次绑定 UUID 也要保存，不能依赖玩家保持菜单打开。 */
    @Nullable public static MEStorageCellCache loadSlot(BlockMenu menu, int slot, ItemStack stack) {
        return loadSlot(menu, slot, stack, true);
    }

    @Nullable private static MEStorageCellCache loadSlot(BlockMenu menu, int slot, ItemStack stack, boolean checkReadyLore) {
        boolean unbound = MEStorageCellCache.uuidOf(stack) == null;
        MEStorageCellCache cell = MEItemStorageCell.getStorageFast(stack);
        boolean loreChanged = (cell == null || checkReadyLore) && MEStorageCellCache.syncLoadLore(stack, cell != null);
        if (loreChanged || (unbound && MEStorageCellCache.uuidOf(stack) != null)) saveSlot(menu, slot);
        return cell;
    }

    private static void saveSlot(BlockMenu menu, int slot) {
        menu.markDirty();
        var data = StorageCacheUtils.getBlock(menu.getLocation());
        if (data != null && !data.isPendingRemove() && data.getBlockMenu() == menu) {
            Slimefun.getDatabaseManager().getBlockDataController().saveBlockInventorySlot(data, slot);
        }
    }

    @Override
    public int[] getInputSlots() {
        return new int[0];
    }

    @Override
    public int[] getOutputSlots() {
        return new int[0];
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    public void init(@Nonnull BlockMenuPreset preset) {
        for (int slot : getBorderSlots()) {
            preset.addItem(slot, ChestMenuUtils.getBackground(), ChestMenuUtils.getEmptyClickHandler());
        }
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    public void newInstance(@Nonnull BlockMenu menu, @Nonnull Block block) {
        int[] cellSlots = getMEItemStorageCellSlots();
        menu.addPlayerInventoryClickHandler(new ChestMenu.AdvancedMenuClickHandler() {
            @Override
            public boolean onClick(
                    InventoryClickEvent e, Player player, int slot, ItemStack cursor, ClickAction action) {
                if (e.getAction() != InventoryAction.MOVE_TO_OTHER_INVENTORY) {
                    return true;
                }
                ItemStack clickedItem = e.getCurrentItem();
                if (clickedItem == null || clickedItem.getType().isAir()) return true;
                if (!MEItemStorageCell.isStorageCell(clickedItem)) return true;

                // Shift 存入由原版在事件返回后处理。即使同刻还有一次换盘，也不能沿用旧扫描。
                refreshAfterClick(block.getLocation());

                return true;
            }

            @Override
            public boolean onClick(Player player, int slot, ItemStack item, ClickAction action) {
                return true;
            }
        });

        for (int slot : cellSlots) {
            menu.addMenuClickHandler(slot, (player, i, cursor, clickAction) -> {
                // 在原版处理点击前撤销 A 盘的全部引用。若事件被取消，下一 tick 也会重挂原盘。
                detachCell(block.getLocation(), menu.getItemInSlot(i));
                refreshAfterClick(block.getLocation());

                return true;
            });
        }
    }

    private static void detachCell(Location location, ItemStack stack) {
        if (!MEItemStorageCell.isStorageCell(stack) || !MEItemStorageCell.isCurrentServer(stack)) return;
        MEItemStorageCell.updateLore(stack);
        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(location);
        if (info == null) return;
        // 当场废弃已扫到此槽的半成品，避免它在延迟回调之前重新发布旧盘。
        info.setNeedsStorageUpdate(true);
        MEStorageCellCache cell = MEItemStorageCell.getStorageFast(stack);
        if (cell != null) info.detachStorageCell(cell);
    }

    private static void refreshAfterClick(Location location) {
        lastStoredSnapshot.remove(location);
        Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
            NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(location);
            if (info != null) info.setNeedsStorageUpdate(true);
        });
    }

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {
        Location location = block.getLocation();
        BlockMenu blockMenu = StorageCacheUtils.getMenu(location);
        if (blockMenu == null) return;
        if (!blockMenu.hasViewer()) return;

        int[] slots = getMEItemStorageCellSlots();
        long[][] last = lastStoredSnapshot.get(location);
        boolean firstView = last == null;
        if (firstView) {
            last = new long[][] {new long[slots.length], new long[slots.length]};
            java.util.Arrays.fill(last[0], -1);
            java.util.Arrays.fill(last[1], -1);
            lastStoredSnapshot.put(location, last);
        }
        long[] lastStored = last[0];
        long[] lastLoreRev = last[1];

        for (int i = 0; i < slots.length; i++) {
            ItemStack itemStack = blockMenu.getItemInSlot(slots[i]);
            if (!MEItemStorageCell.isStorageCell(itemStack)) {
                lastStored[i] = -1;
                continue;
            }
            if (!MEItemStorageCell.isCurrentServer(itemStack)) {
                lastStored[i] = -1;
                continue;
            }

            // 空盘数量与初值同为 0，首次打开仍需清除以前保存的异常提示。
            MEStorageCellCache cache = loadSlot(blockMenu, slots[i], itemStack, firstView);
            if (cache == null) {
                lastStored[i] = -1;
                continue;
            }

            long currentStored = cache.getStored();
            long currentLoreRev = cache.loreRevision();
            if (currentStored != lastStored[i] || currentLoreRev != lastLoreRev[i]) {
                MEItemStorageCell.updateLore(itemStack);
                saveSlot(blockMenu, slots[i]);
                lastStored[i] = currentStored;
                lastLoreRev[i] = currentLoreRev;
            }
        }
    }

    public int[] getMEItemStorageCellSlots() {
        return new int[] {12, 13, 14, 21, 22, 23, 30, 31, 32, 39, 40, 41};
    }

    public int[] getBorderSlots() {
        return new int[] {
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 15, 16, 17, 18, 19, 20, 24, 25, 26, 27, 28, 29, 33, 34, 35, 36, 37,
            38, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53
        };
    }
}
