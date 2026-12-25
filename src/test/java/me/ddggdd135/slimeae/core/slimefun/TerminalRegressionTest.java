package me.ddggdd135.slimeae.core.slimefun;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import me.ddggdd135.slimeae.core.items.SlimeAEItems;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class TerminalRegressionTest {
    @Test
    void inactiveNetworksClassesStayOutsideCoreBytecode() throws IOException {
        for (Class<?> type : new Class<?>[] {SlimeAEItems.class, MEIOPort.class}) {
            try (InputStream input = type.getResourceAsStream(type.getSimpleName() + ".class")) {
                assertNotNull(input);
                String bytes = new String(input.readAllBytes(), StandardCharsets.ISO_8859_1);
                assertFalse(bytes.contains("io/github/sefiraat/networks/"), type.getName());
            }
        }
    }

    @Test
    void recentEntriesAndNegativeLookupsShareTheLimit() {
        Map<Integer, String> cache = BoundedCache.create(2);
        cache.put(1, null);
        cache.put(2, "B");
        assertNull(cache.get(1));
        cache.put(3, "C");
        assertEquals(2, cache.size());
        assertTrue(cache.containsKey(1));
        assertFalse(cache.containsKey(2));
        for (int i = 4; i < 20_100; i++) cache.computeIfAbsent(i, String::valueOf);
        assertEquals(2, cache.size());
        assertFalse(cache.containsKey(1));
    }

    @Test
    void interfaceTreatsAnEmptySlotAsZeroAndReturnsForeignItemsFirst() {
        ItemStack wanted = new ItemStack(Material.STONE) {
            @Override public boolean isSimilar(ItemStack other) {
                return other != null && other.getType() == getType();
            }
        };
        assertEquals(0, MEInterface.matchingAmount(wanted, null));
        assertEquals(0, MEInterface.matchingAmount(wanted, new ItemStack(Material.AIR)));
        assertEquals(2, MEInterface.matchingAmount(wanted, new ItemStack(Material.STONE, 2)));
        assertEquals(-1, MEInterface.matchingAmount(wanted, new ItemStack(Material.PAPER)));
        assertEquals(-1, MEInterface.matchingAmount(null, new ItemStack(Material.PAPER)));
    }
}
