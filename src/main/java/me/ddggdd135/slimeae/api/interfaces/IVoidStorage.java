package me.ddggdd135.slimeae.api.interfaces;

import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.api.items.ItemInfo;
import me.ddggdd135.slimeae.api.items.ItemStackCache;

/**
 * 支持「满载清空」的存储：超限部分直接销毁，而不是退回网络继续分发给其他存储。
 *
 * <p>返回被销毁的数量，供 {@code StorageCollection} 从库存缓存增量中扣除，
 * 避免把已销毁的物品误计入网络总库存。
 */
public interface IVoidStorage {
    long pushAndGetVoided(@Nonnull ItemStackCache itemStackCache);

    long pushAndGetVoided(@Nonnull ItemInfo itemInfo);

    /** 退回已取出的库存时不得销毁。无法提供此保证的存储让下一处存储接收。 */
    default void returnItem(@Nonnull ItemInfo itemInfo) {}
}
