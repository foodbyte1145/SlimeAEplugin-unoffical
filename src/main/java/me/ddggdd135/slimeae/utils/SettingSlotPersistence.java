package me.ddggdd135.slimeae.utils;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.logging.Level;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.ISettingSlotHolder;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Material;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

/** 仅保存虚拟设置槽。真实物品（卡片、样板、存储元件）始终由菜单库存管理。 */
public final class SettingSlotPersistence {
    private static final String PREFIX = "ae_setting_slot_";
    // 区分旧存档没有镜像和玩家明确清空，防止尚未刷新的菜单又把旧设置写回来。
    private static final String CLEARED = "-";

    private SettingSlotPersistence() {}

    public static void initialize(BlockMenu menu, int[] slots) {
        SlimefunBlockData data = StorageCacheUtils.getBlock(menu.getLocation());
        if (data == null) {
            // 菜单构造早于方块注册时也必须保护虚拟物品。
            restore(menu, null, slots);
            return;
        }
        if (data.isPendingRemove()) return;
        StorageCacheUtils.executeAfterLoad(data, () -> {
            if (data.isPendingRemove() || StorageCacheUtils.getBlock(menu.getLocation()) != data) return;
            if (data.getBlockMenu() != null && data.getBlockMenu() != menu) return;
            restore(menu, data, slots);
        }, true);
    }

    private static void restore(BlockMenu menu, @Nullable SlimefunBlockData data, int[] slots) {
        for (int slot : slots) {
            ItemStack current = ItemUtils.getSettingItem(menu.getInventory(), slot);
            ItemStack item = data == null ? current : load(data, slot, current);
            ItemUtils.setSettingItem(menu.getInventory(), slot, empty(item) ? MenuItems.SETTING : item);
        }
        ISettingSlotHolder.invalidateCache(menu.getLocation());
    }

    @Nullable static ItemStack load(SlimefunBlockData data, int slot, @Nullable ItemStack current) {
        String encoded = data.getData(PREFIX + slot);
        if (encoded == null || encoded.isEmpty()) {
            // 升级时沿用已有菜单。只给实际配置过的槽位补镜像。
            if (!empty(current)) mirror(data, slot, current);
            return current;
        }
        if (CLEARED.equals(encoded)) return null;
        try {
            var config = new YamlConfiguration();
            config.loadFromString(new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8));
            ItemStack restored = config.getItemStack("item");
            if (restored == null) throw new InvalidConfigurationException("缺少设置物品");
            return restored;
        } catch (InvalidConfigurationException | RuntimeException e) {
            logFailure(data, slot, e);
            return current;
        }
    }

    public static void save(BlockMenu menu, int... slots) {
        var location = menu.getLocation();
        ISettingSlotHolder.invalidateCache(location);
        SlimefunBlockData data = StorageCacheUtils.getBlock(location);
        if (data == null || data.isPendingRemove() || data.getBlockMenu() != menu) return;
        for (int slot : slots) mirror(data, slot, ItemUtils.getSettingItem(menu.getInventory(), slot));
        menu.markDirty();
        menu.save(location);
    }

    private static boolean empty(@Nullable ItemStack item) {
        return item == null || item.getType().isAir()
                || (item.getType() == Material.GREEN_STAINED_GLASS_PANE
                        && SlimefunUtils.isItemSimilar(item, MenuItems.SETTING, true, false));
    }

    private static void mirror(SlimefunBlockData data, int slot, @Nullable ItemStack item) {
        try {
            String encoded = CLEARED;
            if (!empty(item)) {
                var config = new YamlConfiguration();
                config.set("item", new ItemStack(item));
                encoded = Base64.getEncoder().encodeToString(config.saveToString().getBytes(StandardCharsets.UTF_8));
            }
            if (!encoded.equals(data.getData(PREFIX + slot))) data.setData(PREFIX + slot, encoded);
        } catch (RuntimeException e) {
            logFailure(data, slot, e);
        }
    }

    private static void logFailure(SlimefunBlockData data, int slot, Exception e) {
        SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING,
                "设置槽镜像读写失败，保留菜单内容 " + data.getLocation() + " 槽位 " + slot, e);
    }
}
