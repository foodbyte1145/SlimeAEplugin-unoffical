package me.ddggdd135.slimeae.api.operations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.libraries.dough.collections.Pair;
import io.github.thebusybiscuit.slimefun4.libraries.paperlib.PaperLib;
import io.github.thebusybiscuit.slimefun4.libraries.paperlib.features.blockstatesnapshot.BlockStateSnapshotResult;
import java.util.Arrays;
import me.ddggdd135.slimeae.api.abstracts.BusTickContext;
import me.ddggdd135.slimeae.api.interfaces.ISettingSlotHolder;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import me.mrCookieSlime.Slimefun.api.item_transport.ItemTransportFlow;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

class ExportOperationTest {
    enum Destination { MENU, VANILLA, CHAIN }

    private static class TaggedStack extends ItemStack {
        private final int tag;

        TaggedStack(Material type, int tag) {
            super(type);
            this.tag = tag;
        }

        @Override public int hashCode() { return 42; }
        @Override public boolean isSimilar(ItemStack other) {
            return other instanceof TaggedStack stack && tag == stack.tag && getType() == stack.getType();
        }
    }

    @ParameterizedTest
    @EnumSource(Destination.class)
    void mergesEqualKeysInFirstSlotOrderBeforeLimitingToAvailableStock(Destination destination) {
        Location location = new Location(null, 7, 8, 9);
        Block bus = mock(Block.class);
        when(bus.getLocation()).thenReturn(location);
        Block target = mock(Block.class);
        when(target.getLocation()).thenReturn(new Location(null, 8, 8, 9));
        BlockMenu menu = mock(BlockMenu.class);
        BlockMenuPreset preset = mock(BlockMenuPreset.class);
        when(menu.getPreset()).thenReturn(preset);
        when(preset.getSlotsAccessedByItemTransport(eq(menu), eq(ItemTransportFlow.INSERT), any()))
                .thenReturn(new int[] {0});

        ItemKey first = ItemKey.fromSingle(new TaggedStack(Material.STONE, 1));
        ItemKey second = ItemKey.fromSingle(new TaggedStack(Material.STONE, 2));
        ItemKey equal = ItemKey.fromSingle(new TaggedStack(Material.STONE, 1));
        ItemKey air = ItemKey.fromSingle(new TaggedStack(Material.AIR, 1));
        ItemHashMap<Long> stock = new ItemHashMap<>();
        stock.putKey(first, Long.MAX_VALUE);
        stock.putKey(second, 4L);
        stock.putKey(air, 3L);
        IStorage storage = mock(IStorage.class);
        when(storage.getStorageUnsafe()).thenReturn(stock);
        when(storage.takeItem(any(ItemRequest[].class))).thenReturn(new ItemStorage());
        BusTickContext context = mock(BusTickContext.class);
        when(context.isValid()).thenReturn(true);
        when(context.getNetworkStorage()).thenReturn(storage);
        when(context.getTickMultiplier()).thenReturn(3);

        try (var cache = mockStatic(StorageCacheUtils.class)) {
            cache.when(() -> StorageCacheUtils.getMenu(target.getLocation())).thenReturn(menu);
            ISettingSlotHolder.cache.put(location, Arrays.asList(null, new Pair<>(first, Integer.MAX_VALUE),
                    new Pair<>(air, 1), new Pair<>(second, 3), new Pair<>(equal, 7)));
            ISettingSlotHolder holder = () -> new int[] {3, 4, 5, 12, 13};
            switch (destination) {
                case MENU -> ExportOperation.executeToBlockMenu(context, bus, holder, target);
                case VANILLA -> {
                    Container container = mock(Container.class);
                    Inventory inventory = mock(Inventory.class);
                    when(container.getInventory()).thenReturn(inventory);
                    when(inventory.getSize()).thenReturn(9);
                    try (var bukkit = mockStatic(Bukkit.class)) {
                        bukkit.when(Bukkit::getVersion).thenReturn("Paper (MC: 1.20.1)");
                        try (var paper = mockStatic(PaperLib.class)) {
                            paper.when(() -> PaperLib.getBlockState(target, false))
                                    .thenReturn(new BlockStateSnapshotResult(false, container));
                            ExportOperation.executeToVanillaContainer(context, bus, holder, target);
                        }
                    }
                }
                case CHAIN -> {
                    when(context.getBlock()).thenReturn(bus);
                    when(context.getDirection()).thenReturn(BlockFace.EAST);
                    when(context.getChainDistance()).thenReturn(2);
                    World world = mock(World.class);
                    when(bus.getWorld()).thenReturn(world);
                    when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(target);
                    ExportOperation.executeChained(context, bus, holder);
                }
            }
            var captured = ArgumentCaptor.forClass(ItemRequest[].class);
            verify(storage).takeItem(captured.capture());
            ItemRequest[] requests = captured.getValue();
            assertEquals(2, requests.length);
            assertSame(first, requests[0].getKey());
            int destinations = destination == Destination.CHAIN ? 2 : 1;
            assertEquals((Integer.MAX_VALUE + 7L) * 3 * destinations, requests[0].getAmount());
            assertSame(second, requests[1].getKey());
            assertEquals(4L, requests[1].getAmount());
        } finally {
            ISettingSlotHolder.invalidateCache(location);
        }
    }
}
