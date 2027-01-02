package me.ddggdd135.slimeae.api.operations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.abstracts.BusTickContext;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.ItemInfo;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkInfo;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class BusTransferTest {
    private static final class Stack extends ItemStack {
        Stack(Material type) { super(type); }
        @Override public int hashCode() { return getType().ordinal(); }
        @Override public boolean isSimilar(ItemStack other) { return other != null && getType() == other.getType(); }
    }

    private final ItemKey stone = new ItemKey(new Stack(Material.STONE));
    private final ItemKey paper = new ItemKey(new Stack(Material.PAPER));
    private final ItemStack[] slots = new ItemStack[3];
    private final ItemStorage source = new ItemStorage();
    private final ItemStorage temporary = new ItemStorage();
    private final NetworkInfo network;
    private final BusTickContext context = mock(BusTickContext.class);

    BusTransferTest() {
        try (var plugin = mockStatic(SlimeAEPlugin.class)) {
            var instance = mock(SlimeAEPlugin.class);
            when(instance.getConfig()).thenReturn(new YamlConfiguration());
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            network = mock(NetworkInfo.class);
        }
        when(network.getTempStorage()).thenReturn(temporary);
        when(network.getStorage()).thenReturn(new StorageCollection(temporary));
        when(context.getNetworkInfo()).thenReturn(network);
        when(context.getNetworkStorage()).thenReturn(source);
    }

    @Test
    void partialInsertAndExceptionAcrossDestinationsRefundOnlyUnplacedItemsOfEveryKind() {
        source.addItem(stone, 100);
        source.addItem(paper, 50);
        var requests = new ItemRequest[] {new ItemRequest(stone, 95), new ItemRequest(paper, 30)};
        slots[0] = stone.getItemStack().asQuantity(60);
        assertThrows(IllegalStateException.class, () ->
                StorageTransfer.deliver(new StorageCollection(source), network, requests, held -> {
                    ExportOperation.place(held, stone, 40, new int[] {0, 1}, i -> slots[i], (next, i) -> {
                        if (i == 0) slots[i] = next; // 第二槽拒收
                    });
                    assertEquals(91L, held.getKey(stone));
                    ExportOperation.place(held, stone, 40, new int[] {2}, i -> slots[i], (next, i) -> {
                        slots[i] = next.asQuantity(13);
                        throw new IllegalStateException("after partial write");
                    });
                }));
        assertEquals(64, slots[0].getAmount());
        assertNull(slots[1]);
        assertEquals(13, slots[2].getAmount());
        assertEquals(83L, source.getStorageUnsafe().getKey(stone));
        assertEquals(50L, source.getStorageUnsafe().getKey(paper));
        assertTrue(temporary.getStorageUnsafe().isEmpty());
    }

    @Test
    void refundAfterPartiallyFailedWithdrawalSurvivesAFullNetwork() {
        var storage = mock(StorageCollection.class);
        doAnswer(call -> {
            call.<ItemStorage>getArgument(1).addItem(stone, 9);
            throw new IllegalStateException("second device failed");
        }).when(storage).takeInto(any(), any());
        doAnswer(call -> {
            call.<ItemInfo>getArgument(0).setAmount(5);
            return null;
        }).when(storage).returnItem(any(ItemInfo.class));
        assertThrows(IllegalStateException.class, () -> StorageTransfer.deliver(storage, network,
                new ItemRequest[] {new ItemRequest(stone, 12)}, held -> fail("must not deliver")));
        assertEquals(5L, temporary.getStorageUnsafe().getKey(stone));
    }

    @Test
    void importOnlyCreditsActualDecreaseAndDoesNotDebitOnRejectedWrite() {
        slots[0] = stone.getItemStack().asQuantity(20);
        assertEquals(0, ImportOperation.moveToNetwork(context, 0, slots[0], 8, i -> slots[i], (next, i) -> {}));
        assertTrue(source.getStorageUnsafe().isEmpty());
        assertEquals(3, ImportOperation.moveToNetwork(context, 0, slots[0], 8, i -> slots[i],
                (next, i) -> slots[i] = next.asQuantity(17)));
        assertEquals(3L, source.getStorageUnsafe().getKey(stone));
        assertEquals(17, slots[0].getAmount());
    }

    @Test
    void importReturnsOnlyUnacceptedRemainderWhenDestinationThrows() {
        var storage = mock(IStorage.class);
        when(context.getNetworkStorage()).thenReturn(storage);
        doAnswer(call -> {
            call.<ItemStack>getArgument(0).setAmount(3);
            throw new IllegalStateException("after receiving five");
        }).when(storage).pushItem(any(ItemStack.class));
        slots[0] = stone.getItemStack().asQuantity(8);
        assertThrows(IllegalStateException.class, () -> ImportOperation.moveToNetwork(context, 0, slots[0], 8,
                i -> slots[i], (next, i) -> slots[i] = next));
        assertEquals(3, slots[0].getAmount());
        assertTrue(temporary.getStorageUnsafe().isEmpty());
    }

    @Test
    void failedRestoreLeavesRealRemainderInTemporaryInventory() {
        when(context.getNetworkStorage()).thenReturn(mock(IStorage.class));
        slots[0] = stone.getItemStack().asQuantity(8);
        assertEquals(0, ImportOperation.moveToNetwork(context, 0, slots[0], 8,
                i -> slots[i], (next, i) -> { if (next == null) slots[i] = null; }));
        assertNull(slots[0]);
        assertEquals(8L, temporary.getStorageUnsafe().getKey(stone));
    }
}
