package me.ddggdd135.slimeae.api.abstracts;

import static org.junit.jupiter.api.Assertions.assertEquals;

import static org.mockito.Mockito.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class BusTickContextTest {

    @Test
    void clampsNonPositiveTickMultiplierAndNegativeChainDistance() {
        BusTickContext context = new BusTickContext.Builder()
                .tickMultiplier(0)
                .chainDistance(-8)
                .build();
        assertEquals(1, context.getTickMultiplier());
        assertEquals(0, context.getChainDistance());
    }

    @Test
    void distanceUsesLegacySlotUntilBlockMirrorExistsAndClampsBoth() {
        var data = mock(SlimefunBlockData.class);
        var old = new ItemStack(Material.REDSTONE_TORCH, 19);
        assertEquals(19, MEChainedBus.readDistance(data, old));
        assertEquals(1, MEChainedBus.readDistance(data, null));
        when(data.getData("distance")).thenReturn("25", "256", "0");
        assertEquals(25, MEChainedBus.readDistance(data, old));
        assertEquals(64, MEChainedBus.readDistance(data, null));
        assertEquals(1, MEChainedBus.readDistance(data, old));
    }

    @Test
    void keepsPositiveValues() {
        BusTickContext context = new BusTickContext.Builder()
                .tickMultiplier(145)
                .chainDistance(24)
                .build();
        assertEquals(145, context.getTickMultiplier());
        assertEquals(24, context.getChainDistance());
    }
}
