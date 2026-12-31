package me.ddggdd135.slimeae.core.slimefun.assembler;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.function.IntSupplier;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.tasks.NetworkMetrics;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** 显示只在主线程处理，异步 Slimefun ticker 不接触库存。 */
public final class AssemblerDisplay implements Listener {
    private static final Object NO_RECIPE = new Object();
    private static final ViewerIndex<Location, Inventory> VIEWERS = new ViewerIndex<>();
    private static final Map<Location, DisplayState> DISPLAYS = BoundedCache.create(8192);

    private static final class DisplayState {
        private final WeakReference<BlockMenu> menu;
        private Object lastDisplay;

        private DisplayState(BlockMenu menu) {
            this.menu = new WeakReference<>(menu);
        }
    }

    public static void start(SlimeAEPlugin plugin) {
        Bukkit.getPluginManager().registerEvents(new AssemblerDisplay(), plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (hasViewers()) VIEWERS.recheck(inv -> !inv.getViewers().isEmpty(), AssemblerDisplay::current);
        }, 20L, 20L);
    }

    public static void clear() {
        VIEWERS.clear();
        DISPLAYS.clear();
    }

    static void watch(BlockMenu menu) {
        // ChestMenu.open 可能由附属异步调用，实际打开后由主线程 InventoryOpenEvent 补登记。
        menu.addMenuOpeningHandler(player -> {
            if (Bukkit.isPrimaryThread()) opened(menu);
        });
        menu.addMenuCloseHandler(player -> closed(menu, player));
    }

    private static boolean current(Location loc, Inventory inventory) {
        if (!loc.isChunkLoaded()) return false;
        BlockMenu current = StorageCacheUtils.getMenu(loc);
        return current != null && !current.locked() && current.getInventory() == inventory;
    }

    private static boolean assembler(BlockMenu menu) {
        var item = menu.getPreset().getSlimefunItem();
        return item instanceof MolecularAssembler || item instanceof LargeMolecularAssembler;
    }

    // 移动后的 BlockMenu 复用原 Inventory 及其 holder，不一定再执行 newInstance。
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (event.getInventory().getHolder(false) instanceof BlockMenu holder && assembler(holder)) {
            Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
                if (!VIEWERS.isActive(holder.getLocation(), holder.getInventory())) opened(holder);
            });
        }
    }

    private static void opened(BlockMenu menu) {
        if (!menu.hasViewer()) return;
        Location loc = menu.getLocation();
        Inventory inventory = menu.getInventory();
        if (!current(loc, inventory)) {
            VIEWERS.locate(inventory);
            return;
        }
        VIEWERS.open(loc, inventory);
        DISPLAYS.remove(loc);
        // 打开只刷新内置装配室的显示。外部子类仍由正常网络轮次驱动，不能额外执行其机器逻辑。
        var item = menu.getPreset().getSlimefunItem();
        if (item == null || item.getAddon() != SlimeAEPlugin.getInstance()) return;
        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(loc);
        if (info == null) return;
        BlockMenu live = viewedMenu(loc, item.getId());
        if (live == null || live.getInventory() != inventory) return;
        if (item instanceof MolecularAssembler assembler) assembler.refreshDisplay(live, info);
        else if (item instanceof LargeMolecularAssembler assembler) assembler.refreshDisplay(live, info);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        if (hasViewers() && event.getPlayer() instanceof Player player
                && event.getInventory().getHolder(false) instanceof BlockMenu menu && assembler(menu)) {
            closed(menu, player);
        }
    }

    private static void closed(BlockMenu menu, Player player) {
        Inventory inventory = menu.getInventory();
        // InventoryCloseEvent 触发时 Bukkit 仍可能把离开的玩家列为观众。
        boolean others = inventory.getViewers().stream().anyMatch(p -> !p.getUniqueId().equals(player.getUniqueId()));
        VIEWERS.close(inventory, others);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onUnload(ChunkUnloadEvent event) {
        if (!hasViewers()) return;
        int x = event.getChunk().getX(), z = event.getChunk().getZ();
        VIEWERS.unload(loc -> loc.getWorld() == event.getWorld()
                && (loc.getBlockX() >> 4) == x && (loc.getBlockZ() >> 4) == z,
                inv -> !inv.getViewers().isEmpty());
    }

    static void remove(Location location) {
        VIEWERS.remove(location);
        DISPLAYS.remove(location);
    }

    static boolean hasViewers() {
        return !VIEWERS.isEmpty();
    }

    @Nullable static BlockMenu viewedMenu(Location location, String machineId) {
        var ticker = SlimeAEPlugin.getNetworkTicker();
        if (!VIEWERS.needsLookup(location, ticker.isDisplayRecheckRound())) return null;
        NetworkMetrics stats = ticker.getMetrics();
        if (stats != null) stats.displayChecked();
        BlockMenu current = StorageCacheUtils.getMenu(location);
        if (current == null || current.locked() || !machineId.equals(current.getPreset().getID())
                || !current.hasViewer()) return null;
        if (!VIEWERS.isActive(location, current.getInventory())) {
            VIEWERS.open(location, current.getInventory());
            DISPLAYS.remove(location);
        }
        return current;
    }

    static boolean changed(BlockMenu menu, @Nullable CraftingRecipe recipe) {
        DisplayState display = DISPLAYS.get(menu.getLocation());
        if (display == null || display.menu.get() != menu) {
            display = new DisplayState(menu);
            DISPLAYS.put(menu.getLocation(), display);
        }
        Object next = recipe == null ? NO_RECIPE : recipe;
        if (next.equals(display.lastDisplay)) return false;
        display.lastDisplay = next;
        NetworkMetrics stats = SlimeAEPlugin.getNetworkTicker().getMetrics();
        if (stats != null) stats.displayChanged();
        return true;
    }

    // 输出槽可由附属子类重写，仍在清空和写入时分别求值。
    static void render(
            BlockMenu menu,
            @Nullable CraftingRecipe recipe,
            int[] inputSlots,
            IntSupplier outputSlot,
            ItemStack empty) {
        for (int slot : inputSlots) {
            ItemUtils.replaceMenuItem(menu, slot, empty);
        }
        ItemUtils.replaceMenuItem(menu, outputSlot.getAsInt(), empty);
        if (recipe == null) return;

        ItemStack[] input = recipe.getInput();
        for (int i = 0; i < input.length && i < inputSlots.length; i++) {
            ItemStack item = input[i];
            if (item == null || item.getType().isAir()) continue;
            ItemUtils.setSettingItem(menu.getInventory(), inputSlots[i], item);
        }

        ItemStack[] output = recipe.getOutput();
        if (output.length > 0) {
            ItemUtils.setSettingItem(menu.getInventory(), outputSlot.getAsInt(), output[0]);
        }
    }
}
