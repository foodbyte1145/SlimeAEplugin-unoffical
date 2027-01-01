package me.ddggdd135.slimeae.core.slimefun.terminals;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.items.CreativeItemMap;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.core.slimefun.terminals.METerminal.PageKey;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/** 仅由主线程操作的查询队列。每个菜单合并重复请求，关闭、拆除、换网络后旧结果无人接收。 */
final class TerminalViews {
    private static final int MAX_PENDING = 8;
    private static final long BUDGET_NANOS = 2_000_000L;
    private static final Map<Location, TerminalViews> VIEWS = BoundedCache.create(256);
    private static final ArrayDeque<TerminalViews> QUEUE = new ArrayDeque<>();
    private static BukkitTask pump;

    record Page(PageKey key, List<TerminalSnapshot.Template> templates, TerminalQuery.Result result) {}

    private final Location location;
    private final METerminal terminal;
    private final NetworkInfo network;
    private final BlockMenu menu;
    private final boolean creative;
    private PageKey requested;
    private TerminalSnapshot capture;
    private CompletableFuture<TerminalQuery.Result> future;
    private Page page;
    /** 视图重建期间用于占位的上一页，仅参与显示，不参与点击校验。 */
    private Page stale;

    private TerminalViews(
            Location location, METerminal terminal, NetworkInfo network, BlockMenu menu, boolean creative, Page stale) {
        this.location = location;
        this.terminal = terminal;
        this.network = network;
        this.menu = menu;
        this.creative = creative;
        this.stale = stale;
    }

    /** 同一终端、菜单、网络下可继续显示的旧页面；视图身份已失效时不能复用。 */
    private static Page reusablePage(
            TerminalViews old, METerminal terminal, BlockMenu menu, NetworkInfo network, boolean creative) {
        if (old == null || old.terminal != terminal || old.menu != menu || old.network != network
                || old.creative != creative) {
            return null;
        }
        return old.page != null ? old.page : old.stale;
    }

    static Page request(METerminal terminal, BlockMenu menu, NetworkInfo network, PageKey key, Player viewer,
                        ItemHashMap<Long> storage) {
        Location location = menu.getLocation();
        TerminalViews view = VIEWS.get(location);
        boolean creative = storage instanceof CreativeItemMap;
        if (view == null || view.terminal != terminal || view.menu != menu || view.network != network
                || view.creative != creative || !key.sameView(view.requested)) {
            // 保留旧页面占位，后台重建完成前不清空展示槽，避免打开或切换视图时物品闪一下。
            Page fallback = reusablePage(view, terminal, menu, network, creative);
            if (QUEUE.size() >= MAX_PENDING) return fallback;
            VIEWS.remove(location);
            view = new TerminalViews(location, terminal, network, menu, creative, fallback);
            VIEWS.put(location, view);
        } else if (view.page != null) {
            view.stale = null;
        }
        // 自动化网络可能每帧改变数量。完成当前排序后立即追赶最新版本，显示数量始终从当前页实时核对。
        if (view.capture == null && (view.page == null || !key.equals(view.page.key))
                && QUEUE.size() < MAX_PENDING) {
            view.requested = key;
            Set<String> guideMatches = key.filter().isEmpty() ? null : terminal.resolveGuideMatches(viewer, key.filter());
            view.capture = new TerminalSnapshot(terminal.queryMode(), network, key, storage, guideMatches);
            QUEUE.addLast(view);
            if (pump == null) {
                pump = Bukkit.getScheduler().runTaskTimer(SlimeAEPlugin.getInstance(), TerminalViews::tick, 1L, 1L);
            }
        }
        return view.page != null ? view.page : view.stale;
    }

    static boolean canClick(BlockMenu menu, NetworkInfo network) {
        TerminalViews view = VIEWS.get(menu.getLocation());
        return view != null && view.menu == menu && view.page != null && !menu.locked()
                && network != null && view.network == network && network.isPowered() && network.isCurrentNetwork()
                && (view.terminal.queryMode() == TerminalQuery.Mode.STORAGE
                        || view.page.key.recipeRevision() == network.getRecipeRevision());
    }

    static void invalidate(Location location) {
        VIEWS.remove(location);
    }

    static void clear() {
        VIEWS.clear();
        QUEUE.clear();
        if (pump != null) pump.cancel();
        pump = null;
        TerminalSnapshot.clear();
    }

    private static void tick() {
        long start = System.nanoTime();
        int waiting = 0;
        while (!QUEUE.isEmpty() && waiting < QUEUE.size()) {
            TerminalViews view = QUEUE.removeFirst();
            try {
                if (view.future != null && !view.future.isDone()) {
                    // 即使已经关闭，也把未完成的计算计入并发上限。
                    waiting++;
                    QUEUE.addLast(view);
                } else if (VIEWS.get(view.location) == view) {
                    if (view.future != null) {
                        view.publish();
                    } else {
                        view.advance(start);
                        QUEUE.addLast(view);
                    }
                }
            } catch (RuntimeException error) {
                VIEWS.remove(view.location, view);
                SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "终端查询失败 " + view.location, error);
            }
            if (System.nanoTime() - start >= BUDGET_NANOS) break;
        }
        if (QUEUE.isEmpty() && pump != null) {
            pump.cancel();
            pump = null;
        }
    }

    private void advance(long start) {
        for (int i = 0; i < 128; i++) {
            if (!capture.advance()) {
                TerminalQuery query = capture.freeze();
                future = CompletableFuture.supplyAsync(query::execute, command ->
                        Bukkit.getScheduler().runTaskAsynchronously(SlimeAEPlugin.getInstance(), command));
                return;
            }
            if (System.nanoTime() - start >= BUDGET_NANOS) return;
        }
    }

    private void publish() {
        // tick 已确认 future 完成。禁止工作线程回调菜单，也禁止主线程阻塞等待。
        TerminalQuery.Result result = future.getNow(null);
        var data = location.isChunkLoaded() ? StorageCacheUtils.getBlock(location) : null;
        if (data == null || data.isPendingRemove() || !data.isDataLoaded() || data.getBlockMenu() != menu
                || !terminal.getId().equals(data.getSfId()) || !menu.hasViewer() || menu.locked()
                || !menu.getLocation().equals(location)) {
            VIEWS.remove(location, this);
            return;
        }
        page = new Page(requested, capture.templates, result);
        stale = null;
        capture = null;
        future = null;
        // 统一入口重新验证网络身份、供电、配方版本、当前玩家/置顶、搜索及排序，再渲染最新页码。
        terminal.updateGui(location.getBlock());
    }
}
