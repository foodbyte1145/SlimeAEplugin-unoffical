package me.ddggdd135.slimeae.api.power;

import java.util.Collection;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.EnergyCell;
import org.bukkit.Location;

/** AE 网络取电：汇总网络内所有能源元件的电荷，按先到先扣顺序扣减。 */
public final class NetworkPower {
    private NetworkPower() {}

    /** 返回网络内所有能源元件的实时可用电量；耗电机制关闭时视为无限供电。 */
    public static long getAvailablePower(@Nonnull NetworkInfo info) {
        return getAvailablePower(info.getChildren());
    }

    /** 按一组实时拓扑坐标统计可用电量，用于断电控制器恢复检测（不依赖已销毁网络的旧快照）。 */
    public static long getAvailablePower(@Nonnull Collection<Location> children) {
        if (!PowerConfig.isEnabled()) return Long.MAX_VALUE;
        long total = 0;
        var cells = SlimeAEPlugin.getNetworkData().AllEnergyCells;
        for (Location location : children) {
            EnergyCell cell = cells.get(location);
            if (cell == null) continue;
            int charge = cell.getCharge(location);
            if (charge > 0) total += charge;
        }
        return total;
    }

    /** 尝试扣减指定电量；不足时不扣任何电荷并返回 false。 */
    public static boolean consume(@Nonnull NetworkInfo info, long amount) {
        if (amount <= 0 || !PowerConfig.isEnabled()) return true;
        if (getAvailablePower(info) < amount) return false;

        long remaining = amount;
        var cells = SlimeAEPlugin.getNetworkData().AllEnergyCells;
        for (Location location : info.getChildren()) {
            if (remaining <= 0) break;
            EnergyCell cell = cells.get(location);
            if (cell == null) continue;
            int charge = cell.getCharge(location);
            if (charge <= 0) continue;
            int take = (int) Math.min(charge, remaining);
            cell.removeCharge(location, take);
            remaining -= take;
        }
        if (remaining > 0) return false;
        info.setCurrentPower(Math.max(0L, info.getCurrentPower() - amount));
        return true;
    }

    /** 优先从指定能源元件扣减电量；不足时不扣任何电荷并返回 false。 */
    public static boolean consumeFromCell(@Nonnull EnergyCell cell, @Nonnull Location location, long amount) {
        if (amount <= 0 || !PowerConfig.isEnabled()) return true;
        if (amount > Integer.MAX_VALUE) return false;
        int charge = cell.getCharge(location);
        if (charge < amount) return false;
        cell.removeCharge(location, (int) amount);
        return true;
    }
}
