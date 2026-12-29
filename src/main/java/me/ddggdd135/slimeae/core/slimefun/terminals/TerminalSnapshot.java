package me.ddggdd135.slimeae.core.slimefun.terminals;

import java.util.*;
import javax.annotation.Nullable;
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
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** 仅在主线程分帧提取物品元数据。后台收到独立的 TerminalQuery，不持有本对象。 */
final class TerminalSnapshot {
    record Template(ItemKey key, ItemStack stack, CraftingRecipe recipe) {}

    private static final Map<ItemKey, String> NAMES = BoundedCache.create(100_000);

    static void clear() {
        NAMES.clear();
        TerminalSearchIndex.instance().clear();
    }

    private final Mode mode;
    private final int sort;
    private final String filter;
    @Nullable private final Set<String> guideMatches;
    private final TerminalSearchIndex searchIndex;
    private final ItemHashMap<Long> storage;
    private final Iterator<CraftingRecipe> recipes;
    private final Iterator<CraftingRecipe> missing;
    private final Iterator<ItemKey> stock;
    private final boolean fullScan;
    private final Map<ItemKey, Identity> identities = new HashMap<>();
    private final List<Input> inputs = new ArrayList<>();
    final List<Template> templates = new ArrayList<>();

    TerminalSnapshot(
            METerminal terminal,
            NetworkInfo info,
            METerminal.PageKey key,
            Player viewer,
            ItemHashMap<Long> storage,
            @Nullable Set<String> guideMatches) {
        this.storage = storage;
        this.searchIndex = TerminalSearchIndex.instance();
        this.guideMatches = guideMatches;
        mode = terminal.queryMode();
        sort = storage instanceof CreativeItemMap && mode != Mode.PLANNING ? 2 : key.sort();
        filter = key.filter();
        recipes = mode == Mode.STORAGE ? Collections.emptyIterator() : info.getRecipes().iterator();
        missing = mode == Mode.STORAGE ? Collections.emptyIterator() : info.getRecipesWithoutDevice().iterator();

        // 索引已覆盖当前全部 ItemKey 时直接走字符倒排候选集，采集量随命中数而非库存总量缩放；
        // 否则单遍扫描全库补齐索引并完成预筛（仅首次或出现新物品时）。
        boolean searchable = !filter.isEmpty() && mode != Mode.PLANNING && !(storage instanceof CreativeItemMap);
        if (searchable && searchIndex.covers(storage)) {
            stock = searchIndex.candidates(filter, guideMatches).iterator();
            fullScan = false;
        } else {
            stock = mode == Mode.PLANNING ? Collections.emptyIterator() : storage.sourceKeySet().iterator();
            fullScan = searchable;
        }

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
            ItemKey key = stock.next();
            if (fullScan) {
                TerminalSearchIndex.SearchText text = searchIndex.ensureIndexed(key, key.getItemStack());
                if (!TerminalSearchIndex.isCandidate(text, filter, guideMatches)) return true;
            }
            Long amount = storage.getKey(key);
            if (amount == null || amount <= 0) return true;
            Identity id = identities.get(key);
            if (id == null) id = new Identity(-1 - inputs.size(), key.hashCode());
            add(key, key.getItemStack(), null, id, Kind.STOCK, amount, null);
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
            if (!filter.isEmpty()) {
                TerminalSearchIndex.SearchText text = searchIndex.ensureIndexed(key, output);
                if (!TerminalSearchIndex.isCandidate(text, filter, guideMatches)) continue;
            }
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
        TerminalSearchIndex.SearchText text = searchIndex.ensureIndexed(key, stack);
        inputs.add(new Input(index, id, kind, amount,
                new Text(stack.getType().ordinal(), text.material(), name, text.display(), text.sfId()), device));
    }
}
