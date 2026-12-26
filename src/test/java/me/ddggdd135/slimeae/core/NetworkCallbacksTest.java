package me.ddggdd135.slimeae.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.core.slimefun.MEConversionMonitor;
import me.ddggdd135.slimeae.core.slimefun.MEDrive;
import org.bukkit.block.Block;
import org.junit.jupiter.api.Test;

class NetworkCallbacksTest {
    @Test
    void onlyTheMonitorNeedsControllerUpdates() {
        assertEquals(new NetworkData.Callbacks(true, false), NetworkData.CALLBACKS.get(MEConversionMonitor.class));
        assertEquals(new NetworkData.Callbacks(false, false), NetworkData.CALLBACKS.get(MEDrive.class));
    }

    @Test
    void inheritedAndCustomCallbacksAreIndependent() {
        abstract class SlowNode implements IMEObject {
            @Override
            public void onNetworkTimeConsumingTick(Block block, NetworkInfo info) {}
        }
        abstract class Both extends SlowNode {
            @Override
            public void onNetworkUpdate(Block block, NetworkInfo info) {}
        }
        abstract class Derived extends Both {}
        assertEquals(new NetworkData.Callbacks(false, true), NetworkData.CALLBACKS.get(SlowNode.class));
        assertEquals(new NetworkData.Callbacks(true, true), NetworkData.CALLBACKS.get(Derived.class));
    }
}
