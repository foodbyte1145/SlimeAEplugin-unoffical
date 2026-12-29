package me.ddggdd135.slimeae.core.managers;

import io.github.thebusybiscuit.slimefun4.api.player.PlayerBackpack;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.bukkit.inventory.ItemStack;

/** 每位在线玩家一份，仅读写于主线程。加载期间展示旧结果，点击按原顺序等待读取完成。 */
final class PinnedSession {
    enum Action { ADD, REMOVE, TOGGLE }

    record Edit(Action action, String id) {
        void apply(List<String> lore) {
            boolean existed = lore.remove(id);
            if (action == Action.ADD || (action == Action.TOGGLE && !existed)) lore.add(id);
        }
    }

    private static final long TTL = TimeUnit.SECONDS.toNanos(3);
    private static final int MAX_PENDING_EDITS = 64;

    PlayerBackpack backpack;
    List<ItemStack> visible = List.of();
    private final List<Edit> edits = new ArrayList<>();
    private long expires;
    private Object request;
    private boolean ready;
    private boolean retryLater;

    /** 同时至多发起一次读取。每次读取使用唯一令牌，超时后的迟到回调不得生效。 */
    Object begin(long now) {
        if (request != null || ((ready || retryLater) && now - expires < 0)) return null;
        ready = false;
        retryLater = false;
        request = new Object();
        return request;
    }

    boolean accepts(Object token) {
        return request != null && request == token;
    }

    boolean ready() {
        return ready;
    }

    boolean enqueue(Edit edit) {
        if (request == null || edits.size() >= MAX_PENDING_EDITS) return false;
        edits.add(edit);
        return true;
    }

    List<Edit> finish(long now, boolean success) {
        request = null;
        expires = now + TTL;
        ready = success;
        retryLater = !success;
        List<Edit> pending = List.copyOf(edits);
        edits.clear();
        return pending;
    }
}
