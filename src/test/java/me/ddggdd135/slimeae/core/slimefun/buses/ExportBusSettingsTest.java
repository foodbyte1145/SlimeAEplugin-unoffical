package me.ddggdd135.slimeae.core.slimefun.buses;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.abstracts.MEBus;
import me.ddggdd135.slimeae.api.blockdata.MEAdvancedExportBusData;
import me.ddggdd135.slimeae.api.blockdata.MEChainedExportBusData;
import me.ddggdd135.slimeae.api.interfaces.IInventoryBlockData;
import me.ddggdd135.slimeae.api.interfaces.ISettingSlotHolder;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ExportBusSettingsTest {
    @ParameterizedTest
    @ValueSource(classes = {MEExportBus.class, MEChainedExportBus.class, MEAdvancedExportBus.class})
    void savesAndRestoresAllSlotsInOrderBeforeInvalidatingCache(Class<? extends MEBus> type) {
        Location location = new Location(null, 11, 12, 13);
        try (var plugin = mockStatic(SlimeAEPlugin.class);
                var cache = mockStatic(StorageCacheUtils.class);
                var mirror = mockStatic(me.ddggdd135.slimeae.utils.ItemUtils.class);
                var items = mockStatic(SlimefunItem.class)) {
            SlimeAEPlugin instance = mock(SlimeAEPlugin.class);
            when(instance.getName()).thenReturn("SlimeAE");
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            MEBus bus = mock(type, CALLS_REAL_METHODS);
            BlockMenu menu = mock(BlockMenu.class);
            SlimefunBlockData block = mock(SlimefunBlockData.class);
            cache.when(() -> StorageCacheUtils.getBlock(location)).thenReturn(block);
            when(menu.getLocation()).thenReturn(location);
            when(block.getSfId()).thenReturn("export");
            when(block.getBlockMenu()).thenReturn(menu);
            items.when(() -> SlimefunItem.getById("export")).thenReturn(bus);
            var directions = EnumSet.of(BlockFace.NORTH, BlockFace.SOUTH);
            if (bus instanceof MEAdvancedExportBus advanced) {
                doReturn(directions, Set.of(BlockFace.UP)).when(advanced).getDirections(location);
            } else {
                doReturn(BlockFace.SOUTH).when(bus).getDirection(menu);
            }
            doNothing().when(bus).setDirection(eq(menu), any(BlockFace.class));
            if (bus instanceof MEChainedExportBus chained) {
                doReturn(7).when(chained).getDistance(location);
                doNothing().when(chained).setDistance(location, 7);
            }

            int[] slots = {3, 4, 5, 12, 13, 14, 21, 22, 23};
            ItemStack[] expected = new ItemStack[slots.length];
            expected[0] = new ItemStack(Material.STONE, 8);
            expected[4] = new ItemStack(Material.AIR);
            expected[8] = new ItemStack(Material.PAPER, 15);
            for (int i = 0; i < slots.length; i++) when(menu.getItemInSlot(slots[i])).thenReturn(expected[i]);

            var data = bus.getData(location);
            assertNotNull(data);
            if (bus instanceof MEAdvancedExportBus) {
                assertEquals(directions, ((MEAdvancedExportBusData) data).getDirections());
            } else {
                assertEquals(BlockFace.SOUTH, data.getDirection());
            }
            if (bus instanceof MEChainedExportBus) assertEquals(7, ((MEChainedExportBusData) data).getDistance());
            ItemStack[] saved = ((IInventoryBlockData) data).getItemStacks();
            assertEquals(slots.length, saved.length);
            for (int i = 0; i < slots.length; i++) assertSame(expected[i], saved[i]);

            ISettingSlotHolder.cache.put(location, List.of());
            doAnswer(invocation -> {
                assertNotNull(ISettingSlotHolder.getCache(location));
                return null;
            }).when(menu).replaceExistingItem(anyInt(), any());
            bus.applyData(location, data);
            var order = inOrder(bus, menu);
            if (bus instanceof MEAdvancedExportBus) {
                order.verify(bus).setDirection(menu, BlockFace.UP);
                order.verify(bus).setDirection(menu, BlockFace.NORTH);
            }
            order.verify(bus).setDirection(menu, BlockFace.SOUTH);
            if (bus instanceof MEChainedExportBus chained) order.verify(chained).setDistance(location, 7);
            for (int i = 0; i < slots.length; i++) {
                order.verify(menu).replaceExistingItem(eq(slots[i]), same(expected[i]));
            }
            for (int slot : slots) verify(block).setData("ae_setting_slot_" + slot, "-");
            verify(menu).save(location);
            assertNull(ISettingSlotHolder.getCache(location));
        } finally {
            ISettingSlotHolder.invalidateCache(location);
        }
    }
}
