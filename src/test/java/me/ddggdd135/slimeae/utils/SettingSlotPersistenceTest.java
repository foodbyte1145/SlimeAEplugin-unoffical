package me.ddggdd135.slimeae.utils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import java.util.logging.Level;
import java.util.logging.Logger;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.UnsafeValues;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SettingSlotPersistenceTest {
    @Test
    void legacySlotIsBackfilledAndRestoredWithOriginalAmount() {
        var block = mock(SlimefunBlockData.class);
        var item = new ItemStack(Material.STONE, 29);
        try (var bukkit = mockStatic(Bukkit.class)) {
            var unsafe = mock(UnsafeValues.class);
            var factory = mock(ItemFactory.class);
            var server = mock(Server.class);
            bukkit.when(Bukkit::getServer).thenReturn(server);
            when(server.getItemFactory()).thenReturn(factory);
            bukkit.when(Bukkit::getUnsafe).thenReturn(unsafe);
            bukkit.when(Bukkit::getItemFactory).thenReturn(factory);
            when(unsafe.getDataVersion()).thenReturn(3465);
            when(unsafe.getMaterial("STONE", 3465)).thenReturn(Material.STONE);
            when(factory.ensureServerConversions(any())).thenAnswer(call -> call.getArgument(0));
            when(factory.equals(null, null)).thenReturn(true);
            assertSame(item, SettingSlotPersistence.load(block, 3, item));
            var encoded = ArgumentCaptor.forClass(String.class);
            verify(block).setData(eq("ae_setting_slot_3"), encoded.capture());
            var reloaded = mock(SlimefunBlockData.class);
            when(reloaded.getData("ae_setting_slot_3")).thenReturn(encoded.getValue());
            ItemStack restored = SettingSlotPersistence.load(reloaded, 3, null);
            assertNotNull(restored);
            assertEquals(Material.STONE, restored.getType());
            assertEquals(29, restored.getAmount());
            verify(reloaded, never()).setData(anyString(), anyString());
        }
    }

    @Test
    void clearedSlotOverridesStaleInventoryAndBadMirrorLeavesMenuIntact() {
        var data = mock(SlimefunBlockData.class);
        var old = new ItemStack(Material.PAPER, 6);
        when(data.getData("ae_setting_slot_4")).thenReturn("-", "!corrupt");
        assertNull(SettingSlotPersistence.load(data, 4, old));
        try (var plugin = mockStatic(SlimeAEPlugin.class)) {
            var instance = mock(SlimeAEPlugin.class);
            var log = mock(Logger.class);
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            when(instance.getLogger()).thenReturn(log);
            assertSame(old, SettingSlotPersistence.load(data, 4, old));
            verify(log).log(eq(Level.WARNING), contains("槽位 4"), any(Throwable.class));
        }
        verify(data, never()).setData(anyString(), anyString());
    }
}
