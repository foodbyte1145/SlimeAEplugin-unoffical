package me.ddggdd135.slimeae.utils;

import io.github.sefiraat.networks.network.stackcaches.QuantumCache;
import javax.annotation.Nonnull;

/** 量子存储容量的 long 安全访问层，统一处理上限钳位与超过 int 范围的数量。 */
public final class QuantumCacheUtils {

    private QuantumCacheUtils() {}

    /** 以 long 返回容量上限。 */
    public static long getLimit(@Nonnull QuantumCache cache) {
        return Math.max(0L, cache.getLimitLong());
    }

    /** 以 long 返回已存储数量。 */
    public static long getAmount(@Nonnull QuantumCache cache) {
        return Math.max(0L, cache.getAmountLong());
    }

    public static long remainingSpace(@Nonnull QuantumCache cache) {
        return Math.max(0L, getLimit(cache) - getAmount(cache));
    }

    /** 写后读回校验。旧存量可能已超过当前上限，不能在取物时按容量截断。 */
    public static void setAmount(@Nonnull QuantumCache cache, long target) {
        synchronized (cache) {
            long before = cache.getAmountLong();
            long expected = Math.max(0L, target);
            if (before == expected) return;
            cache.setAmount(expected);
            if (cache.getAmountLong() == expected) return;
            cache.setAmount(before);
            if (cache.getAmountLong() != before) {
                throw new IllegalStateException("量子存储数量写入及回滚失败，原存量 " + before);
            }
            throw new IllegalStateException("量子存储数量写入校验失败，已恢复原存量 " + before);
        }
    }

    public static long add(@Nonnull QuantumCache cache, long amount) {
        synchronized (cache) {
            if (cache.getAmountLong() < 0 || amount <= 0) return 0;
            long accepted = Math.min(amount, remainingSpace(cache));
            if (accepted > 0) setAmount(cache, getAmount(cache) + accepted);
            return accepted;
        }
    }

    public static long take(@Nonnull QuantumCache cache, long amount) {
        synchronized (cache) {
            long current = getAmount(cache);
            long taken = Math.min(current, Math.max(0L, amount));
            if (taken > 0) setAmount(cache, current - taken);
            return taken;
        }
    }
}
