package me.ddggdd135.slimeae.api.items;

import static org.junit.jupiter.api.Assertions.*;

import me.ddggdd135.slimeae.api.MEStorageCellFilterData;
import me.ddggdd135.slimeae.api.MEStorageCellStorageData;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class StorageCollectionTest {
    private static final class KeyStack extends ItemStack {
        private final int id;

        KeyStack(int id) {
            super(Material.STONE, 0); // 不启动 Bukkit，数量保存在 ItemStorage 中
            this.id = id;
        }

        @Override public int hashCode() { return id; }
        @Override public boolean isSimilar(ItemStack other) {
            return other instanceof KeyStack stack && id == stack.id;
        }
    }

    private final ItemKey a = ItemKey.fromSingle(new KeyStack(1));
    private final ItemKey b = ItemKey.fromSingle(new KeyStack(2));
    private final ItemStorage base = new ItemStorage();
    private final StorageCollection view = new StorageCollection(base);

    @Test void duplicateRequestsConserveItemsWithAndWithoutRoutingCache() {
        base.addItem(a, 3);
        ItemRequest[] pair = {new ItemRequest(a, 1), new ItemRequest(a, 1)};
        assertTrue(view.contains(pair));
        assertEquals(2L, view.takeItem(pair).getStorageUnsafe().getKey(a));
        assertFalse(view.contains(pair));
        assertTrue(view.contains(pair[0]));
        assertEquals(1L, view.takeItem(pair).getStorageUnsafe().getKey(a));
        assertTrue(base.getStorageUnsafe().isEmpty());
    }

    @Test void overflowFailsBeforeAnyDebit() {
        base.addItem(a, 8);
        assertThrows(ArithmeticException.class, () -> view.takeItem(new ItemRequest[] {
                new ItemRequest(a, Long.MAX_VALUE), new ItemRequest(a, 1)}));
        assertEquals(8L, base.getStorageUnsafe().getKey(a));
    }

    @Test void insufficientAmountDoesNotPoisonLaterRequests() {
        base.addItem(a, 8);
        assertFalse(view.contains(new ItemRequest(a, 9)));
        view.invalidateStorageCache();
        assertTrue(view.contains(new ItemRequest(a, 1)));
    }

    @Test void coherentViewsAndEqualTotalChanges() {
        base.addItem(a, 8);
        base.addItem(b, 2);
        StorageCollection main = new StorageCollection(view);
        StorageCollection.linkViews(view, main);
        String initial = view.getContentFingerprint();
        view.invalidateStorageCache();
        assertEquals(initial, view.getContentFingerprint());
        main.takeItem(new ItemRequest(a, 1));
        main.pushItem(new ItemInfo(b, 1));
        assertNull(view.getStorageUnsafeIfCached());
        assertNotEquals(initial, view.getContentFingerprint());
        assertEquals(7L, view.getStorageUnsafe().getKey(a));
        assertEquals(3L, view.getStorageUnsafe().getKey(b));
    }

    @Test void loreSnapshotKeepsCountsAndTotalsAfterCellChanges() {
        MEStorageCellStorageData data = new MEStorageCellStorageData();
        ItemHashMap<Long> items = new ItemHashMap<>();
        items.putKey(a, 12L);
        data.setStorages(items);
        data.setStored(12L);
        data.setSize(64L);
        MEStorageCellCache cell = new MEStorageCellCache(data, new MEStorageCellFilterData());
        var snapshot = cell.snapshotForLore();
        items.putKey(a, 42L);
        data.setStored(42L);
        assertEquals(12L, snapshot.stored());
        assertEquals(64L, snapshot.size());
        assertEquals(12L, snapshot.entries().get(0).getValue());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.entries().get(0).setValue(9L));
        assertThrows(UnsupportedOperationException.class, snapshot.entries()::clear);
        assertEquals(42L, cell.snapshotForLore().stored());
    }

    @Test void removedDiskCannotBeReachedByCachedIndex() {
        base.addItem(a, 2);
        view.getStorageUnsafe();
        view.takeItem(new ItemRequest(a, 1));
        assertTrue(view.removeStorage(base));
        assertTrue(view.takeItem(new ItemRequest(a, 1)).getStorageUnsafe().isEmpty());
        assertEquals(1L, base.getStorageUnsafe().getKey(a));
    }
}
