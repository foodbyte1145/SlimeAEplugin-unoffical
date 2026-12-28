package me.ddggdd135.slimeae.core.slimefun;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.attributes.EnergyNetComponent;
import io.github.thebusybiscuit.slimefun4.core.networks.energy.EnergyNetComponentType;
import java.util.Map;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.api.power.PowerWakeup;
import me.ddggdd135.slimeae.core.NetworkInfo;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

/**
 * AE 网络能源元件：固定容量，作为 Slimefun 能源网 {@link EnergyNetComponentType#CONSUMER} 充电。
 *
 * <p>Slimefun 能源网按 {@link #getCapacity()} 计算需求并分配电量，因此每个档位返回真实固定容量，
 * 避免虚报容量抢占其他机器的供电。网络总电量取所有已接入能源元件的实时 charge 之和。
 */
public class EnergyCell extends SlimefunItem implements IMEObject, EnergyNetComponent {
    private static final String CHARGE_KEY = "energy-charge";

    /** 六档容量，与 NetworksExpansion 的 NETWORK_CAPACITOR_1~6 对齐。 */
    public static final int[] CAPACITY_TIERS = {
        1000, 10000, 100000, 1000000, 100000000, Integer.MAX_VALUE
    };

    /** 历史电容对照表，保留供数据兼容与单测使用；方块本身不再使用插槽电容。 */
    public static final Map<String, Integer> CAPACITOR_VALUES = Map.of(
            "SMALL_CAPACITOR", 128,
            "MEDIUM_CAPACITOR", 512,
            "BIG_CAPACITOR", 1024,
            "LARGE_CAPACITOR", 8192,
            "CARBONADO_EDGED_CAPACITOR", 65536,
            "ENERGIZED_CAPACITOR", 524288,
            "INFINITY_CAPACITOR", 2000000000,
            "LOGITECH_ENERGY_STORAGE_IO", 1000000000);

    public static final int MAX_CAPACITY = Integer.MAX_VALUE;

    private final int capacity;

    public EnergyCell(
            ItemGroup itemGroup,
            SlimefunItemStack item,
            RecipeType recipeType,
            ItemStack[] recipe,
            int capacity) {
        super(itemGroup, item, recipeType, recipe);
        this.capacity = Math.max(0, capacity);
    }

    public int getFixedCapacity() {
        return capacity;
    }

    @Nonnull @Override
    public EnergyNetComponentType getEnergyComponentType() {
        return EnergyNetComponentType.CONSUMER;
    }

    @Override
    public int getCapacity() {
        return capacity;
    }

    @Override
    public boolean isChargeable() {
        return capacity > 0;
    }

    /** 单件电容容量；非电容返回 0。 */
    public static int capacitorValue(@Nonnull String slimefunItemId) {
        return CAPACITOR_VALUES.getOrDefault(slimefunItemId, 0);
    }

    /** 按槽位物品计算总容量（含堆叠数量）；纯计算，供单测复用。 */
    public static int capacityOf(
            @Nonnull ItemStack[] slots, @Nonnull java.util.function.Function<ItemStack, String> idResolver) {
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

    @Override
    public int getCharge(@Nonnull Location l) {
        return Math.min(EnergyNetComponent.super.getCharge(l), capacity);
    }

    @Override
    public void addCharge(@Nonnull Location l, int charge) {
        if (charge <= 0 || capacity <= 0) return;
        int current = getCharge(l);
        if (current >= capacity) return;
        int next = (int) Math.min(capacity, (long) current + charge);
        StorageCacheUtils.setData(l, CHARGE_KEY, String.valueOf(next));
    }

    /** Slimefun EnergyNet 充电走 long 版本；写入电荷后向所属 AE 网络发送恢复唤醒事件。 */
    @Override
    public void setCharge(@Nonnull Location l, long charge) {
        EnergyNetComponent.super.setCharge(l, charge);
        PowerWakeup.onEnergyCellCharged(l);
    }

    @Override
    public void setCharge(@Nonnull Location l, int charge) {
        setCharge(l, (long) charge);
    }

    @Override
    public void removeCharge(@Nonnull Location l, int charge) {
        if (charge <= 0) return;
        int current = getCharge(l);
        if (current <= 0) return;
        StorageCacheUtils.setData(l, CHARGE_KEY, String.valueOf(Math.max(0, current - charge)));
    }

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}
}
