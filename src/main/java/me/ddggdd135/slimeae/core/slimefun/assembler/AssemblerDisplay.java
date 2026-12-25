package me.ddggdd135.slimeae.core.slimefun.assembler;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import java.lang.ref.WeakReference;
import java.util.Map;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Location;

/** 只在主线程检查装配室的显示状态，不持有已卸载的菜单。 */
final class AssemblerDisplay {
    private static final int IDLE_RECHECK_INTERVAL = 20;
    private static final Object NO_RECIPE = new Object();
    private static final Map<Location, AssemblerDisplay> DISPLAYS = BoundedCache.create(8192);

    private final WeakReference<BlockMenu> menu;
    private Object lastDisplay;
    private int idleChecks;

    private AssemblerDisplay(BlockMenu menu) {
        this.menu = new WeakReference<>(menu);
    }

    static void bind(BlockMenu menu) {
        DISPLAYS.put(menu.getLocation(), new AssemblerDisplay(menu));
    }

    static void remove(Location location) {
        DISPLAYS.remove(location);
    }

    @Nullable static BlockMenu viewedMenu(Location location, String machineId) {
        AssemblerDisplay display = DISPLAYS.get(location);
        BlockMenu previous = display == null ? null : display.menu.get();
        if (previous != null && !previous.locked() && !previous.hasViewer()) {
            display.lastDisplay = null;
            // Slimefun 移动方块时可以复用库存而不调用 newInstance，不能一直信任旧菜单。
            if (++display.idleChecks < IDLE_RECHECK_INTERVAL) return null;
        }

        // 缓存仅用于跳过无人查看的菜单。实际写入前仍向 Slimefun 确认当前位置的菜单。
        BlockMenu current = StorageCacheUtils.getMenu(location);
        if (current == null || current.locked() || !machineId.equals(current.getPreset().getID())) {
            remove(location);
            return null;
        }
        if (current != previous) {
            bind(current);
        } else {
            display.idleChecks = 0;
        }
        return current.hasViewer() ? current : null;
    }

    static boolean changed(BlockMenu menu, @Nullable CraftingRecipe recipe) {
        AssemblerDisplay display = DISPLAYS.get(menu.getLocation());
        if (display == null || display.menu.get() != menu) return true;
        Object next = recipe == null ? NO_RECIPE : recipe;
        if (next.equals(display.lastDisplay)) return false;
        display.lastDisplay = next;
        return true;
    }
}
