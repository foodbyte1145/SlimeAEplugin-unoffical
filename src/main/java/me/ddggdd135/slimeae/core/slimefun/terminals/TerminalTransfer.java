package me.ddggdd135.slimeae.core.slimefun.terminals;

import java.util.Map;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.core.NetworkInfo;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** 终端取物和合成共用的交付规则。只在主线程处理同一次点击中的库存变化。 */
public final class TerminalTransfer {
    private TerminalTransfer() {}

    public static boolean canMerge(ItemStack cursor, ItemStack delivered) {
        if (delivered == null || delivered.getType().isAir() || delivered.getAmount() <= 0) return false;
        if (delivered.getAmount() > delivered.getMaxStackSize()) return false;
        if (cursor == null || cursor.getType().isAir()) return true;
        return delivered.isSimilar(cursor)
                && cursor.getAmount() <= cursor.getMaxStackSize() - delivered.getAmount();
    }

    public static boolean fits(Inventory inventory, ItemStack delivered) {
        return fits(inventory.getStorageContents(), inventory.getMaxStackSize(), delivered);
    }

    static boolean fits(ItemStack[] slots, int inventoryLimit, ItemStack delivered) {
        int remaining = delivered.getAmount();
        if (remaining <= 0 || delivered.getType().isAir()) return false;
        int limit = Math.min(inventoryLimit, delivered.getMaxStackSize());
        for (ItemStack slot : slots) {
            if (slot == null || slot.getType().isAir()) remaining -= limit;
            else if (delivered.isSimilar(slot)) remaining -= Math.max(0, limit - slot.getAmount());
            if (remaining <= 0) return true;
        }
        return false;
    }

    /** 仅备份可能被 addItem 修改的同类栈。遇到部分接收时还原存储区，调用方不扣料。 */
    public static boolean tryInsert(Inventory inventory, ItemStack delivered) {
        ItemStack[] before = inventory.getStorageContents();
        if (!fits(before, inventory.getMaxStackSize(), delivered)) return false;
        for (int i = 0; i < before.length; i++) {
            if (before[i] != null && delivered.isSimilar(before[i])) before[i] = before[i].clone();
        }
        Map<Integer, ItemStack> remaining = inventory.addItem(delivered.clone());
        if (remaining.isEmpty()) return true;
        inventory.setStorageContents(before);
        return false;
    }

    static void withdraw(NetworkInfo info, Player player, ItemStack cursor, ItemStack template, boolean shift) {
        int requested = shift ? template.getMaxStackSize() : 1;
        ItemStack expected = template.asQuantity(requested);
        if (shift ? !fits(player.getInventory(), expected) : !canMerge(cursor, expected)) return;

        // 外部存储可能返回不同于展示样板的物品。复核实取栈，退回时保留原始元数据。
        ItemStack[] taken = info.getStorage().takeItem(new ItemRequest(new ItemKey(template), requested)).toItemStacks();
        if (taken.length == 0) return;
        if (taken.length == 1 && template.isSimilar(taken[0]) && taken[0].getAmount() <= requested) {
            if (shift) {
                if (tryInsert(player.getInventory(), taken[0])) return;
            } else if (canMerge(cursor, taken[0])) {
                player.setItemOnCursor(merged(cursor, taken[0]));
                return;
            }
        }
        for (ItemStack stack : taken) {
            info.getStorage().pushItem(stack);
            if (stack.getAmount() > 0) info.getTempStorage().addItem(new ItemStack[] {stack}, true);
        }
    }

    public static ItemStack merged(ItemStack cursor, ItemStack delivered) {
        if (cursor == null || cursor.getType().isAir()) return delivered.clone();
        return cursor.asQuantity(cursor.getAmount() + delivered.getAmount());
    }
}
