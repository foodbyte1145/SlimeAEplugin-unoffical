package me.ddggdd135.slimeae.core.listeners;

import com.balugaq.jeg.api.objects.events.GuideEvents;
import com.balugaq.jeg.utils.ReflectionUtil;
import io.github.thebusybiscuit.slimefun4.api.player.PlayerProfile;
import io.github.thebusybiscuit.slimefun4.core.guide.GuideHistory;
import java.util.LinkedList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import javax.annotation.Nonnull;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

public class JEGCompatibleListener implements Listener {
    public static final Map<UUID, GuideHistory> GUIDE_HISTORY = new ConcurrentHashMap<>();
    public static final Map<UUID, BiConsumer<GuideEvents.ItemButtonClickEvent, PlayerProfile>> PROFILE_CALLBACKS =
            new ConcurrentHashMap<>();

    public static void addCallback(
            @Nonnull UUID uuid, @Nonnull BiConsumer<GuideEvents.ItemButtonClickEvent, PlayerProfile> callback) {
        PROFILE_CALLBACKS.put(uuid, callback);
    }

    public static void removeCallback(@Nonnull UUID uuid) {
        PROFILE_CALLBACKS.remove(uuid);
    }

    @Nonnull
    public static PlayerProfile getPlayerProfile(OfflinePlayer player) {
        // Shouldn't be null;
        return PlayerProfile.find(player).orElseThrow(() -> new RuntimeException("PlayerProfile not found"));
    }

    public static void tagGuideOpen(Player player) {
        if (!PROFILE_CALLBACKS.containsKey(player.getUniqueId())) {
            return;
        }

        var profile = getPlayerProfile(player);
        saveOriginGuideHistory(profile);
        clearGuideHistory(profile);
    }

    @EventHandler
    public void onJEGItemClick(GuideEvents.ItemButtonClickEvent event) {
        var player = event.getPlayer();
        BiConsumer<GuideEvents.ItemButtonClickEvent, PlayerProfile> callback =
                PROFILE_CALLBACKS.get(player.getUniqueId());
        if (callback == null) {
            return;
        }

        var profile = getPlayerProfile(player);
        // 只有 NEW 模式（tagGuideOpen 清过历史并存了原始记录）才回滚；
        // PATTERN_WORKBENCH 走 INHERIT 模式未存记录，GUIDE_HISTORY 无条目，此处不动历史。
        if (GUIDE_HISTORY.containsKey(player.getUniqueId())) {
            rollbackGuideHistory(profile);
        }
        callback.accept(event, profile);
        PROFILE_CALLBACKS.remove(player.getUniqueId());
        GUIDE_HISTORY.remove(player.getUniqueId());
    }

    private static void saveOriginGuideHistory(PlayerProfile profile) {
        GuideHistory oldHistory = profile.getGuideHistory();
        GuideHistory newHistory = new GuideHistory(profile);
        ReflectionUtil.setValue(newHistory, "mainMenuPage", oldHistory.getMainMenuPage());
        ReflectionUtil.setValue(
                newHistory,
                "queue",
                ReflectionUtil.getValue(oldHistory, "queue", LinkedList.class).clone());
        GUIDE_HISTORY.put(profile.getUUID(), newHistory);
    }

    private static void rollbackGuideHistory(PlayerProfile profile) {
        var originHistory = GUIDE_HISTORY.get(profile.getUUID());
        if (originHistory == null) {
            return;
        }

        ReflectionUtil.setValue(profile, "guideHistory", originHistory);
    }

    /** 供编码模式主动退出时恢复指南历史。 */
    public static void restoreGuideHistory(Player player) {
        rollbackGuideHistory(getPlayerProfile(player));
        GUIDE_HISTORY.remove(player.getUniqueId());
    }

    private static void clearGuideHistory(PlayerProfile profile) {
        ReflectionUtil.setValue(profile, "guideHistory", new GuideHistory(profile));
    }
}
