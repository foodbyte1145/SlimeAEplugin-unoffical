package me.ddggdd135.slimeae.api.power;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import me.ddggdd135.slimeae.core.slimefun.EnergyCell;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PowerConfigTest {
    @AfterEach void reset() {
        PowerConfig.applyForTest(false, Map.of());
    }

    @Test void consumptionIsZeroWhenDisabledOrUnconfigured() {
        PowerConfig.applyForTest(false, Map.of("MOLECULAR_ASSEMBLER", 5L));
        assertFalse(PowerConfig.isEnabled());
        assertEquals(5L, PowerConfig.getConsumption("MOLECULAR_ASSEMBLER"));
        assertEquals(0L, PowerConfig.getConsumption("ME_CONTROLLER"));

        PowerConfig.applyForTest(true, Map.of("ME_CONTROLLER", 3L, "MOLECULAR_ASSEMBLER", 0L));
        assertTrue(PowerConfig.isEnabled());
        assertEquals(3L, PowerConfig.getConsumption("ME_CONTROLLER"));
        assertEquals(0L, PowerConfig.getConsumption("MOLECULAR_ASSEMBLER"));
    }

    @Test void capacitorValuesMatchSpecificationAndStack() {
        assertEquals(128, EnergyCell.capacitorValue("SMALL_CAPACITOR"));
        assertEquals(512, EnergyCell.capacitorValue("MEDIUM_CAPACITOR"));
        assertEquals(1024, EnergyCell.capacitorValue("BIG_CAPACITOR"));
        assertEquals(8192, EnergyCell.capacitorValue("LARGE_CAPACITOR"));
        assertEquals(65536, EnergyCell.capacitorValue("CARBONADO_EDGED_CAPACITOR"));
        assertEquals(524288, EnergyCell.capacitorValue("ENERGIZED_CAPACITOR"));
        assertEquals(2000000000, EnergyCell.capacitorValue("INFINITY_CAPACITOR")); //无尽电容
        assertEquals(1000000000, EnergyCell.capacitorValue("LOGITECH_ENERGY_STORAGE_IO")); //逻辑储能塔
        assertEquals(0, EnergyCell.capacitorValue("PARALLEL_PROCESSOR"));

        ItemStack[] slots = new ItemStack[6];
        slots[0] = new ItemStack(Material.STONE, 3); // 模拟 SMALL_CAPACITOR ×3
        slots[1] = new ItemStack(Material.STONE, 2); // 模拟 ENERGIZED_CAPACITOR ×2
        assertEquals(128 * 3 + 524288 * 2, EnergyCell.capacityOf(slots, item -> {
            return item == slots[0] ? "SMALL_CAPACITOR" : "ENERGIZED_CAPACITOR";
        }));
    }

    @Test void energyCellCapacityFollowsCapacitorStacksBeyondSixSingleCapacitors() {
        assertEquals(Integer.MAX_VALUE, EnergyCell.MAX_CAPACITY);
        ItemStack[] slots = new ItemStack[6];
        java.util.Arrays.fill(slots, new ItemStack(Material.STONE, 64));
        assertEquals(6 * 64 * 524288, EnergyCell.capacityOf(slots, item -> "ENERGIZED_CAPACITOR"));
    }

    @Test void assemblerCostUsesCraftsPerTick() {
        assertEquals(8, PowerConfig.craftsPerTick(32));
        assertEquals(13, PowerConfig.craftsPerTick(53));
        assertEquals(0, PowerConfig.craftsPerTick(3));
        assertEquals(8L, PowerConfig.assemblerCraftCost(32, 1L));
        assertEquals(26L, PowerConfig.assemblerCraftCost(53, 2L));
        assertEquals(0L, PowerConfig.assemblerCraftCost(32, 0L));
        assertEquals(Long.MAX_VALUE, PowerConfig.assemblerCraftCost(32, Long.MAX_VALUE));
    }

    @Test void energyCellCapacityTiersMatchNetworksExpansion() {
        assertArrayEquals(
                new int[] {1000, 10000, 100000, 1000000, 100000000, Integer.MAX_VALUE},
                EnergyCell.CAPACITY_TIERS);
        assertEquals(Integer.MAX_VALUE, EnergyCell.MAX_CAPACITY);
    }
}
