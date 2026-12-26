package me.ddggdd135.slimeae.api.interfaces;

import static org.junit.jupiter.api.Assertions.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import me.ddggdd135.slimeae.core.slimefun.buses.MEExportBus;
import org.bukkit.block.Block;
import org.junit.jupiter.api.Test;

class CardSnapshotTest {
    private static final Map<String, Integer> SPEEDS = Map.of("normal", 1, "advanced", 9, "ultimate", 18);
    private static final int[] SLOTS = {0, 1, 2};

    @Test
    void customBusKeepsBothHooksInOrder() {
        assertTrue(CardSnapshot.DEFAULT_BUS_HOOKS.get(MEExportBus.class));
        ICardHolder custom = new ICardHolder() {
            int ticks;

            @Override public int[] getCardSlots() { return SLOTS; }
            @Override public void tickFunctionalCards(Block block, SlimefunItem item, SlimefunBlockData data) {
                ticks++;
            }
            @Override public int computeAccelerationMultiplier(Block block, SlimefunItem item, SlimefunBlockData data) {
                return ticks * 2;
            }
        };
        assertEquals(2, custom.tickCardsAndGetMultiplier(null, null, null));
        assertEquals(4, custom.tickCardsAndGetMultiplier(null, null, null));
    }

    @Test
    void speedIsSummedOnceAndBaseSpeedIsSeparate() {
        String[] inputs = {"normal", "advanced", "ultimate"};
        AtomicInteger reads = new AtomicInteger();
        var snapshot = new CardSnapshot<>(null, SLOTS, i -> inputs[i], card -> {
            reads.incrementAndGet();
            return SPEEDS.get(card);
        });
        assertTrue(snapshot.functional.isEmpty());
        for (int i = 0; i < 100; i++) assertEquals(28, snapshot.speed);
        assertEquals(3, reads.get());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.entrySet().iterator().next().setValue(7));
    }

    @Test
    void repeatedFunctionalSlotsAreExecutedEveryRoundWithoutAccelerationActions() {
        String[] inputs = {"craft", "advanced", "craft"};
        var snapshot = new CardSnapshot<>(null, SLOTS, i -> inputs[i], SPEEDS::get);
        List<String> calls = new ArrayList<>();
        for (int i = 0; i < 2; i++) snapshot.functional.forEach(calls::add);
        assertEquals(List.of("craft", "craft", "craft", "craft"), calls);
        assertEquals(Map.of("craft", 2, "advanced", 1), snapshot);
        assertEquals(9, snapshot.speed);
    }

    @Test
    void rebuildingDoesNotMutateAnInFlightRound() {
        String[] inputs = {null, null, null};
        var first = new CardSnapshot<>(null, SLOTS, i -> inputs[i], SPEEDS::get);
        inputs[0] = inputs[1] = "ultimate";
        var second = new CardSnapshot<>(null, SLOTS, i -> inputs[i], SPEEDS::get);
        assertTrue(first.isEmpty());
        assertEquals(0, first.speed);
        assertEquals(36, second.speed);
        assertEquals(Map.of("ultimate", 2), second);
    }
}
