package me.ddggdd135.slimeae.tasks;

import java.util.Iterator;
import java.util.logging.Level;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.enums.AETaskType;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.core.NetworkInfo;
import org.bukkit.Location;

public class NetworkTimeConsumingTask extends NetworkTickLoop {
    public NetworkTimeConsumingTask() {
        super(AETaskType.NETWORK_TIME_CONSUMING, 2_000_000L);
    }

    @Override
    protected TickQueue.Work newWork(NetworkInfo info) {
        if (info.getTimeConsumingChildren().isEmpty()) return null;
        return new TickQueue.Work() {
            private Iterator<Location> children;

            @Override
            public boolean advance(long deadline) {
                if (!info.isCurrentNetwork() || !info.getController().isChunkLoaded()
                        || info.needsChildrenUpdate()) return true;
                if (children == null) children = info.getTimeConsumingChildren().iterator();
                while (children.hasNext()) {
                    if (System.nanoTime() >= deadline) return false;
                    Location loc = children.next();
                    if (!info.getTimeConsumingChildren().contains(loc)) continue;
                    IMEObject item = SlimeAEPlugin.getNetworkData().AllNetworkBlocks.get(loc);
                    if (item == null || !loc.isChunkLoaded()) continue;
                    try {
                        item.onNetworkTimeConsumingTick(loc.getBlock(), info);
                    } catch (Exception | LinkageError e) {
                        SlimeAEPlugin.getInstance().getLogger().log(Level.SEVERE, "Failed to tick " + loc, e);
                    }
                    if (info.isDisposed()) return true;
                }
                return true;
            }
        };
    }
}
