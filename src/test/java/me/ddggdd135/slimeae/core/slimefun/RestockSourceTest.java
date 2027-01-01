package me.ddggdd135.slimeae.core.slimefun;

import static org.mockito.Mockito.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.libraries.dough.collections.Pair;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.ConcurrentHashSet;
import me.ddggdd135.slimeae.api.autocraft.AutoCraftingTask;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.interfaces.ICardHolder;
import me.ddggdd135.slimeae.api.interfaces.ISettingSlotHolder;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkData;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.buses.MEExportBus;
import me.ddggdd135.slimeae.core.slimefun.cards.CraftingCard;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/** 拦住异步规划的成功回调，在交付计划前改变设备设置或槽位。 */
class RestockSourceTest {
    private final MockedStatic<SlimeAEPlugin> plugin = mockStatic(SlimeAEPlugin.class);
    private final MockedStatic<StorageCacheUtils> cache = mockStatic(StorageCacheUtils.class);
    private final MockedStatic<AutoCraftingTask> tasks = mockStatic(AutoCraftingTask.class);
    private final ArrayDeque<Consumer<AutoCraftingTask>> callbacks = new ArrayDeque<>();
    private final Location location = mock(Location.class);
    private final Block block = mock(Block.class);
    private final BlockMenu menu = mock(BlockMenu.class);
    private final SlimefunBlockData data = mock(SlimefunBlockData.class);
    private final ItemHashMap<Long> stock = new ItemHashMap<>();
    private final ItemStack product = mock(ItemStack.class);
    private ItemKey key;
    private NetworkInfo info;

    @BeforeEach
    void setUp() {
        var instance = mock(SlimeAEPlugin.class);
        when(instance.getName()).thenReturn("SlimeAE");
        when(instance.getConfig()).thenReturn(new YamlConfiguration());
        plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
        var networks = mock(NetworkData.class);
        plugin.when(SlimeAEPlugin::getNetworkData).thenReturn(networks);
        info = mock(NetworkInfo.class);
        when(networks.getNetworkInfo(location)).thenReturn(info);
        when(location.isChunkLoaded()).thenReturn(true);
        when(block.getLocation()).thenReturn(location);
        when(menu.getLocation()).thenReturn(location);
        when(data.getBlockMenu()).thenReturn(menu);
        when(data.isDataLoaded()).thenReturn(true);
        cache.when(() -> StorageCacheUtils.getBlock(location)).thenReturn(data);
        when(product.getType()).thenReturn(Material.PAPER);
        when(product.asOne()).thenReturn(product);
        when(product.isSimilar(product)).thenReturn(true);
        when(product.getMaxStackSize()).thenReturn(64);
        key = ItemKey.fromSingle(product);
        var storage = mock(StorageCollection.class);
        when(storage.getStorageUnsafe()).thenReturn(stock);
        when(info.getStorage()).thenReturn(storage);
        when(info.isReadyForPlanning()).thenReturn(true);
        when(info.getAutoCraftingSessions()).thenReturn(new ConcurrentHashSet<>());
        var recipe = mock(CraftingRecipe.class);
        when(info.getRecipeFor(key)).thenReturn(recipe);
        when(info.beginRestock(key)).thenReturn(true);
        tasks.when(() -> AutoCraftingTask.createForOutputAsync(eq(info), eq(key), eq(4L), any(), any()))
                .thenAnswer(call -> {
                    callbacks.add(call.getArgument(3));
                    return null;
                });
    }

    @AfterEach
    void tearDown() {
        CraftingCard.clearCooldown(location);
        ISettingSlotHolder.invalidateCache(location);
        tasks.close();
        cache.close();
        plugin.close();
    }

    private void complete(boolean expected) {
        var task = mock(AutoCraftingTask.class);
        when(task.start()).thenReturn(true);
        callbacks.remove().accept(task);
        verify(task, times(expected ? 1 : 0)).start();
        verify(task, times(expected ? 0 : 1)).dispose();
    }

    @Test
    void triggerRechecksSelectedItemThresholdAndMachineIdentity() {
        var trigger = mock(MECraftingTrigger.class, CALLS_REAL_METHODS);
        doReturn("trigger").when(trigger).getId();
        when(data.getSfId()).thenReturn("trigger");
        doReturn(new int[] {10}).when(trigger).getSettingSlots();
        when(menu.getItemInSlot(10)).thenReturn(product);
        when(data.getData(MECraftingTrigger.AMOUNT_KEY)).thenReturn("4");
        trigger.onNetworkTimeConsumingTick(block, info);
        when(menu.getItemInSlot(10)).thenReturn(null);
        complete(false);
        when(menu.getItemInSlot(10)).thenReturn(product);
        trigger.onNetworkTimeConsumingTick(block, info);
        when(data.getData(MECraftingTrigger.AMOUNT_KEY)).thenReturn("2");
        complete(false);
        when(data.getData(MECraftingTrigger.AMOUNT_KEY)).thenReturn("4");
        trigger.onNetworkTimeConsumingTick(block, info);
        when(data.getBlockMenu()).thenReturn(null);
        complete(false);
        when(data.getBlockMenu()).thenReturn(menu);
        trigger.onNetworkTimeConsumingTick(block, info);
        complete(true);
        verify(info, times(4)).endRestock(key);
    }

    @Test
    void interfaceChecksBothSlotAndNetworkWhileBusAllowsStockToDecrease() {
        try (var bukkit = mockStatic(Bukkit.class);
                var items = mockStatic(ItemUtils.class);
                var cards = mockStatic(ICardHolder.class)) {
            bukkit.when(Bukkit::getCurrentTick).thenReturn(0, 1000, 2000, 3000, 4000);
            var card = mock(CraftingCard.class, CALLS_REAL_METHODS);
            var holder = mock(MEInterface.class);
            var bus = mock(MEExportBus.class);
            var inventory = mock(Inventory.class);
            when(menu.getInventory()).thenReturn(inventory);
            when(holder.getSettingSlots()).thenReturn(new int[] {9});
            when(holder.getItemSlots()).thenReturn(new int[] {18});
            when(bus.getSettingSlots()).thenReturn(new int[] {3});
            ISettingSlotHolder.cache.put(location, List.of(new Pair<>(key, 6)));
            when(product.getAmount()).thenReturn(6);
            items.when(() -> ItemUtils.getSettingItem(inventory, 9)).thenReturn(product);
            items.when(() -> ItemUtils.getSettingItem(inventory, 3)).thenReturn(product);
            cards.when(() -> ICardHolder.getCardMap(block, holder, data)).thenReturn(Map.of(card, 1));
            cards.when(() -> ICardHolder.getCardMap(block, bus, data)).thenReturn(Map.of(card, 1));

            var slot = mock(ItemStack.class);
            when(slot.getType()).thenReturn(Material.PAPER);
            when(slot.getAmount()).thenReturn(1);
            when(product.isSimilar(slot)).thenReturn(true);
            when(menu.getItemInSlot(18)).thenReturn(slot);
            stock.putKey(key, 1L);
            card.onTick(block, holder, data);
            when(slot.getAmount()).thenReturn(2);
            complete(false);
            when(slot.getAmount()).thenReturn(1);
            card.onTick(block, holder, data);
            complete(true);

            stock.putKey(key, 2L);
            card.onTick(block, bus, data);
            when(product.getAmount()).thenReturn(3);
            complete(false);
            when(product.getAmount()).thenReturn(6);
            card.onTick(block, bus, data);
            stock.removeKey(key);
            complete(true);

            stock.putKey(key, 2L);
            card.onTick(block, bus, data);
            cards.when(() -> ICardHolder.getCardMap(block, bus, data)).thenReturn(Map.of());
            complete(false);
            verify(info, times(5)).endRestock(key);
        }
    }
}
