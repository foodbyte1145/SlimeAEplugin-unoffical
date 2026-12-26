package me.ddggdd135.slimeae.core.listeners;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.reskin.ReskinApplier;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Skull;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.profile.PlayerProfile;

/**
 * 旧存档 reskin 数据的只读兼容：新转换已直接替换物品 Material，不再写入坐标表；
 * 本监听器仅服务于升级前已放置并残留在 ae_v3_reskin_data 中的方块，
 * 破坏时把掉落物转换为新格式（外观材质 + 原 PDC），随后删除坐标记录。
 */
public class ReskinListener implements Listener {

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent e) {
        if (!isReskinEnabled()) return;

        Block block = e.getBlock();
        Location loc = block.getLocation();
        String[] reskinData = SlimeAEPlugin.getReskinDataController().getReskinData(loc);
        if (reskinData == null) return;

        SlimefunBlockData sfBlockData = StorageCacheUtils.getBlock(loc);
        String sfId = sfBlockData != null ? sfBlockData.getSfId() : null;

        Material savedMaterial;
        PlayerProfile savedProfile = null;
        if ("skull".equals(reskinData[0])) {
            savedMaterial = Material.PLAYER_HEAD;
            if (block.getState() instanceof Skull skull) {
                PlayerProfile profile = skull.getOwnerProfile();
                if (profile != null) savedProfile = profile.clone();
            }
        } else {
            try {
                savedMaterial = Material.valueOf(reskinData[1]);
            } catch (IllegalArgumentException ignored) {
                savedMaterial = null;
            }
        }

        SlimeAEPlugin.getReskinDataController().removeReskinData(loc);
        if (sfId == null || savedMaterial == null) return;
        final Material finalMaterial = savedMaterial;
        final PlayerProfile finalProfile = savedProfile;

        Bukkit.getScheduler()
                .runTaskLater(
                        SlimeAEPlugin.getInstance(),
                        () -> {
                            for (Entity entity : block.getWorld()
                                    .getNearbyEntities(loc.clone().add(0.5, 0.5, 0.5), 1.5, 1.5, 1.5)) {
                                if (!(entity instanceof Item itemEntity)) continue;
                                ItemStack drop = itemEntity.getItemStack();
                                SlimefunItem sfItem = SlimefunItem.getByItem(drop);
                                if (sfItem == null || !sfItem.getId().equals(sfId)) continue;
                                ItemStack converted =
                                        ReskinApplier.applySkinToItem(drop, finalMaterial, finalProfile);
                                if (converted != null) itemEntity.setItemStack(converted);
                            }
                        },
                        1L);
    }

    private boolean isReskinEnabled() {
        return SlimeAEPlugin.getInstance().getConfig().getBoolean("reskin-machine.enable", true);
    }
}
