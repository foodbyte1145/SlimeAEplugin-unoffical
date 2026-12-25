package me.ddggdd135.slimeae.core.slimefun;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 只用于可从物品、菜单重新计算的派生值，按最近访问顺序淘汰。 */
public final class BoundedCache {
    private BoundedCache() {}

    public static <K, V> Map<K, V> create(int limit) {
        if (limit < 1) throw new IllegalArgumentException("limit must be positive");
        return Collections.synchronizedMap(new LinkedHashMap<K, V>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > limit;
            }
        });
    }
}
