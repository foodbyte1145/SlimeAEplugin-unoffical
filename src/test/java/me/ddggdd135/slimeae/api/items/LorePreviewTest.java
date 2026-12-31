package me.ddggdd135.slimeae.api.items;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

/** P0：后台预计算 Lore 前 8 项的纯内存回归测试。 */
class LorePreviewTest {
    private static ItemKey fakeKey(Material material, int hash) {
        ItemStack stack = new ItemStack(material) {
            @Override public int hashCode() { return hash; }
            @Override public boolean isSimilar(ItemStack other) { return this == other; }
            @Override public ItemStack asOne() { return this; }
            @Override public ItemStack clone() { return this; }
        };
        return new ItemKey(stack);
    }

    @Test
    void previewKeepsOnlyTopEightAndCarriesSummary() {
        ItemHashMap<Long> items = new ItemHashMap<>();
        List<Material> materials = new ArrayList<>(List.of(
                Material.values()).subList(0, 40));
        for (int i = 0; i < materials.size(); i++) {
            items.putKey(fakeKey(materials.get(i), i + 1), (long) (i + 1) * 2);
        }
        Comparator<Map.Entry<ItemKey, Long>> byMaterial = Comparator.comparingInt(
                entry -> entry.getKey().getItemStack().getType().ordinal());
        var preview = MEStorageCellCache.computeLorePreview(items, 1640, 4096, 2, 7, byMaterial);

        assertEquals(8, preview.top().size());
        assertEquals(40, preview.totalKinds());
        assertEquals(1640, preview.stored());
        assertEquals(4096, preview.size());
        assertEquals(2, preview.unresolvedKinds());
        assertEquals(7, preview.unresolvedAmount());
        for (int i = 0; i < 8; i++) {
            assertEquals(materials.get(i), preview.top().get(i).getKey().getType());
            assertEquals((long) (i + 1) * 2, preview.top().get(i).getValue());
        }
    }

    @Test
    void emptyCellProducesEmptyPreview() {
        var preview = MEStorageCellCache.computeLorePreview(
                new ItemHashMap<>(), 0, 1024, 0, 0,
                Comparator.comparingInt(entry -> entry.getKey().getItemStack().getType().ordinal()));
        assertTrue(preview.top().isEmpty());
        assertEquals(0, preview.totalKinds());
        assertEquals(1024, preview.size());
    }
}
