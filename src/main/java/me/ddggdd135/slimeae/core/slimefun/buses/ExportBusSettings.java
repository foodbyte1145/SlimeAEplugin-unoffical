package me.ddggdd135.slimeae.core.slimefun.buses;

import me.ddggdd135.slimeae.api.interfaces.ISettingSlotHolder;
import me.ddggdd135.slimeae.utils.SettingSlotPersistence;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.inventory.ItemStack;

final class ExportBusSettings {
    private ExportBusSettings() {}

    static ItemStack[] read(BlockMenu menu, ISettingSlotHolder holder) {
        int[] slots = holder.getSettingSlots();
        ItemStack[] items = new ItemStack[slots.length];
        for (int i = 0; i < slots.length; i++) {
            items[i] = menu.getItemInSlot(slots[i]);
        }
        return items;
    }

    static void apply(BlockMenu menu, ISettingSlotHolder holder, ItemStack[] items, Location location) {
        int[] slots = holder.getSettingSlots();
        for (int i = 0; i < slots.length; i++) {
            menu.replaceExistingItem(slots[i], items[i]);
        }
        SettingSlotPersistence.save(menu, slots);
    }
}
