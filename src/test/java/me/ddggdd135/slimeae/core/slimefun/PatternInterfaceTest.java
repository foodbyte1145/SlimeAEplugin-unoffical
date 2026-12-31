package me.ddggdd135.slimeae.core.slimefun;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.interfaces.IMECraftHolder;
import me.ddggdd135.slimeae.core.slimefun.assembler.MolecularAssembler;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PatternInterfaceTest {
    @ParameterizedTest
    @ValueSource(classes = {MEInterface.class, MEPatternInterface.class})
    void rechecksDevicesBeforeReadingPatternsAndToleratesMissingMenu(Class<? extends IMECraftHolder> type) {
        var holder = mock(type, CALLS_REAL_METHODS);
        var origin = mock(Block.class);
        var device = mock(Block.class);
        var location = new Location(null, 1, 2, 3);
        var adjacent = location.clone().add(0, 1, 0);
        when(origin.getLocation()).thenReturn(location);
        when(device.getLocation()).thenReturn(adjacent);
        doReturn(new Block[] {device}).when(holder).getCraftingDevices(origin);
        var data = mock(SlimefunBlockData.class);
        when(data.getSfId()).thenReturn("device");
        when(data.isPendingRemove()).thenReturn(true, false);
        try (var cache = mockStatic(StorageCacheUtils.class);
                var registry = mockStatic(SlimefunItem.class)) {
            cache.when(() -> StorageCacheUtils.getBlock(adjacent)).thenReturn(data);
            registry.when(() -> SlimefunItem.getById("device")).thenReturn(mock(MolecularAssembler.class));
            assertEquals(0, holder.getSupportedRecipes(origin).length);
            cache.verify(() -> StorageCacheUtils.getMenu(location), never());

            assertEquals(0, holder.getSupportedRecipes(origin).length);
            cache.verify(() -> StorageCacheUtils.getMenu(location));
            if (holder instanceof MEInterface machine) verify(machine, never()).getPatternSlots();
            else verify((MEPatternInterface) holder, never()).getPatternSlots();
        }
    }

    @ParameterizedTest
    @ValueSource(classes = {MEInterface.class, MEPatternInterface.class})
    void visitsFacesInOrderAndRereadsPatternsForEachValidDevice(Class<? extends IMECraftHolder> type) {
        IMECraftHolder holder = mock(type, CALLS_REAL_METHODS);
        Block origin = mock(Block.class);
        Location location = new Location(null, 0, 0, 0);
        when(origin.getLocation()).thenReturn(location);
        BlockMenu menu = mock(BlockMenu.class);
        int firstSlot = type == MEInterface.class ? 36 : 0;
        int lastSlot = type == MEInterface.class ? 44 : 53;
        ItemStack encoded = new ItemStack(Material.PAPER);
        ItemStack malformed = new ItemStack(Material.BOOK);
        when(menu.getItemInSlot(firstSlot)).thenReturn(new ItemStack(Material.AIR));
        when(menu.getItemInSlot(firstSlot + 1)).thenReturn(malformed);
        when(menu.getItemInSlot(lastSlot)).thenReturn(encoded);

        MolecularAssembler machine = mock(MolecularAssembler.class);
        Pattern pattern = mock(Pattern.class);
        CraftingRecipe recipe = mock(CraftingRecipe.class);
        try (var cache = mockStatic(StorageCacheUtils.class);
                var registry = mockStatic(SlimefunItem.class);
                var items = mockStatic(ItemUtils.class);
                var patterns = mockStatic(Pattern.class)) {
            cache.when(() -> StorageCacheUtils.getMenu(location)).thenReturn(menu);
            registry.when(() -> SlimefunItem.getById("device")).thenReturn(machine);
            registry.when(() -> SlimefunItem.getById("other")).thenReturn(pattern);
            items.when(() -> ItemUtils.getSlimefunItemFast(encoded, Pattern.class)).thenReturn(pattern);
            items.when(() -> ItemUtils.getSlimefunItemFast(malformed, Pattern.class)).thenReturn(pattern);
            patterns.when(() -> Pattern.getRecipe(malformed))
                    .thenThrow(new IllegalStateException())
                    .thenThrow(new NullPointerException());
            patterns.when(() -> Pattern.getRecipe(encoded)).thenReturn(recipe);

            Block[] neighbors = new Block[6];
            BlockFace[] faces = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.WEST,
                    BlockFace.EAST, BlockFace.UP, BlockFace.DOWN};
            for (int i = 0; i < faces.length; i++) {
                Block neighbor = neighbors[i] = mock(Block.class);
                Location adjacent = location.clone().add(faces[i].getDirection());
                when(origin.getRelative(faces[i])).thenReturn(neighbor);
                when(neighbor.getLocation()).thenReturn(adjacent);
                if (i == 1 || i == 5) continue;
                SlimefunBlockData data = mock(SlimefunBlockData.class);
                when(data.getSfId()).thenReturn(i == 2 ? "other" : "device");
                when(data.isPendingRemove()).thenReturn(i == 3);
                cache.when(() -> StorageCacheUtils.getBlock(adjacent)).thenReturn(data);
            }
            when(machine.isSupport(neighbors[0], recipe)).thenReturn(true);

            assertArrayEquals(new Block[] {neighbors[0], neighbors[4]}, holder.getCraftingDevices(origin));
            assertArrayEquals(new CraftingRecipe[] {recipe}, holder.getSupportedRecipes(origin));
            patterns.verify(() -> Pattern.getRecipe(encoded), times(2));
            patterns.verify(() -> Pattern.getRecipe(malformed), times(2));
            verify(machine).isSupport(neighbors[0], recipe);
            verify(machine, never()).isSupport(neighbors[4], recipe);
            verify(menu, times(2 * (lastSlot - firstSlot + 1))).getItemInSlot(anyInt());
        }
    }
}
