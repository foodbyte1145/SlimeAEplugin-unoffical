package me.ddggdd135.slimeae.utils;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class RecipeIndexTest {
    private static void unexpectedFailure(String type, Throwable error) {
        fail(type, error);
    }

    @Test
    void resumesAfterSlowLoadAndStopsAtTheSharedDeadline() {
        AtomicLong time = new AtomicLong();
        var built = new ArrayList<Integer>();
        var index = new RecipeIndex<>(List.of("a"), type -> {
            time.addAndGet(1_500_000);
            return List.of(1, 2, 3);
        }, (type, input) -> {
            time.addAndGet(40);
            built.add(input);
            return input;
        }, time::get);

        var first = index.advance(8_000_000, RecipeIndexTest::unexpectedFailure);
        assertEquals(0, first.inputs());
        assertEquals(500_000, first.overrun());
        assertTrue(built.isEmpty());
        var second = index.advance(time.get() + 55, RecipeIndexTest::unexpectedFailure);
        assertEquals(2, second.inputs());
        assertEquals(25, second.overrun());
        assertEquals(List.of(1, 2), built);
        assertTrue(index.pending());
        assertEquals(1, index.advance(8_000_000, RecipeIndexTest::unexpectedFailure).inputs());
        assertFalse(index.pending());
        assertEquals(List.of(1, 2, 3), index.full("a"));
        assertEquals(List.of(1, 2, 3), built);
        assertTrue(index.summary().contains("超限 2 次，最大超出 500000 ns"));
    }

    @Test
    void limitsWorkByRowCountAndRequestsATurnAfterTwentyBusyFrames() {
        var rows = IntStream.range(0, 65).boxed().toList();
        var index = new RecipeIndex<>(List.of("a"), type -> rows, (type, i) -> i, () -> 0L);
        for (int i = 0; i < 20; i++) {
            assertFalse(index.needsTurn());
            assertNull(index.advance(0, RecipeIndexTest::unexpectedFailure));
        }
        assertTrue(index.needsTurn());
        var batch = index.advance(1, RecipeIndexTest::unexpectedFailure);
        assertEquals(1, batch.number());
        assertEquals(64, batch.inputs());
        assertFalse(index.needsTurn());
        assertEquals(1, index.advance(1, RecipeIndexTest::unexpectedFailure).inputs());
        assertNull(index.advance(1, RecipeIndexTest::unexpectedFailure));
        assertEquals(rows, index.full("a"));
    }

    @Test
    void lookupBeforeDuringAndAfterWarmupPreservesOrderAndOriginalArrays() {
        ItemStack[] other = {new ItemStack(Material.DIRT)};
        ItemStack[] wrongAmount = {new ItemStack(Material.STONE, 2)};
        ItemStack[] emptyOutput = {new ItemStack(Material.STONE)};
        ItemStack[] first = {new ItemStack(Material.STONE), null};
        ItemStack[] second = {new ItemStack(Material.STONE), new ItemStack(Material.AIR)};
        ItemStack[] query = {new ItemStack(Material.STONE)};
        var rows = List.of(other, wrongAmount, emptyOutput, first, second);
        AtomicLong time = new AtomicLong();
        var builds = new ArrayList<ItemStack[]>();
        var index = new RecipeIndex<>(List.of("a"), type -> rows, (type, raw) -> {
            time.incrementAndGet();
            builds.add(raw);
            if (raw == emptyOutput) return null;
            return rows.indexOf(raw);
        }, time::get);
        for (int phase = 0; phase < 3; phase++) {
            builds.clear();
            assertEquals(3, index.find("a", raw -> RecipeUtils.fastMaterialMatches(query, raw), n -> n >= 3));
            assertEquals(4, index.find("a", raw -> RecipeUtils.fastMaterialMatches(query, raw), n -> n == 4));
            assertNull(index.find("a", raw -> RecipeUtils.fastMaterialMatches(query, raw), n -> n == 5));
            if (phase == 2) {
                assertTrue(builds.isEmpty());
            } else {
                assertEquals(List.of(emptyOutput, first, emptyOutput, first, second, emptyOutput, first, second), builds);
                index.advance(time.get() + 3, RecipeIndexTest::unexpectedFailure);
                assertEquals(phase == 0, index.pending());
            }
        }
        assertEquals(List.of(0, 1, 3, 4), index.full("a"));
        assertThrows(UnsupportedOperationException.class, () -> index.full("a").clear());
        assertThrows(UnsupportedOperationException.class, () -> index.inputs("a").clear());
    }

    @Test
    void fullRequestMidBatchPublishesOnlyTheCompleteListAndSkipsRemainingWork() {
        AtomicLong time = new AtomicLong();
        var index = new RecipeIndex<>(List.of("a", "empty"), type -> type.equals("a") ? List.of(1, 2) : List.<Integer>of(),
                (type, i) -> i + "-" + time.incrementAndGet(), time::get);
        index.advance(1, RecipeIndexTest::unexpectedFailure);
        var complete = index.full("a");
        assertEquals(List.of("1-2", "2-3"), complete);
        assertEquals(0, index.advance(10, RecipeIndexTest::unexpectedFailure).inputs());
        assertSame(complete, index.full("a"));
        assertTrue(index.full("empty").isEmpty());
        assertFalse(index.pending());
    }

    @Test
    void failedTypeCanBeRetriedWithoutPublishingAPartialResultOrBlockingOtherTypes() {
        AtomicInteger failures = new AtomicInteger();
        var index = new RecipeIndex<>(List.of("a", "b"), type -> List.of(1, 2), (type, row) -> {
            if (type.equals("a") && row == 2 && failures.get() == 0) throw new LinkageError("addon");
            return type + row;
        }, () -> 0L);
        index.advance(1, (type, error) -> {
            assertEquals("a", type);
            assertEquals("addon", error.getMessage());
            failures.incrementAndGet();
        });
        assertFalse(index.pending());
        assertEquals(1, failures.get());
        assertEquals("a2", index.find("a", row -> true, "a2"::equals));
        assertEquals(List.of("b1", "b2"), index.full("b"));
        assertTrue(index.summary().contains("失败类型 1"));
    }
}
