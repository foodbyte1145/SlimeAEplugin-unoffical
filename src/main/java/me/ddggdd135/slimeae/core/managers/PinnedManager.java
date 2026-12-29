package me.ddggdd135.slimeae.core.managers;

import com.xzavier0722.mc.plugin.slimefun4.storage.callback.IAsyncReadCallback;
import com.xzavier0722.mc.plugin.slimefun4.storage.controller.ProfileDataController;
import io.github.thebusybiscuit.slimefun4.api.player.PlayerBackpack;
import io.github.thebusybiscuit.slimefun4.api.player.PlayerProfile;
import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IManager;
import me.ddggdd135.slimeae.core.managers.PinnedSession.Action;
import me.ddggdd135.slimeae.core.managers.PinnedSession.Edit;
import me.ddggdd135.slimeae.libs.gugulib.items.AdvancedCustomItemStack;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.utils.SerializeUtils;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/** 由终端主线程调用。Slimefun 负责异步读取档案和背包，回调仅在主线程操作物品与菜单。 */
public class PinnedManager implements IManager, Listener {
    private static final int DATA_ITEM_SLOT = 0;
    private static final String BACKPACK_NAME = "AEPinnedItemBackpack";
    private final SlimeAEPlugin plugin = SlimeAEPlugin.getInstance();
    private final ProfileDataController controller = Slimefun.getDatabaseManager().getProfileDataController();
    private final NamespacedKey pinnedKey = new NamespacedKey(plugin, "pinned");
    private final Map<UUID, PinnedSession> sessions = new HashMap<>();

    public PinnedManager() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        invalidatePinnedCache(event.getPlayer());
    }

    @EventHandler
    public void onDisable(PluginDisableEvent event) {
        if (event.getPlugin() == plugin) clearPinnedCache();
    }

    public void invalidatePinnedCache(@Nonnull Player player) {
        sessions.remove(player.getUniqueId());
    }

    public void clearPinnedCache() {
        sessions.clear();
    }

    public List<ItemStack> getPinnedItems(@Nonnull Player player) {
        return session(player).visible;
    }

    public void togglePinned(@Nonnull Player player, @Nonnull ItemStack itemStack) {
        edit(player, itemStack, Action.TOGGLE);
    }

    public void addPinned(@Nonnull Player player, @Nonnull ItemStack itemStack) {
        edit(player, itemStack, Action.ADD);
    }

    public void removePinned(@Nonnull Player player, @Nonnull ItemStack itemStack) {
        edit(player, itemStack, Action.REMOVE);
    }

    private void edit(Player player, ItemStack stack, Action action) {
        String id = SerializeUtils.getId(stack.asOne());
        if (id == null || id.equals("VANILLA_AIR")) return;
        PinnedSession state = session(player);
        Edit edit = new Edit(action, id);
        if (state.ready()) {
            applyEdits(player, state, List.of(edit));
        } else if (!state.enqueue(edit)) {
            notifyFailure(player);
        }
    }

    private PinnedSession session(Player player) {
        UUID uuid = player.getUniqueId();
        PinnedSession state = sessions.computeIfAbsent(uuid, ignored -> new PinnedSession());
        if (controller == null || !plugin.isEnabled()) return state;
        Object token = state.begin(System.nanoTime());
        if (token == null) return state;
        new Load(uuid, state, token).start(player);
        return state;
    }

    /** 读取超时和重新登录都使旧请求失效。控制器无异常回调，不能把超时当作空背包。 */
    private final class Load implements IAsyncReadCallback<Set<PlayerBackpack>> {
        private final UUID uuid;
        private final PinnedSession state;
        private final Object token;
        private final BukkitTask timeout;

        Load(UUID uuid, PinnedSession state, Object token) {
            this.uuid = uuid;
            this.state = state;
            this.token = token;
            timeout = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (current()) fail(uuid, state, null);
            }, 200L);
        }

        boolean current() {
            return plugin.isEnabled() && sessions.get(uuid) == state && state.accepts(token);
        }

        void start(Player player) {
            if (controller.getProfileFromCache(player) != null) {
                loadBackpacks();
                return;
            }
            try {
                controller.getProfileAsync(player, new IAsyncReadCallback<>() {
                    @Override public boolean runOnMainThread() { return true; }
                    @Override public void onResult(PlayerProfile profile) {
                        if (current()) loadBackpacks();
                    }
                    @Override public void onResultNotFound() {
                        if (current()) failed(new IllegalStateException("Slimefun profile not found"));
                    }
                });
            } catch (RuntimeException e) {
                failed(e);
            }
        }

        private void loadBackpacks() {
            try {
                controller.getBackpacksAsync(uuid.toString(), this);
            } catch (RuntimeException e) {
                failed(e);
            }
        }

        private void failed(RuntimeException error) {
            timeout.cancel();
            fail(uuid, state, error);
        }

        @Override public boolean runOnMainThread() { return true; }
        @Override public void onResultNotFound() { onResult(Set.of()); }

        @Override public void onResult(Set<PlayerBackpack> result) {
            if (!current()) return;
            timeout.cancel();
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                sessions.remove(uuid);
                return;
            }
            try {
                PlayerBackpack backpack = findBackpack(player, result);
                // 新建背包的写入由 Slimefun 排队，查询结果可能暂时不包含它。
                if (backpack == null && valid(player, state.backpack)) backpack = state.backpack;
                state.backpack = backpack;
                state.visible = readItems(backpack);
            } catch (RuntimeException e) {
                fail(uuid, state, e);
                return;
            }
            List<Edit> pending = state.finish(System.nanoTime(), true);
            if (!pending.isEmpty()) applyEdits(player, state, pending);
        }
    }

    private void fail(UUID uuid, PinnedSession state, @Nullable RuntimeException error) {
        var pending = state.finish(System.nanoTime(), false);
        plugin.getLogger().log(Level.WARNING,
                (error == null ? "Timed out loading" : "Failed to update") + " pinned items for " + uuid, error);
        Player player = Bukkit.getPlayer(uuid);
        if (!pending.isEmpty() && player != null) notifyFailure(player);
    }

    private static void notifyFailure(Player player) {
        player.sendMessage(ColorService.component("&c置顶物品暂时不可用，请稍后重试。"));
    }

    private static List<ItemStack> readItems(@Nullable PlayerBackpack backpack) {
        if (backpack == null) return List.of();
        List<String> lore = backpack.getInventory().getItem(DATA_ITEM_SLOT).getItemMeta().getLore();
        if (lore == null) return List.of();
        List<ItemStack> items = new ArrayList<>();
        for (String id : lore) {
            if (SerializeUtils.string2Object(id) instanceof ItemStack item) items.add(item);
        }
        return List.copyOf(items);
    }

    private void applyEdits(Player player, PinnedSession state, List<Edit> edits) {
        try {
            saveEdits(player, state, edits);
        } catch (RuntimeException e) {
            fail(player.getUniqueId(), state, e);
            notifyFailure(player);
        }
    }

    private void saveEdits(Player player, PinnedSession state, List<Edit> edits) {
        PlayerBackpack backpack = state.backpack;
        if (backpack != null && !valid(player, backpack)) {
            invalidatePinnedCache(player);
            notifyFailure(player);
            return;
        }
        List<String> lore = backpack == null ? null
                : backpack.getInventory().getItem(DATA_ITEM_SLOT).getItemMeta().getLore();
        if (lore == null) lore = new ArrayList<>();
        for (Edit edit : edits) edit.apply(lore);
        if (backpack == null) {
            if (lore.isEmpty()) return;
            backpack = create(player, state);
            if (backpack == null) {
                notifyFailure(player);
                return;
            }
        }
        ItemStack item = backpack.getInventory().getItem(DATA_ITEM_SLOT).clone();
        ItemMeta meta = item.getItemMeta();
        meta.setLore(lore);
        item.setItemMeta(meta);
        backpack.getInventory().setItem(DATA_ITEM_SLOT, item);
        controller.saveBackpackInventory(backpack, DATA_ITEM_SLOT);
        state.visible = readItems(backpack);
    }

    public boolean isPinnedDataItem(@Nonnull ItemStack itemStack, @Nonnull Player player) {
        ItemMeta itemMeta = itemStack.getItemMeta();
        return itemMeta != null && player.getUniqueId().toString().equals(
                itemMeta.getPersistentDataContainer().get(pinnedKey, PersistentDataType.STRING));
    }

    @Nonnull
    public ItemStack markItemAsPinnedDataItem(@Nonnull ItemStack itemStack, @Nonnull Player player) {
        return new AdvancedCustomItemStack(itemStack, itemMeta -> itemMeta.getPersistentDataContainer()
                        .set(pinnedKey, PersistentDataType.STRING, player.getUniqueId().toString()))
                .clone();
    }

    /** 未完成查询时不创建背包，防止将“加载中”误认为没有背包。 */
    @Nullable public PlayerBackpack getOrCreateBookmarkBackpack(@Nonnull Player player) {
        PinnedSession state = session(player);
        return state.ready() ? create(player, state) : null;
    }

    @Nullable public PlayerBackpack createBackpack(@Nonnull Player player) {
        return getOrCreateBookmarkBackpack(player);
    }

    private PlayerBackpack create(Player player, PinnedSession state) {
        if (state.backpack != null) return valid(player, state.backpack) ? state.backpack : null;
        PlayerProfile profile = controller.getProfileFromCache(player);
        if (profile == null) return null;
        PlayerBackpack backpack = controller.createBackpack(player, BACKPACK_NAME, profile.nextBackpackNum(), 9);
        backpack.getInventory().setItem(DATA_ITEM_SLOT, markItemAsPinnedDataItem(new ItemStack(Material.PAPER), player));
        controller.saveBackpackInventory(backpack, DATA_ITEM_SLOT);
        state.backpack = backpack;
        return backpack;
    }

    @Nullable public PlayerBackpack getPinnedBackpack(@Nonnull Player player) {
        PlayerBackpack backpack = session(player).backpack;
        return valid(player, backpack) ? backpack : null;
    }

    @Nullable private PlayerBackpack findBackpack(Player player, Set<PlayerBackpack> backpacks) {
        boolean incomplete = false;
        for (PlayerBackpack backpack : backpacks) {
            if (backpack == null || backpack.isInvalid()) {
                incomplete = true;
            } else if (BACKPACK_NAME.equals(backpack.getName())) {
                if (valid(player, backpack)) return backpack;
                incomplete = true;
            }
        }
        if (incomplete) throw new IllegalStateException("Incomplete or invalid pinned backpack");
        return null;
    }

    private boolean valid(Player player, @Nullable PlayerBackpack backpack) {
        if (backpack == null || backpack.isInvalid() || !BACKPACK_NAME.equals(backpack.getName())) return false;
        ItemStack[] contents = backpack.getInventory().getContents();
        ItemStack data = contents[DATA_ITEM_SLOT];
        if (data == null || !isPinnedDataItem(data, player)) return false;
        for (int i = 0; i < contents.length; i++) {
            if (i != DATA_ITEM_SLOT && contents[i] != null && !contents[i].getType().isAir()) return false;
        }
        return true;
    }
}
