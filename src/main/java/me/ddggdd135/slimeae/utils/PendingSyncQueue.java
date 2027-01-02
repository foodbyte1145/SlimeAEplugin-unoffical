package me.ddggdd135.slimeae.utils;

import java.util.LinkedHashSet;
import java.util.Set;
import org.bukkit.Location;

/** 同一批坐标只调度一次。取批时交换集合，处理期间同坐标再次入队也留给下一批。 */
public final class PendingSyncQueue {
    private Set<Location> pending = new LinkedHashSet<>();

    /** 返回 true 时调用方负责调度一次主线程任务。 */
    public synchronized boolean enqueue(Location location) {
        boolean schedule = pending.isEmpty();
        pending.add(location);
        return schedule;
    }

    public synchronized Set<Location> takeBatch() {
        Set<Location> batch = pending;
        pending = new LinkedHashSet<>();
        return batch;
    }
}
