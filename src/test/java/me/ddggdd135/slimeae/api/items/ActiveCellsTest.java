package me.ddggdd135.slimeae.api.items;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import me.ddggdd135.slimeae.api.MEStorageCellFilterData;
import me.ddggdd135.slimeae.api.MEStorageCellStorageData;
import org.junit.jupiter.api.Test;

class ActiveCellsTest {
    @Test void replacingOrDisposingOneNetworkPreservesAnotherAtTheSameLocation() {
        var cells = new ActiveCells();
        Object oldNetwork = new String("controller");
        Object newNetwork = new String("controller");
        UUID shared = UUID.randomUUID();
        UUID onlyOld = UUID.randomUUID();
        UUID onlyNew = UUID.randomUUID();
        cells.replace(oldNetwork, List.of(shared, onlyOld, shared));
        cells.replace(newNetwork, List.of(shared, onlyNew));
        assertTrue(cells.contains(onlyOld));
        cells.replace(oldNetwork, List.of());
        assertFalse(cells.contains(onlyOld));
        assertTrue(cells.contains(shared));
        assertTrue(cells.contains(onlyNew));
        cells.replace(newNetwork, List.of(onlyNew));
        assertFalse(cells.contains(shared));
        cells.replace(newNetwork, List.of());
        assertFalse(cells.contains(onlyNew));
    }

    @Test void scanHandsOffToPublishedViewAndReleasesAbandonedCells() {
        var cells = new ActiveCells();
        Object scan = new Object();
        Object published = new Object();
        UUID active = UUID.randomUUID();
        UUID abandoned = UUID.randomUUID();
        cells.retain(scan, active);
        cells.retain(scan, active);
        cells.retain(scan, abandoned);
        cells.replace(published, List.of(active));
        cells.replace(scan, List.of());
        assertTrue(cells.contains(active));
        assertFalse(cells.contains(abandoned));
        cells.replace(published, List.of());
        assertFalse(cells.contains(active));
    }

    @Test void deletionClearsInventoryAndFilterInPlaceAcrossAllAccessors() {
        UUID uuid = UUID.randomUUID();
        var inventory = new MEStorageCellStorageData();
        inventory.setUuid(uuid);
        inventory.setSize(128);
        inventory.setStored(42);
        inventory.setStorages(new ItemHashMap<>());
        var filter = new MEStorageCellFilterData();
        filter.setUuid(uuid);
        filter.setFuzzy(true);
        filter.setReversed(true);
        var cell = new MEStorageCellCache(inventory, filter);
        try {
            MEStorageCellCache.clearForDeletion(uuid);
            assertSame(cell, MEStorageCellCache.getMEStorageCellCache(uuid));
            assertSame(inventory, MEStorageCellStorageData.getMEStorageCellStorageData(uuid));
            assertSame(filter, MEStorageCellFilterData.getMEStorageCellFilterData(uuid));
            assertEquals(0, cell.getStored());
            assertEquals(128, cell.getSize());
            assertFalse(filter.isFuzzy());
            assertFalse(filter.isReversed());
        } finally {
            MEStorageCellCache.clearCache(uuid);
        }
        assertNull(MEStorageCellStorageData.getMEStorageCellStorageData(uuid));
        assertNull(MEStorageCellFilterData.getMEStorageCellFilterData(uuid));
    }
}
