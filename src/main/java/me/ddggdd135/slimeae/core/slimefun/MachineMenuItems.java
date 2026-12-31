package me.ddggdd135.slimeae.core.slimefun;

import java.util.List;
import me.ddggdd135.slimeae.utils.ColorService;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

final class MachineMenuItems {
    private MachineMenuItems() {}

    static ItemStack arrow() {
        return create(Material.YELLOW_STAINED_GLASS_PANE, "&e→");
    }

    static ItemStack create(Material material, String name, String... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ColorService.asLegacyString(name));
            if (lore.length > 0) meta.setLore(ColorService.asLegacyString(List.of(lore)));
            item.setItemMeta(meta);
        }
        return item;
    }
}
