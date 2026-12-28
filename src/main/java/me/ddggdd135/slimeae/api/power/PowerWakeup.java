package me.ddggdd135.slimeae.api.power;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.core.NetworkData;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.EnergyCell;
import me.ddggdd135.slimeae.core.slimefun.MEController;
import org.bukkit.Bukkit;
import org.bukkit.Location;

/**
 * 能源元件充电唤醒：能源元件电量超过阈值时向所属 AE 网络发送恢复信号。
 *
 * <p>Slimefun 的 EnergyNet 在异步 TickerTask 中调用 {@link EnergyCell#setCharge(Location, long)}，
 * 因此信号只做去重与筛选，实际扣电与恢复统一调度到主线程执行。
 */
public final class PowerWakeup {
    /** 唤醒阈值：能源元件内能量超过 5J 才向网络发送恢复事件。 */
    public static final long WAKE_THRESHOLD = 5L;

    private static final Set<Location> PENDING = ConcurrentHashMap.newKeySet();

    private PowerWakeup() {}

    public static void onEnergyCellCharged(@Nonnull Location cellLocation) {
        if (!PowerConfig.isEnabled()) return;
        NetworkData data = SlimeAEPlugin.getNetworkData();
        EnergyCell cell = data.AllEnergyCells.get(cellLocation);
        if (cell == null || cell.getCharge(cellLocation) <= WAKE_THRESHOLD) return;

        NetworkInfo info = data.locationToNetwork.get(cellLocation);
        if (info == null || info.isDisposed() || info.isPowered()) return;
        if (!PENDING.add(cellLocation)) return;

        Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
            PENDING.remove(cellLocation);
            MEController.tryRestoreFromCell(cellLocation, info);
        });
    }
}
