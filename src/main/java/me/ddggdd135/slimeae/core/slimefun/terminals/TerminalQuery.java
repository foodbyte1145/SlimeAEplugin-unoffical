package me.ddggdd135.slimeae.core.slimefun.terminals;

import java.text.CollationKey;
import java.text.Collator;
import java.util.*;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.utils.PinyinCache;

/** 后台只接触值类型。index 对应主线程保留的物品/配方，identity 由主线程按完整 ItemKey 分配。 */
record TerminalQuery(Mode mode, int sort, String filter, Set<String> guideMatches, List<Input> inputs) {
    enum Mode { STORAGE, COMBINED, PLANNING }
    enum Kind { STOCK, RECIPE, MISSING, PIN }

    // 保留 ItemKey 的哈希以沿用原来 HashSet/HashMap 中并列配方的迭代顺序，不能单靠哈希去重。
    record Identity(int id, int hash) {
        @Override public int hashCode() { return hash; }
    }

    record Text(int material, String materialName, String sortName, String display, String slimefunId) {}
    record Input(int index, Identity identity, Kind kind, long amount, Text text, String missingDevice) {}
    record Row(int index, long amount, boolean craftable, String missingDevice) {}
    record Result(List<Row> rows, int pinnedCount) {}

    private static final Map<String, CollationKey> NAME_KEYS = BoundedCache.create(100_000);

    TerminalQuery {
        inputs = List.copyOf(inputs);
        if (guideMatches != null) guideMatches = Set.copyOf(guideMatches);
    }

    Result execute() {
        List<Row> rows = new ArrayList<>(inputs.size());
        Map<Identity, Input> recipes = new HashMap<>();
        Map<Identity, Input> missing = new HashMap<>();
        List<Input> pins = new ArrayList<>();
        for (Input in : inputs) {
            switch (in.kind) {
                case RECIPE -> recipes.putIfAbsent(in.identity, in);
                case MISSING -> missing.putIfAbsent(in.identity, in);
                case PIN -> pins.add(in);
                case STOCK -> {}
            }
        }
        missing.keySet().removeAll(recipes.keySet());
        // 规划终端保留同一产物的每种配方，一体化终端按物品合并并优先显示可用配方。
        if (mode == Mode.PLANNING) {
            for (Input in : inputs) {
                if (in.kind == Kind.RECIPE || (in.kind == Kind.MISSING && missing.containsKey(in.identity))) {
                    rows.add(new Row(in.index, in.amount, in.kind == Kind.RECIPE, in.missingDevice));
                }
            }
        } else {
            for (Input in : inputs) {
                if (in.kind != Kind.STOCK) continue;
                boolean craftable = recipes.remove(in.identity) != null;
                Input absent = missing.remove(in.identity);
                rows.add(new Row(in.index, in.amount, craftable, absent == null ? null : absent.missingDevice));
            }
            for (Input in : recipes.values()) rows.add(new Row(in.index, 0, true, null));
            for (Input in : missing.values()) rows.add(new Row(in.index, 0, false, in.missingDevice));
        }

        if (!filter.isEmpty()) rows.removeIf(row -> !matches(inputs.get(row.index).text));
        switch (sort) {
            case 1 -> rows.sort(Comparator.comparingLong(Row::amount));
            case 2 -> rows.sort(Comparator.comparingInt(row -> inputs.get(row.index).text.material));
            default -> {
                Collator collator = Collator.getInstance(Locale.CHINA);
                CollationKey[] keys = new CollationKey[inputs.size()];
                for (Row row : rows) {
                    String name = inputs.get(row.index).text.sortName;
                    keys[row.index] = NAME_KEYS.computeIfAbsent(name, collator::getCollationKey);
                }
                rows.sort(Comparator.comparing(row -> keys[row.index]));
            }
        }
        if (pins.isEmpty() || !filter.isEmpty()) return new Result(List.copyOf(rows), 0);
        List<Row> front = new ArrayList<>();
        if (mode == Mode.PLANNING) {
            Set<Identity> selected = new HashSet<>();
            for (Input pin : pins) selected.add(pin.identity);
            for (Row row : rows) {
                if (selected.contains(inputs.get(row.index).identity)) front.add(row);
            }
        } else {
            Map<Identity, Row> lookup = new HashMap<>();
            for (Input pin : pins) lookup.put(pin.identity, null);
            for (Row row : rows) lookup.replace(inputs.get(row.index).identity, row);
            for (Input pin : pins.reversed()) {
                Row match = lookup.get(pin.identity);
                if (match != null) {
                    front.add(new Row(pin.index, match.amount, match.craftable, match.missingDevice));
                } else if (mode == Mode.STORAGE && pin.amount > 0) {
                    // 创造元件允许取出未列在静态表中的自定义物品。
                    front.add(new Row(pin.index, pin.amount, false, null));
                }
            }
        }
        rows.addAll(0, front);
        return new Result(List.copyOf(rows), front.size());
    }

    private boolean matches(Text text) {
        if (guideMatches == null) return text.materialName.startsWith(filter) || text.display.contains(filter);
        if (text.slimefunId != null) return guideMatches.contains(text.slimefunId);
        return text.display != null && (text.display.contains(filter)
                || PinyinCache.toPinyinFull(text.display).contains(filter)
                || PinyinCache.toPinyinFirstLetter(text.display).contains(filter));
    }
}
