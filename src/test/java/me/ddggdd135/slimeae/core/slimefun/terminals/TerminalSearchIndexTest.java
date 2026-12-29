package me.ddggdd135.slimeae.core.slimefun.terminals;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class TerminalSearchIndexTest {
    private static final TerminalSearchIndex.SearchText DIAMOND =
            new TerminalSearchIndex.SearchText("diamond", "钻石", "SLIMEFUN_DIAMOND", "zuanshi", "zs");
    private static final TerminalSearchIndex.SearchText IRON =
            new TerminalSearchIndex.SearchText("iron_ingot", "铁锭", "SLIMEFUN_IRON", "tieding", "td");
    private static final TerminalSearchIndex.SearchText COPPER =
            new TerminalSearchIndex.SearchText("copper_ingot", "铜锭", "SLIMEFUN_COPPER", "tongding", "td");

    /** 纯 JVM 单测无 Bukkit Server，覆写会触碰 ItemFactory 的方法以构造稳定身份键。 */
    private static ItemKey fakeKey(Material material, int hash) {
        ItemStack stack = new ItemStack(material) {
            @Override public int hashCode() { return hash; }
            @Override public boolean isSimilar(ItemStack other) { return this == other; }
            @Override public ItemStack asOne() { return this; }
            @Override public ItemStack clone() { return this; }
        };
        return new ItemKey(stack);
    }

    @Test
    void textContainsChinesePinyinAndMaterialPrefix() {
        assertTrue(DIAMOND.textContains("钻石"));
        assertTrue(DIAMOND.textContains("zuan"));
        assertTrue(DIAMOND.textContains("zs"));
        assertTrue(DIAMOND.textContains("dia"));
        assertFalse(DIAMOND.textContains("铁"));
        assertFalse(DIAMOND.textContains("zsx"));
        assertFalse(DIAMOND.textContains("ond"));
    }

    @Test
    void guideMatchesKeepSpecialMatchesButDoNotOverrideTextCandidates() {
        // JEG 特殊缓存命中的物品即便名称不含关键词，也必须进入候选集
        assertTrue(TerminalSearchIndex.isCandidate(DIAMOND, "完全无关", Set.of("SLIMEFUN_DIAMOND")));
        assertFalse(TerminalSearchIndex.isCandidate(IRON, "完全无关", Set.of("SLIMEFUN_DIAMOND")));
        assertTrue(TerminalSearchIndex.isCandidate(IRON, "铁", Set.of("SLIMEFUN_DIAMOND")));
        assertTrue(TerminalSearchIndex.isCandidate(IRON, "铁", null));
    }

    @Test
    void invertedIndexCandidatesAndCoverage() {
        TerminalSearchIndex index = TerminalSearchIndex.instance();
        index.clear();
        ItemKey diamond = fakeKey(Material.DIAMOND, 1);
        ItemKey iron = fakeKey(Material.IRON_INGOT, 2);
        ItemKey copper = fakeKey(Material.COPPER_INGOT, 3);
        index.indexText(diamond, DIAMOND);
        index.indexText(iron, IRON);
        index.indexText(copper, COPPER);

        ItemHashMap<Long> storage = new ItemHashMap<>();
        storage.putKey(diamond, 5L);
        storage.putKey(iron, 7L);
        storage.putKey(copper, 9L);
        assertTrue(index.covers(storage));

        assertEquals(List.of(diamond), index.candidates("钻石", null));
        assertEquals(List.of(diamond), index.candidates("zs", null));
        assertEquals(List.of(iron, copper), index.candidates("td", null));
        assertEquals(List.of(iron, copper), index.candidates("锭", null));
        assertEquals(List.of(iron), index.candidates("铁", Set.of()));
        assertTrue(index.candidates("不存在", Set.of()).isEmpty());

        assertEquals(List.of(diamond), index.candidates("完全无关", Set.of("SLIMEFUN_DIAMOND")));

        ItemKey gold = fakeKey(Material.GOLD_INGOT, 4);
        storage.putKey(gold, 1L);
        assertFalse(index.covers(storage));
        index.indexText(gold, new TerminalSearchIndex.SearchText("gold_ingot", "金锭", "SLIMEFUN_GOLD", "jinding", "jd"));
        assertTrue(index.covers(storage));
        assertEquals(List.of(gold), index.candidates("金锭", null));
        index.clear();
    }
}
