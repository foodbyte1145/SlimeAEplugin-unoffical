package me.ddggdd135.slimeae.core.slimefun;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.attributes.EnergyNetComponent;
import io.github.thebusybiscuit.slimefun4.core.handlers.BlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.core.networks.energy.EnergyNetComponentType;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import java.util.Map;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.libs.gugulib.api.interfaces.InventoryBlock;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

/**
 * 能源元件：以 Slimefun 能源网络充电，作为 AE 网络的总电源。
 *
 * <p>界面与 {@link ParallelDriver} 一致（6 个槽位），可放入 Slimefun 各级电容叠加容量；
 * 网络总电量取所有已接入能源元件的实时 charge 之和，供控制器与分子装配室扣减。
 */
public class EnergyCell extends SlimefunItem implements IMEObject, EnergyNetComponent, InventoryBlock {
    private static final String CHARGE_KEY = "energy-charge";
    private static final int[] CAPACITOR_SLOTS = {10, 11, 12, 19, 20, 21};
    private static final int[] BORDER_SLOTS = {
        0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 13, 14, 15, 16, 17, 18, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35
    };

    /** 各级电容单件容量（与题定对照表一致）。 */
    private static final Map<String, Integer> CAPACITOR_VALUES = Map.of(
            "SMALL_CAPACITOR", 128,
            "MEDIUM_CAPACITOR", 512,
            "BIG_CAPACITOR", 1024,
            "LARGE_CAPACITOR", 8192,
            "CARBONADO_EDGED_CAPACITOR", 65536,
            "ENERGIZED_CAPACITOR", 524288);

    /**
     * EnergyNetComponent#getCapacity() 无坐标参数且返回 int，因此取 int 上限作为理论最大容量，
     * 不再把 Slimefun 能源网充电卡在 6×524288。实际容量由 getBlockCapacity 按槽内电容数量动态决定，
     * 放入电容只提高最大储量，不改变当前电荷。
     */
    public static final int MAX_CAPACITY = Integer.MAX_VALUE;

    public EnergyCell(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
        createPreset(this);
        addItemHandler(onBlockBreak());
    }

    @Nonnull @Override
    public EnergyNetComponentType getEnergyComponentType() {
        return EnergyNetComponentType.CONSUMER;
    }

    @Override
    public int getCapacity() {
        return MAX_CAPACITY;
    }

    /** 单件电容容量；非电容返回 0。 */
    public static int capacitorValue(@Nonnull String slimefunItemId) {
        return CAPACITOR_VALUES.getOrDefault(slimefunItemId, 0);
    }

    /** 按槽位物品计算总容量（含堆叠数量）；纯计算，供单测复用。 */
    public static int capacityOf(@Nonnull ItemStack[] slots, @Nonnull java.util.function.Function<ItemStack, String> idResolver) {
        long total = 0;
        for (ItemStack item : slots) {
            if (item == null || item.getType().isAir()) continue;
            int value = capacitorValue(idResolver.apply(item));
            if (value > 0) {
                total += (long) value * item.getAmount();
                if (total >= Integer.MAX_VALUE) return Integer.MAX_VALUE;
            }
        }
        return (int) total;
    }

    /** 按方块中实际放入的电容（含堆叠数量）计算容量上限。 */
    public static int getBlockCapacity(@Nonnull Location location) {
        BlockMenu menu = StorageCacheUtils.getMenu(location);
        if (menu == null) return 0;
        ItemStack[] slots = new ItemStack[CAPACITOR_SLOTS.length];
        for (int i = 0; i < CAPACITOR_SLOTS.length; i++) {
            slots[i] = menu.getItemInSlot(CAPACITOR_SLOTS[i]);
        }
        return capacityOf(slots, ItemUtils::getSlimefunId);
    }

    /** 读取当前电量并钳位到实际电容容量，防止取出电容后出现超过容量的虚电量。 */
    @Override
    public int getCharge(@Nonnull Location l) {
        int capacity = getBlockCapacity(l);
        if (capacity <= 0) return 0;
        return Math.min(EnergyNetComponent.super.getCharge(l), capacity);
    }

    @Override
    public void addCharge(@Nonnull Location l, int charge) {
        if (charge <= 0) return;
        int capacity = getBlockCapacity(l);
        if (capacity <= 0) return;
        int current = getCharge(l);
        if (current >= capacity) return;
        int next = (int) Math.min(capacity, (long) current + charge);
        StorageCacheUtils.setData(l, CHARGE_KEY, String.valueOf(next));
    }

    @Override
    public void setCharge(@Nonnull Location l, int charge) {
        int capacity = getBlockCapacity(l);
        int next = Math.max(0, Math.min(charge, capacity));
        StorageCacheUtils.setData(l, CHARGE_KEY, String.valueOf(next));
    }

    @Override
    public void removeCharge(@Nonnull Location l, int charge) {
        if (charge <= 0) return;
        int current = getCharge(l);
        if (current <= 0) return;
        int next = Math.max(0, current - charge);
        StorageCacheUtils.setData(l, CHARGE_KEY, String.valueOf(next));
    }

    /** 电容槽位变化后把已存电荷钳位到新容量。 */
    public static void clampCharge(@Nonnull Location location) {
        int capacity = getBlockCapacity(location);
        int current = super_getCharge(location);
        if (current > capacity) {
            StorageCacheUtils.setData(location, CHARGE_KEY, String.valueOf(capacity));
        }
    }

    private static int super_getCharge(@Nonnull Location location) {
        var data = StorageCacheUtils.getBlock(location);
        if (data == null || data.isPendingRemove()) return 0;
        String charge = data.getData(CHARGE_KEY);
        if (charge == null) return 0;
        try {
            return Integer.parseInt(charge);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}

    @Override
    public int[] getInputSlots() {
        return new int[0];
    }

    @Override
    public int[] getOutputSlots() {
        return new int[0];
    }

    public int[] getCapacitorSlots() {
        return CAPACITOR_SLOTS.clone();
    }

    @Override
    public void init(@Nonnull BlockMenuPreset preset) {
        for (int slot : BORDER_SLOTS) {
            preset.addItem(slot, ChestMenuUtils.getBackground(), ChestMenuUtils.getEmptyClickHandler());
        }
    }

    @Override
    public void newInstance(@Nonnull BlockMenu menu, @Nonnull Block block) {
        for (int slot : CAPACITOR_SLOTS) {
            menu.addMenuClickHandler(slot, (player, i, cursor, clickAction) -> {
                // 点击时菜单尚未提交，延后一 tick 再按新电容钳位已有电荷
                Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> clampCharge(block.getLocation()));
                return true;
            });
        }
    }

    @Nonnull
    private BlockBreakHandler onBlockBreak() {
        return new SimpleBlockBreakHandler() {
            @Override
            public void onBlockBreak(@Nonnull Block b) {
                BlockMenu blockMenu = StorageCacheUtils.getMenu(b.getLocation());
                if (blockMenu != null) {
                    blockMenu.dropItems(b.getLocation(), CAPACITOR_SLOTS);
                }
            }
        };
    }
}
