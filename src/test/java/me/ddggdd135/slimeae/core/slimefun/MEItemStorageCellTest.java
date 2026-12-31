package me.ddggdd135.slimeae.core.slimefun;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.*;

import de.tr7zw.changeme.nbtapi.NBTType;
import de.tr7zw.changeme.nbtapi.iface.ReadableNBT;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class MEItemStorageCellTest {
    @Test
    void malformedIdsAreNeverTruncatedOrPaddedAndLegacyStringsStillWork() {
        var nbt = mock(ReadableNBT.class);
        var id = UUID.fromString("01234567-89ab-cdef-9876-543210fedcba");
        for (String key : List.of(MEItemStorageCell.UUID_KEY, MEItemStorageCell.SERVER_UUID_KEY)) {
            when(nbt.hasTag(key, NBTType.NBTTagIntArray)).thenReturn(true);
            when(nbt.getIntArray(key)).thenReturn(new int[3], new int[5],
                    new int[] {0x01234567, 0x89abcdef, 0x98765432, 0x10fedcba});
            assertNull(MEItemStorageCell.readUuid(nbt, key));
            assertNull(MEItemStorageCell.readUuid(nbt, key));
            assertEquals(id, MEItemStorageCell.readUuid(nbt, key));
            verify(nbt, never()).getUUID(key);
            when(nbt.hasTag(key, NBTType.NBTTagIntArray)).thenReturn(false);
            when(nbt.hasTag(key, NBTType.NBTTagString)).thenReturn(true);
            when(nbt.getUUID(key)).thenReturn(id);
            when(nbt.getString(key)).thenReturn(id.toString(), "1-2-3-4-5");
            assertEquals(id, MEItemStorageCell.readUuid(nbt, key));
            assertNull(MEItemStorageCell.readUuid(nbt, key));
        }
    }

    @Test
    void menuMarksOnlyChangedWarningsAndTheirRemovalOnRecovery() {
        var menu = mock(BlockMenu.class);
        var stack = new ItemStack(Material.PAPER);
        var cell = mock(MEStorageCellCache.class);
        try (var bukkit = mockStatic(Bukkit.class);
                var cache = mockStatic(MEStorageCellCache.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false, true);
            cache.when(() -> MEStorageCellCache.preloadAsync(stack)).thenReturn(null, null, null, cell);
            cache.when(() -> MEStorageCellCache.syncLoadLore(stack, false)).thenReturn(true, false);
            cache.when(() -> MEStorageCellCache.syncLoadLore(stack, true)).thenReturn(true);

            assertNull(MEItemStorageCell.getStorageForMenu(menu, stack));
            verify(menu, never()).markDirty();
            assertNull(MEItemStorageCell.getStorageForMenu(menu, stack));
            assertNull(MEItemStorageCell.getStorageForMenu(menu, stack));
            verify(menu).markDirty();
            assertSame(cell, MEItemStorageCell.getStorageForMenu(menu, stack));
            verify(menu, times(2)).markDirty();
        }
    }

    @Test
    void topEightPreservesStableOrderIncludingEqualDisplayNames() {
        Random random = new Random(1122);
        Comparator<Integer> order = Comparator.comparingInt(n -> n % 11);
        for (int size : new int[] {0, 1, 7, 8, 9, 50, 10000}) {
            List<Integer> input = random.ints(size, 0, 100000).boxed().toList();
            assertEquals(input.stream().sorted(order).limit(8).toList(), MEItemStorageCell.firstEight(input, order));
        }
    }
}
