package me.ddggdd135.slimeae.core.slimefun.cards;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.libraries.dough.collections.Pair;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.abstracts.Card;
import me.ddggdd135.slimeae.api.interfaces.ICardHolder;
import me.ddggdd135.slimeae.api.interfaces.ISettingSlotHolder;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.MEInterface;
import me.ddggdd135.slimeae.core.slimefun.buses.MEExportBus;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.NetworkUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

public class CraftingCard extends Card {

    private static final Map<Location, Long> cooldowns = new ConcurrentHashMap<>();
    private static int cooldownTicks;

    public CraftingCard(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    @Override
    public void onTick(Block block, SlimefunItem item, SlimefunBlockData data) {
        BlockMenu blockMenu = data.getBlockMenu();
        if (blockMenu == null || blockMenu.locked()) return;

        NetworkInfo networkInfo = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
        if (networkInfo == null) return;

        // 检查CD
        Location loc = block.getLocation();
        long currentTick = Bukkit.getCurrentTick();
        Long lastUsage = cooldowns.get(loc);

        if (lastUsage != null && currentTick - lastUsage < cooldownTicks) {
            return;
        }

        if (!(item instanceof MEInterface || item instanceof MEExportBus) || !networkInfo.isReadyForPlanning()) return;
        ISettingSlotHolder settingsHolder = (ISettingSlotHolder) item;
        if (!ISettingSlotHolder.cache.containsKey(loc)) ISettingSlotHolder.updateCache(block, settingsHolder, data);
        List<Pair<ItemKey, Integer>> settings = ISettingSlotHolder.getCache(loc);
        int[] settingSlots = settingsHolder.getSettingSlots();
        int[] slots = item instanceof MEInterface holder ? holder.getItemSlots() : null;
        if (settings == null || settingSlots.length != settings.size()
                || (slots != null && slots.length != settings.size())) return;
        for (int i = 0; i < settings.size(); i++) {
            Pair<ItemKey, Integer> setting = settings.get(i);
            if (setting == null) continue;
            ItemKey key = setting.getFirstValue();
            int settingSlot = settingSlots[i];
            int itemSlot = slots == null ? -1 : slots[i];
            long amount = deficit(networkInfo, blockMenu, itemSlot, key, setting.getSecondValue());
            if (amount <= 0) continue;
            NetworkUtils.requestRestock(networkInfo, key, amount, blockMenu, latest -> {
                var cards = ICardHolder.getCardMap(block, (ICardHolder) item, latest);
                if (cards == null || !cards.containsKey(this)) return 0;
                ItemStack selected = ItemUtils.getSettingItem(blockMenu.getInventory(), settingSlot);
                if (selected == null || !key.matches(selected)) return 0;
                return deficit(networkInfo, blockMenu, itemSlot, key, selected.getAmount());
            });
        }
        cooldowns.put(loc, currentTick);
    }

    /** 输出总线按网络库存补货。接口还要扣除实槽已有的物品，异物退回前不能补入。 */
    private static long deficit(NetworkInfo network, BlockMenu menu, int itemSlot, ItemKey key, long target) {
        if (itemSlot >= 0) {
            target = Math.min(target, key.getItemStack().getMaxStackSize());
            ItemStack stack = menu.getItemInSlot(itemSlot);
            if (stack != null && !stack.getType().isAir()) {
                if (!key.matches(stack)) return 0;
                target -= stack.getAmount();
            }
        }
        if (target <= 0) return 0;
        long available = network.getStorage().getStorageUnsafe().getOrDefault(key, 0L);
        return Math.max(0, target - Math.max(0, available));
    }

    /**
     * 清理不再使用的CD缓存
     * @param location 要清理的位置
     */
    public static void clearCooldown(Location location) {
        cooldowns.remove(location);
    }

    /**
     * 重新加载配置
     */
    public static void reloadConfig() {
        cooldownTicks = SlimeAEPlugin.getInstance().getConfig().getInt("auto-crafting.crafting-card-cooldown", 200);
    }
}
