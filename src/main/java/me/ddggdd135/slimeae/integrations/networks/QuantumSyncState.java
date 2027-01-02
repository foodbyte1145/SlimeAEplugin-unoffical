package me.ddggdd135.slimeae.integrations.networks;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import io.github.sefiraat.networks.network.stackcaches.QuantumCache;
import io.github.sefiraat.networks.slimefun.network.NetworkQuantumStorage;
import java.util.Iterator;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.Location;

/** 以 Slimefun 已加载的方块数据为准，避免另建常驻坐标表及重复写入。 */
public final class QuantumSyncState {
    private Iterator<Location> pending;
    private int started;
    private boolean initialized;

    static boolean matches(SlimefunBlockData data, QuantumCache cache) {
        return Long.toString(cache.getAmountLong()).equals(data.getData("stored_amount"))
                && Boolean.toString(cache.isVoidExcess()).equals(data.getData("void_excess"))
                && (!cache.supportsCustomMaxAmount()
                        || Long.toString(cache.getLimitLong()).equals(data.getData("custom_max_amount")));
    }

    public void advance(int tick, long deadline) {
        advance(tick, deadline, () -> NetworkQuantumStorage.getCaches().keySet().iterator(), QuantumStorage::sync);
    }

    void advance(int tick, long deadline, Supplier<Iterator<Location>> source, Consumer<Location> sync) {
        if (pending == null) {
            if (initialized && tick - started < 20) return;
            pending = source.get();
            started = tick;
            initialized = true;
        }
        for (int i = 0; i < 128 && pending.hasNext(); i++) {
            if (System.nanoTime() >= deadline) return;
            sync.accept(pending.next());
        }
        if (!pending.hasNext()) pending = null;
    }

    public static void flushLoaded() {
        NetworkQuantumStorage.getCaches().keySet().forEach(QuantumStorage::sync);
    }
}
