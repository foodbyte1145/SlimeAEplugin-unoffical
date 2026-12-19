package me.ddggdd135.slimeae.api.interfaces;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.abstracts.Card;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.slimefun.cards.AccelerationCard;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

public interface ICardHolder {
    Map<Location, Map<Card, Integer>> cache = new ConcurrentHashMap<>();

    static void updateCache(Block block, ICardHolder item, SlimefunBlockData data) {
        BlockMenu menu = data.getBlockMenu();
        if (menu == null) return;
        Map<Card, Integer> amount = new HashMap<>();
        for (int slot : item.getCardSlots()) {
            ItemStack itemStack = menu.getItemInSlot(slot);
            Card card = ItemUtils.getSlimefunItemFast(itemStack, Card.class);
            if (card != null) {
                amount.merge(card, 1, Integer::sum);
            }
        }
        cache.put(block.getLocation(), amount);
    }

    /** 读取卡槽缓存；首次访问时立即重建，避免插卡后首个 tick 空转。 */
    @Nullable
    static Map<Card, Integer> getCardMap(Block block, ICardHolder holder, SlimefunBlockData data) {
        Map<Card, Integer> amount = cache.get(block.getLocation());
        if (amount == null) {
            updateCache(block, holder, data);
            amount = cache.get(block.getLocation());
        }
        return amount;
    }

    /** 加速倍率求和（不含基础的 1），纯计算、无副作用，供所有消费路径共用。 */
    static int sumAcceleration(@Nullable Map<Card, Integer> amount) {
        if (amount == null) return 0;
        int speed = 0;
        for (Map.Entry<Card, Integer> entry : amount.entrySet()) {
            if (entry.getKey() instanceof AccelerationCard acc) {
                speed += acc.getAccelerationMultiplier() * entry.getValue();
            }
        }
        return speed;
    }

    int[] getCardSlots();

    /** 装配机等虚拟合成设备读取自身加速增量，data/menu 不可用时返回 0。 */
    default int getAccelerationSpeed(Block block, @Nullable SlimefunBlockData data) {
        if (data == null || data.getBlockMenu() == null) return 0;
        return sumAcceleration(getCardMap(block, this, data));
    }

    /** 逐张触发所有卡的 onTick（含加速卡），用于机器类方块。 */
    default void tickCards(Block block, SlimefunItem item, SlimefunBlockData data) {
        BlockMenu menu = data.getBlockMenu();
        if (menu == null) return;
        if (!(item instanceof ICardHolder iCardHolder)) return;

        Map<Card, Integer> amount = getCardMap(block, iCardHolder, data);
        if (amount == null) return;

        for (Map.Entry<Card, Integer> i : amount.entrySet()) {
            Card card = i.getKey();
            int count = i.getValue();
            for (int j = 0; j < count; j++) {
                card.onTick(block, item, data);
            }
        }
    }

    /** 只触发功能卡（非加速卡）的 onTick，与倍率计算彻底解耦。 */
    default void tickFunctionalCards(Block block, SlimefunItem item, SlimefunBlockData data) {
        if (!(item instanceof ICardHolder iCardHolder)) return;
        BlockMenu menu = data.getBlockMenu();
        if (menu == null) return;

        Map<Card, Integer> amount = getCardMap(block, iCardHolder, data);
        if (amount == null) return;

        for (Map.Entry<Card, Integer> entry : amount.entrySet()) {
            Card card = entry.getKey();
            if (card instanceof AccelerationCard) continue;
            int count = entry.getValue();
            for (int j = 0; j < count; j++) {
                card.onTick(block, item, data);
            }
        }
    }

    /** 纯计算加速倍率（1 + Σ mult×count），不触发任何卡的副作用。 */
    default int computeAccelerationMultiplier(Block block, SlimefunItem item, SlimefunBlockData data) {
        if (!(item instanceof ICardHolder iCardHolder)) return 1;
        return 1 + sumAcceleration(getCardMap(block, iCardHolder, data));
    }

    /** 总线专用入口：先触发功能卡，再返回纯计算的倍率，行为与旧实现一致。 */
    default int tickCardsAndGetMultiplier(Block block, SlimefunItem item, SlimefunBlockData data) {
        tickFunctionalCards(block, item, data);
        return computeAccelerationMultiplier(block, item, data);
    }

    default void initCardSlots(@Nonnull BlockMenu menu) {
        for (int slot : getCardSlots()) {
            if (menu.getItemInSlot(slot) == null
                    || menu.getItemInSlot(slot).getType().isAir()) {
                menu.replaceExistingItem(slot, MenuItems.CARD);
            }

            // 防止刷物
            ItemStack itemStack = ItemUtils.getSettingItem(menu.getInventory(), slot);
            if (itemStack != null) ItemUtils.setSettingItem(menu.getInventory(), slot, itemStack);

            menu.addMenuClickHandler(slot, ItemUtils.getCardSlotClickHandler(menu.getBlock()));
        }
    }

    default void dropCards(@Nonnull BlockMenu menu) {
        Block b = menu.getBlock();

        for (int slot : getCardSlots()) {
            ItemStack itemStack = ItemUtils.getSettingItem(menu.getInventory(), slot);
            if (itemStack != null
                    && itemStack.getType() != Material.AIR
                    && !(SlimefunUtils.isItemSimilar(itemStack, MenuItems.CARD, true, false))) {
                b.getWorld().dropItemNaturally(b.getLocation(), itemStack);
                ItemUtils.setSettingItem(menu.getInventory(), slot, MenuItems.CARD);
            }
        }
    }
}
