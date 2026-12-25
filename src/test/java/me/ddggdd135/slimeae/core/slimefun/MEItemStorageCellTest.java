package me.ddggdd135.slimeae.core.slimefun;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Comparator;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class MEItemStorageCellTest {
    @Test
    void topEightPreservesStableOrderIncludingEqualDisplayNames() {
        Random random = new Random(1122);
        Comparator<Integer> order = Comparator.comparingInt(n -> n % 11);
        for (int size : new int[] {0, 1, 7, 8, 9, 50, 10000}) {
            List<Integer> input = random.ints(size, 0, 100000).boxed().toList();
            assertEquals(input.stream().sorted(order).limit(8).toList(), MEItemStorageCell.firstEight(input, order));
        }
    }
}
