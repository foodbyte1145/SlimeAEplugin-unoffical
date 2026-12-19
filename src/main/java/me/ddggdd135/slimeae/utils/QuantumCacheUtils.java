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

    /** 以 long 写回数量，避免旧版 setAmount(int) 在超过 Integer.MAX_VALUE 时变负数。 */
    public static void setAmount(@Nonnull QuantumCache cache, long target) {
        // 只钳下界：历史数据可能超过当前上限，写回时不应把多余部分直接抹掉
        cache.setAmount(Math.max(0L, target));
    }

    /** 增加指定数量（受上限约束），返回实际增加的数量。 */
    public static long add(@Nonnull QuantumCache cache, long amount) {
        long current = getAmount(cache);
        long toAdd = Math.min(Math.max(0L, amount), Math.max(0L, getLimit(cache) - current));
        if (toAdd > 0) cache.setAmount(current + toAdd);
        return toAdd;
    }
}
