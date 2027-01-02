package me.ddggdd135.slimeae.api.items;

import static org.junit.jupiter.api.Assertions.*;

import me.ddggdd135.slimeae.api.MEStorageCellFilterData;
import me.ddggdd135.slimeae.api.MEStorageCellStorageData;
import me.ddggdd135.slimeae.api.interfaces.IVoidStorage;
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

    @Test void totalAboveLongMaxStaysVisibleAndIsRecountedAfterWithdrawal() {
        var other = new ItemStorage();
        base.addItem(a, Long.MAX_VALUE);
        other.addItem(a, 10);
        view.addStorage(other);
        assertEquals(Long.MAX_VALUE, view.getStorageUnsafe().getKey(a));
        assertEquals(Long.MAX_VALUE, view.readCurrentAmounts(java.util.Set.of(a)).get(a));
        assertEquals(1L, view.takeItem(new ItemRequest(a, 1)).getStorageUnsafe().getKey(a));
        assertEquals(Long.MAX_VALUE, view.getStorageUnsafe().getKey(a));
        assertEquals(15L, view.takeItem(new ItemRequest(a, 15)).getStorageUnsafe().getKey(a));
        assertEquals(Long.MAX_VALUE - 6L, view.getStorageUnsafe().getKey(a));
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

    @Test void aggregateUsesOneCopyPerInputAndKeepsDistinctKeys() {
        class Counted extends ItemStack {
            int copies;
            final int id;

            Counted(int id, int count) {
                super(Material.STONE, count);
                this.id = id;
            }

            @Override public ItemStack asOne() {
                copies++;
                return new KeyStack(id);
            }
        }
        Counted first = new Counted(1, 3);
        Counted duplicate = new Counted(1, 4);
        Counted distinct = new Counted(2, 5);
        ItemStack[] input = {null, first, duplicate, distinct};
        ItemStorage inventory = new ItemStorage(input);
        assertEquals(7L, inventory.getStorageUnsafe().getKey(a));
        assertEquals(5L, inventory.getStorageUnsafe().getKey(b));
        assertEquals(3, first.copies + duplicate.copies + distinct.copies);
        inventory.addItem(input);
        assertEquals(14L, inventory.getStorageUnsafe().getKey(a));
        assertEquals(10L, inventory.getStorageUnsafe().getKey(b));
        assertEquals(6, first.copies + duplicate.copies + distinct.copies);
        assertEquals(3, first.getAmount());

        inventory.setReadonly(true);
        ItemStack[] cancel = {new Counted(1, -14), new Counted(3, 0)};
        inventory.addItem(cancel);
        assertEquals(14L, inventory.getStorageUnsafe().getKey(a));
        inventory.addItem(cancel, true);
        assertEquals(1, inventory.getStorageUnsafe().size());
        assertEquals(10L, inventory.getStorageUnsafe().getKey(b));
    }

    @Test void preciseLookupsUseIndependentTemplatesEvenWithHashCollisions() {
        class TaggedStack extends ItemStack {
            int tag;

            TaggedStack(int tag, int amount) {
                super(Material.STONE, amount);
                this.tag = tag;
            }

            @Override public int hashCode() { return 42; }
            @Override public boolean isSimilar(ItemStack other) {
                return other instanceof TaggedStack stack && tag == stack.tag;
            }
        }
        TaggedStack source = new TaggedStack(1, 7);
        ItemStorage inventory = new ItemStorage(source, new TaggedStack(2, 3));
        source.tag = 2;
        source.setAmount(18);
        ItemKey first = new ItemKey(new TaggedStack(1, 2));
        ItemKey second = new ItemKey(source);
        assertEquals(7L, inventory.getStorageUnsafe().getKey(first));
        assertEquals(3L, inventory.getStorageUnsafe().getKey(second));
        assertEquals(1, first.getItemStack().getAmount());
        assertFalse(first.matches(source));
        assertTrue(second.matches(source));
        MEStorageCellFilterData filter = new MEStorageCellFilterData();
        filter.getFilters().add(first);
        assertTrue(filter.matches(first));
        assertFalse(filter.matches(second));
    }

    @Test void fuzzyFilterResolvesTheCoarseTypeOnce() {
        MEStorageCellFilterData filter = new MEStorageCellFilterData();
        filter.getFilters().add(a);
        filter.setFuzzy(true);
        filter.updateItemTypes();
        // 两个不同的空模板按 ItemType 都视为 AIR。
        assertSame(a.getType(), a.getType());
        assertEquals(Material.AIR, a.getType().getMaterial());
        assertTrue(filter.matches(b));
        filter.setReversed(true);
        assertFalse(filter.matches(b));
    }

    @Test void emptySlotsAndMismatchesDoNotRequireMetadata() {
        ItemStack[] empty = {null, new ItemStack(Material.AIR)};
        assertTrue(me.ddggdd135.slimeae.utils.ItemUtils.matchesAll(empty, new ItemStack[0], true));
        assertFalse(me.ddggdd135.slimeae.utils.ItemUtils.matchesAll(empty, new ItemStack[]{new KeyStack(1)}, false));
        assertFalse(me.ddggdd135.slimeae.utils.ItemUtils.matchesAll(
                new ItemStack[]{new ItemStack(Material.STONE, 2)},
                new ItemStack[]{new ItemStack(Material.STONE, 3)}, true));
    }

    @Test void removedDiskCannotBeReachedByCachedIndex() {
        base.addItem(a, 2);
        view.getStorageUnsafe();
        view.takeItem(new ItemRequest(a, 1));
        assertTrue(view.removeStorage(base));
        assertTrue(view.takeItem(new ItemRequest(a, 1)).getStorageUnsafe().isEmpty());
        assertEquals(1L, base.getStorageUnsafe().getKey(a));
    }

    private static final class VoidStorage extends ItemStorage implements IVoidStorage {
        private final long limit;

        VoidStorage(long limit) {
            this.limit = limit;
        }

        @Override public int getTier(ItemKey key) { return 2000; }

        @Override public void returnItem(ItemInfo info) {
            info.setAmount(pushAndGetVoided(info));
        }

        @Override public long pushAndGetVoided(ItemInfo info) {
            long current = getStorageUnsafe().getOrDefault(info.getItemKey(), 0L);
            long accepted = Math.min(info.getAmount(), Math.max(0L, limit - current));
            if (accepted > 0) addItem(info.getItemKey(), accepted);
            long voided = info.getAmount() - accepted;
            info.setAmount(0);
            return voided;
        }

        @Override public long pushAndGetVoided(ItemStackCache cache) {
            return 0;
        }
    }

    @Test void returnsBypassVoidingEvenWhenQuantumIsCachedAsFirstDestination() {
        var quantum = new VoidStorage(3);
        var cell = new ItemStorage();
        var network = new StorageCollection(quantum, cell);
        network.getStorageUnsafe();
        network.pushItem(new ItemInfo(a, 2));
        ItemInfo refund = new ItemInfo(a, 10);
        network.returnItem(refund);
        assertTrue(refund.isEmpty());
        assertEquals(3L, quantum.getStorageUnsafe().getKey(a));
        assertEquals(9L, cell.getStorageUnsafe().getKey(a));
        assertEquals(12L, network.getStorageUnsafe().getKey(a));
    }

    @Test void voidExcessDestroysOverflowWithoutSpillingOrInflatingCache() {
        VoidStorage quantum = new VoidStorage(3);
        ItemStorage cell = new ItemStorage();
        StorageCollection main = new StorageCollection(quantum, cell);
        main.getStorageUnsafe(); // 预热缓存，验证增量只计入实际入库存量

        ItemInfo push = new ItemInfo(a, 10);
        main.pushItem(push);
        assertTrue(push.isEmpty());
        assertEquals(3L, quantum.getStorageUnsafe().getKey(a));
        assertTrue(cell.getStorageUnsafe().isEmpty());
        assertEquals(3L, main.getStorageUnsafe().getKey(a));
        assertEquals(3L, main.getStorageUnsafeIfCached().getKey(a));

        // 满载后的后续输入全部销毁，不溢出到普通存储
        main.pushItem(new ItemInfo(a, 5));
        assertEquals(3L, quantum.getStorageUnsafe().getKey(a));
        assertTrue(cell.getStorageUnsafe().isEmpty());
        assertEquals(3L, main.getStorageUnsafe().getKey(a));
    }
}
