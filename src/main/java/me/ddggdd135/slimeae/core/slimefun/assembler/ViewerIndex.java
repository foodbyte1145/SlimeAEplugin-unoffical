package me.ddggdd135.slimeae.core.slimefun.assembler;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** 仅主线程使用。每个活跃库存至多一项，移动复用库存时按对象身份重新定位。 */
final class ViewerIndex<K, V> {
    private final Map<K, V> active = new HashMap<>();
    private final Set<V> moving = Collections.newSetFromMap(new IdentityHashMap<>());

    boolean isEmpty() {
        return active.isEmpty() && moving.isEmpty();
    }

    boolean needsLookup(K location, boolean recheck) {
        return active.containsKey(location) || (recheck && !moving.isEmpty());
    }

    boolean isActive(K location, V inventory) {
        return active.get(location) == inventory;
    }

    void open(K location, V inventory) {
        moving.remove(inventory);
        active.values().removeIf(value -> value == inventory);
        active.put(location, inventory);
    }

    void locate(V inventory) {
        active.values().removeIf(value -> value == inventory);
        moving.add(inventory);
    }

    void close(V inventory, boolean otherViewers) {
        if (otherViewers) return;
        moving.remove(inventory);
        active.values().removeIf(value -> value == inventory);
    }

    void remove(K location) {
        active.remove(location);
    }

    void unload(Predicate<K> inChunk, Predicate<V> viewed) {
        // 部分远程菜单跨卸载保持打开，移除旧位置后仍可按库存身份找回。
        recheck(viewed, (location, inventory) -> !inChunk.test(location));
    }

    void recheck(Predicate<V> viewed, BiPredicate<K, V> current) {
        moving.removeIf(value -> !viewed.test(value));
        active.entrySet().removeIf(entry -> {
            if (!viewed.test(entry.getValue())) return true;
            if (current.test(entry.getKey(), entry.getValue())) return false;
            moving.add(entry.getValue());
            return true;
        });
    }

    void clear() {
        active.clear();
        moving.clear();
    }
}
