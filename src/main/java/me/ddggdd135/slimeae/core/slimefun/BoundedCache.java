package me.ddggdd135.slimeae.core.slimefun;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

/** 只用于可从物品、菜单重新计算的派生值，按最近访问顺序淘汰。 */
public final class BoundedCache {
    private BoundedCache() {}

    public static <K, V> Map<K, V> create(int limit) {
        return create(limit, key -> false);
    }

    /** protectedKey 命中的条目不会被淘汰，即使已超过上限。 */
    public static <K, V> Map<K, V> create(int limit, Predicate<K> protectedKey) {
        if (limit < 1) throw new IllegalArgumentException("limit must be positive");
        return Collections.synchronizedMap(new LinkedHashMap<K, V>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                if (size() <= limit) return false;
                if (!protectedKey.test(eldest.getKey())) return true;
                // 最老项可能是常驻的网络元件。继续找可淘汰的旧条目，保留刚发布、尚未挂网的新盘。
                var it = entrySet().iterator();
                it.next();
                while (size() > limit && it.hasNext()) {
                    K candidate = it.next().getKey();
                    if (!it.hasNext()) break;
                    if (!protectedKey.test(candidate)) it.remove();
                }
                return false;
            }
        });
    }
}
