package me.ddggdd135.slimeae.api.abstracts;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.blockdata.MEChainedBusData;
import me.ddggdd135.slimeae.api.blockdata.MEChainedBusDataAdapter;
import me.ddggdd135.slimeae.api.interfaces.IBlockData;
import me.ddggdd135.slimeae.api.interfaces.IBlockDataAdapter;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.PendingSyncQueue;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

public abstract class MEChainedBus extends MEBus {
    private static final MEChainedBusDataAdapter adapter = new MEChainedBusDataAdapter();
    private static boolean async;
    private final PendingSyncQueue pending = new PendingSyncQueue();
    private static final String DISTANCE_KEY = "distance";

    public MEChainedBus(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    public int getDistanceSlot() {
        return 24;
    }

    @Override
    public void newInstance(@Nonnull BlockMenu menu, @Nonnull Block block) {
        super.newInstance(menu, block);

        menu.addMenuClickHandler(getDistanceSlot(), ItemUtils.getDistanceSlotClickHandler());
        SlimefunBlockData data = StorageCacheUtils.getBlock(menu.getLocation());
        if (data == null) {
            if (menu.getItemInSlot(getDistanceSlot()) == null) {
                menu.replaceExistingItem(getDistanceSlot(), MenuItems.DISTANCE, false);
            }
            return;
        }
        StorageCacheUtils.executeAfterLoad(data, () -> {
            if (data.isPendingRemove() || StorageCacheUtils.getBlock(menu.getLocation()) != data) return;
            if (data.getBlockMenu() != null && data.getBlockMenu() != menu) return;
            ItemStack current = menu.getItemInSlot(getDistanceSlot());
            int distance = readDistance(data, current);
            if (current == null || current.getAmount() != distance || !current.isSimilar(MenuItems.DISTANCE)) {
                menu.replaceExistingItem(getDistanceSlot(), MenuItems.DISTANCE.asQuantity(distance), false);
            }
            if (!Integer.toString(distance).equals(data.getData(DISTANCE_KEY))) {
                data.setData(DISTANCE_KEY, Integer.toString(distance));
            }
        }, true);
    }

    static int readDistance(SlimefunBlockData data, @Nullable ItemStack current) {
        String raw = data.getData(DISTANCE_KEY);
        if (raw != null) {
            try {
                return Math.clamp(Integer.parseInt(raw.trim()), 1, 64);
            } catch (NumberFormatException e) {
                SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING,
                        "链式总线距离无效，使用菜单中的距离 " + data.getLocation(), e);
            }
        }
        return current == null || current.getType().isAir() ? 1 : Math.clamp(current.getAmount(), 1, 64);
    }

    public int getDistance(@Nonnull Location location) {
        SlimefunBlockData data = StorageCacheUtils.getBlock(location);
        if (data == null || !data.isDataLoaded() || data.getBlockMenu() == null) return 0;
        return readDistance(data, data.getBlockMenu().getItemInSlot(getDistanceSlot()));
    }

    public void setDistance(@Nonnull Location location, int distance) {
        SlimefunBlockData data = StorageCacheUtils.getBlock(location);
        if (data == null || data.isPendingRemove()) return;
        BlockMenu menu = data.getBlockMenu();
        if (menu == null) return;
        distance = Math.clamp(distance, 1, 64);
        menu.replaceExistingItem(getDistanceSlot(), MenuItems.DISTANCE.asQuantity(distance), false);
        data.setData(DISTANCE_KEY, Integer.toString(distance));
        menu.save(location);
    }

    @Override
    protected void tick(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        ItemUtils.runOnMainThread(block, () -> tickOnMainThread(block, item, data));
    }

    protected void tickOnMainThread(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        BlockMenu blockMenu = data.getBlockMenu();
        if (blockMenu == null) return;
        if (blockMenu.hasViewer()) updateGui(data);
        if (async) return;

        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
        if (info != null && info.isPowered() && StorageCacheUtils.getBlock(block.getLocation()) == data) {
            runBus(block, data, blockMenu, info);
        }
    }

    @Override
    public void onNetworkTimeConsumingTick(Block block, NetworkInfo networkInfo) {
        if (async && pending.enqueue(block.getLocation())) {
            Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), this::drainPendingSync);
        }
    }

    private void drainPendingSync() {
        for (Location location : pending.takeBatch()) {
            try {
                if (!location.isChunkLoaded()) continue;
                SlimefunBlockData data = StorageCacheUtils.getBlock(location);
                if (data == null || data.isPendingRemove() || !getId().equals(data.getSfId())) continue;
                BlockMenu menu = data.getBlockMenu();
                if (menu == null || menu.locked()) continue;
                NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(location);
                if (info != null && info.isPowered()) runBus(location.getBlock(), data, menu, info);
            } catch (RuntimeException e) {
                SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "链式总线运行失败 " + location, e);
            }
        }
    }

    private void runBus(Block block, SlimefunBlockData data, BlockMenu menu, NetworkInfo info) {
        BusTickContext context = new BusTickContext.Builder()
                .block(block)
                .blockMenu(menu)
                .networkInfo(info)
                .direction(getDirection(menu))
                .chainDistance(getDistance(block.getLocation()))
                .tickMultiplier(tickCardsAndGetMultiplier(block, this, data))
                .build();
        onMEBusTick(block, this, data, context);
    }

    @Override
    public int[] getBorderSlots() {
        return new int[] {
            0,
            1,
            2,
            3,
            4,
            5,
            6,
            7,
            8,
            9,
            10,
            11,
            13,
            14,
            16,
            17,
            18,
            19,
            21,
            23,
            25,
            26,
            27,
            28,
            29,
            31,
            32,
            34,
            35,
            36,
            37,
            38,
            39,
            40,
            41,
            42,
            43,
            44,
            48,
            49,
            50,
            51,
            52,
            53 // 移除45,46,47用于卡槽
        };
    }

    @Nullable public MEChainedBusData getData(@Nonnull Location location) {
        MEChainedBusData data = new MEChainedBusData();
        SlimefunBlockData slimefunBlockData = StorageCacheUtils.getBlock(location);
        if (slimefunBlockData == null) return null;
        SlimefunItem slimefunItem = SlimefunItem.getById(slimefunBlockData.getSfId());
        if (!(slimefunItem instanceof MEChainedBus)) return null;
        BlockMenu blockMenu = slimefunBlockData.getBlockMenu();
        if (blockMenu == null) return null;

        data.setDirection(getDirection(blockMenu));
        data.setDistance(getDistance(location));

        return data;
    }

    public void applyData(@Nonnull Location location, @Nullable IBlockData data) {
        if (!canApplyData(location, data)) return;
        SlimefunBlockData slimefunBlockData = StorageCacheUtils.getBlock(location);
        BlockMenu blockMenu = slimefunBlockData.getBlockMenu();
        MEChainedBusData meChainedBusData = (MEChainedBusData) data;

        setDirection(blockMenu, meChainedBusData.getDirection());
        setDistance(location, meChainedBusData.getDistance());
    }

    public boolean hasData(@Nonnull Location location) {
        SlimefunBlockData slimefunBlockData = StorageCacheUtils.getBlock(location);
        if (slimefunBlockData == null) return false;
        SlimefunItem slimefunItem = SlimefunItem.getById(slimefunBlockData.getSfId());
        if (!(slimefunItem instanceof MEBus)) return false;
        BlockMenu blockMenu = slimefunBlockData.getBlockMenu();
        return blockMenu != null;
    }

    public boolean canApplyData(@Nonnull Location location, @Nullable IBlockData blockData) {
        SlimefunBlockData slimefunBlockData = StorageCacheUtils.getBlock(location);
        if (slimefunBlockData == null) return false;
        SlimefunItem slimefunItem = SlimefunItem.getById(slimefunBlockData.getSfId());
        if (!(slimefunItem instanceof MEChainedBus)) return false;
        BlockMenu blockMenu = slimefunBlockData.getBlockMenu();
        if (blockMenu == null) return false;
        return blockData instanceof MEChainedBusData;
    }

    @Nonnull
    public IBlockDataAdapter<?> getAdapter() {
        return adapter;
    }

    public static void reloadConfig() {
        async = SlimeAEPlugin.getInstance().getConfig().getBoolean("chained-bus.async", true);
    }

    public static boolean isAsync() {
        return async;
    }
}
