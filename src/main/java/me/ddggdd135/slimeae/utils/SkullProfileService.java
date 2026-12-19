package me.ddggdd135.slimeae.utils;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.profile.PlayerProfile;

/**
 * 玩家头颅 profile 治理服务（修复翻页时批量触发 Mojang 会话服务查询导致的 429 限流）。
 *
 * 背景：Paper 的 CraftMetaSkull.applyToItem 在 setItemMeta 时发现头颅纹理为空，
 * 会自动调用 ownerProfile.update() 向 Mojang 会话服务发起异步 HTTP 查询。
 * 终端 GUI 对同一头颅反复构造显示项时会重复触发该查询，大量头颅并发查询即触发 429。
 *
 * 治理策略：
 * 1. 缓存：按 owner UUID/名字缓存已填充纹理的 profile；命中后先 setOwnerProfile 再 setItemMeta，
 *    applyToItem 检测到纹理非空即不再发起查询。
 * 2. 异步：预取走 Paper 的 update()（其内部在 nonCriticalIoPool 异步执行），不在主线程等待。
 * 3. 限流与退避：单飞去重（同一头颅只允许一个在途查询），429 后全局退避期内不再预取，
 *    避免继续触发限流。
 */
public final class SkullProfileService {

    private static final Map<String, PlayerProfile> TEXTURE_CACHE = new ConcurrentHashMap<>();
    private static final Set<String> PENDING = ConcurrentHashMap.newKeySet();
    private static final int CACHE_MAX = 10000;

    /** 429 后的全局退避窗口：窗口内不再主动预取，只允许缓存命中。 */
    private static volatile long rateLimitedUntil = 0L;
    private static final long RATE_LIMIT_BACKOFF_MS = TimeUnit.SECONDS.toMillis(30);

    private SkullProfileService() {}

    /**
     * 在 setItemMeta 前调用：尝试把缓存的纹理填充进头颅 meta。
     *
     * @return true 表示纹理已填充（此后 setItemMeta 不会触发 Paper 的 profile 查询）；
     *         false 表示本次无法填充（缓存未命中/退避中），调用方正常 setItemMeta，
     *         Paper 最多再为该头颅触发一次查询（配合显示项缓存，同一物品只发生一次）。
     */
    public static boolean tryFillTextures(@Nonnull SkullMeta meta) {
        PlayerProfile owner = meta.getOwnerProfile();
        if (owner == null) return false;
        // 纹理已存在，Paper 不会发起查询
        if (!owner.getTextures().isEmpty()) return false;

        String cacheKey = cacheKeyOf(owner);
        if (cacheKey == null) return false;

        PlayerProfile filled = TEXTURE_CACHE.get(cacheKey);
        if (filled != null && !filled.getTextures().isEmpty()) {
            try {
                meta.setOwnerProfile(filled);
                return true;
            } catch (Throwable ignored) {
                // 填充失败则退回原逻辑
            }
        }

        // 异步预取（不在主线程等待）：退避期内跳过；同一头颅只允许一个在途查询
        long now = System.currentTimeMillis();
        if (now < rateLimitedUntil) return false;
        if (!PENDING.add(cacheKey)) return false;

        // update() 内部在 nonCriticalIoPool 异步执行 fetchProfile，主线程零阻塞
        owner.update().whenComplete((updated, error) -> {
            PENDING.remove(cacheKey);
            if (error != null) {
                if (isRateLimited(error)) {
                    rateLimitedUntil = System.currentTimeMillis() + RATE_LIMIT_BACKOFF_MS;
                    SlimeAEPlugin.getInstance()
                            .getLogger()
                            .log(Level.FINE, "Mojang 会话服务限流(429)，进入 "
                                    + TimeUnit.MILLISECONDS.toSeconds(RATE_LIMIT_BACKOFF_MS) + "s 退避期");
                }
                return;
            }
            if (updated != null && !updated.getTextures().isEmpty()) {
                if (TEXTURE_CACHE.size() >= CACHE_MAX) TEXTURE_CACHE.clear();
                TEXTURE_CACHE.put(cacheKey, updated);
            }
        });
        return false;
    }

    private static boolean isRateLimited(@Nonnull Throwable error) {
        Throwable t = error;
        while (t != null) {
            String className = t.getClass().getName();
            String msg = t.getMessage();
            // 不直接依赖 authlib（编译期不可见）：按类名与消息判定 Mojang 限流
            if (className.contains("MinecraftClientHttpException")
                    || (msg != null && msg.contains("429"))) {
                return true;
            }
            t = t.getCause();
        }
        return false;
    }

    @Nullable
    private static String cacheKeyOf(@Nonnull PlayerProfile profile) {
        UUID id = profile.getUniqueId();
        if (id != null) return "u:" + id;
        String name = profile.getName();
        return (name != null && !name.isEmpty()) ? "n:" + name : null;
    }

    /** 供测试/运维手动清空缓存。 */
    public static void clearCache() {
        TEXTURE_CACHE.clear();
        PENDING.clear();
        rateLimitedUntil = 0L;
    }
}
