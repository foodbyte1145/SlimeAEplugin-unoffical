package me.ddggdd135.slimeae.core.slimefun;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.utils.ChatUtils;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import java.util.Map;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.libs.gugulib.api.abstracts.TickingBlock;
import me.ddggdd135.slimeae.libs.gugulib.api.interfaces.InventoryBlock;
import me.ddggdd135.slimeae.libs.gugulib.items.AdvancedCustomItemStack;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.utils.NetworkUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

public class MECraftingTrigger extends TickingBlock implements IMEObject, InventoryBlock {
    public static final String AMOUNT_KEY = "amount";
    private static long defaultAmount = 64L;
    private static final Map<Location, Long> ticks = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Location, Long> displayedAmounts = BoundedCache.create(1024);

    @Override
    public boolean isSynchronized() {
        return false;
    }

    @Override
    protected void tick(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        me.ddggdd135.slimeae.utils.ItemUtils.runOnMainThread(block, () -> tickOnMainThread(block, item, data));
    }

    protected void tickOnMainThread(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        BlockMenu menu = data.getBlockMenu();
        if (menu == null || menu.locked() || !menu.hasViewer()) return;
        Location location = block.getLocation();
        // 异步 ticker 排队后，原方块可能已经卸载或在同一坐标被替换。
        if (getReadyData(location) != data) return;
        long amount = readAmount(data);
        Long displayed = displayedAmounts.get(location);
        if (displayed == null || displayed != amount) renderAmount(menu, amount);
    }

    public MECraftingTrigger(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
        createPreset(this);
        addItemHandler(new SimpleBlockBreakHandler() {
            @Override
            public void onBlockBreak(@NotNull Block block) {
                ticks.remove(block.getLocation());
                displayedAmounts.remove(block.getLocation());
                BlockMenu blockMenu = StorageCacheUtils.getMenu(block.getLocation());
                if (blockMenu == null) return;

                blockMenu.dropItems(blockMenu.getLocation(), getSettingSlots());
            }
        });
    }

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}

    @Override
    public void onNetworkTimeConsumingTick(Block block, NetworkInfo networkInfo) {
        Location location = block.getLocation();
        SlimefunBlockData data = getReadyData(location);
        if (data == null) return;
        BlockMenu blockMenu = data.getBlockMenu();
        if (blockMenu == null || blockMenu.locked()) return;

        long tick = ticks.merge(location, 1L, Long::sum);
        int[] slots = getSettingSlots();
        int slot = slots[(int) (tick % slots.length)];
        ItemStack itemStack = blockMenu.getItemInSlot(slot);
        if (itemStack == null || itemStack.getType().isAir()) return;

        // 空设置槽只轮转游标，不触发全网库存重建。
        long setting = readAmount(data);
        ItemKey key = new ItemKey(itemStack);
        long current = networkInfo.getStorage().getStorageUnsafe().getOrDefault(key, 0L);
        long amount = orderAmount(setting, current);
        if (amount <= 0) return;
        NetworkUtils.requestRestock(networkInfo, key, amount, blockMenu, latest -> {
            ItemStack selected = blockMenu.getItemInSlot(slot);
            if (selected == null || !key.matches(selected)) return 0;
            long available = networkInfo.getStorage().getStorageUnsafe().getOrDefault(key, 0L);
            return orderAmount(readAmount(latest), available);
        });
    }

    /** 保持大额补货分批请求的节奏。浮点数只决定本轮请求量，实际样板批次由规划器精确计算。 */
    static long orderAmount(long setting, long current) {
        if (setting <= 0 || current >= setting) return 0;
        long shortage = setting - Math.max(0L, current);
        if (shortage <= 64) return shortage;
        // 先提升为 double，避免 5 * shortage 在 long 范围内溢出。
        return Math.min(shortage, (long) (5.0 * shortage / (Math.log(shortage) / Math.log(1.15)) + 53.2));
    }

    @Override
    public int[] getInputSlots() {
        return new int[0];
    }

    @Override
    public int[] getOutputSlots() {
        return new int[0];
    }

    @Override
    public void init(@Nonnull BlockMenuPreset preset) {
        for (int slot : getBorderSlots()) {
            preset.addItem(slot, ChestMenuUtils.getBackground(), ChestMenuUtils.getEmptyClickHandler());
        }
    }

    @Override
    public void newInstance(@Nonnull BlockMenu menu, @Nonnull Block block) {
        displayedAmounts.remove(menu.getLocation());
        menu.addMenuOpeningHandler(player -> updateGUI(block));
        menu.addMenuClickHandler(getInfoSlot(), (player, i, itemStack, clickAction) -> {
            player.closeInventory();
            player.sendMessage(ChatColor.YELLOW + "请输入你想要设置的数量");
            ChatUtils.awaitInput(player, msg -> {
                if (menu.locked() || StorageCacheUtils.getMenu(block.getLocation()) != menu) return;
                try {
                    long amount = Long.parseLong(msg);
                    if (amount <= 0) {
                        player.sendMessage(ColorService.component("&c&l请输入大于0的数字"));
                        return;
                    }

                    setAmount(block.getLocation(), amount);
                } catch (NumberFormatException e) {
                    player.sendMessage(ColorService.component("&c&l无效的数字"));
                }

                menu.open(player);
            });
            return false;
        });
    }

    public long getAmount(@Nonnull Location location) {
        SlimefunBlockData data = getReadyData(location);
        return data != null ? readAmount(data) : defaultAmount;
    }

    @Nullable
    private SlimefunBlockData getReadyData(Location location) {
        SlimefunBlockData data = StorageCacheUtils.getBlock(location);
        if (data == null || data.isPendingRemove() || !getId().equals(data.getSfId())) return null;
        if (data.isDataLoaded()) return data;
        // 保留 StorageCacheUtils.getMenu 的冷加载行为，加载完成前不读取设置或触发合成。
        StorageCacheUtils.requestLoad(data);
        return null;
    }

    private long readAmount(SlimefunBlockData data) {
        String value = data.getData(AMOUNT_KEY);
        if (value == null || value.isEmpty()) return defaultAmount;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            SlimeAEPlugin.getInstance().getLogger().log(java.util.logging.Level.WARNING,
                    "Invalid crafting trigger amount at " + data.getLocation(), e);
            return defaultAmount;
        }
    }

    public void setAmount(@Nonnull Location location, long value) {
        SlimefunBlockData data = getReadyData(location);
        if (data != null) data.setData(AMOUNT_KEY, String.valueOf(value));
    }

    public int getInfoSlot() {
        return 49;
    }

    public void updateGUI(@Nonnull Block block) {
        SlimefunBlockData data = getReadyData(block.getLocation());
        if (data == null) return;
        BlockMenu menu = data.getBlockMenu();
        if (menu != null && !menu.locked()) renderAmount(menu, readAmount(data));
    }

    private void renderAmount(BlockMenu blockMenu, long amount) {
        ItemStack info = new AdvancedCustomItemStack(
                Material.LIME_STAINED_GLASS_PANE,
                "&c已设置数量" + amount,
                "",
                "&eAE网络中 设定物品不会低于这个数量");
        blockMenu.replaceExistingItem(getInfoSlot(), info);
        displayedAmounts.put(blockMenu.getLocation(), amount);
    }

    public static void reloadConfig() {
        defaultAmount = SlimeAEPlugin.getInstance().getConfig().getLong("me-crafting-trigger.default", 131072L);
    }

    public int[] getBorderSlots() {
        return new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 17, 18, 26, 27, 35, 36, 44, 45, 46, 47, 48, 50, 51, 52, 53};
    }

    public int[] getSettingSlots() {
        return new int[] {
            10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42,
            43
        };
    }
}
