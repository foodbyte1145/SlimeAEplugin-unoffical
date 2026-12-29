package me.ddggdd135.slimeae.core.slimefun.terminals;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.utils.PinyinCache;
import net.guizhanss.minecraft.guizhanlib.gugu.minecraft.helpers.inventory.ItemStackHelper;
import org.bukkit.ChatColor;
import org.bukkit.inventory.ItemStack;

/**
 * 终端搜索索引：按 ItemKey 缓存可搜索文本，并维护字符倒排与 Slimefun ID 反查。
 * 借鉴 JEG {@code SearchGroupLoader} 的字符交集思路，但索引到终端实际持有的 ItemKey，
 * 因此搜索成本随命中候选数缩放，而不是随网络库存总量缩放。
 *
 * <p>单锁保护文本表与倒排表的一致性；索引补齐由主线程分帧完成，
 * 后台查询只拿到不可变快照。文本表按 LRU 有界淘汰，淘汰时同步清理倒排。</p>
 */
public final class TerminalSearchIndex {
    private static final int MAX_KEYS = 100_000;
    private static final TerminalSearchIndex INSTANCE = new TerminalSearchIndex();

    public record SearchText(String material, String display, String sfId, String fullPinyin, String firstPinyin) {
        /** 字符倒排交集的必要条件校验：整串子串匹配。 */
        boolean textContains(String lowerFilter) {
            return material.startsWith(lowerFilter)
                    || display.contains(lowerFilter)
                    || (!fullPinyin.isEmpty() && fullPinyin.contains(lowerFilter))
                    || (!firstPinyin.isEmpty() && firstPinyin.contains(lowerFilter));
        }
    }

    private final Map<ItemKey, SearchText> texts = new LinkedHashMap<>(1024, 0.75f, true);
    private final Map<Character, Set<ItemKey>> inverted = new HashMap<>();
    private final Map<String, Set<ItemKey>> bySfId = new HashMap<>();

    private TerminalSearchIndex() {}

    public static TerminalSearchIndex instance() {
        return INSTANCE;
    }

    /**
     * 当前库存的所有 ItemKey 是否都已入索引。只做 O(1) 哈希查找，
     * 因此自动化网络仅数量变化、物品种类不变时无需再次全库扫描。
     */
    public synchronized boolean covers(ItemHashMap<Long> storage) {
        for (ItemKey key : storage.sourceKeySet()) {
            if (!texts.containsKey(key)) return false;
        }
        return true;
    }

    /** 取缓存文本；未命中时计算一次并写入倒排索引。 */
    public synchronized SearchText ensureIndexed(ItemKey key, ItemStack stack) {
        SearchText cached = texts.get(key);
        if (cached != null) return cached;
        String material = stack.getType().toString().toLowerCase(Locale.ROOT);
        String display = ChatColor.stripColor(ItemStackHelper.getDisplayName(stack)).toLowerCase(Locale.ROOT);
        String sfId = key.getType().getId();
        String fullPinyin = "";
        String firstPinyin = "";
        if (containsCjk(display)) {
            fullPinyin = PinyinCache.toPinyinFull(display);
            firstPinyin = PinyinCache.toPinyinFirstLetter(display);
        }
        return indexText(key, new SearchText(material, display, sfId, fullPinyin, firstPinyin));
    }

    /** 写入一条文本并同步倒排；已存在时直接返回缓存文本。 */
    synchronized SearchText indexText(ItemKey key, SearchText text) {
        SearchText cached = texts.get(key);
        if (cached != null) return cached;
        if (texts.size() >= MAX_KEYS) evictEldest();
        texts.put(key, text);
        for (char c : charsOf(text)) {
            inverted.computeIfAbsent(c, ignored -> new HashSet<>()).add(key);
        }
        if (text.sfId() != null) {
            bySfId.computeIfAbsent(text.sfId(), ignored -> new HashSet<>()).add(key);
        }
        return text;
    }

    /**
     * 宽松预筛：只排除既不匹配文本、也不在 JEG 命中集合中的物品。
     * 最终精确判定仍由 TerminalQuery.matches 完成，因此不会改变原有搜索语义。
     */
    static boolean isCandidate(SearchText text, String lowerFilter, @Nullable Set<String> guideMatches) {
        if (guideMatches != null && text.sfId() != null && guideMatches.contains(text.sfId())) return true;
        return text.textContains(lowerFilter);
    }

    /**
     * 从字符倒排求交集并校验子串，再并上 JEG 命中 ID 对应的 ItemKey。
     * 返回不可变快照，供后台查询安全迭代。
     */
    public synchronized List<ItemKey> candidates(String filter, @Nullable Set<String> guideMatches) {
        String lower = filter.toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return List.of();
        Set<ItemKey> result = null;
        for (int i = 0; i < lower.length(); i++) {
            Set<ItemKey> bucket = inverted.get(lower.charAt(i));
            if (bucket == null || bucket.isEmpty()) {
                result = null;
                break;
            }
            if (result == null) result = new HashSet<>(bucket);
            else result.retainAll(bucket);
            if (result.isEmpty()) break;
        }
        if (result == null) result = new HashSet<>();
        result.removeIf(key -> !texts.get(key).textContains(lower));
        if (guideMatches != null) {
            for (String id : guideMatches) {
                Set<ItemKey> keys = bySfId.get(id);
                if (keys != null) result.addAll(keys);
            }
        }
        return List.copyOf(result);
    }

    synchronized void clear() {
        texts.clear();
        inverted.clear();
        bySfId.clear();
    }

    private void evictEldest() {
        var it = texts.entrySet().iterator();
        if (!it.hasNext()) return;
        var eldest = it.next();
        it.remove();
        SearchText text = eldest.getValue();
        ItemKey key = eldest.getKey();
        for (char c : charsOf(text)) {
            Set<ItemKey> bucket = inverted.get(c);
            if (bucket == null) continue;
            bucket.remove(key);
            if (bucket.isEmpty()) inverted.remove(c);
        }
        if (text.sfId() != null) {
            Set<ItemKey> keys = bySfId.get(text.sfId());
            if (keys != null) {
                keys.remove(key);
                if (keys.isEmpty()) bySfId.remove(text.sfId());
            }
        }
    }

    private static Set<Character> charsOf(SearchText text) {
        Set<Character> chars = new HashSet<>();
        addChars(chars, text.material());
        addChars(chars, text.display());
        addChars(chars, text.fullPinyin());
        addChars(chars, text.firstPinyin());
        return chars;
    }

    private static void addChars(Set<Character> chars, String text) {
        for (int i = 0; i < text.length(); i++) {
            chars.add(Character.toLowerCase(text.charAt(i)));
        }
    }

    private static boolean containsCjk(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x3400 && c <= 0x9FFF) return true;
        }
        return false;
    }
}
