package me.ddggdd135.slimeae.core.slimefun.terminals;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import java.util.Arrays;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.autocraft.CraftType;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.SlimeAEItems;
import me.ddggdd135.slimeae.core.slimefun.Pattern;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.PatternAutoLoader;
import me.ddggdd135.slimeae.utils.PatternUtils;
import me.ddggdd135.slimeae.utils.RecipeUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** 样板工作台和两种样板终端共用的编码步骤。 */
public final class PatternEncoder {
    private PatternEncoder() {}

    public interface Slots {
        int[] getCraftSlots();

        int[] getCraftOutputSlots();

        int getPatternSlot();

        int getPatternOutputSlot();
    }

    /** 合成按钮先检查输出槽，避免在无法编码时从网络取出空白样板。 */
    @Nullable
    static BlockMenu prepare(Slots slots, Block block) {
        BlockMenu menu = StorageCacheUtils.getMenu(block.getLocation());
        if (menu == null) return null;
        ItemStack output = menu.getItemInSlot(slots.getPatternOutputSlot());
        if (output != null && !output.getType().isAir()) return null;
        return PatternUtils.tryAutoFillBlankPattern(menu, slots.getPatternSlot(), block) ? menu : null;
    }

    static ItemStack[] readGrid(BlockMenu menu, int[] slots) {
        ItemStack[] grid = new ItemStack[slots.length];
        for (int i = 0; i < slots.length; i++) {
            grid[i] = menu.getItemInSlot(slots[i]);
        }
        return grid;
    }

    static ItemStack[] readItems(BlockMenu menu, int[] slots) {
        return Arrays.stream(slots)
                .mapToObj(menu::getItemInSlot)
                .filter(item -> item != null && !item.getType().isAir())
                .toArray(ItemStack[]::new);
    }

    /** 工作台的合成按钮不请求自动载入，流程样板需要手动放入绑定流程分配器的接口。 */
    public static void encodeFromGrid(Slots slots, Block block, @Nullable Player autoLoadFor) {
        BlockMenu menu = prepare(slots, block);
        if (menu == null) return;
        ItemStack blank = menu.getItemInSlot(slots.getPatternSlot());
        CraftType selectedType = CraftTypeSelector.getSelectedCraftType(block);
        ItemStack encoded = SlimeAEItems.ENCODED_PATTERN.clone();
        encodeSlimefun(slots, menu, selectedType.getGridSize(), blank, encoded, autoLoadFor);
    }

    static void encodeSlimefun(
            Slots slots,
            BlockMenu menu,
            CraftType.GridSize size,
            ItemStack blank,
            ItemStack encoded,
            @Nullable Player autoLoadFor) {
        CraftingRecipe recipe;
        if (size == CraftType.GridSize.PROCESS) {
            encoded.setAmount(1);
            ItemStack[] inputs = readItems(menu, slots.getCraftSlots());
            ItemStack[] outputs = readItems(menu, slots.getCraftOutputSlots());
            if (inputs.length == 0 || outputs.length == 0) return;
            blank.subtract();
            recipe = new CraftingRecipe(CraftType.COOKING, inputs, outputs);
        } else {
            recipe = findGridRecipe(slots, menu, size);
            if (recipe == null) return;
            encoded.setAmount(1);
            blank.subtract();
        }
        Pattern.setRecipe(encoded, recipe);
        if (autoLoadFor == null) {
            menu.replaceExistingItem(slots.getPatternOutputSlot(), encoded);
        } else {
            loadOrOutput(slots, menu, autoLoadFor, encoded, recipe);
        }
    }

    @Nullable
    private static CraftingRecipe findGridRecipe(Slots slots, BlockMenu menu, CraftType.GridSize size) {
        if (size == CraftType.GridSize.LARGE_6x6) {
            ItemStack[] outputs = readItems(menu, slots.getCraftOutputSlots());
            if (outputs.length == 0) return null;
            CraftingRecipe recipe = RecipeUtils.getRecipe(outputs[0], RecipeUtils.LARGE_TYPES);
            return recipe != null && recipe.getCraftType().isLarge() ? recipe : null;
        }
        ItemStack[] inputs = readGrid(menu, slots.getCraftSlots());
        ItemStack[] outputs = readGrid(menu, slots.getCraftOutputSlots());
        return ItemUtils.trimItems(outputs).length == 0
                ? RecipeUtils.getRecipe(inputs)
                : RecipeUtils.getRecipe(inputs, outputs);
    }

    /** 终端或 JEG 指南编码时尝试自动载入，网络无空位时保留在输出槽。 */
    static void loadOrOutput(Slots slots, BlockMenu menu, Player player, ItemStack encoded, CraftingRecipe recipe) {
        if (!PatternAutoLoader.load(player, menu.getLocation(), encoded, recipe)) {
            menu.replaceExistingItem(slots.getPatternOutputSlot(), encoded);
        }
    }

    public static void encodeSelected(
            Slots slots, BlockMenu menu, Player player, ItemStack blank, CraftingRecipe recipe) {
        ItemStack encoded = SlimeAEItems.ENCODED_PATTERN.clone();
        encoded.setAmount(1);
        blank.subtract();
        Pattern.setRecipe(encoded, recipe);
        loadOrOutput(slots, menu, player, encoded, recipe);
    }

    static void openSelection(Slots slots, Block block, Player player, boolean shiftClick, Supplier<CraftType> type) {
        BlockMenu menu = StorageCacheUtils.getMenu(block.getLocation());
        if (menu == null) return;
        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
        CraftType selectedType = type.get();
        ItemStack[] inputs = readGrid(menu, slots.getCraftSlots());
        RecipeSelectMenu.open(player, inputs, selectedType, () -> {
            BlockMenu current = StorageCacheUtils.getMenu(block.getLocation());
            if (current != null) current.open(player);
        }, recipe -> applySelection(slots, block, player, shiftClick, info, recipe));
    }

    private static void applySelection(
            Slots slots,
            Block block,
            Player player,
            boolean shiftClick,
            @Nullable NetworkInfo info,
            CraftingRecipe recipe) {
        BlockMenu menu = StorageCacheUtils.getMenu(block.getLocation());
        if (menu == null) return;
        // 选择菜单回调沿用原有顺序，先取料和补充空白样板，再检查输出槽。
        if (shiftClick && info != null) {
            NetworkRecipeFetch.moveRecipeFromNetwork(menu, info.getStorage(), recipe, slots.getCraftSlots(), false);
        }
        if (PatternUtils.tryAutoFillBlankPattern(menu, slots.getPatternSlot(), block)) {
            ItemStack blank = menu.getItemInSlot(slots.getPatternSlot());
            ItemStack output = menu.getItemInSlot(slots.getPatternOutputSlot());
            if (output == null || output.getType().isAir()) {
                encodeSelected(slots, menu, player, blank, recipe);
            }
        }
        menu.open(player);
    }
}
