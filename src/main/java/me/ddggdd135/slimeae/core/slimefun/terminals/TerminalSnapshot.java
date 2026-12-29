package me.ddggdd135.slimeae.core.slimefun.terminals;

import com.balugaq.jeg.implementation.JustEnoughGuide;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.util.*;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.items.CreativeItemMap;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.core.slimefun.terminals.TerminalQuery.*;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.utils.ItemUtils;
import net.guizhanss.minecraft.guizhanlib.gugu.minecraft.helpers.inventory.ItemStackHelper;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** 仅在主线程分帧提取物品元数据。后台收到独立的 TerminalQuery，不持有本对象。 */
final class TerminalSnapshot {
    record Template(ItemKey key, ItemStack stack, CraftingRecipe recipe) {}

    private static final Map<ItemKey, String> NAMES = BoundedCache.create(100_000);
    private static final Map<ItemKey, String> DISPLAY_NAMES = BoundedCache.create(100_000);

    static void clear() {
        NAMES.clear();
        DISPLAY_NAMES.clear();
    }

    private final Mode mode;
    private final int sort;
    private final String filter;
    private final Set<String> guideMatches;
    private final ItemHashMap<Long> storage;
    private final Iterator<CraftingRecipe> recipes;
    private final Iterator<CraftingRecipe> missing;
    private final Iterator<Map.Entry<ItemKey, Long>> stock;
    private final Map<ItemKey, Identity> identities = new HashMap<>();
    private final List<Input> inputs = new ArrayList<>();
    final List<Template> templates = new ArrayList<>();

    TerminalSnapshot(METerminal terminal, NetworkInfo info, METerminal.PageKey key, Player viewer,
                     ItemHashMap<Long> storage) {
        this.storage = storage;
        mode = terminal.queryMode();
        sort = storage instanceof CreativeItemMap && mode != Mode.PLANNING ? 2 : key.sort();
        filter = key.filter();
        if (!filter.isEmpty() && SlimeAEPlugin.getJustEnoughGuideIntegration().isLoaded()) {
            // JEG 查询依赖玩家和 Slimefun 注册表，后台仅比较已解析的 ID。
            guideMatches = new HashSet<>();
            boolean pinyin = JustEnoughGuide.getConfigManager().isPinyinSearch();
            for (SlimefunItem item : terminal.getCachedFilterItems(viewer, filter, pinyin)) {
                guideMatches.add(item.getId());
            }
        } else {
            guideMatches = null;
        }
        recipes = mode == Mode.STORAGE ? Collections.emptyIterator() : info.getRecipes().iterator();
        missing = mode == Mode.STORAGE ? Collections.emptyIterator() : info.getRecipesWithoutDevice().iterator();
        stock = mode == Mode.PLANNING ? Collections.emptyIterator() : storage.keyEntrySet().iterator();
        for (ItemStack pin : key.viewer().pinned()) {
            ItemKey item = new ItemKey(pin);
            int index = inputs.size();
            templates.add(new Template(item, pin, null));
            long amount = storage instanceof CreativeItemMap ? CreativeItemMap.amount : 0;
            inputs.add(new Input(index, identity(item), Kind.PIN, amount, null, null));
        }
    }

    /** 每次前进一个配方或库存项，昂贵的 ItemMeta/NBT 操作也受主线程共享预算限制。 */
    boolean advance() {
        if (recipes.hasNext()) {
            addRecipe(recipes.next(), Kind.RECIPE);
        } else if (missing.hasNext()) {
            addRecipe(missing.next(), Kind.MISSING);
        } else if (stock.hasNext()) {
            var entry = stock.next();
            ItemKey key = entry.getKey();
            // 库存键本身唯一，仅需与置顶和配方对齐，无需再复制整张物品表。
            Identity id = identities.get(key);
            if (id == null) id = new Identity(-1 - inputs.size(), key.hashCode());
            add(key, key.getItemStack(), null, id, Kind.STOCK, entry.getValue(), null);
        } else {
            return false;
        }
        return true;
    }

    TerminalQuery freeze() {
        return new TerminalQuery(mode, sort, filter, guideMatches, inputs);
    }

    private Identity identity(ItemKey item) {
        return identities.computeIfAbsent(item, k -> new Identity(identities.size(), k.hashCode()));
    }

    private void addRecipe(CraftingRecipe recipe, Kind kind) {
        ItemStack[] outputs = recipe.getOutput();
        String device = kind == Kind.MISSING ? recipe.getCraftType().getRequiredDeviceName() : null;
        for (ItemStack output : outputs) {
            if (output == null || output.getType().isAir()) continue;
            ItemKey key = new ItemKey(output);
            boolean planning = mode == Mode.PLANNING;
            add(key, planning ? output : key.getItemStack(), recipe, identity(key), kind,
                    planning ? storage.getOrDefault(key, 0L) : 0L, device);
            if (planning) break;
        }
    }

    private void add(ItemKey key, ItemStack stack, CraftingRecipe recipe, Identity id, Kind kind,
                     long amount, String device) {
        int index = inputs.size();
        templates.add(new Template(key, stack, recipe));
        String name = sort == 1 || sort == 2 ? null
                : NAMES.computeIfAbsent(key, k -> ColorService.stripColor(ItemUtils.getItemName(stack)));
        String type = null;
        String display = null;
        String sfId = null;
        if (!filter.isEmpty()) {
            if (guideMatches == null) {
                type = stack.getType().toString().toLowerCase(Locale.ROOT);
            } else {
                sfId = SlimefunItem.getOptionalByItem(stack).map(SlimefunItem::getId).orElse(null);
            }
            if (guideMatches == null || (sfId == null && stack.getType().isItem())) {
                display = DISPLAY_NAMES.computeIfAbsent(key, k ->
                        ChatColor.stripColor(ItemStackHelper.getDisplayName(stack)).toLowerCase(Locale.ROOT));
            }
        }
        Text text = new Text(stack.getType().ordinal(), type, name, display, sfId);
        inputs.add(new Input(index, id, kind, amount, text, device));
    }
}
