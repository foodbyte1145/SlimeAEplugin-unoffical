package me.ddggdd135.slimeae.core.items;

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.libraries.dough.items.CustomItemStack;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.libs.gugulib.items.AdvancedCustomItemStack;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;

public class MenuItems {
    public static final SlimefunItemStack EMPTY = new SlimefunItemStack(
            "_AE_MN_EMPTY_", new AdvancedCustomItemStack(Material.LIGHT_GRAY_STAINED_GLASS_PANE, " "));
    public static final SlimefunItemStack SETTING = new SlimefunItemStack(
            "_AE_MN_SETTING_", new AdvancedCustomItemStack(Material.GREEN_STAINED_GLASS_PANE, "<#00ff7f>物品设置槽位"));
    public static final SlimefunItemStack PATTERN = new SlimefunItemStack(
            "_AE_MN_PATTERN_", new AdvancedCustomItemStack(Material.GREEN_STAINED_GLASS_PANE, "<#00ff7f>编码样板槽位"));
    public static final SlimefunItemStack CARD = new SlimefunItemStack(
            "_AE_MN_CARD_", new AdvancedCustomItemStack(Material.GREEN_STAINED_GLASS_PANE, "<#00ff7f>升级卡槽位"));
    public static final SlimefunItemStack STORAGE_CELL = new SlimefunItemStack(
            "_AE_MN_STORAGE_CELL_",
            new AdvancedCustomItemStack(Material.GREEN_STAINED_GLASS_PANE, "<#00ff7f>存储元件槽位"));
    public static final SlimefunItemStack DISTANCE = new SlimefunItemStack(
            "_AE_MN_DISTANCE_",
            new AdvancedCustomItemStack(
                    Material.REDSTONE_TORCH, "<#00ff7f>距离设置", "", "&e用多少数量的物品点击这里 就能将距离设置为多少"));

    public static final SlimefunItemStack PAGE_PREVIOUS_STACK = new SlimefunItemStack(
            "_AE_MN_PAGE_PREVIOUS_STACK_", new AdvancedCustomItemStack(Material.RED_STAINED_GLASS_PANE, "&c上一页"));

    public static final SlimefunItemStack PAGE_NEXT_STACK = new SlimefunItemStack(
            "_AE_MN_PAGE_NEXT_STACK_", new AdvancedCustomItemStack(Material.LIME_STAINED_GLASS_PANE, "&a下一页"));
    public static final SlimefunItemStack INPUT_MODE = new SlimefunItemStack(
            "_AE_MN_INPUT_MODE_",
            new AdvancedCustomItemStack(Material.LIME_STAINED_GLASS_PANE, "&a输入模式", "", "&e左侧存储元件的物品将会输入AE网络"));

    public static final SlimefunItemStack OUTPUT_MODE = new SlimefunItemStack(
            "_AE_MN_OUTPUT_MODE_",
            new AdvancedCustomItemStack(Material.RED_STAINED_GLASS_PANE, "&a输出模式", "", "&eAE网络中的物品将会输出到左侧存储元件"));

    public static final SlimefunItemStack CHANGE_SORT_STACK = new SlimefunItemStack(
            "_AE_MN_CHANGE_SORT_STACK_", new AdvancedCustomItemStack(Material.BLUE_STAINED_GLASS_PANE, "&e更改排序方式"));

    public static final SlimefunItemStack FILTER_STACK = new SlimefunItemStack(
            "_AE_MN_FILTER_STACK_",
            new AdvancedCustomItemStack(Material.NAME_TAG, "&e设置过滤器", "", "&e右键清除过滤器", "&aShift点击将在粘液书中搜索当前物品"));
    public static final SlimefunItemStack PUSH_BACK = new SlimefunItemStack(
            "_AE_MN_PUSH_BACK_", new AdvancedCustomItemStack(Material.BARRIER, "&c&l点击将物品返回ME网络"));
    public static final ItemStack CRAFT_ITEM =
            new CustomItemStack(Material.LIME_STAINED_GLASS_PANE, "&a编码按钮", "", "&7> 单击编码", "&7不消耗材料");
    public static final ItemStack RECIPE_SELECT =
            new AdvancedCustomItemStack(Material.KNOWLEDGE_BOOK, "&a选择配方", "", "&e放入材料后点击", "&e点击搜索可合成的配方", "&7> 单击打开");
    public static final ItemStack VANILLA_CRAFTING_TABLE =
            new AdvancedCustomItemStack(Material.CRAFTING_TABLE, "&e原版工作台", "", "&e支持原版工作台配方", "&7> 单击切换类型");
    public static final ItemStack VANILLA_FURNACE =
            new AdvancedCustomItemStack(Material.FURNACE, "&6原版熔炉", "", "&e支持原版熔炉配方", "&7> 单击切换类型");
    public static final ItemStack VANILLA_BLAST_FURNACE =
            new AdvancedCustomItemStack(Material.BLAST_FURNACE, "&b原版高炉", "", "&e支持原版高炉配方", "&7> 单击切换类型");
    public static final ItemStack VANILLA_SMOKER =
            new AdvancedCustomItemStack(Material.SMOKER, "&e原版烟熏炉", "", "&e支持原版烟熏炉配方", "&7> 单击切换类型");
    public static final ItemStack VANILLA_STONECUTTER = new AdvancedCustomItemStack(
            Material.STONECUTTER, "&7原版切石机", "", "&e支持原版切石机配方", "&a放入材料后自动匹配产物", "&7> 单击切换类型");
    public static final SlimefunItemStack ACCEPT = new SlimefunItemStack(
            "_AE_MN_ACCEPT_", new AdvancedCustomItemStack(Material.LIME_STAINED_GLASS_PANE, "&a&l确认"));
    public static final SlimefunItemStack CANCEL = new SlimefunItemStack(
            "_AE_MN_CANCEL_", new AdvancedCustomItemStack(Material.RED_STAINED_GLASS_PANE, "&c&l取消"));
    public static final SlimefunItemStack ME_SECURITY_TERMINAL_DESCRIPTION = new SlimefunItemStack(
            "_AE_MN_ME_SECURITY_TERMINAL_DESCRIPTION_",
            new AdvancedCustomItemStack(Material.LIME_STAINED_GLASS_PANE, "&a&l将无线终端放在上方以绑定"));
    public static final SlimefunItemStack CRAFTING_OUTPUT_BORDER = new SlimefunItemStack(
            "_AE_MN_CRAFTING_OUTPUT_BORDER_", new AdvancedCustomItemStack(Material.END_CRYSTAL, "&d材料输入槽->","&7材料不消耗","&b<-成品输出槽"));
    public static final SlimefunItemStack REVERSED = new SlimefunItemStack(
            "_AE_MN_REVERSED_", new AdvancedCustomItemStack(Material.LIME_STAINED_GLASS_PANE, "&e反向模式", "", "&e点击切换"));
    public static final SlimefunItemStack FUZZY = new SlimefunItemStack(
            "_AE_MN_FUZZY_", new AdvancedCustomItemStack(Material.LIME_STAINED_GLASS_PANE, "&e模糊模式", "", "&e点击切换"));
    public static final SlimefunItemStack CANNOT_NOW =
            new SlimefunItemStack("_AE_MN_CANNOT_NOW_", new AdvancedCustomItemStack(Material.BARRIER, "&c&l现在不行"));
    public static final SlimefunItemStack JEG_RECIPE_BUTTON = new SlimefunItemStack(
            "_AE_JEG_RECIPE_BUTTON_", new AdvancedCustomItemStack(Material.KNOWLEDGE_BOOK, "&6配方补全", "&7点击打开配方补全界面"));
    public static final SlimefunItemStack JEG_FINDING_BUTTON = new SlimefunItemStack(
            "_AE_JEG_FINDING_BUTTON_",
            new AdvancedCustomItemStack(Material.KNOWLEDGE_BOOK, "&6高级物品查找", "&7点击打开高级物品查找界面"));
    public static final SlimefunItemStack JEG_PATTERN_ENCODE_BUTTON = new SlimefunItemStack(
            "_AE_JEG_PATTERN_ENCODE_BUTTON_",
            new AdvancedCustomItemStack(Material.KNOWLEDGE_BOOK, "&6配方编码", "&7点击打开粘液科技指南", "&7选择物品后自动编码样板"));
    public static final SlimefunItemStack PATTERN_CHECK_BUTTON = new SlimefunItemStack(
            "_AE_MN_PATTERN_CHECK_BUTTON_",
            new AdvancedCustomItemStack(
                    Material.KNOWLEDGE_BOOK,
                    "&b左键检查重复样板",
                    "&e右键检查无效样板",
                    "&7shift+左键取消结果展示"));
    /** 量子 IO 端口：40 槽操作按钮（装填 / 设定数量 / 导出）。 */
    public static final SlimefunItemStack QUANTUM_IO_OPERATE = new SlimefunItemStack(
            "_AE_MN_QUANTUM_IO_OPERATE_",
            new AdvancedCustomItemStack(Material.YELLOW_STAINED_GLASS_PANE, "&6点击操作"));
    /** 量子 IO 端口：49 槽操作指南（lore 由 QuantumIOPort 运行时填充）。 */
    public static final SlimefunItemStack QUANTUM_IO_GUIDE = new SlimefunItemStack(
            "_AE_MN_QUANTUM_IO_GUIDE_",
            new AdvancedCustomItemStack(Material.KNOWLEDGE_BOOK, "&a操作指南"));
    public static final NamespacedKey MENU_ITEM = new NamespacedKey(SlimeAEPlugin.getInstance(), "menu_item");

    /** 生成页码 lore 文本（1 起始），格式对齐 NetworksExpansion NTW_GRID 的翻页按钮。 */
    @Nonnull
    public static String formatPageLabel(int page, int maxPage) {
        return me.ddggdd135.slimeae.utils.PageLabel.format(page, maxPage);
    }

    @Nonnull
    public static ItemStack withPageLabel(@Nonnull ItemStack base, int page, int maxPage) {
        return me.ddggdd135.slimeae.utils.PageLabel.apply(base, page, maxPage);
    }
}
