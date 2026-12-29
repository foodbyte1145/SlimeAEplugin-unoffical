package me.ddggdd135.slimeae.core.slimefun.terminals;

import static me.ddggdd135.slimeae.core.slimefun.terminals.TerminalQuery.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class TerminalQueryTest {
    private static Input item(int index, int id, Kind kind, long amount) {
        // 故意让所有物品的哈希相同，确保不同的自定义 NBT 不会因为哈希冲突而合并。
        return new Input(index, new Identity(id, 42), kind, amount,
                new Text(5 - id, "mat_" + id, id == 1 ? "钻石" : "白色", "name" + id, "ID_" + id),
                kind == Kind.MISSING ? "装配室" : null);
    }

    private static List<Integer> indices(Result result) {
        return result.rows().stream().map(Row::index).toList();
    }

    @Test
    void storageUsesReversePinsAndKeepsOriginalRows() {
        var query = new TerminalQuery(Mode.STORAGE, 1, "", null, List.of(
                item(0, 1, Kind.PIN, 0), item(1, 2, Kind.PIN, 0), item(2, 3, Kind.PIN, 0),
                item(3, 2, Kind.STOCK, Long.MAX_VALUE), item(4, 1, Kind.STOCK, 8)));
        var result = query.execute();
        assertEquals(2, result.pinnedCount());
        assertEquals(List.of(1, 0, 4, 3), indices(result));
        assertEquals(Long.MAX_VALUE, result.rows().getFirst().amount());
    }

    @Test
    void combinedPrefersCraftableRecipeAndMergesStockWithoutLosingMissingDevices() {
        var query = new TerminalQuery(Mode.COMBINED, 1, "", null, List.of(
                item(0, 2, Kind.PIN, 0), item(1, 3, Kind.PIN, 0),
                item(2, 1, Kind.RECIPE, 0), item(3, 1, Kind.RECIPE, 0),
                item(4, 2, Kind.MISSING, 0), item(5, 1, Kind.MISSING, 0),
                item(6, 2, Kind.STOCK, 7), item(7, 1, Kind.STOCK, 9), item(8, 3, Kind.RECIPE, 0)));
        var result = query.execute();
        assertEquals(2, result.pinnedCount());
        assertEquals(List.of(1, 0, 8, 6, 7), indices(result));
        assertEquals(new Row(0, 7, false, "装配室"), result.rows().get(1));
        assertEquals(new Row(7, 9, true, null), result.rows().getLast());
    }

    @Test
    void planningPreservesAllRecipesForAnOutputAndPinsInSortedOrder() {
        var query = new TerminalQuery(Mode.PLANNING, 1, "", null, List.of(
                item(0, 1, Kind.PIN, 0), item(1, 2, Kind.PIN, 0),
                item(2, 1, Kind.RECIPE, 7), item(3, 1, Kind.RECIPE, 7),
                item(4, 1, Kind.MISSING, 7), item(5, 2, Kind.MISSING, 9), item(6, 3, Kind.RECIPE, 1)));
        var result = query.execute();
        assertEquals(3, result.pinnedCount());
        assertEquals(List.of(2, 3, 5, 6, 2, 3, 5), indices(result));
    }

    @Test
    void creativeStockPermitsCustomPinsButCombinedOnlyPinsVisibleItems() {
        List<Input> inputs = List.of(item(0, 2, Kind.PIN, Integer.MAX_VALUE), item(1, 1, Kind.STOCK, 8));
        assertEquals(List.of(0, 1), indices(new TerminalQuery(Mode.STORAGE, 2, "", null, inputs).execute()));
        assertEquals(List.of(1), indices(new TerminalQuery(Mode.COMBINED, 2, "", null, inputs).execute()));
    }

    @Test
    void filtersByMaterialPrefixOrDisplayNameAndDoesNotPinSearchResults() {
        var inputs = List.of(item(0, 1, Kind.PIN, 0), item(1, 1, Kind.STOCK, 7), item(2, 2, Kind.STOCK, 1));
        assertEquals(List.of(2, 1), indices(new TerminalQuery(Mode.STORAGE, 2, "mat", null, inputs).execute()));
        assertEquals(List.of(1), indices(new TerminalQuery(Mode.STORAGE, 2, "ame1", null, inputs).execute()));
        assertTrue(new TerminalQuery(Mode.STORAGE, 2, "at_", null, inputs).execute().rows().isEmpty());
        assertEquals(List.of(2, 1), indices(new TerminalQuery(Mode.STORAGE, 0, "name", null, inputs).execute()));
    }

    @Test
    void guideMatchesUseIdsAndPinyinForNonSlimefunItems() {
        Set<String> ids = new HashSet<>(List.of("ID_2"));
        var inputs = new ArrayList<>(List.of(item(0, 1, Kind.STOCK, 3), item(1, 2, Kind.STOCK, 2),
                new Input(2, new Identity(3, 42), Kind.STOCK, 1, new Text(0, null, null, "钻石", null), null)));
        var query = new TerminalQuery(Mode.STORAGE, 1, "zs", ids, inputs);
        ids.clear();
        inputs.clear();
        assertEquals(List.of(2, 1), indices(query.execute()));
        assertEquals(List.of(2), indices(new TerminalQuery(Mode.STORAGE, 1, "zuanshi", Set.of(), query.inputs()).execute()));
    }

    @Test
    void changingOnlyStockKeepsTheLastPageUsableWhileReordering() {
        var viewer = new METerminal.ViewerState(UUID.randomUUID(), List.of());
        var key = new METerminal.PageKey("1", 4, "", 0, viewer);
        assertTrue(key.sameView(new METerminal.PageKey("2", 4, "", 0, viewer)));
        assertFalse(key.sameView(new METerminal.PageKey("1", 5, "", 0, viewer)));
        assertFalse(key.sameView(new METerminal.PageKey("1", 4, "iron", 0, viewer)));
        assertFalse(key.sameView(new METerminal.PageKey("1", 4, "", 2, viewer)));
        assertFalse(key.sameView(new METerminal.PageKey("1", 4, "", 0,
                new METerminal.ViewerState(UUID.randomUUID(), List.of()))));
    }

    @Test
    void largeQueryRetainsSnapshotAndOrdersEveryRowOnAWorker() {
        var inputs = new ArrayList<Input>();
        for (int i = 0; i < 50_000; i++) {
            int value = (i * 7919) % 50_000;
            inputs.add(new Input(i, new Identity(i, i), Kind.STOCK, value,
                    new Text(0, "stone", null, "stone", null), null));
        }
        var query = new TerminalQuery(Mode.STORAGE, 1, "stone", null, inputs);
        inputs.clear();
        var result = CompletableFuture.supplyAsync(query::execute).join();
        assertEquals(50_000, result.rows().size());
        for (int i = 0; i < result.rows().size(); i++) assertEquals(i, result.rows().get(i).amount());
        assertThrows(UnsupportedOperationException.class, result.rows()::clear);
    }
}
