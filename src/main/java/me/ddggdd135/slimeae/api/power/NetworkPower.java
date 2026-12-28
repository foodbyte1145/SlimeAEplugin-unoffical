package me.ddggdd135.slimeae.api.power;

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
        if (!PowerConfig.isEnabled()) return Long.MAX_VALUE;
        long total = 0;
        var cells = SlimeAEPlugin.getNetworkData().AllEnergyCells;
        for (Location location : info.getChildren()) {
            if (!cells.containsKey(location)) continue;
            int charge = cells.get(location).getCharge(location);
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
}
