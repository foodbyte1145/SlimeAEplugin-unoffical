package me.ddggdd135.slimeae.api.interfaces;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.ArrayList;
import java.util.Map;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.abstracts.Card;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.core.slimefun.cards.AccelerationCard;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

public interface ICardHolder {
    Map<Location, Map<Card, Integer>> cache = BoundedCache.create(16384);

    static void updateCache(Block block, ICardHolder item, SlimefunBlockData data) {
        cache.remove(block.getLocation());
        snapshot(block, item, data);
    }

    static void cardsChanged(Location location, ICardHolder holder) {
        cache.remove(location);
        // 虚拟设备的速度固化在网络配方快照里，自动插卡和复制也必须通知网络。
        if (holder instanceof IMEVirtualCraftDevice) {
            var info = SlimeAEPlugin.getNetworkData().getNetworkInfo(location);
            if (info != null) info.setNeedsRecipeUpdate(true);
        }
    }

    /** 移动后的库存可能仍绑定原坐标的点击处理器，仅在原坐标不匹配时查找。 */
    @Nullable
    static BlockMenu findCachedMenu(Inventory inventory) {
        var candidates = new ArrayList<BlockMenu>();
        synchronized (cache) {
            for (var value : cache.values()) {
                if (value instanceof CardSnapshot<Card> cards) {
                    BlockMenu menu = cards.menu();
                    if (menu != null && menu.getInventory() == inventory) candidates.add(menu);
                }
            }
        }
        for (BlockMenu menu : candidates) {
            if (!menu.getLocation().isChunkLoaded()) continue;
            SlimefunBlockData data = StorageCacheUtils.getBlock(menu.getLocation());
            if (data != null && !data.isPendingRemove() && data.getBlockMenu() == menu) return menu;
        }
        return null;
    }

    /** 读取卡槽缓存；首次访问时立即重建，避免插卡后首个 tick 空转。 */
    @Nullable
    static Map<Card, Integer> getCardMap(Block block, ICardHolder holder, SlimefunBlockData data) {
        return snapshot(block, holder, data);
    }

    @Nullable
    private static CardSnapshot<Card> snapshot(Block block, ICardHolder holder, SlimefunBlockData data) {
        BlockMenu menu = data.getBlockMenu();
        if (menu == null) return null;
        Location location = block.getLocation();
        // 异步机器也会首次读卡。读槽与发布不可被失效操作分隔，卡片回调在锁外执行。
        synchronized (cache) {
            if (cache.get(location) instanceof CardSnapshot<Card> cards && cards.menu() == menu) return cards;
            var cards = new CardSnapshot<>(menu, holder.getCardSlots(),
                    slot -> ItemUtils.getSlimefunItemFast(menu.getInventory().getItem(slot), Card.class),
                    card -> card instanceof AccelerationCard acc ? acc.getAccelerationMultiplier() : null);
            cache.put(location, cards);
            return cards;
        }
    }

    /** 加速倍率求和（不含基础的 1），纯计算、无副作用，供所有消费路径共用。 */
    static int sumAcceleration(@Nullable Map<Card, Integer> amount) {
        if (amount == null) return 0;
        if (amount instanceof CardSnapshot<Card> cards) return cards.speed;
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
        CardSnapshot<Card> cards = snapshot(block, iCardHolder, data);
        if (cards == null) return;
        for (Card card : cards.functional) card.onTick(block, item, data);
    }

    /** 纯计算加速倍率（1 + Σ mult×count），不触发任何卡的副作用。 */
    default int computeAccelerationMultiplier(Block block, SlimefunItem item, SlimefunBlockData data) {
        if (!(item instanceof ICardHolder iCardHolder)) return 1;
        return 1 + sumAcceleration(getCardMap(block, iCardHolder, data));
    }

    /** 总线专用入口：先触发功能卡，再返回纯计算的倍率，行为与旧实现一致。 */
    default int tickCardsAndGetMultiplier(Block block, SlimefunItem item, SlimefunBlockData data) {
        if (!CardSnapshot.DEFAULT_BUS_HOOKS.get(getClass())) {
            tickFunctionalCards(block, item, data);
            return computeAccelerationMultiplier(block, item, data);
        }
        if (!(item instanceof ICardHolder holder)) return 1;
        CardSnapshot<Card> cards = snapshot(block, holder, data);
        if (cards == null) return 1;
        if (cards.functional.isEmpty()) return 1 + cards.speed;
        for (Card card : cards.functional) card.onTick(block, item, data);
        // 自定义功能卡可能在 onTick 中换卡，沿用回调后的倍率。
        return computeAccelerationMultiplier(block, item, data);
    }

    default void initCardSlots(@Nonnull BlockMenu menu) {
        cache.remove(menu.getLocation());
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
        cache.remove(menu.getLocation());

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
