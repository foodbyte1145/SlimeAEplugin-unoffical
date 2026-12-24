package me.ddggdd135.slimeae.core.listeners;

import com.balugaq.jeg.api.objects.enums.PatchScope;
import com.balugaq.jeg.api.objects.events.PatchEvent;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.libs.gugulib.libraries.colors.CMIChatColor;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/**
 * PATTERN_WORKBENCH 的指南编码模式：参考 JEG 的配方补全模式，
 * 进入模式后把指南背景替换为黄色玻璃板，点击即可退出并回到工作台。
 */
public class PatternEncodeListener implements Listener {
    private static final NamespacedKey EXIT_KEY =
            new NamespacedKey(SlimeAEPlugin.getInstance(), "pattern_encode_exit");

    private static final Map<UUID, Location> SESSIONS = new ConcurrentHashMap<>();

    /** 标记玩家进入编码模式，并记录来源工作台位置。 */
    public static void start(@Nonnull Player player, @Nonnull Location workbench) {
        SESSIONS.put(player.getUniqueId(), workbench);
    }

    /** 仅清理会话状态，不处理指南历史（由普通点击回调负责回滚）。 */
    public static void clear(@Nonnull Player player) {
        SESSIONS.remove(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void patchBackground(PatchEvent event) {
        if (event.getPatchScope() != PatchScope.Background) return;
        if (!SESSIONS.containsKey(event.getPlayer().getUniqueId())) return;

        ItemStack item = event.getItemStack();
        if (item == null || item.getType().isAir()) return;

        item.setType(Material.YELLOW_STAINED_GLASS_PANE);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return;

        meta.setDisplayName(CMIChatColor.translate("&e&l编码模式.."));
        List<String> lore = meta.getLore();
        if (lore == null) lore = new ArrayList<>();
        lore.add(CMIChatColor.translate("&7- 点击退出"));
        meta.setLore(lore);
        meta.getPersistentDataContainer().set(EXIT_KEY, PersistentDataType.BOOLEAN, true);
        item.setItemMeta(meta);
        event.setItemStack(item);
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!SESSIONS.containsKey(player.getUniqueId())) return;

        ItemStack current = event.getCurrentItem();
        if (current == null || current.getType() != Material.YELLOW_STAINED_GLASS_PANE) return;
        ItemMeta meta = current.getItemMeta();
        if (meta == null || !meta.getPersistentDataContainer().has(EXIT_KEY, PersistentDataType.BOOLEAN)) return;

        event.setCancelled(true);
        exit(player);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        SESSIONS.remove(uuid);
        JEGCompatibleListener.removeCallback(uuid);
    }

    /** 退出编码模式，恢复指南历史并重新打开来源工作台。 */
    private void exit(@Nonnull Player player) {
        UUID uuid = player.getUniqueId();
        Location workbench = SESSIONS.remove(uuid);
        JEGCompatibleListener.removeCallback(uuid);
        // INHERIT 模式未修改指南历史，无需回滚；直接重开来源工作台即可

        if (workbench != null) {
            BlockMenu menu = StorageCacheUtils.getMenu(workbench);
            if (menu != null) menu.open(player);
        }
        player.updateInventory();
    }
}
