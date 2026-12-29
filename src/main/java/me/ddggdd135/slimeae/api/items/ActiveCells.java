package me.ddggdd135.slimeae.api.items;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 按网络对象维护活跃元件，换网期间新旧网络可短暂引用同一 UUID。 */
final class ActiveCells {
    private final Map<Object, Set<UUID>> byOwner = new IdentityHashMap<>();
    private final Map<UUID, Integer> references = new HashMap<>();

    synchronized boolean contains(UUID uuid) {
        return references.containsKey(uuid);
    }

    synchronized void retain(Object owner, UUID uuid) {
        if (byOwner.computeIfAbsent(owner, ignored -> new HashSet<>()).add(uuid)) {
            references.merge(uuid, 1, Integer::sum);
        }
    }

    synchronized void clear() {
        byOwner.clear();
        references.clear();
    }

    synchronized void replace(Object owner, Collection<UUID> uuids) {
        Set<UUID> next = new HashSet<>(uuids);
        Set<UUID> previous = byOwner.remove(owner);
        if (previous != null) {
            for (UUID uuid : previous) {
                if (!next.contains(uuid)) references.computeIfPresent(uuid, (k, n) -> n == 1 ? null : n - 1);
            }
        }
        if (next.isEmpty()) return;
        byOwner.put(owner, next);
        for (UUID uuid : next) {
            if (previous == null || !previous.contains(uuid)) references.merge(uuid, 1, Integer::sum);
        }
    }
}
