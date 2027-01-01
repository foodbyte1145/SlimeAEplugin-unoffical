package me.ddggdd135.slimeae.core.items;

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.implementation.SlimefunItems;
import me.ddggdd135.slimeae.libs.gugulib.items.AdvancedCustomItemStack;
import me.ddggdd135.slimeae.libs.gugulib.libraries.version.Version;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.abstracts.Card;
import me.ddggdd135.slimeae.api.abstracts.MEObject;
import me.ddggdd135.slimeae.api.power.PowerConfig;
import me.ddggdd135.slimeae.core.recipes.SlimefunAERecipeTypes;
import me.ddggdd135.slimeae.core.slimefun.*;
import me.ddggdd135.slimeae.core.slimefun.assembler.AdvancedLargeMolecularAssembler;
import me.ddggdd135.slimeae.core.slimefun.assembler.AdvancedMolecularAssembler;
import me.ddggdd135.slimeae.core.slimefun.assembler.AdvancedVanillaMolecularAssembler;
import me.ddggdd135.slimeae.core.slimefun.assembler.LargeMolecularAssembler;
import me.ddggdd135.slimeae.core.slimefun.assembler.MolecularAssembler;
import me.ddggdd135.slimeae.core.slimefun.assembler.VanillaMolecularAssembler;
import me.ddggdd135.slimeae.core.slimefun.buses.*;
import me.ddggdd135.slimeae.core.slimefun.cards.*;
import me.ddggdd135.slimeae.core.slimefun.terminals.*;
import me.ddggdd135.slimeae.core.slimefun.tools.*;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.VersionCompat;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

public class SlimeAEItems {
    // INFO
    public static final SlimefunItemStack INFO = new SlimefunItemStack(
            "AE_INFO",
            new AdvancedCustomItemStack(Material.PAPER),
            "&e信息",
            "",
            "&b项目地址：https://github.com/foodbyte1145/SlimeAEplugin-unoffical",
            "&e版本 " + SlimeAEPlugin.getInstance().getPluginVersion());
    public static final SlimefunItemStack TIP = new SlimefunItemStack(
            "AE_TIP",
            new AdvancedCustomItemStack(Material.NOTE_BLOCK),
            "&e提示",
            "",
            "&b可以使用 &l/ae setsound &r&b命令设置下单完成音效！");
    public static final SlimefunItemStack CONTRIBUTOR1 = new SlimefunItemStack(
            "AE_CONTRIBUTOR1",
            "85fffd0a33794006c5bacfc3082e70d59e96153f247ea3f787b559004515a02",
            "&e开发者 &bJWJUN233233");

    public static final SlimefunItemStack CONTRIBUTOR2 = new SlimefunItemStack(
            "AE_CONTRIBUTOR2",
            "2d461f5c7a9bc81c77910980d821d4a550766c7867e112f040794c4fa949b974",
            "&e开发者 &dshixinzia");

    public static final SlimefunItemStack DEBUGGER1 = new SlimefunItemStack(
            "AE_DEBUGGER1", "6e3818350104939ea10e184c25c60193e6d409c431ea92b6af3a91a745112bbc", "&e测试者 &cZombie_2333");

    public static final SlimefunItemStack DEBUGGER2 = new SlimefunItemStack(
            "AE_DEBUGGER2", "73112785f64d814103931505ace00048c087337785550c99a67449c392b39772", "&e测试者 &6balugaq");
     
    public static final SlimefunItemStack DEBUGGER3 = new SlimefunItemStack(
            "AE_DEBUGGER3", "64efb9a18fb8c588ca569b76a2ac3d6524c680fa53de01b735daf5326e8cf9d3", "&d优化 养坤场管理员(ykcgly)");

    public static final SlimefunItemStack DEBUGGER4 = new SlimefunItemStack(
            "AE_DEBUGGER4", "ef300f6373b807d12e7b7dbafdd87db4f5e131a4101124a1417271f4eec28644", "&a测试者 食物字节(foodbyte)");

    public static final SlimefunItemStack DEBUGGER5 = new SlimefunItemStack(
            "AE_DEBUGGER5", "d705af60ebed5dd454fbef2db4b6cd91d43759a0bccb0a46483ed410f1a5da60", "&b测试者 芝士蛋糕(ZhiShicake)");

    public static final SlimefunItemStack DEBUGGER6 = new SlimefunItemStack(
            "AE_DEBUGGER6", "baf574f78dd9e2b53e9234d47ded217bae5b487e5c19f74b111b6b3f6b044e7b", "&e吉祥物 糖然大王(Tang_ran)");

    // CABLE
    public static final SlimefunItemStack ME_GLASS_CABLE = new SlimefunItemStack(
            "ME_GLASS_CABLE",
            new AdvancedCustomItemStack(Material.GLASS, "<#f3d9df>ME玻璃线缆", "", "<#3366ff>用<#3375fd>于<#3383fc>连<#3392fa>接<#33a0f8>A<#33aff6>E<#33bdf5>设<#33ccf3>备"));
    public static final SlimefunItemStack ME_DENSE_CABLE = new SlimefunItemStack(
            "ME_DENSE_CABLE",
            new AdvancedCustomItemStack(
                    SlimefunItems.ENERGY_CONNECTOR, "<#f3d9df>ME致密线缆", "", "&e用于连接AE设备", "&e和ME玻璃线缆相比 仅仅是外观不同"));
    // MACHINE
    public static final SlimefunItemStack ME_CONTROLLER = new SlimefunItemStack(
            "ME_CONTROLLER",
            new AdvancedCustomItemStack(
                    Material.BLACK_STAINED_GLASS, "<#3c4151>ME控制器", "", "&e&lAE网络的核心", "&eAE不允许同一个网络中存在多个控制器"));
    public static final SlimefunItemStack ME_INTERFACE = new SlimefunItemStack(
            "ME_INTERFACE",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_17_R1)
                            ? Material.TARGET
                            : Material.CHISELED_STONE_BRICKS,
                    "<#f3d9df>ME接口",
                    "",
                    "<#3366ff>用<#3371fe>它<#337dfc>来<#3388fb>与<#3393fa>货<#339ff8>运<#33aaf7>网<#33b5f6>络<#33c1f4>交<#33ccf3>互",
                    "<#3366ff>合<#336efe>成<#3377fd>设<#3380fc>备<#3388fb>需<#3390fa>要<#3399f9>放<#33a2f8>在<#33aaf7>它<#33b2f6>旁<#33bbf5>边<#33c4f4>运<#33ccf3>行",
                    "<#3366ff>在<#336bfe>里<#336ffe>面<#3374fd>放<#3379fd>入<#337dfc>样<#3382fc>板<#3386fb> <#338bfb>就<#3390fa>可<#3394fa>以<#3399f9>在<#339ef8>合<#33a2f8>成<#33a7f7>计<#33acf7>划<#33b0f6>终<#33b5f6>端<#33b9f5>中<#33bef5>自<#33c3f4>动<#33c7f4>合<#33ccf3>成"));
    public static final SlimefunItemStack ME_PATTERN_INTERFACE = new SlimefunItemStack(
            "ME_PATTERN_INTERFACE",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_17_R1)
                            ? Material.TARGET
                            : Material.CHISELED_STONE_BRICKS,
                    "<#f3d9df>ME样板接口",
                    "",
                    "<#3366ff>只<#3373fe>能<#3380fc>在<#338cfa>里<#3399f9>面<#33a6f8>放<#33b2f6>入<#33bff4>样<#33ccf3>板"));
    public static final SlimefunItemStack ME_DRIVE = new SlimefunItemStack(
            "ME_DRIVE",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                            ? Material.CHISELED_BOOKSHELF
                            : Material.BOOKSHELF,
                    "&fME驱动器",
                    "",
                    "<#3366ff>用<#3371fe>于<#337dfc>放<#3388fb>置<#3393fa>M<#339ff8>E<#33aaf7>存<#33b5f6>储<#33c1f4>元<#33ccf3>件"));
    public static final SlimefunItemStack ME_CELL_WORKBENCH = new SlimefunItemStack(
            "ME_CELL_WORKBENCH",
            new AdvancedCustomItemStack(
                    Material.CRAFTING_TABLE, "&dME元件工作台", "", "<#3366ff>用<#336cfe>于<#3373fe>修<#3379fd>改<#3380fc>存<#3386fb>储<#338cfa>元<#3393fa>件<#3399f9>的<#339ff8> <#33a6f8>黑<#33acf7>/<#33b2f6>白<#33b9f5> <#33bff4>名<#33c6f4>单<#33ccf3>等"));
    public static final SlimefunItemStack ME_IO_PORT = new SlimefunItemStack(
            "ME_IO_PORT",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                            ? Material.CHISELED_BOOKSHELF
                            : Material.BOOKSHELF,
                    "&fME IO端口",
                    "",
                    "<#3366ff>将<#336cfe>物<#3372fe>品<#3378fd>存<#337efc>储<#3384fb>元<#338afb>件<#3390fa>里<#3396f9>的<#339cf9>物<#33a2f8>品<#33a8f7>输<#33aef7>入<#33b4f6>至<#33baf5>M<#33c0f4>E<#33c6f4>网<#33ccf3>络",
                    "<#3366ff>或<#336cfe>者<#3372fe>将<#3378fd>M<#337efc>E<#3384fb>网<#338afb>络<#3390fa>里<#3396f9>的<#339cf9>物<#33a2f8>品<#33a8f7>输<#33aef7>出<#33b4f6>至<#33baf5>物<#33c0f4>品<#33c6f4>元<#33ccf3>件"));
    public static final SlimefunItemStack QUANTUM_IO_PORT = new SlimefunItemStack(
            "QUANTUM_IO_PORT",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                            ? Material.CHISELED_BOOKSHELF
                            : Material.BOOKSHELF,
                    "&e量子io端口",
                    "",
                    "&d用于将ae元件内物品转移到量子储存中"));
    public static final SlimefunItemStack MOLECULAR_ASSEMBLER = new SlimefunItemStack(
            "MOLECULAR_ASSEMBLER",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_17_R1) ? Material.TINTED_GLASS : Material.GLASS,
                    "&f分子装配室",
                    "",
                    "<#3366ff>在<#336efe>自<#3377fd>动<#3380fc>合<#3388fb>成<#3390fa>中<#3399f9>充<#33a2f8>当<#33aaf7>粘<#33b2f6>液<#33bbf5>合<#33c4f4>成<#33ccf3>台",
                    "<#3366ff>需<#336bfe>要<#336ffe>放<#3374fd>在<#3379fd>M<#337dfc>E<#3382fc>接<#3386fb>口<#338bfb>旁<#3390fa>边<#3394fa> <#3399f9>且<#339ef8>只<#33a2f8>能<#33a7f7>用<#33acf7>于<#33b0f6>A<#33b5f6>E<#33b9f5>的<#33bef5>自<#33c3f4>动<#33c7f4>合<#33ccf3>成",
                    "&e提供&a1&e算力",
                    "&a每个AE网络中 每个合成任务最多只会使用65536个合成设备",
                    "&7单个装配室每tick合成物品数量计算公式：(已装载加速卡的总加速/1.5+1)*提供的算力/4",
                    "&m&7我也不知道为什么要这样算"));
    public static final SlimefunItemStack ADVANCED_MOLECULAR_ASSEMBLER_1 = new SlimefunItemStack(
            "ADVANCED_MOLECULAR_ASSEMBLER_1",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_17_R1) ? Material.TINTED_GLASS : Material.GLASS,
                    "&c高级分子装配室 - Ⅰ",
                    "",
                    "&e提供&a4&e算力",
                    "<#3366ff>放<#3370fe>满<#337afd>加<#3385fb>速<#338ffa>卡<#3399f9>的<#33a3f8>分<#33adf7>子<#33b8f5>装<#33c2f4>配<#33ccf3>室"));
    public static final SlimefunItemStack ADVANCED_MOLECULAR_ASSEMBLER_2 = new SlimefunItemStack(
            "ADVANCED_MOLECULAR_ASSEMBLER_2",
            new AdvancedCustomItemStack(
                    Material.BLUE_STAINED_GLASS,
                    "&c高级分子装配室 - Ⅱ",
                    "",
                    "&e提供&a32&e算力",
                    "<#3366ff>套<#3377fd>娃<#3388fb>分<#3399f9>子<#33aaf7>装<#33bbf5>配<#33ccf3>室"));
    public static final SlimefunItemStack LARGE_MOLECULAR_ASSEMBLER = new SlimefunItemStack(
            "LARGE_MOLECULAR_ASSEMBLER",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_17_R1) ? Material.TINTED_GLASS : Material.GLASS,
                    "&f大型分子装配室",
                    "",
                    "&e提供&a1&e算力",
                    "<#3366ff>合<#337afd>成<#338ffa>大<#33a3f8>型<#33b8f5>配<#33ccf3>方"));
    public static final SlimefunItemStack ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1 = new SlimefunItemStack(
            "ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_17_R1) ? Material.TINTED_GLASS : Material.GLASS,
                    "&c高级大型分子装配室 - Ⅰ",
                    "",
                    "&e提供&a4&e算力",
                    "<#3366ff>放<#336efe>满<#3377fd>加<#3380fc>速<#3388fb>卡<#3390fa>的<#3399f9>大<#33a2f8>型<#33aaf7>分<#33b2f6>子<#33bbf5>装<#33c4f4>配<#33ccf3>室"));
    public static final SlimefunItemStack ADVANCED_LARGE_MOLECULAR_ASSEMBLER_2 = new SlimefunItemStack(
            "ADVANCED_LARGE_MOLECULAR_ASSEMBLER_2",
            new AdvancedCustomItemStack(
                    Material.PURPLE_STAINED_GLASS,
                    "&c高级大型分子装配室 - Ⅱ",
                    "",
                    "&e提供&a32&e算力",
                    "<#3366ff>套<#3373fe>娃<#3380fc>大<#338cfa>型<#3399f9>分<#33a6f8>子<#33b2f6>装<#33bff4>配<#33ccf3>室"));
    public static final SlimefunItemStack COOKING_ALLOCATOR = new SlimefunItemStack(
            "COOKING_ALLOCATOR",
            new AdvancedCustomItemStack(Material.OAK_WOOD, "&f流程分配器", "", "<#3366ff>自<#336dfe>动<#3375fd>合<#337cfc>成<#3383fc>时<#338afb>将<#3392fa>物<#3399f9>品<#33a0f8>放<#33a8f7>于<#33aff6>指<#33b6f6>定<#33bdf5>的<#33c5f4>容<#33ccf3>器"));
    public static final SlimefunItemStack VANILLA_MOLECULAR_ASSEMBLER = new SlimefunItemStack(
            "VANILLA_MOLECULAR_ASSEMBLER",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_17_R1) ? Material.TINTED_GLASS : Material.GLASS,
                    "&f原版分子装配室",
                    "",
                    "&e提供&a1&e算力",
                    "<#3366ff>在<#336efe>自<#3376fd>动<#337efc>合<#3385fb>成<#338dfa>中<#3395f9>充<#339df9>当<#33a5f8>原<#33adf7>版<#33b4f6>合<#33bcf5>成<#33c4f4>设<#33ccf3>备",
                    "<#3366ff>支<#336cfe>持<#3371fe>工<#3377fd>作<#337dfc>台<#3382fc>/<#3388fb>熔<#338efa>炉<#3393fa>/<#3399f9>高<#339ff8>炉<#33a4f8>/<#33aaf7>烟<#33b0f6>熏<#33b5f6>炉<#33bbf5>/<#33c1f4>切<#33c6f4>石<#33ccf3>机"));
    public static final SlimefunItemStack ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1 = new SlimefunItemStack(
            "ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_17_R1) ? Material.TINTED_GLASS : Material.GLASS,
                    "&c高级原版分子装配室 - Ⅰ",
                    "",
                    "&e提供&a4&e算力",
                    "<#3366ff>放<#336efe>满<#3377fd>加<#3380fc>速<#3388fb>卡<#3390fa>的<#3399f9>原<#33a2f8>版<#33aaf7>分<#33b2f6>子<#33bbf5>装<#33c4f4>配<#33ccf3>室"));
    public static final SlimefunItemStack ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_2 = new SlimefunItemStack(
            "ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_2",
            new AdvancedCustomItemStack(
                    Material.GREEN_STAINED_GLASS,
                    "&c高级原版分子装配室 - Ⅱ",
                    "",
                    "&e提供&a32&e算力",
                    "<#3366ff>套<#3373fe>娃<#3380fc>原<#338cfa>版<#3399f9>分<#33a6f8>子<#33b2f6>装<#33bff4>配<#33ccf3>室"));
    public static final SlimefunItemStack CRAFTING_MONITOR = new SlimefunItemStack(
            "ME_CRAFTING_MONITOR",
            new AdvancedCustomItemStack(Material.SEA_LANTERN, "&f合成监视器", "", "<#3366ff>右<#336dfe>键<#3374fd>它<#337afd>就<#3381fc>能<#3388fb>管<#338ffa>理<#3396f9>进<#339cf9>行<#33a3f8>的<#33aaf7>自<#33b1f6>动<#33b8f5>合<#33bef5>成<#33c5f4>任<#33ccf3>务"));
    public static final SlimefunItemStack ENERGY_CELL = new SlimefunItemStack(
            "ME_ENERGY_CELL",
            new AdvancedCustomItemStack(
                    VersionCompat.material("WAXED_OXIDIZED_COPPER_GRATE", "IRON_BLOCK"),
                    "&f能源元件 &7Ⅰ",
                    "",
                    "&7可以储存来自电网的电能供给AE网络使用",
                    "&b最大储电量: 1000",
                    "&7耗电系统已经完成，默认关闭",
                    "&7可以联系腐竹在配置文件中启用！",
                    "&7机器耗电均可由配置文件配置，与作者并无关系"));
    public static final SlimefunItemStack ENERGY_CELL_2 = new SlimefunItemStack(
            "ME_ENERGY_CELL_2",
            new AdvancedCustomItemStack(
                    VersionCompat.material("WAXED_COPPER_GRATE", "GOLD_BLOCK"),
                    "&f能源元件 &7Ⅱ",
                    "",
                    "&7可以储存来自电网的电能供给AE网络使用",
                    "&b最大储电量: 10000"));
    public static final SlimefunItemStack ENERGY_CELL_3 = new SlimefunItemStack(
            "ME_ENERGY_CELL_3",
            new AdvancedCustomItemStack(
                    VersionCompat.material("WAXED_OXIDIZED_CUT_COPPER"),
                    "&f能源元件 &7Ⅲ",
                    "",
                    "&7可以储存来自电网的电能供给AE网络使用",
                    "&b最大储电量: 100000"));
    public static final SlimefunItemStack ENERGY_CELL_4 = new SlimefunItemStack(
            "ME_ENERGY_CELL_4",
            new AdvancedCustomItemStack(
                    VersionCompat.material("WAXED_CUT_COPPER"),
                    "&f能源元件 &7Ⅳ",
                    "",
                    "&7可以储存来自电网的电能供给AE网络使用",
                    "&b最大储电量: 1000000"));
    public static final SlimefunItemStack ENERGY_CELL_5 = new SlimefunItemStack(
            "ME_ENERGY_CELL_5",
            new AdvancedCustomItemStack(
                    VersionCompat.material("WAXED_OXIDIZED_CHISELED_COPPER", "DIAMOND_BLOCK"),
                    "&f能源元件 &7Ⅴ",
                    "",
                    "&7可以储存来自电网的电能供给AE网络使用",
                    "&b最大储电量: 100000000"));
    public static final SlimefunItemStack ENERGY_CELL_6 = new SlimefunItemStack(
            "ME_ENERGY_CELL_6",
            new AdvancedCustomItemStack(
                    VersionCompat.material("WAXED_CHISELED_COPPER","NETHERITE_BLOCK"),
                    "&f能源元件 &7Ⅵ",
                    "",
                    "&7可以储存来自电网的电能供给AE网络使用",
                    "&b最大储电量: 2147483647"));
    public static final SlimefunItemStack INSCRIBER = new SlimefunItemStack(
            "ME_INSCRIBER", new AdvancedCustomItemStack(Material.LODESTONE, "&f压印机", "", "<#3366ff>用<#337afd>于<#338ffa>生<#33a3f8>产<#33b8f5>板<#33ccf3>材"));
    public static final SlimefunItemStack CHARGER = new SlimefunItemStack(
            "ME_CHARGER", new AdvancedCustomItemStack(Material.LECTERN, "&f充能器", "", "<#3366ff>用<#3373fe>于<#3380fc>制<#338cfa>造<#3399f9>赛<#33a6f8>特<#33b2f6>斯<#33bff4>石<#33ccf3>英"));
    public static final SlimefunItemStack ME_UNIT = new SlimefunItemStack(
            "ME_UNIT",
            new AdvancedCustomItemStack(
                    Material.MAGENTA_STAINED_GLASS, "<#ecf245>ME单元", "", "&e其实就是一个大箱子~", "&7可以直接被ae网络访问", "&7并不支持货运&m禁止刷物"));
    public static final SlimefunItemStack ME_IMPORT_BUS = new SlimefunItemStack(
            "ME_IMPORT_BUS",
            new AdvancedCustomItemStack(
                    Material.LIME_STAINED_GLASS,
                    "<#66ff00>&lME输入总线",
                    "",
                    "<#3366ff>抽<#336cfe>取<#3372fe>指<#3378fd>定<#337efc>容<#3384fb>器<#338afb>中<#3390fa>的<#3396f9>物<#339cf9>品<#33a2f8> <#33a8f7>不<#33aef7>支<#33b4f6>持<#33baf5>原<#33c0f4>版<#33c6f4>容<#33ccf3>器"));
    public static final SlimefunItemStack ME_VANILLA_IMPORT_BUS = new SlimefunItemStack(
            "ME_VANILLA_IMPORT_BUS",
            new AdvancedCustomItemStack(
                    Material.LIME_STAINED_GLASS,
                    "<#66ff00>&lME原版输入总线",
                    "",
                    "<#3366ff>抽<#336cfe>取<#3373fe>指<#3379fd>定<#3380fc>容<#3386fb>器<#338cfa>中<#3393fa>的<#3399f9>物<#339ff8>品<#33a6f8> <#33acf7>支<#33b2f6>持<#33b9f5>原<#33bff4>版<#33c6f4>容<#33ccf3>器"));
    public static final SlimefunItemStack ME_ADVANCED_IMPORT_BUS = new SlimefunItemStack(
            "ME_ADVANCED_IMPORT_BUS",
            new AdvancedCustomItemStack(
                            Material.LIME_STAINED_GLASS,
                            "<#66ff00>&lME高级输入总线",
                            "",
                            "<#3366ff>可<#3371fe>选<#337dfc>择<#3388fb>多<#3393fa>方<#339ff8>向<#33aaf7>进<#33b5f6>行<#33c1f4>输<#33ccf3>入",
                            "<#3366ff>抽<#336cfe>取<#3372fe>指<#3378fd>定<#337efc>容<#3384fb>器<#338afb>中<#3390fa>的<#3396f9>物<#339cf9>品<#33a2f8> <#33a8f7>不<#33aef7>支<#33b4f6>持<#33baf5>原<#33c0f4>版<#33c6f4>容<#33ccf3>器")
                    .doGlow());
    public static final SlimefunItemStack ME_ADVANCED_VANILLA_IMPORT_BUS = new SlimefunItemStack(
            "ME_ADVANCED_VANILLA_IMPORT_BUS",
            new AdvancedCustomItemStack(
                            Material.LIME_STAINED_GLASS,
                            "<#66ff00>&lME高级原版输入总线",
                            "",
                            "<#3366ff>可<#3371fe>选<#337dfc>择<#3388fb>多<#3393fa>方<#339ff8>向<#33aaf7>进<#33b5f6>行<#33c1f4>输<#33ccf3>入",
                            "<#3366ff>抽<#336cfe>取<#3373fe>指<#3379fd>定<#3380fc>容<#3386fb>器<#338cfa>中<#3393fa>的<#3399f9>物<#339ff8>品<#33a6f8> <#33acf7>支<#33b2f6>持<#33b9f5>原<#33bff4>版<#33c6f4>容<#33ccf3>器")
                    .doGlow());
    public static final SlimefunItemStack ME_CHAINED_IMPORT_BUS = new SlimefunItemStack(
            "ME_CHAINED_IMPORT_BUS",
            new AdvancedCustomItemStack(
                    Material.LIME_STAINED_GLASS,
                    "<#66ff00>&lME链式输入总线",
                    "",
                    "<#3366ff>工<#3371fe>作<#337dfc>方<#3388fb>向<#3393fa>：<#339ff8>选<#33aaf7>择<#33b5f6>的<#33c1f4>方<#33ccf3>向",
                    "<#3366ff>检<#336dfe>测<#3375fd>范<#337cfc>围<#3383fc>：<#338afb>1<#3392fa>-<#3399f9>6<#33a0f8>4<#33a8f7>格<#33aff6>[<#33b6f6>可<#33bdf5>配<#33c5f4>置<#33ccf3>]",
                    "<#3366ff>抽<#336cfe>取<#3371fe>指<#3377fd>定<#337dfc>容<#3382fc>器<#3388fb>中<#338efa>的<#3393fa>物<#3399f9>品<#339ff8> <#33a4f8>❗<#33aaf7>不<#33b0f6>支<#33b5f6>持<#33bbf5>原<#33c1f4>版<#33c6f4>容<#33ccf3>器",
                    "",
                    "<#ff5555>❗<#ff5b5b> <#ff6262>严<#ff6868>格<#ff6e6e>链<#ff7575>式<#ff7b7b>连<#ff8282>接<#ff8888>：",
                    "<#ff5555>若<#ff5959>路<#ff5e5e>径<#ff6262>中<#ff6666>有<#ff6a6a>阻<#ff6e6e>断<#ff7373>/<#ff7777>非<#ff7b7b>机<#ff8080>器<#ff8484>方<#ff8888>块",
                    "<#ff5555>阻<#ff5a5a>断<#ff5f5f>点<#ff6464>之<#ff6969>后<#ff6e6e>的<#ff7474>容<#ff7979>器<#ff7e7e>将<#ff8383>失<#ff8888>效"));
    public static final SlimefunItemStack ME_EXPORT_BUS = new SlimefunItemStack(
            "ME_EXPORT_BUS",
            new AdvancedCustomItemStack(
                    Material.RED_STAINED_GLASS,
                    "<#b10000>&lME输出总线",
                    "",
                    "<#3366ff>输<#336bfe>出<#3370fe>指<#3375fd>定<#3379fd>的<#337efc>物<#3383fc>品<#3388fb>到<#338dfa>指<#3392fa>定<#3397f9>的<#339bf9>容<#33a0f8>器<#33a5f8>中<#33aaf7> <#33aff6>不<#33b4f6>支<#33b9f5>持<#33bdf5>原<#33c2f4>版<#33c7f4>容<#33ccf3>器"));
    public static final SlimefunItemStack ME_VANILLA_EXPORT_BUS = new SlimefunItemStack(
            "ME_VANILLA_EXPORT_BUS",
            new AdvancedCustomItemStack(
                    Material.RED_STAINED_GLASS,
                    "<#b10000>&lME原版输出总线",
                    "",
                    "<#3366ff>输<#336bfe>出<#3370fe>指<#3375fd>定<#337afd>的<#3380fc>物<#3385fb>品<#338afb>到<#338ffa>指<#3394fa>定<#3399f9>的<#339ef8>容<#33a3f8>器<#33a8f7>中<#33adf7> <#33b2f6>支<#33b8f5>持<#33bdf5>原<#33c2f4>版<#33c7f4>容<#33ccf3>器"));
    public static final SlimefunItemStack ME_ADVANCED_EXPORT_BUS = new SlimefunItemStack(
            "ME_ADVANCED_EXPORT_BUS",
            new AdvancedCustomItemStack(
                            Material.RED_STAINED_GLASS,
                            "<#b10000>&lME高级输出总线",
                            "",
                            "<#3366ff>可<#3371fe>选<#337dfc>择<#3388fb>多<#3393fa>方<#339ff8>向<#33aaf7>进<#33b5f6>行<#33c1f4>输<#33ccf3>出",
                            "<#3366ff>输<#336bfe>出<#3370fe>指<#3375fd>定<#3379fd>的<#337efc>物<#3383fc>品<#3388fb>到<#338dfa>指<#3392fa>定<#3397f9>的<#339bf9>容<#33a0f8>器<#33a5f8>中<#33aaf7> <#33aff6>不<#33b4f6>支<#33b9f5>持<#33bdf5>原<#33c2f4>版<#33c7f4>容<#33ccf3>器")
                    .doGlow());
    public static final SlimefunItemStack ME_ADVANCED_VANILLA_EXPORT_BUS = new SlimefunItemStack(
            "ME_ADVANCED_VANILLA_EXPORT_BUS",
            new AdvancedCustomItemStack(
                            Material.RED_STAINED_GLASS,
                            "<#b10000>&lME高级原版输出总线",
                            "",
                            "<#3366ff>可<#3371fe>选<#337dfc>择<#3388fb>多<#3393fa>方<#339ff8>向<#33aaf7>进<#33b5f6>行<#33c1f4>输<#33ccf3>出",
                            "<#3366ff>输<#336bfe>出<#3370fe>指<#3375fd>定<#337afd>的<#3380fc>物<#3385fb>品<#338afb>到<#338ffa>指<#3394fa>定<#3399f9>的<#339ef8>容<#33a3f8>器<#33a8f7>中<#33adf7> <#33b2f6>支<#33b8f5>持<#33bdf5>原<#33c2f4>版<#33c7f4>容<#33ccf3>器")
                    .doGlow());
    public static final SlimefunItemStack ME_CHAINED_EXPORT_BUS = new SlimefunItemStack(
            "ME_CHAINED_EXPORT_BUS",
            new AdvancedCustomItemStack(
                    Material.RED_STAINED_GLASS,
                    "<#b10000>&lME链式输出总线",
                    "",
                    "<#3366ff>工<#3371fe>作<#337dfc>方<#3388fb>向<#3393fa>：<#339ff8>选<#33aaf7>择<#33b5f6>的<#33c1f4>方<#33ccf3>向",
                    "<#3366ff>检<#336dfe>测<#3375fd>范<#337cfc>围<#3383fc>：<#338afb>1<#3392fa>-<#3399f9>6<#33a0f8>4<#33a8f7>格<#33aff6>[<#33b6f6>可<#33bdf5>配<#33c5f4>置<#33ccf3>]",
                    "<#3366ff>抽<#336cfe>取<#3371fe>指<#3377fd>定<#337dfc>容<#3382fc>器<#3388fb>中<#338efa>的<#3393fa>物<#3399f9>品<#339ff8> <#33a4f8>❗<#33aaf7>不<#33b0f6>支<#33b5f6>持<#33bbf5>原<#33c1f4>版<#33c6f4>容<#33ccf3>器",
                    "",
                    "<#ff5555>❗<#ff5b5b> <#ff6262>严<#ff6868>格<#ff6e6e>链<#ff7575>式<#ff7b7b>连<#ff8282>接<#ff8888>：",
                    "<#ff5555>若<#ff5959>路<#ff5e5e>径<#ff6262>中<#ff6666>有<#ff6a6a>阻<#ff6e6e>断<#ff7373>/<#ff7777>非<#ff7b7b>机<#ff8080>器<#ff8484>方<#ff8888>块",
                    "<#ff5555>阻<#ff5a5a>断<#ff5f5f>点<#ff6464>之<#ff6969>后<#ff6e6e>的<#ff7474>容<#ff7979>器<#ff7e7e>将<#ff8383>失<#ff8888>效"));
    public static final SlimefunItemStack ME_IE_BUS = new SlimefunItemStack(
            "ME_IE_BUS",
            new AdvancedCustomItemStack(
                    Material.YELLOW_STAINED_GLASS,
                    "<#ecf245>&lME输入输出总线",
                    "",
                    "<#3366ff>同<#336afe>时<#336ffe>抽<#3373fd>取<#3378fd>和<#337cfc>输<#3381fc>出<#3385fb>物<#3389fb>品<#338efa>到<#3392fa>指<#3397f9>定<#339bf9>的<#33a0f8>容<#33a4f8>器<#33a9f7>中<#33adf7> <#33b1f6>不<#33b6f6>支<#33baf5>持<#33bff5>原<#33c3f4>版<#33c8f4>容<#33ccf3>器"));
    public static final SlimefunItemStack ME_VANILLA_IE_BUS = new SlimefunItemStack(
            "ME_VANILLA_IE_BUS",
            new AdvancedCustomItemStack(
                    Material.YELLOW_STAINED_GLASS,
                    "<#ecf245>&lME原版输入输出总线",
                    "",
                    "<#3366ff>同<#336bfe>时<#336ffe>抽<#3374fd>取<#3379fd>和<#337dfc>输<#3382fc>出<#3386fb>物<#338bfb>品<#3390fa>到<#3394fa>指<#3399f9>定<#339ef8>的<#33a2f8>容<#33a7f7>器<#33acf7>中<#33b0f6> <#33b5f6>支<#33b9f5>持<#33bef5>原<#33c3f4>版<#33c7f4>容<#33ccf3>器"));
    public static final SlimefunItemStack ME_ADVANCED_IE_BUS = new SlimefunItemStack(
            "ME_ADVANCED_IE_BUS",
            new AdvancedCustomItemStack(
                            Material.YELLOW_STAINED_GLASS,
                            "<#ecf245>&lME高级输入输出总线",
                            "",
                            "<#3366ff>可<#336ffe>选<#3379fd>择<#3382fc>多<#338bfb>方<#3394fa>向<#339ef8>进<#33a7f7>行<#33b0f6>输<#33b9f5>入<#33c3f4>输<#33ccf3>出",
                            "<#3366ff>同<#336afe>时<#336ffe>抽<#3373fd>取<#3378fd>和<#337cfc>输<#3381fc>出<#3385fb>物<#3389fb>品<#338efa>到<#3392fa>指<#3397f9>定<#339bf9>的<#33a0f8>容<#33a4f8>器<#33a9f7>中<#33adf7> <#33b1f6>不<#33b6f6>支<#33baf5>持<#33bff5>原<#33c3f4>版<#33c8f4>容<#33ccf3>器")
                    .doGlow());
    public static final SlimefunItemStack ME_ADVANCED_VANILLA_IE_BUS = new SlimefunItemStack(
            "ME_ADVANCED_VANILLA_IE_BUS",
            new AdvancedCustomItemStack(
                            Material.YELLOW_STAINED_GLASS,
                            "<#ecf245>&lME高级原版输入输出总线",
                            "",
                            "<#3366ff>可<#336ffe>选<#3379fd>择<#3382fc>多<#338bfb>方<#3394fa>向<#339ef8>进<#33a7f7>行<#33b0f6>输<#33b9f5>入<#33c3f4>输<#33ccf3>出",
                            "<#3366ff>同<#336bfe>时<#336ffe>抽<#3374fd>取<#3379fd>和<#337dfc>输<#3382fc>出<#3386fb>物<#338bfb>品<#3390fa>到<#3394fa>指<#3399f9>定<#339ef8>的<#33a2f8>容<#33a7f7>器<#33acf7>中<#33b0f6> <#33b5f6>支<#33b9f5>持<#33bef5>原<#33c3f4>版<#33c7f4>容<#33ccf3>器")
                    .doGlow());
    public static final SlimefunItemStack ME_CHAINED_IE_BUS = new SlimefunItemStack(
            "ME_CHAINED_IE_BUS",
            new AdvancedCustomItemStack(
                    Material.YELLOW_STAINED_GLASS,
                    "<#ecf245>&lME链式输入输出总线",
                    "",
                    "<#3366ff>工<#3371fe>作<#337dfc>方<#3388fb>向<#3393fa>：<#339ff8>选<#33aaf7>择<#33b5f6>的<#33c1f4>方<#33ccf3>向",
                    "<#3366ff>检<#336dfe>测<#3375fd>范<#337cfc>围<#3383fc>：<#338afb>1<#3392fa>-<#3399f9>6<#33a0f8>4<#33a8f7>格<#33aff6>[<#33b6f6>可<#33bdf5>配<#33c5f4>置<#33ccf3>]",
                    "<#3366ff>抽<#336cfe>取<#3371fe>指<#3377fd>定<#337dfc>容<#3382fc>器<#3388fb>中<#338efa>的<#3393fa>物<#3399f9>品<#339ff8> <#33a4f8>❗<#33aaf7>不<#33b0f6>支<#33b5f6>持<#33bbf5>原<#33c1f4>版<#33c6f4>容<#33ccf3>器",
                    "",
                    "<#ff5555>❗<#ff5b5b> <#ff6262>严<#ff6868>格<#ff6e6e>链<#ff7575>式<#ff7b7b>连<#ff8282>接<#ff8888>：",
                    "<#ff5555>若<#ff5959>路<#ff5e5e>径<#ff6262>中<#ff6666>有<#ff6a6a>阻<#ff6e6e>断<#ff7373>/<#ff7777>非<#ff7b7b>机<#ff8080>器<#ff8484>方<#ff8888>块",
                    "<#ff5555>阻<#ff5a5a>断<#ff5f5f>点<#ff6464>之<#ff6969>后<#ff6e6e>的<#ff7474>容<#ff7979>器<#ff7e7e>将<#ff8383>失<#ff8888>效"));
    public static final SlimefunItemStack ME_STORAGE_BUS = new SlimefunItemStack(
            "ME_STORAGE_BUS",
            new AdvancedCustomItemStack(
                    Material.WHITE_STAINED_GLASS,
                    "&f&lME存储总线",
                    "",
                    "<#3366ff>将<#336ffe>方<#3379fd>块<#3382fc>的<#338bfb>存<#3394fa>储<#339ef8>接<#33a7f7>入<#33b0f6>A<#33b9f5>E<#33c3f4>网<#33ccf3>络",
                    "&e支持蓬松桶和无尽存储单元",
                    "&e支持网络量子存储和网络抽屉",
                    "&e不支持原版容器"));
    public static final SlimefunItemStack ME_LEVEL_EMITTER = new SlimefunItemStack(
            "ME_LEVEL_EMITTER",
            new AdvancedCustomItemStack(
                    Material.TARGET, "&f&lME标准发信器", "", "<#3366ff>当<#336afe>A<#336efe>E<#3373fe>网<#3377fd>络<#337bfc>中<#3380fc> <#3384fc>设<#3388fb>定<#338cfa>物<#3390fa>品<#3395fa>大<#3399f9>于<#339df8>设<#33a2f8>定<#33a6f8>的<#33aaf7>数<#33aef6>量<#33b2f6> <#33b7f6>发<#33bbf5>出<#33bff4>红<#33c4f4>石<#33c8f4>信<#33ccf3>号"));
    public static final SlimefunItemStack ME_TERMINAL = new SlimefunItemStack(
            "ME_TERMINAL",
            new AdvancedCustomItemStack(Material.SHROOMLIGHT, "&fME终端", "", "<#3366ff>管<#3371fe>理<#337dfc>A<#3388fb>E<#3393fa>网<#339ff8>络<#33aaf7>中<#33b5f6>的<#33c1f4>物<#33ccf3>品"));
    public static final SlimefunItemStack ME_CRAFTING_TERMINAL = new SlimefunItemStack(
            "ME_CRAFTING_TERMINAL", new AdvancedCustomItemStack(Material.CRAFTING_TABLE, "&fME合成终端"));
    public static final SlimefunItemStack ME_CRAFT_PLANNING_TERMINAL = new SlimefunItemStack(
            "ME_CRAFT_PLANNING_TERMINAL",
            new AdvancedCustomItemStack(Material.SEA_LANTERN, "&fME合成计划终端", "",
                    "&e点击按批次下单", "&eShift 点击按成品数量下单"));
    public static final SlimefunItemStack ME_ALL_IN_ONE_TERMINAL = new SlimefunItemStack(
            "ME_ALL_IN_ONE_TERMINAL",
            new AdvancedCustomItemStack(Material.SEA_LANTERN, "&fME综合终端", "",
                    "&e左键取出物品", "&e右键按批次下单", "&eShift 右键按成品数量下单"));
    public static final SlimefunItemStack ME_PATTERN_TERMINAL = new SlimefunItemStack(
            "ME_PATTERN_TERMINAL",
            new AdvancedCustomItemStack(Material.LOOM, "&fME样板终端", "", "<#3366ff>可<#3375fd>以<#3383fc>制<#3392fa>作<#33a0f8>编<#33aff6>码<#33bdf5>样<#33ccf3>板"));
    public static final SlimefunItemStack ME_VANILLA_PATTERN_TERMINAL = new SlimefunItemStack(
            "ME_VANILLA_PATTERN_TERMINAL",
            new AdvancedCustomItemStack(
                    Material.LOOM,
                    "&fME原版样板终端",
                    "",
                    "<#3366ff>可<#336efe>以<#3377fd>制<#3380fc>作<#3388fb>原<#3390fa>版<#3399f9>配<#33a2f8>方<#33aaf7>的<#33b2f6>编<#33bbf5>码<#33c4f4>样<#33ccf3>板",
                    "<#3366ff>支<#336cfe>持<#3371fe>工<#3377fd>作<#337dfc>台<#3382fc>/<#3388fb>熔<#338efa>炉<#3393fa>/<#3399f9>高<#339ff8>炉<#33a4f8>/<#33aaf7>烟<#33b0f6>熏<#33b5f6>炉<#33bbf5>/<#33c1f4>切<#33c6f4>石<#33ccf3>机"));
    public static final SlimefunItemStack ME_SECURITY_TERMINAL = new SlimefunItemStack(
            "ME_SECURITY_TERMINAL",
            new AdvancedCustomItemStack(Material.ENDER_CHEST, "&fME安全终端", "", "<#3366ff>用<#3375fd>于<#3383fc>连<#3392fa>接<#33a0f8>无<#33aff6>线<#33bdf5>终<#33ccf3>端"));
    public static final SlimefunItemStack ME_PATTERN_MANAGEMENT_TERMINAL = new SlimefunItemStack(
            "ME_PATTERN_MANAGEMENT_TERMINAL",
            new AdvancedCustomItemStack(
                    Material.LOOM,
                    "&fME样板管理终端",
                    "",
                    "<#3366ff>统<#3370fe>一<#337afd>管<#3385fb>理<#338ffa>网<#3399f9>络<#33a3f8>中<#33adf7>所<#33b8f5>有<#33c2f4>样<#33ccf3>板",
                    "<#3366ff>放<#336efe>入<#3377fd>编<#3380fc>码<#3388fb>样<#3390fa>板<#3399f9>自<#33a2f8>动<#33aaf7>分<#33b2f6>发<#33bbf5>到<#33c4f4>接<#33ccf3>口",
                    "<#3366ff>无<#336efe>法<#3376fd>放<#337efc>入<#3385fb>旁<#338dfa>有<#3395f9>流<#339df9>程<#33a5f8>分<#33adf7>配<#33b4f6>器<#33bcf5>的<#33c4f4>接<#33ccf3>口"));
    public static final SlimefunItemStack PROCESS_RECIPE_MANAGEMENT_TERMINAL = new SlimefunItemStack(
            "PROCESS_RECIPE_MANAGEMENT_TERMINAL",
            new AdvancedCustomItemStack(
                    Material.BARREL,
                    "&b流程配方管理器",
                    "",
                    "<#3366ff>统<#336ffe>一<#3379fd>管<#3382fc>理<#338bfb>流<#3394fa>程<#339ef8>配<#33a7f7>方<#33b0f6>样<#33b9f5>板<#33c3f4>接<#33ccf3>口",
                    "<#3366ff>按<#336dfe>机<#3375fd>器<#337cfc>类<#3383fc>型<#338afb>展<#3392fa>示<#3399f9>所<#33a0f8>绑<#33a8f7>定<#33aff6>的<#33b6f6>样<#33bdf5>板<#33c5f4>接<#33ccf3>口"));
    public static final SlimefunItemStack ME_CONVERSATION_MONITOR = new SlimefunItemStack(
            "ME_CONVERSATION_MONITOR",
            new AdvancedCustomItemStack(
                    Material.GLASS,
                    "&eME交换监控器",
                    "",
                    "<#3366ff>可<#336ffe>以<#3379fd>直<#3382fc>接<#338bfb>存<#3394fa>取<#339ef8>其<#33a7f7>显<#33b0f6>示<#33b9f5>的<#33c3f4>物<#33ccf3>品",
                    "<#3366ff>锁<#336cfe>定<#3371fe>设<#3377fd>定<#337dfc>后<#3382fc> <#3388fb>左<#338efa>键<#3393fa>取<#3399f9>出<#339ff8>物<#33a4f8>品<#33aaf7> <#33b0f6>右<#33b5f6>键<#33bbf5>放<#33c1f4>回<#33c6f4>物<#33ccf3>品"));
    public static final SlimefunItemStack ME_CLEANER = new SlimefunItemStack(
            "ME_CLEANER",
            new AdvancedCustomItemStack(Material.OBSERVER, "&fME清除器", "", "<#3366ff>用<#336dfe>于<#3374fd>清<#337afd>除<#3381fc>M<#3388fb>E<#338ffa>存<#3396f9>储<#339cf9>元<#33a3f8>件<#33aaf7>中<#33b1f6>多<#33b8f5>余<#33bef5>的<#33c5f4>物<#33ccf3>品"));
    public static final SlimefunItemStack ME_CRAFTING_TRIGGER = new SlimefunItemStack(
            "ME_CRAFTING_TRIGGER",
            new AdvancedCustomItemStack(
                    Material.CRAFTING_TABLE, "&fME合成触发器", "", "<#3366ff>当<#336cfe>A<#3371fe>E<#3377fd>中<#337dfc>物<#3382fc>品<#3388fb>缺<#338efa>少<#3393fa>时<#3399f9>,<#339ff8> <#33a4f8>下<#33aaf7>发<#33b0f6>自<#33b5f6>动<#33bbf5>合<#33c1f4>成<#33c6f4>任<#33ccf3>务"));
    public static final SlimefunItemStack ENERGY_ACCEPTOR = new SlimefunItemStack(
            "ME_ENERGY_ACCEPTOR",
            new AdvancedCustomItemStack(Material.WHITE_STAINED_GLASS, "&f能源接收器", "", "&c现在它还没用 敬请期待"));
    public static final SlimefunItemStack NETWORKS_EXPANSION_SWITCH = new SlimefunItemStack(
            "NETWORKS_EXPANSION_SWITCH",
            new AdvancedCustomItemStack(Material.MAGENTA_GLAZED_TERRACOTTA, "&a网络交换机", "", "&c用它将AE网络和网络拓展连接"));
    public static final SlimefunItemStack PATTERN_WORKBENCH = new SlimefunItemStack(
            "PATTERN_WORKBENCH",
            new AdvancedCustomItemStack(
                    Material.PRISMARINE_BRICKS, "&e样板工作台", "", "&a在里面放入数量对应的配方所需物品和输出 就可以合成样板", "&a支持超大型配方 不支持原版配方"));
    public static final SlimefunItemStack ME_RESKIN_MACHINE = new SlimefunItemStack(
            "ME_RESKIN_MACHINE",
            new AdvancedCustomItemStack(
                    Material.SMITHING_TABLE,
                    "<#f3d9df>ME材质转换机",
                    "",
                    "<#3366ff>将<#336bfe>S<#3371fe>l<#3376fd>i<#337bfc>m<#3381fc>e<#3386fb>A<#338cfb>E<#3391fa>机<#3396f9>器<#339cf9>的<#33a1f8>外<#33a6f7>观<#33acf7>更<#33b1f6>换<#33b7f6>为<#33bcf5>其<#33c1f4>他<#33c7f4>材<#33ccf3>质",
                    "<#3366ff>支<#3373fe>持<#3380fc>普<#338cfa>通<#3399f9>方<#33a6f8>块<#33b2f6>和<#33bff4>头<#33ccf3>颅"));
    public static final SlimefunItemStack PATTERN_RESET_MACHINE = new SlimefunItemStack(
            "PATTERN_RESET_MACHINE",
            new AdvancedCustomItemStack(
                    Material.GRINDSTONE, "<#f3d9df>样板重置机", "", "<#3366ff>将<#336ffe>任<#3379fd>意<#3382fc>样<#338bfb>板<#3394fa>还<#339ef8>原<#33a7f7>为<#33b0f6>空<#33b9f5>白<#33c3f4>样<#33ccf3>板"));

    // MATERIAL
    public static final SlimefunItemStack CRYSTAL_CERTUS_QUARTZ = new SlimefunItemStack(
            "CRYSTAL_CERTUS_QUARTZ", new AdvancedCustomItemStack(Material.QUARTZ, "<#edf6ff>赛特斯石英水晶"));

    public static final SlimefunItemStack CERTUS_QUARTZ_ORE = new SlimefunItemStack(
            "CERTUS_QUARTZ_ORE", new AdvancedCustomItemStack(Material.NETHER_QUARTZ_ORE, "<#edf6ff>赛特斯石英矿石"));
    public static final SlimefunItemStack CHARGED_CRYSTAL_CERTUS_QUARTZ = new SlimefunItemStack(
            "CHARGED_CRYSTAL_CERTUS_QUARTZ", new AdvancedCustomItemStack(Material.QUARTZ, "<#edf6ff>充能赛特斯石英水晶"));
    public static final SlimefunItemStack CRYSTAL_FLUIX = new SlimefunItemStack(
            "CRYSTAL_FLUIX",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_17_R1)
                            ? Material.AMETHYST_CLUSTER
                            : Material.QUARTZ,
                    "<#c154c1>福鲁伊克斯水晶"));
    public static final SlimefunItemStack CERTUS_QUARTZ_DUST = new SlimefunItemStack(
            "CERTUS_QUARTZ_DUST", new AdvancedCustomItemStack(Material.GLOWSTONE_DUST, "<#edf6ff>赛特斯石英粉"));
    public static final SlimefunItemStack FLUIX_DUST = new SlimefunItemStack(
            "FLUIX_DUST", new AdvancedCustomItemStack(Material.BLAZE_POWDER, "<#c154c1>福鲁伊克斯粉"));
    public static final SlimefunItemStack QUARTZ_DUST =
            new SlimefunItemStack("QUARTZ_DUST", new AdvancedCustomItemStack(Material.SUGAR, "<#ffffff>下界石英粉"));
    public static final SlimefunItemStack SKY_STONE_DUST = new SlimefunItemStack(
            "SKY_STONE_DUST", new AdvancedCustomItemStack(Material.GUNPOWDER, "<#3c4151>陨石粉"));
    public static final SlimefunItemStack FLUIX_PEARL =
            new SlimefunItemStack("FLUIX_PEARL", new AdvancedCustomItemStack(Material.ENDER_EYE, "&d福鲁伊克斯珍珠"));
    public static final SlimefunItemStack PRINTED_SILICON =
            new SlimefunItemStack("PRINTED_SILICON", new AdvancedCustomItemStack(Material.ORANGE_DYE, "<#76d7ea>硅板"));
    public static final SlimefunItemStack PRINTED_LOGIC_CIRCUIT = new SlimefunItemStack(
            "PRINTED_LOGIC_CIRCUIT", new AdvancedCustomItemStack(Material.ORANGE_DYE, "<#76d7ea>逻辑电路板"));
    public static final SlimefunItemStack PRINTED_CALCULATION_CIRCUIT = new SlimefunItemStack(
            "PRINTED_CALCULATION_CIRCUIT", new AdvancedCustomItemStack(Material.LIGHT_BLUE_DYE, "<#76d7ea>运算电路板"));
    public static final SlimefunItemStack PRINTED_ENGINEERING_CIRCUIT = new SlimefunItemStack(
            "PRINTED_ENGINEERING_CIRCUIT", new AdvancedCustomItemStack(Material.BLUE_DYE, "<#76d7ea>工程电路板"));
    public static final SlimefunItemStack LOGIC_PROCESSOR = new SlimefunItemStack(
            "LOGIC_PROCESSOR",
            new AdvancedCustomItemStack(
                            Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                                    ? Material.DUNE_ARMOR_TRIM_SMITHING_TEMPLATE
                                    : Material.SHULKER_SHELL,
                            "<#76d7ea>逻辑处理器")
                    .addFlags(ItemFlag.values()));
    public static final SlimefunItemStack CALCULATION_PROCESSOR = new SlimefunItemStack(
            "CALCULATION_PROCESSOR",
            new AdvancedCustomItemStack(
                            Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                                    ? Material.TIDE_ARMOR_TRIM_SMITHING_TEMPLATE
                                    : Material.SHULKER_SHELL,
                            "<#76d7ea>运算处理器")
                    .addFlags(ItemFlag.values()));
    public static final SlimefunItemStack ENGINEERING_PROCESSOR = new SlimefunItemStack(
            "ENGINEERING_PROCESSOR",
            new AdvancedCustomItemStack(
                            Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                                    ? Material.SILENCE_ARMOR_TRIM_SMITHING_TEMPLATE
                                    : Material.SHULKER_SHELL,
                            "<#76d7ea>工程处理器")
                    .addFlags(ItemFlag.values()));
    public static final SlimefunItemStack PARALLEL_PROCESSOR = new SlimefunItemStack(
            "PARALLEL_PROCESSOR", new AdvancedCustomItemStack(Material.ECHO_SHARD, "<#FFD700>并行处理器"));
    public static final SlimefunItemStack INFINITE_PARALLEL_PROCESSOR = new SlimefunItemStack(
            "INFINITE_PARALLEL_PROCESSOR", new AdvancedCustomItemStack(Material.TROPICAL_FISH, "<#FFD700>无限并行元件"));
    public static final SlimefunItemStack PARALLEL_DRIVER = new SlimefunItemStack(
            "PARALLEL_DRIVER", new AdvancedCustomItemStack(Material.RESPAWN_ANCHOR, "<#FFD700>并行驱动器", "", "&e可以放入并行处理器，用于提高并行处","&e在同一个合成任务中可以同时合成多种前置材料已有的物品","&7例如合成钢锭，有多并行情况下就可以同时合成碳与铁锭。"));
    public static final SlimefunItemStack GENESIS_COMPUTATION_UNIT = new SlimefunItemStack(
            "GENESIS_COMPUTATION_UNIT",
            new AdvancedCustomItemStack(
                    VersionCompat.material("TEST_BLOCK", "BARRIER"),
                    "<#4063b5>创<#4074ab>世<#4085a1>计<#409596>算<#40a68c>单<#40b782>元",
                    "",
                    "<#4063b5>为<#406bb0>网<#4072ac>络<#407aa7>提<#4082a2>供<#40899e>无<#409199>穷<#409895>无<#40a090>尽<#40a88b>的<#40af87>算<#40b782>力"));
    public static final SlimefunItemStack WIRELESS_RECEIVER =
            new SlimefunItemStack("WIRELESS_RECEIVER", new AdvancedCustomItemStack(Material.REDSTONE_TORCH, "&d无线接收器"));
    public static final SlimefunItemStack ME_STORAGE_HOUSING = new SlimefunItemStack(
            "ME_STORAGE_HOUSING",
            new AdvancedCustomItemStack(
                            Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                                    ? Material.SENTRY_ARMOR_TRIM_SMITHING_TEMPLATE
                                    : Material.SHULKER_SHELL,
                            "<#3c4151>ME存储外壳")
                    .addFlags(ItemFlag.values()));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_1K = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_1K", new AdvancedCustomItemStack(Material.SLIME_BALL, "<#3366ff>1k-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_4K = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_4K", new AdvancedCustomItemStack(Material.FIREWORK_STAR, "<#3388fb>4k-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_16K = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_16K", new AdvancedCustomItemStack(Material.FIRE_CHARGE, "<#33aaf7>16k-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_64K = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_64K",
            new AdvancedCustomItemStack(Material.POPPED_CHORUS_FRUIT, "<#33ccf3>64k-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_256K = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_256K", new AdvancedCustomItemStack(Material.GRAY_DYE, "<#33aaf7>256k-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_1M = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_1M", new AdvancedCustomItemStack(Material.ENDER_PEARL, "<#3388fb>1m-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_4M = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_4M", new AdvancedCustomItemStack(Material.ENDER_EYE, "<#3366ff>4m-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_16M = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_16M", new AdvancedCustomItemStack(Material.GUNPOWDER, "<#3388fb>16m-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_64M = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_64M", new AdvancedCustomItemStack(Material.BLAZE_POWDER, "<#3366ff>64m-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_256M = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_256M",
            new AdvancedCustomItemStack(Material.NETHER_STAR, "<#33aaf7>256m-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_1G = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_1G", new AdvancedCustomItemStack(Material.FIRE_CHARGE, "<#33aaf7>1g-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_4G = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_4G",
            new AdvancedCustomItemStack(Material.POPPED_CHORUS_FRUIT, "<#33ccf3>4g-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_16G = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_16G", new AdvancedCustomItemStack(Material.GRAY_DYE, "<#33aaf7>16g-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_64G = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_64G", new AdvancedCustomItemStack(Material.ENDER_PEARL, "<#3388fb>64g-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_256G = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_256G", new AdvancedCustomItemStack(Material.ENDER_EYE, "<#3366ff>256g-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_1T = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_1T", new AdvancedCustomItemStack(Material.GUNPOWDER, "<#3388fb>1t-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_4T = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_4T", new AdvancedCustomItemStack(Material.BLAZE_POWDER, "<#3366ff>4t-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_16T = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_16T", new AdvancedCustomItemStack(Material.NETHER_STAR, "<#33aaf7>16t-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_64T = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_64T", new AdvancedCustomItemStack(Material.NETHER_STAR, "<#33aaf7>64t-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_256T = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_256T",
            new AdvancedCustomItemStack(Material.NETHER_STAR, "<#33aaf7>256t-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_1P = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_1P", new AdvancedCustomItemStack(Material.NETHER_STAR, "<#33aaf7>1p-ME存储组件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_COMPONENT_INFINITY = new SlimefunItemStack(
            "ME_ITEM_STORAGE_COMPONENT_INFINITY",
            new AdvancedCustomItemStack(Material.NETHERITE_BLOCK, "&c无&6尽&eME&a存&9储&c组&6件"));

    // CELL
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_1K = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_1K", new AdvancedCustomItemStack(Material.MUSIC_DISC_13, "<#3366ff>1k-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_4K = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_4K", new AdvancedCustomItemStack(Material.MUSIC_DISC_CAT, "<#3388fb>4k-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_16K = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_16K", new AdvancedCustomItemStack(Material.MUSIC_DISC_BLOCKS, "<#33aaf7>16k-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_64K = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_64K", new AdvancedCustomItemStack(Material.MUSIC_DISC_CHIRP, "<#33ccf3>64k-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_256K = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_256K", new AdvancedCustomItemStack(Material.MUSIC_DISC_FAR, "<#33aaf7>256k-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_1M = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_1M", new AdvancedCustomItemStack(Material.MUSIC_DISC_MALL, "<#3388fb>1m-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_4M = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_4M", new AdvancedCustomItemStack(Material.MUSIC_DISC_RELIC, "<#3366ff>4m-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_16M = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_16M",
            new AdvancedCustomItemStack(Material.MUSIC_DISC_OTHERSIDE, "<#3388fb>16m-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_64M = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_64M", new AdvancedCustomItemStack(Material.MUSIC_DISC_13, "<#3366ff>64m-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_256M = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_256M",
            new AdvancedCustomItemStack(Material.MUSIC_DISC_PIGSTEP, "<#33aaf7>256m-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_1G = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_1G", new AdvancedCustomItemStack(Material.MUSIC_DISC_BLOCKS, "<#33aaf7>1g-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_4G = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_4G", new AdvancedCustomItemStack(Material.MUSIC_DISC_CHIRP, "<#33ccf3>4g-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_16G = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_16G", new AdvancedCustomItemStack(Material.MUSIC_DISC_FAR, "<#33aaf7>16g-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_64G = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_64G", new AdvancedCustomItemStack(Material.MUSIC_DISC_MALL, "<#3388fb>64g-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_256G = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_256G",
            new AdvancedCustomItemStack(Material.MUSIC_DISC_RELIC, "<#3366ff>256g-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_1T = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_1T",
            new AdvancedCustomItemStack(Material.MUSIC_DISC_OTHERSIDE, "<#3388fb>1t-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_4T = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_4T",
            new AdvancedCustomItemStack(Material.MUSIC_DISC_OTHERSIDE, "<#3366ff>4t-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_16T = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_16T",
            new AdvancedCustomItemStack(Material.MUSIC_DISC_PIGSTEP, "<#33aaf7>16t-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_64T = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_64T",
            new AdvancedCustomItemStack(Material.MUSIC_DISC_PIGSTEP, "<#33aaf7>64t-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_256T = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_256T",
            new AdvancedCustomItemStack(Material.MUSIC_DISC_PIGSTEP, "<#33aaf7>256t-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_1P = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_1P", new AdvancedCustomItemStack(Material.MUSIC_DISC_PIGSTEP, "<#33aaf7>1p-ME存储元件"));
    public static final SlimefunItemStack ME_ITEM_STORAGE_CELL_INFINITY = new SlimefunItemStack(
            "ME_ITEM_STORAGE_CELL_INFINITY",
            new AdvancedCustomItemStack(Material.MUSIC_DISC_5, "&c无&6尽&eME&a存&9储&c元&6件"));
    public static final SlimefunItemStack ME_CREATIVE_ITEM_STORAGE_CELL = new SlimefunItemStack(
            "ME_CREATIVE_ITEM_STORAGE_CELL",
            new AdvancedCustomItemStack(
                    Material.MUSIC_DISC_PIGSTEP, "<#3366ff>创<#337afd>造<#338ffa>存<#33a3f8>储<#33b8f5>元<#33ccf3>件", "", "&c&l可以从中拿取任意物品"));
    public static final SlimefunItemStack FORMATION_CORE =
            new SlimefunItemStack("FORMATION_CORE", new AdvancedCustomItemStack(Material.GOLD_NUGGET, "<#33ccf3>成型核心"));
    public static final SlimefunItemStack ANNIHILATION_CORE = new SlimefunItemStack(
            "ANNIHILATION_CORE", new AdvancedCustomItemStack(Material.IRON_NUGGET, "<#33ccf3>破坏核心"));
    // CARD
    public static final SlimefunItemStack BASIC_CARD = new SlimefunItemStack(
            "BASIC_CARD",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                            ? Material.MINER_POTTERY_SHERD
                            : Material.PAPER,
                    "<#33ccf3>基础卡"));
    public static final SlimefunItemStack ADVANCED_CARD = new SlimefunItemStack(
            "ADVANCED_CARD",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                            ? Material.BLADE_POTTERY_SHERD
                            : Material.PAPER,
                    "<#33ccf3>高级卡"));
    public static final SlimefunItemStack ACCELERATION_CARD = new SlimefunItemStack(
            "ACCELERATION_CARD",
            new AdvancedCustomItemStack(
                            Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                                    ? Material.SHAPER_ARMOR_TRIM_SMITHING_TEMPLATE
                                    : Material.SHULKER_SHELL,
                            "<#33ccf3>加速卡", "&e速度+1")
                    .addFlags(ItemFlag.values()));
    public static final SlimefunItemStack ADVANCED_ACCELERATION_CARD = new SlimefunItemStack(
            "ADVANCED_ACCELERATION_CARD",
            new AdvancedCustomItemStack(
                            Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                                    ? Material.SPIRE_ARMOR_TRIM_SMITHING_TEMPLATE
                                    : Material.SHULKER_SHELL,
                            "<#33aaf7>高级加速卡", "&e速度+9")
                    .addFlags(ItemFlag.values()));
    public static final SlimefunItemStack ULTIMATE_ACCELERATION_CARD = new SlimefunItemStack(
            "ULTIMATE_ACCELERATION_CARD",
            new AdvancedCustomItemStack(
                            Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                                    ? Material.VEX_ARMOR_TRIM_SMITHING_TEMPLATE
                                    : Material.SHULKER_SHELL,
                            "<#3388fb>终极加速卡", "&e速度+18")
                    .addFlags(ItemFlag.values()));
    public static final SlimefunItemStack CRAFTING_CARD = new SlimefunItemStack(
            "CRAFTING_CARD",
            new AdvancedCustomItemStack(
                            Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                                    ? Material.DUNE_ARMOR_TRIM_SMITHING_TEMPLATE
                                    : Material.SHULKER_SHELL,
                            "<#33ccf3>合成卡")
                    .addFlags(ItemFlag.values()));
    public static final SlimefunItemStack REDSTONE_CARD = new SlimefunItemStack(
            "REDSTONE_CARD",
            new AdvancedCustomItemStack(
                            Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
                                    ? Material.RIB_ARMOR_TRIM_SMITHING_TEMPLATE
                                    : Material.SHULKER_SHELL,
                            "&c红石卡")
                    .addFlags(ItemFlag.values()));
    //    public static final SlimefunItemStack CAPACITY_CARD = new SlimefunItemStack(
    //            "CAPACITY_CARD",
    //            new AdvancedCustomItemStack(
    //                    Version.getCurrent().isEqualOrHigher(Version.v1_20_R1)
    //                            ? Material.WAYFINDER_ARMOR_TRIM_SMITHING_TEMPLATE
    //                            : Material.SHULKER_SHELL,
    //                    "{#33ccf3}容量卡"));

    public static final SlimefunItemStack QUARTZ_GLASS =
            new SlimefunItemStack("QUARTZ_GLASS", new AdvancedCustomItemStack(Material.GLASS, "<#33ccf3>石英玻璃"));
    public static final SlimefunItemStack BLANK_PATTERN = new SlimefunItemStack(
            "BLANK_PATTERN",
            new AdvancedCustomItemStack(
                    Material.PAPER, "<#33ccf3>空白样板", "", "<#3366ff>在<#336bfe>M<#336ffe>E<#3374fd>样<#3379fd>板<#337dfc>终<#3382fc>端<#3386fb>中<#338bfb>用<#3390fa>它<#3394fa>制<#3399f9>造<#339ef8>编<#33a2f8>码<#33a7f7>样<#33acf7>板<#33b0f6> <#33b5f6>用<#33b9f5>于<#33bef5>自<#33c3f4>动<#33c7f4>合<#33ccf3>成"));
    public static final SlimefunItemStack ENCODED_PATTERN = new SlimefunItemStack(
            "ENCODED_PATTERN",
            new AdvancedCustomItemStack(
                    Version.getCurrent().isEqualOrHigher(Version.v1_20_R1) ? Material.PRISMARINE_SHARD : Material.PAPER,
                    "<#33ccf3>编码样板"));

    // TOOLS
    public static final SlimefunItemStack MEMORY_CARD = new SlimefunItemStack(
            "MEMORY_CARD",
            new AdvancedCustomItemStack(Material.PAPER, "&e内存卡", "", "&e复制ME设备的设置", "", "&eShift右键 复制设置", "&e右键 应用设置"));
    public static final SlimefunItemStack CARD_REPLICATOR = new SlimefunItemStack(
            "CARD_REPLICATOR",
            new AdvancedCustomItemStack(
                    Material.PAPER, "&e升级卡复制器", "", "&e复制ME设备的升级卡设置", "", "&eShift右键 复制设置", "&e右键 应用设置"));
    public static final SlimefunItemStack CARD_INSERTER = new SlimefunItemStack(
            "CARD_INSERTER",
            new AdvancedCustomItemStack(Material.DISPENSER, "&e塞卡器", "", "&e自动/手动为AE内机器插入升级卡", "&e支持从AE网络读取卡"));
    public static final SlimefunItemStack WIRELESS_TERMINAL = new SlimefunItemStack(
            "WIRELESS_TERMINAL",
            new AdvancedCustomItemStack(Material.ITEM_FRAME, "<#76d7ea>无线终端", "", "&e便捷的访问AE网络", "&e需要使用ME安全终端进行绑定"));
    public static final SlimefunItemStack CERTUS_QUARTZ_WRENCH = new SlimefunItemStack(
            "CERTUS_QUARTZ_WRENCH",
            new AdvancedCustomItemStack(Material.DIAMOND_HOE, "<#edf6ff>赛特斯石英扳手", "", "&e右键可将大部分AE设备拆卸为掉落物形式"));
    public static final SlimefunItemStack QUARTZ_WRENCH = new SlimefunItemStack(
            "QUARTZ_WRENCH",
            new AdvancedCustomItemStack(Material.IRON_HOE, "&f下界石英扳手", "", "&e手持扳手右键可将大部分AE设备拆卸为掉落物形式"));
    public static final SlimefunItemStack NETWORK_TOOL = new SlimefunItemStack(
            "NETWORK_TOOL",
            new AdvancedCustomItemStack(
                    Material.NETHERITE_HOE,
                    "<#c154c1>网络工具",
                    "",
                    "&e右键可查看整个AE网络的各个网络元件",
                    "&eShift右键可将大部分AE设备拆卸为掉落物形式"));
    public static final SlimefunItemStack AE_TERMINAL_TOPPER = new SlimefunItemStack(
            "AE_TERMINAL_TOPPER",
            new AdvancedCustomItemStack(Material.ENDER_EYE, "&e置顶器", "", "&2&l用于在终端中置顶物品", "&6用法: 在终端中拿起此物品，在显示物品上点击"));
    public static final SlimefunItemStack ENTROPY_MANIPULATOR = new SlimefunItemStack(
            "ENTROPY_MANIPULATOR",
            new AdvancedCustomItemStack(
                    Material.IRON_HOE,
                    "&6熵变机械臂",
                    "",
                    "<#3366ff>充<#336ffe>满<#3379fd>电<#3382fc>可<#338bfb>处<#3394fa>理<#339ef8>1<#33a7f7>2<#33b0f6>5<#33b9f5>个<#33c3f4>方<#33ccf3>块",
                    "",
                    "&a右键 &7- <#3366ff>产<#337afd>生<#338ffa>高<#33a3f8>温<#33b8f5>效<#33ccf3>应",
                    "&aShift+右键 &7- <#3366ff>产<#337afd>生<#338ffa>低<#33a3f8>温<#33b8f5>效<#33ccf3>应",
                    "&c攻击命中 &7- <#3366ff>点<#3366ff>燃<#3366ff>目<#3366ff>标<#3366ff>生<#3366ff>物",
                    "",
                    "&c&o&8\u21E8 &e\u26A1 &70 / 200000 J"));

    public static final SlimefunItemStack CHARGED_STAFF = new SlimefunItemStack(
            "CHARGED_STAFF",
            new AdvancedCustomItemStack(
                    Material.BLAZE_ROD,
                    "<#33ccf3>&l充能法杖",
                    "",
                    "<#3366ff>⚡<#336cfe> <#3371fe>储<#3377fd>能<#337dfc>容<#3382fc>量<#3388fb>:<#338efa> <#3393fa>8<#3399f9>0<#339ff8>0<#33a4f8>0<#33aaf7>J",
                    "<#33aaf7>❖<#33a7f8> <#33a4f8>单<#33a1f9>次<#339efa>消<#339bfb>耗<#3397fb>:<#3394fc> <#3391fd>3<#338efe>0<#338bfe>0<#3388ff>J",
                    "",
                    "<#ffd700>⚔<#ffcf00> <#ffc600>攻<#ffbe00>击<#ffb600>属<#ffad00>性<#ffa500>:",
                    "&8➥ <#ff6b6b>3.5❤ &7真实伤害 &8(无视防御)",
                    "&8➥ <#4ecdc4>10格穿透射线",
                    "&8➥ <#a855f7>击退",
                    "",
                    "<#00cec9>✦<#02c2cd> <#03b5d2>使<#04a9d6>用<#069dda>方<#0890df>式<#0984e3>:",
                    "&8➥ <#dfe6e9>右键发射能量束",
                    "&8➥ <#fd79a8>命中生成粒子",
                    "&8➥ <#ff7675>电力消耗提示",
                    "",
                    "&c&o&8\u21E8 &e\u26A1 &70 / 8000 J"));

    /** 量子端口配方需要交换机。未启用拓展时，JVM 无需解析这两个设备的外部类。 */
    private static final class NetworksItems {
        static void register(SlimeAEPlugin plugin) {
            new NetworksExpansionSwitch(
                            SlimeAEItemGroups.MACHINE,
                            NETWORKS_EXPANSION_SWITCH,
                            RecipeType.ENHANCED_CRAFTING_TABLE,
                            new ItemStack[] {
                                new ItemStack(Material.IRON_INGOT),
                                new ItemStack(Material.GLASS),
                                new ItemStack(Material.IRON_INGOT),
                                ME_INTERFACE,
                                io.github.sefiraat.networks.slimefun.NetworkSlimefunItems.NETWORK_CONTROLLER.getItem(),
                                ME_INTERFACE,
                                new ItemStack(Material.IRON_INGOT),
                                new ItemStack(Material.GLASS),
                                new ItemStack(Material.IRON_INGOT)
                            })
                    .register(plugin);
            new QuantumIOPort(
                            SlimeAEItemGroups.MACHINE,
                            QUANTUM_IO_PORT,
                            RecipeType.ENHANCED_CRAFTING_TABLE,
                            new ItemStack[] {
                                null,
                                null,
                                null,
                                ME_DRIVE,
                                NETWORKS_EXPANSION_SWITCH,
                                io.github.sefiraat.networks.slimefun.NetworksSlimefunItemStacks.NETWORK_MONITOR,
                                null,
                                null,
                                null
                            })
                    .register(plugin);
        }
    }

    public static void onSetup(SlimeAEPlugin plugin) {
        // 必须在 register 之前追加耗电 lore：Slimefun 注册时会 lock 原型 SlimefunItemStack，
        // 之后再调用 setItemMeta 会抛 WrongItemStackException 导致插件启动失败。
        PowerConfig.appendLore(ME_CONTROLLER);
        PowerConfig.appendLore(MOLECULAR_ASSEMBLER);
        PowerConfig.appendLore(ADVANCED_MOLECULAR_ASSEMBLER_1);
        PowerConfig.appendLore(ADVANCED_MOLECULAR_ASSEMBLER_2);
        PowerConfig.appendLore(LARGE_MOLECULAR_ASSEMBLER);
        PowerConfig.appendLore(ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1);
        PowerConfig.appendLore(ADVANCED_LARGE_MOLECULAR_ASSEMBLER_2);
        PowerConfig.appendLore(VANILLA_MOLECULAR_ASSEMBLER);
        PowerConfig.appendLore(ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1);
        PowerConfig.appendLore(ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_2);

        // Infos
        new SlimefunItem(SlimeAEItemGroups.INFO, INFO, RecipeType.NULL, new ItemStack[0]).register(plugin);
        new SlimefunItem(SlimeAEItemGroups.INFO, TIP, RecipeType.NULL, new ItemStack[0]).register(plugin);
        new SlimefunItem(SlimeAEItemGroups.INFO, CONTRIBUTOR1, RecipeType.NULL, new ItemStack[0]).register(plugin);
        new SlimefunItem(SlimeAEItemGroups.INFO, CONTRIBUTOR2, RecipeType.NULL, new ItemStack[0]).register(plugin);
        new SlimefunItem(SlimeAEItemGroups.INFO, DEBUGGER1, RecipeType.NULL, new ItemStack[0]).register(plugin);
        new SlimefunItem(SlimeAEItemGroups.INFO, DEBUGGER2, RecipeType.NULL, new ItemStack[0]).register(plugin);
        new SlimefunItem(
            SlimeAEItemGroups.INFO,
            DEBUGGER3,
            RecipeType.ENHANCED_CRAFTING_TABLE,
            new ItemStack[] {
                new ItemStack(Material.FEATHER), new ItemStack(Material.FEATHER), new ItemStack(Material.FEATHER),
                new ItemStack(Material.FEATHER), new ItemStack(Material.EGG), new ItemStack(Material.FEATHER),
                new ItemStack(Material.FEATHER), new ItemStack(Material.FEATHER), new ItemStack(Material.FEATHER),
            })
            .register(plugin);
        new SlimefunItem(
            SlimeAEItemGroups.INFO,
            DEBUGGER4,
            RecipeType.ENHANCED_CRAFTING_TABLE,
            new ItemStack[] {
                new ItemStack(Material.PINK_WOOL), new ItemStack(Material.PINK_WOOL), new ItemStack(Material.PINK_WOOL),
                new ItemStack(Material.PINK_WOOL), new ItemStack(Material.GOLDEN_APPLE), new ItemStack(Material.PINK_WOOL),
                new ItemStack(Material.PINK_WOOL), new ItemStack(Material.PINK_WOOL), new ItemStack(Material.PINK_WOOL),
            })
            .register(plugin);
        new SlimefunItem(
            SlimeAEItemGroups.INFO,
            DEBUGGER5,
            RecipeType.ENHANCED_CRAFTING_TABLE,
            new ItemStack[] {
                new ItemStack(Material.SWEET_BERRIES), new ItemStack(Material.SWEET_BERRIES), new ItemStack(Material.SWEET_BERRIES),
                new ItemStack(Material.SWEET_BERRIES), new ItemStack(Material.CAKE), new ItemStack(Material.SWEET_BERRIES),
                new ItemStack(Material.SWEET_BERRIES), new ItemStack(Material.SWEET_BERRIES), new ItemStack(Material.SWEET_BERRIES),
            })
            .register(plugin);
        new SlimefunItem(
            SlimeAEItemGroups.INFO,
            DEBUGGER6,
            RecipeType.ENHANCED_CRAFTING_TABLE,
            new ItemStack[] {
                new ItemStack(Material.MELON_SLICE), new ItemStack(Material.MELON_SLICE), new ItemStack(Material.MELON_SLICE),
                new ItemStack(Material.MELON_SLICE), new ItemStack(Material.SUGAR), new ItemStack(Material.MELON_SLICE),
                new ItemStack(Material.MELON_SLICE), new ItemStack(Material.MELON_SLICE), new ItemStack(Material.MELON_SLICE),
            })
            .register(plugin);
        
        // Cables

        ItemUtils.setRecipeOutput(
                        new MEObject(
                                SlimeAEItemGroups.CABLE,
                                ME_GLASS_CABLE,
                                RecipeType.ENHANCED_CRAFTING_TABLE,
                                new ItemStack[] {new ItemStack(Material.GLASS), CRYSTAL_FLUIX, CRYSTAL_FLUIX}),
                        new AdvancedCustomItemStack(ME_GLASS_CABLE, 4))
                .register(plugin);
        ItemUtils.setRecipeOutput(
                        new MEObject(
                                SlimeAEItemGroups.CABLE,
                                ME_DENSE_CABLE,
                                RecipeType.ENHANCED_CRAFTING_TABLE,
                                new ItemStack[] {SlimefunItems.ENERGY_CONNECTOR, CRYSTAL_CERTUS_QUARTZ, CRYSTAL_FLUIX}),
                        new AdvancedCustomItemStack(ME_DENSE_CABLE, 4))
                .register(plugin);
        // Machines

        new MEController(SlimeAEItemGroups.MACHINE, ME_CONTROLLER, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    SKY_STONE_DUST, CRYSTAL_FLUIX, SKY_STONE_DUST,
                    CRYSTAL_FLUIX, ENGINEERING_PROCESSOR, CRYSTAL_FLUIX,
                    SKY_STONE_DUST, CRYSTAL_FLUIX, SKY_STONE_DUST
                })
                .register(plugin);
        
        new MEInterface(SlimeAEItemGroups.MACHINE, ME_INTERFACE, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    new ItemStack(Material.IRON_INGOT),
                    new ItemStack(Material.GLASS),
                    new ItemStack(Material.IRON_INGOT),
                    ANNIHILATION_CORE,
                    null,
                    FORMATION_CORE,
                    new ItemStack(Material.IRON_INGOT),
                    new ItemStack(Material.GLASS),
                    new ItemStack(Material.IRON_INGOT)
                })
                .register(plugin);
        new MEPatternInterface(
                        SlimeAEItemGroups.MACHINE,
                        ME_PATTERN_INTERFACE,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.GLASS),
                            new ItemStack(Material.IRON_INGOT),
                            ANNIHILATION_CORE,
                            ME_INTERFACE,
                            FORMATION_CORE,
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.GLASS),
                            new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new MEDrive(SlimeAEItemGroups.MACHINE, ME_DRIVE, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    new ItemStack(Material.IRON_INGOT),
                    ENGINEERING_PROCESSOR,
                    new ItemStack(Material.IRON_INGOT),
                    ME_GLASS_CABLE,
                    null,
                    ME_GLASS_CABLE,
                    new ItemStack(Material.IRON_INGOT),
                    ENGINEERING_PROCESSOR,
                    new ItemStack(Material.IRON_INGOT)
                })
                .register(plugin);
        new MECellWorkbench(
                        SlimeAEItemGroups.MACHINE,
                        ME_CELL_WORKBENCH,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.WHITE_WOOL),
                            LOGIC_PROCESSOR,
                            new ItemStack(Material.WHITE_WOOL),
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.CHEST),
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new MEIOPort(SlimeAEItemGroups.MACHINE, ME_IO_PORT, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    new ItemStack(Material.GLASS),
                    new ItemStack(Material.GLASS),
                    new ItemStack(Material.GLASS),
                    ME_DRIVE,
                    ME_GLASS_CABLE,
                    ME_DRIVE,
                    new ItemStack(Material.IRON_INGOT),
                    LOGIC_PROCESSOR,
                    new ItemStack(Material.IRON_INGOT)
                })
                .register(plugin);
        new MolecularAssembler(
                        SlimeAEItemGroups.MACHINE,
                        MOLECULAR_ASSEMBLER,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.GLASS),
                            new ItemStack(Material.IRON_INGOT),
                            ANNIHILATION_CORE,
                            new ItemStack(Material.CRAFTING_TABLE),
                            FORMATION_CORE,
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.GLASS),
                            new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        PARALLEL_PROCESSOR,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ME_ITEM_STORAGE_CELL_256M,
                            ENGINEERING_PROCESSOR,
                            ME_ITEM_STORAGE_CELL_256M,
                            ENGINEERING_PROCESSOR,
                            CRYSTAL_CERTUS_QUARTZ,
                            ENGINEERING_PROCESSOR,
                            ME_ITEM_STORAGE_CELL_256M,
                            ENGINEERING_PROCESSOR,
                            ME_ITEM_STORAGE_CELL_256M
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        INFINITE_PARALLEL_PROCESSOR,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            PARALLEL_PROCESSOR,
                            null,
                            PARALLEL_PROCESSOR,
                            null,
                            ME_ITEM_STORAGE_COMPONENT_INFINITY,
                            null,
                            PARALLEL_PROCESSOR,
                            null,
                            PARALLEL_PROCESSOR
                        })
                .register(plugin);
        new ParallelDriver(
                        SlimeAEItemGroups.ADVANCED_MACHINE,
                        PARALLEL_DRIVER,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.IRON_INGOT),
                            ENGINEERING_PROCESSOR,
                            new ItemStack(Material.IRON_INGOT),
                            PARALLEL_PROCESSOR,
                            ME_ITEM_STORAGE_CELL_256M,
                            PARALLEL_PROCESSOR,
                            new ItemStack(Material.IRON_INGOT),
                            ENGINEERING_PROCESSOR,
                            new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new AdvancedMolecularAssembler(
                        SlimeAEItemGroups.MACHINE,
                        ADVANCED_MOLECULAR_ASSEMBLER_1,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            MOLECULAR_ASSEMBLER,
                            ME_PATTERN_INTERFACE,
                            ACCELERATION_CARD,
                            ACCELERATION_CARD,
                            ACCELERATION_CARD
                        },
                        4)
                .register(plugin);
        new AdvancedMolecularAssembler(
                        SlimeAEItemGroups.MACHINE,
                        ADVANCED_MOLECULAR_ASSEMBLER_2,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ADVANCED_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_MOLECULAR_ASSEMBLER_1,
                            ME_PATTERN_INTERFACE,
                            ADVANCED_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_MOLECULAR_ASSEMBLER_1
                        },
                        32)
                .register(plugin);
        new LargeMolecularAssembler(
                        SlimeAEItemGroups.MACHINE,
                        LARGE_MOLECULAR_ASSEMBLER,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.IRON_INGOT),
                            ANNIHILATION_CORE,
                            new ItemStack(Material.IRON_INGOT),
                            MOLECULAR_ASSEMBLER,
                            MOLECULAR_ASSEMBLER,
                            MOLECULAR_ASSEMBLER,
                            new ItemStack(Material.IRON_INGOT),
                            FORMATION_CORE,
                            new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new AdvancedLargeMolecularAssembler(
                        SlimeAEItemGroups.MACHINE,
                        ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            LARGE_MOLECULAR_ASSEMBLER,
                            ME_PATTERN_INTERFACE,
                            ACCELERATION_CARD,
                            ACCELERATION_CARD,
                            ACCELERATION_CARD
                        },
                        4)
                .register(plugin);
        new AdvancedLargeMolecularAssembler(
                        SlimeAEItemGroups.MACHINE,
                        ADVANCED_LARGE_MOLECULAR_ASSEMBLER_2,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1,
                            ME_PATTERN_INTERFACE,
                            ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_LARGE_MOLECULAR_ASSEMBLER_1
                        },
                        32)
                .register(plugin);
        new CookingAllocator(
                        SlimeAEItemGroups.MACHINE,
                        COOKING_ALLOCATOR,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.GLASS),
                            new ItemStack(Material.IRON_INGOT),
                            ANNIHILATION_CORE,
                            ME_IE_BUS,
                            FORMATION_CORE,
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.GLASS),
                            new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new VanillaMolecularAssembler(
                        SlimeAEItemGroups.MACHINE,
                        VANILLA_MOLECULAR_ASSEMBLER,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.GLASS),
                            new ItemStack(Material.IRON_INGOT),
                            ANNIHILATION_CORE,
                            MOLECULAR_ASSEMBLER,
                            FORMATION_CORE,
                            new ItemStack(Material.IRON_INGOT),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new AdvancedVanillaMolecularAssembler(
                        SlimeAEItemGroups.MACHINE,
                        ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            VANILLA_MOLECULAR_ASSEMBLER,
                            ME_PATTERN_INTERFACE,
                            ACCELERATION_CARD,
                            ACCELERATION_CARD,
                            ACCELERATION_CARD
                        },
                        4)
                .register(plugin);
        new AdvancedVanillaMolecularAssembler(
                        SlimeAEItemGroups.MACHINE,
                        ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_2,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1,
                            ME_PATTERN_INTERFACE,
                            ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1,
                            ADVANCED_VANILLA_MOLECULAR_ASSEMBLER_1
                        },
                        32)
                .register(plugin);
        new EnergyCell(
                        SlimeAEItemGroups.MACHINE,
                        ENERGY_CELL,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            CRYSTAL_CERTUS_QUARTZ, FLUIX_DUST, CRYSTAL_CERTUS_QUARTZ,
                            FLUIX_DUST, new ItemStack(Material.GLASS), FLUIX_DUST,
                            CRYSTAL_CERTUS_QUARTZ, FLUIX_DUST, CRYSTAL_CERTUS_QUARTZ
                        },
                        me.ddggdd135.slimeae.core.slimefun.EnergyCell.CAPACITY_TIERS[0])
                .register(plugin);
        new EnergyCell(
                        SlimeAEItemGroups.MACHINE,
                        ENERGY_CELL_2,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        energyCellRecipe(ENERGY_CELL, SlimefunItems.MEDIUM_CAPACITOR),
                        me.ddggdd135.slimeae.core.slimefun.EnergyCell.CAPACITY_TIERS[1])
                .register(plugin);
        new EnergyCell(
                        SlimeAEItemGroups.MACHINE,
                        ENERGY_CELL_3,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        energyCellRecipe(ENERGY_CELL_2, SlimefunItems.BIG_CAPACITOR),
                        me.ddggdd135.slimeae.core.slimefun.EnergyCell.CAPACITY_TIERS[2])
                .register(plugin);
        new EnergyCell(
                        SlimeAEItemGroups.MACHINE,
                        ENERGY_CELL_4,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        energyCellRecipe(ENERGY_CELL_3, SlimefunItems.LARGE_CAPACITOR),
                        me.ddggdd135.slimeae.core.slimefun.EnergyCell.CAPACITY_TIERS[3])
                .register(plugin);
        new EnergyCell(
                        SlimeAEItemGroups.MACHINE,
                        ENERGY_CELL_5,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        energyCellRecipe(ENERGY_CELL_4, SlimefunItems.CARBONADO_EDGED_CAPACITOR),
                        me.ddggdd135.slimeae.core.slimefun.EnergyCell.CAPACITY_TIERS[4])
                .register(plugin);
        new EnergyCell(
                        SlimeAEItemGroups.MACHINE,
                        ENERGY_CELL_6,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        energyCellRecipe(ENERGY_CELL_5, SlimefunItems.ENERGIZED_CAPACITOR),
                        me.ddggdd135.slimeae.core.slimefun.EnergyCell.CAPACITY_TIERS[5])
                .register(plugin);
        new Inscriber(SlimeAEItemGroups.MACHINE, INSCRIBER, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    new ItemStack(Material.IRON_INGOT),
                    new ItemStack(Material.STICKY_PISTON),
                    new ItemStack(Material.IRON_INGOT),
                    CRYSTAL_FLUIX,
                    null,
                    new ItemStack(Material.IRON_INGOT),
                    new ItemStack(Material.IRON_INGOT),
                    new ItemStack(Material.STICKY_PISTON),
                    new ItemStack(Material.IRON_INGOT)
                })
                .register(plugin);
        new Charger(SlimeAEItemGroups.MACHINE, CHARGER, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    new ItemStack(Material.IRON_INGOT), SlimefunItems.FERROSILICON, new ItemStack(Material.IRON_INGOT),
                    new ItemStack(Material.IRON_INGOT), null, null,
                    new ItemStack(Material.IRON_INGOT), SlimefunItems.FERROSILICON, new ItemStack(Material.IRON_INGOT)
                })
                .register(plugin);
        new MEUnit(SlimeAEItemGroups.MACHINE, ME_UNIT, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    null, null, null,
                    new ItemStack(Material.CHEST), QUARTZ_GLASS, new ItemStack(Material.CHEST),
                    null, null, null
                })
                .register(plugin);
        new MEImportBus(SlimeAEItemGroups.MACHINE, ME_IMPORT_BUS, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    null,
                    ANNIHILATION_CORE,
                    null,
                    new ItemStack(Material.IRON_INGOT),
                    new ItemStack(Material.STICKY_PISTON),
                    new ItemStack(Material.IRON_INGOT)
                })
                .register(plugin);
        new MEVanillaImportBus(
                        SlimeAEItemGroups.MACHINE,
                        ME_VANILLA_IMPORT_BUS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            null,
                            new ItemStack(Material.HOPPER),
                            null,
                            new ItemStack(Material.IRON_INGOT),
                            ME_IMPORT_BUS,
                            new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new MEAdvancedImportBus(
                        SlimeAEItemGroups.ADVANCED_MACHINE,
                        ME_ADVANCED_IMPORT_BUS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ME_IMPORT_BUS,
                            ANNIHILATION_CORE,
                            ME_IMPORT_BUS,
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.STICKY_PISTON),
                            new ItemStack(Material.IRON_INGOT),
                            ME_IMPORT_BUS,
                            ANNIHILATION_CORE,
                            ME_IMPORT_BUS,
                        })
                .register(plugin);
        new MEAdvancedVanillaImportBus(
                        SlimeAEItemGroups.ADVANCED_MACHINE,
                        ME_ADVANCED_VANILLA_IMPORT_BUS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            null,
                            new ItemStack(Material.HOPPER),
                            null,
                            new ItemStack(Material.IRON_INGOT),
                            ME_ADVANCED_IMPORT_BUS,
                            new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new MEChainedImportBus(
                        SlimeAEItemGroups.ADVANCED_MACHINE,
                        ME_CHAINED_IMPORT_BUS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ME_IMPORT_BUS, LOGIC_PROCESSOR, ME_IMPORT_BUS,
                            ME_IMPORT_BUS, ME_INTERFACE, ME_IMPORT_BUS,
                            ME_IMPORT_BUS, LOGIC_PROCESSOR, ME_IMPORT_BUS
                        })
                .register(plugin);
        new MEExportBus(SlimeAEItemGroups.MACHINE, ME_EXPORT_BUS, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    new ItemStack(Material.IRON_INGOT),
                    FORMATION_CORE,
                    new ItemStack(Material.IRON_INGOT),
                    null,
                    new ItemStack(Material.STICKY_PISTON)
                })
                .register(plugin);
        new MEVanillaExportBus(
                        SlimeAEItemGroups.MACHINE,
                        ME_VANILLA_EXPORT_BUS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            null,
                            null,
                            null,
                            new ItemStack(Material.IRON_INGOT),
                            ME_EXPORT_BUS,
                            new ItemStack(Material.IRON_INGOT),
                            null,
                            new ItemStack(Material.HOPPER),
                            null
                        })
                .register(plugin);
        new MEAdvancedExportBus(
                        SlimeAEItemGroups.ADVANCED_MACHINE,
                        ME_ADVANCED_EXPORT_BUS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.IRON_INGOT),
                            FORMATION_CORE,
                            new ItemStack(Material.IRON_INGOT),
                            ME_EXPORT_BUS,
                            new ItemStack(Material.STICKY_PISTON),
                            ME_EXPORT_BUS,
                            ME_EXPORT_BUS,
                            FORMATION_CORE,
                            ME_EXPORT_BUS,
                        })
                .register(plugin);
        new MEAdvancedVanillaExportBus(
                        SlimeAEItemGroups.ADVANCED_MACHINE,
                        ME_ADVANCED_VANILLA_EXPORT_BUS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            null,
                            null,
                            null,
                            new ItemStack(Material.IRON_INGOT),
                            ME_ADVANCED_EXPORT_BUS,
                            new ItemStack(Material.IRON_INGOT),
                            null,
                            new ItemStack(Material.HOPPER),
                        })
                .register(plugin);
        new MEChainedExportBus(
                        SlimeAEItemGroups.ADVANCED_MACHINE,
                        ME_CHAINED_EXPORT_BUS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ME_EXPORT_BUS, LOGIC_PROCESSOR, ME_EXPORT_BUS,
                            ME_EXPORT_BUS, ME_INTERFACE, ME_EXPORT_BUS,
                            ME_EXPORT_BUS, LOGIC_PROCESSOR, ME_EXPORT_BUS
                        })
                .register(plugin);
        new MEIEBus(SlimeAEItemGroups.MACHINE, ME_IE_BUS, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    ME_IMPORT_BUS, LOGIC_PROCESSOR, ME_EXPORT_BUS
                })
                .register(plugin);
        new MEVanillaIEBus(
                        SlimeAEItemGroups.MACHINE,
                        ME_VANILLA_IE_BUS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_VANILLA_IMPORT_BUS, LOGIC_PROCESSOR, ME_VANILLA_EXPORT_BUS})
                .register(plugin);
        new MEAdvancedIEBus(
                        SlimeAEItemGroups.ADVANCED_MACHINE,
                        ME_ADVANCED_IE_BUS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ME_ADVANCED_IMPORT_BUS, LOGIC_PROCESSOR, ME_ADVANCED_EXPORT_BUS,
                            ME_ADVANCED_IMPORT_BUS, ME_IE_BUS, ME_ADVANCED_EXPORT_BUS,
                            ME_ADVANCED_IMPORT_BUS, LOGIC_PROCESSOR, ME_ADVANCED_EXPORT_BUS
                        })
                .register(plugin);
        new MEAdvancedVanillaIEBus(
                        SlimeAEItemGroups.ADVANCED_MACHINE,
                        ME_ADVANCED_VANILLA_IE_BUS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ME_ADVANCED_VANILLA_IMPORT_BUS, LOGIC_PROCESSOR, ME_ADVANCED_VANILLA_EXPORT_BUS,
                            ME_ADVANCED_VANILLA_IMPORT_BUS, ME_VANILLA_IE_BUS, ME_ADVANCED_VANILLA_EXPORT_BUS,
                            ME_ADVANCED_VANILLA_IMPORT_BUS, LOGIC_PROCESSOR, ME_ADVANCED_VANILLA_EXPORT_BUS
                        })
                .register(plugin);
        new MEChainedIEBus(
                        SlimeAEItemGroups.ADVANCED_MACHINE,
                        ME_CHAINED_IE_BUS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ME_IE_BUS, LOGIC_PROCESSOR, ME_IE_BUS,
                            ME_IE_BUS, ME_INTERFACE, ME_IE_BUS,
                            ME_IE_BUS, LOGIC_PROCESSOR, ME_IE_BUS
                        })
                .register(plugin);
        new MEStorageBus(
                        SlimeAEItemGroups.MACHINE, ME_STORAGE_BUS, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                            ME_INTERFACE, new ItemStack(Material.STICKY_PISTON), new ItemStack(Material.PISTON)
                        })
                .register(plugin);
        new MELevelEmitter(
                        SlimeAEItemGroups.MACHINE,
                        ME_LEVEL_EMITTER,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_INTERFACE, REDSTONE_CARD, CALCULATION_PROCESSOR})
                .register(plugin);
        new METerminal(SlimeAEItemGroups.MACHINE, ME_TERMINAL, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    QUARTZ_GLASS, FORMATION_CORE, ANNIHILATION_CORE, LOGIC_PROCESSOR
                })
                .register(plugin);
        new MECraftingTerminal(
                        SlimeAEItemGroups.MACHINE,
                        ME_CRAFTING_TERMINAL,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_TERMINAL, new ItemStack(Material.CRAFTING_TABLE), CALCULATION_PROCESSOR})
                .register(plugin);
        new MECraftPlanningTerminal(
                        SlimeAEItemGroups.MACHINE,
                        ME_CRAFT_PLANNING_TERMINAL,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_CRAFTING_TERMINAL, BLANK_PATTERN, CALCULATION_PROCESSOR})
                .register(plugin);
        new MEAllInOneTerminal(
                        SlimeAEItemGroups.MACHINE,
                        ME_ALL_IN_ONE_TERMINAL,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_CRAFT_PLANNING_TERMINAL, ME_TERMINAL, ENGINEERING_PROCESSOR})
                .register(plugin);
        new MEPatternTerminal(
                        SlimeAEItemGroups.MACHINE,
                        ME_PATTERN_TERMINAL,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_CRAFTING_TERMINAL, ENGINEERING_PROCESSOR})
                .register(plugin);
        new MEVanillaPatternTerminal(
                        SlimeAEItemGroups.MACHINE,
                        ME_VANILLA_PATTERN_TERMINAL,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_PATTERN_TERMINAL, CALCULATION_PROCESSOR})
                .register(plugin);
        new MEPatternManagementTerminal(
                        SlimeAEItemGroups.MACHINE,
                        ME_PATTERN_MANAGEMENT_TERMINAL,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_PATTERN_TERMINAL, ME_INTERFACE, ENGINEERING_PROCESSOR})
                .register(plugin);
        new ProcessRecipeManagementTerminal(
                        SlimeAEItemGroups.MACHINE,
                        PROCESS_RECIPE_MANAGEMENT_TERMINAL,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ME_PATTERN_INTERFACE, COOKING_ALLOCATOR, ME_PATTERN_INTERFACE,
                            COOKING_ALLOCATOR, ME_PATTERN_MANAGEMENT_TERMINAL, COOKING_ALLOCATOR,
                            ME_PATTERN_INTERFACE, COOKING_ALLOCATOR, ME_PATTERN_INTERFACE
                        })
                .register(plugin);
        new MESecurityTerminal(
                        SlimeAEItemGroups.MACHINE,
                        ME_SECURITY_TERMINAL,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.IRON_INGOT),
                            ME_DRIVE,
                            new ItemStack(Material.IRON_INGOT),
                            ME_GLASS_CABLE,
                            ME_ITEM_STORAGE_COMPONENT_16K,
                            ME_GLASS_CABLE,
                            new ItemStack(Material.IRON_INGOT),
                            ENGINEERING_PROCESSOR,
                            new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new MEConversionMonitor(
                        SlimeAEItemGroups.MACHINE,
                        ME_CONVERSATION_MONITOR,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {FORMATION_CORE, ME_TERMINAL, ANNIHILATION_CORE})
                .register(plugin);
        new MECleaner(SlimeAEItemGroups.MACHINE, ME_CLEANER, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    null,
                    ME_INTERFACE,
                    null,
                    new ItemStack(Material.IRON_INGOT),
                    SlimefunItems.PORTABLE_DUSTBIN,
                    new ItemStack(Material.IRON_INGOT),
                    null,
                    LOGIC_PROCESSOR,
                })
                .register(plugin);
        new MECraftingTrigger(
                        SlimeAEItemGroups.MACHINE,
                        ME_CRAFTING_TRIGGER,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.CRAFTING_TABLE),
                            ME_INTERFACE,
                            new ItemStack(Material.CRAFTING_TABLE),
                            new ItemStack(Material.IRON_INGOT),
                            ME_CRAFT_PLANNING_TERMINAL,
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.CRAFTING_TABLE),
                            LOGIC_PROCESSOR,
                            new ItemStack(Material.CRAFTING_TABLE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MACHINE,
                        ENERGY_ACCEPTOR,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.IRON_INGOT), new ItemStack(Material.GLASS),
                                    new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.GLASS), CRYSTAL_FLUIX, new ItemStack(Material.GLASS),
                            new ItemStack(Material.IRON_INGOT), new ItemStack(Material.GLASS),
                                    new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new CraftingMonitor(
                        SlimeAEItemGroups.MACHINE,
                        CRAFTING_MONITOR,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            null,
                            null,
                            null,
                            new ItemStack(Material.REDSTONE_TORCH),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.LAPIS_LAZULI)
                        })
                .register(plugin);
        if (SlimeAEPlugin.getNetworksExpansionIntegration().isLoaded()) {
            NetworksItems.register(plugin);
        }
        new PatternWorkbench(
                        SlimeAEItemGroups.MACHINE,
                        PATTERN_WORKBENCH,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_PATTERN_TERMINAL, ENGINEERING_PROCESSOR, new ItemStack(Material.CHEST)})
                .register(plugin);
        new MaterialReskinMachine(
                        SlimeAEItemGroups.MACHINE,
                        ME_RESKIN_MACHINE,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            QUARTZ_GLASS,
                            null,
                            QUARTZ_GLASS,
                            FORMATION_CORE,
                            new ItemStack(Material.SMITHING_TABLE),
                            ANNIHILATION_CORE,
                            QUARTZ_GLASS,
                            ENGINEERING_PROCESSOR,
                            QUARTZ_GLASS
                        })
                .register(plugin);
        new PatternResetMachine(
                        SlimeAEItemGroups.MACHINE,
                        PATTERN_RESET_MACHINE,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            QUARTZ_GLASS,
                            null,
                            QUARTZ_GLASS,
                            ANNIHILATION_CORE,
                            new ItemStack(Material.GRINDSTONE),
                            FORMATION_CORE,
                            QUARTZ_GLASS,
                            CALCULATION_PROCESSOR,
                            QUARTZ_GLASS
                        })
                .register(plugin);
        // Materials

        SlimefunItem crystal_certus_quartz = new SlimefunItem(
                SlimeAEItemGroups.MATERIAL,
                CRYSTAL_CERTUS_QUARTZ,
                SlimefunAERecipeTypes.BLOCK_DESTROY,
                new ItemStack[] {null, null, null, null, CERTUS_QUARTZ_ORE});
        crystal_certus_quartz.setRecipeOutput(CRYSTAL_CERTUS_QUARTZ.asQuantity(5));
        crystal_certus_quartz.register(plugin);
        CrystalCertusQuartz crystalCertusQuartz = new CrystalCertusQuartz(plugin, CRYSTAL_CERTUS_QUARTZ);
        crystalCertusQuartz.register();
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        CHARGED_CRYSTAL_CERTUS_QUARTZ,
                        SlimefunAERecipeTypes.CHARGER,
                        new ItemStack[] {CRYSTAL_CERTUS_QUARTZ})
                .register(plugin);
        new SlimefunItem(SlimeAEItemGroups.MATERIAL, CRYSTAL_FLUIX, SlimefunAERecipeTypes.CHARGER, new ItemStack[] {
                    CHARGED_CRYSTAL_CERTUS_QUARTZ
                })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        CERTUS_QUARTZ_ORE,
                        SlimefunAERecipeTypes.WORLD_GENERATING,
                        new ItemStack[0])
                .register(plugin);
        new SlimefunItem(SlimeAEItemGroups.MATERIAL, CERTUS_QUARTZ_DUST, RecipeType.ORE_CRUSHER, new ItemStack[] {
                    CRYSTAL_CERTUS_QUARTZ
                })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL, FLUIX_DUST, RecipeType.ORE_CRUSHER, new ItemStack[] {CRYSTAL_FLUIX})
                .register(plugin);
        new SlimefunItem(SlimeAEItemGroups.MATERIAL, QUARTZ_DUST, RecipeType.ORE_CRUSHER, new ItemStack[] {
                    new ItemStack(Material.QUARTZ)
                })
                .register(plugin);
        new SlimefunItem(SlimeAEItemGroups.MATERIAL, SKY_STONE_DUST, SlimefunAERecipeTypes.CHARGER, new ItemStack[] {
                    FLUIX_DUST
                })
                .register(plugin);
        new SlimefunItem(SlimeAEItemGroups.MATERIAL, FLUIX_PEARL, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    FLUIX_DUST,
                    CRYSTAL_FLUIX,
                    FLUIX_DUST,
                    CRYSTAL_FLUIX,
                    new ItemStack(Material.ENDER_PEARL),
                    CRYSTAL_FLUIX,
                    FLUIX_DUST,
                    CRYSTAL_FLUIX,
                    FLUIX_DUST
                })
                .register(plugin);
        new SlimefunItem(SlimeAEItemGroups.MATERIAL, PRINTED_SILICON, SlimefunAERecipeTypes.INSCRIBER, new ItemStack[] {
                    SlimefunItems.SILICON, new ItemStack(Material.IRON_INGOT)
                })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        PRINTED_LOGIC_CIRCUIT,
                        SlimefunAERecipeTypes.INSCRIBER,
                        new ItemStack[] {PRINTED_SILICON, new ItemStack(Material.GOLD_INGOT)})
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        PRINTED_CALCULATION_CIRCUIT,
                        SlimefunAERecipeTypes.INSCRIBER,
                        new ItemStack[] {PRINTED_SILICON, CRYSTAL_CERTUS_QUARTZ})
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        PRINTED_ENGINEERING_CIRCUIT,
                        SlimefunAERecipeTypes.INSCRIBER,
                        new ItemStack[] {PRINTED_SILICON, new ItemStack(Material.DIAMOND)})
                .register(plugin);
        new SlimefunItem(SlimeAEItemGroups.MATERIAL, LOGIC_PROCESSOR, SlimefunAERecipeTypes.INSCRIBER, new ItemStack[] {
                    PRINTED_LOGIC_CIRCUIT, new ItemStack(Material.REDSTONE), PRINTED_SILICON
                })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        CALCULATION_PROCESSOR,
                        SlimefunAERecipeTypes.INSCRIBER,
                        new ItemStack[] {PRINTED_CALCULATION_CIRCUIT, new ItemStack(Material.REDSTONE), PRINTED_SILICON
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ENGINEERING_PROCESSOR,
                        SlimefunAERecipeTypes.INSCRIBER,
                        new ItemStack[] {PRINTED_ENGINEERING_CIRCUIT, new ItemStack(Material.REDSTONE), PRINTED_SILICON
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        WIRELESS_RECEIVER,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            null,
                            FLUIX_PEARL,
                            null,
                            new ItemStack(Material.IRON_INGOT),
                            QUARTZ_GLASS,
                            new ItemStack(Material.IRON_INGOT),
                            null,
                            new ItemStack(Material.IRON_INGOT),
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_STORAGE_HOUSING,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.GLASS), new ItemStack(Material.REDSTONE),
                                    new ItemStack(Material.GLASS),
                            new ItemStack(Material.REDSTONE), null, new ItemStack(Material.REDSTONE),
                            new ItemStack(Material.IRON_INGOT), new ItemStack(Material.IRON_INGOT),
                                    new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_1K,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CRYSTAL_CERTUS_QUARTZ,
                            new ItemStack(Material.REDSTONE),
                            CRYSTAL_CERTUS_QUARTZ,
                            LOGIC_PROCESSOR,
                            CRYSTAL_CERTUS_QUARTZ,
                            new ItemStack(Material.REDSTONE),
                            CRYSTAL_CERTUS_QUARTZ,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_4K,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_1K,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_1K,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_1K,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_16K,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_4K,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_4K,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_4K,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_64K,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_16K,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_16K,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_16K,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_256K,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_64K,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_64K,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_64K,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_1M,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_256K,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_256K,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_256K,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_4M,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_1M,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_1M,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_1M,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_16M,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_4M,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_4M,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_4M,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_64M,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_16M,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_16M,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_16M,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_256M,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_64M,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_64M,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_64M,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_1G,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_256M,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_256M,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_256M,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_4G,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_1G,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_1G,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_1G,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_16G,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_4G,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_4G,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_4G,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_64G,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_16G,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_16G,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_16G,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_256G,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_64G,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_64G,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_64G,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_1T,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_256G,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_256G,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_256G,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_4T,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_1T,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_1T,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_1T,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_16T,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_4T,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_4T,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_4T,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_64T,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_16T,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_16T,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_16T,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_256T,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_64T,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_64T,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_64T,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_1P,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_256T,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_256T,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_256T,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new NotPlaceableItem(
                        SlimeAEItemGroups.MATERIAL,
                        ME_ITEM_STORAGE_COMPONENT_INFINITY,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_1P,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_1P,
                            new ItemStack(Material.GLASS),
                            ME_ITEM_STORAGE_COMPONENT_1P,
                            new ItemStack(Material.REDSTONE),
                            ME_ITEM_STORAGE_COMPONENT_1P,
                            new ItemStack(Material.REDSTONE)
                        })
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        FORMATION_CORE,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {CRYSTAL_CERTUS_QUARTZ, FLUIX_DUST, LOGIC_PROCESSOR})
                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        ANNIHILATION_CORE,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {new ItemStack(Material.QUARTZ), FLUIX_DUST, LOGIC_PROCESSOR})
                .register(plugin);
        new Card(
                        SlimeAEItemGroups.MATERIAL,
                        BASIC_CARD,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.GOLD_INGOT),
                            new ItemStack(Material.IRON_INGOT),
                            null,
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.GOLD_INGOT),
                            new ItemStack(Material.IRON_INGOT),
                        },
                        new SlimefunItemStack(SlimeAEItems.BASIC_CARD, 2))
                .register(plugin);
        new Card(
                        SlimeAEItemGroups.MATERIAL,
                        ADVANCED_CARD,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            new ItemStack(Material.DIAMOND),
                            new ItemStack(Material.IRON_INGOT),
                            null,
                            new ItemStack(Material.REDSTONE),
                            CALCULATION_PROCESSOR,
                            new ItemStack(Material.DIAMOND),
                            new ItemStack(Material.GOLD_INGOT),
                            new ItemStack(Material.IRON_INGOT),
                        },
                        new SlimefunItemStack(SlimeAEItems.ADVANCED_CARD, 2))
                .register(plugin);
        new AccelerationCard(
                        SlimeAEItemGroups.MATERIAL,
                        ACCELERATION_CARD,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ADVANCED_CARD, CRYSTAL_FLUIX})
                .register(plugin);
        new AdvancedAccelerationCard(
                        SlimeAEItemGroups.MATERIAL,
                        ADVANCED_ACCELERATION_CARD,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ACCELERATION_CARD, ACCELERATION_CARD, ACCELERATION_CARD})
                .register(plugin);
        new UltimateAccelerationCard(
                        SlimeAEItemGroups.MATERIAL,
                        ULTIMATE_ACCELERATION_CARD,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ADVANCED_ACCELERATION_CARD, ADVANCED_ACCELERATION_CARD, ADVANCED_ACCELERATION_CARD
                        })
                .register(plugin);
        new CraftingCard(
                        SlimeAEItemGroups.MATERIAL, CRAFTING_CARD, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                            BASIC_CARD, new ItemStack(Material.CRAFTING_TABLE)
                        })
                .register(plugin);
        new RedstoneCard(
                        SlimeAEItemGroups.MATERIAL, REDSTONE_CARD, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                            BASIC_CARD, new ItemStack(Material.REDSTONE_TORCH)
                        })
                .register(plugin);
        //        new SlimefunItem(
        //                        SlimefunAEItemGroups.MATERIAL,
        //                        CAPACITY_CARD,
        //                        RecipeType.ENHANCED_CRAFTING_TABLE,
        //                        new ItemStack[] {BASIC_CARD, CRYSTAL_CERTUS_QUARTZ, null, null, null, null, null,
        // null, null})
        //                .register(plugin);
        new SlimefunItem(
                        SlimeAEItemGroups.MATERIAL,
                        QUARTZ_GLASS,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            QUARTZ_DUST,
                            new ItemStack(Material.GLASS),
                            QUARTZ_DUST,
                            new ItemStack(Material.GLASS),
                            QUARTZ_DUST,
                            new ItemStack(Material.GLASS),
                            QUARTZ_DUST,
                            new ItemStack(Material.GLASS),
                            QUARTZ_DUST
                        },
                        new SlimefunItemStack(SlimeAEItems.QUARTZ_GLASS, 4))
                .register(plugin);
        new Pattern(SlimeAEItemGroups.MATERIAL, BLANK_PATTERN, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    QUARTZ_GLASS,
                    new ItemStack(Material.GLOWSTONE_DUST),
                    QUARTZ_GLASS,
                    new ItemStack(Material.GLOWSTONE_DUST),
                    CRYSTAL_CERTUS_QUARTZ,
                    new ItemStack(Material.GLOWSTONE_DUST),
                    new ItemStack(Material.IRON_INGOT),
                    new ItemStack(Material.IRON_INGOT),
                    new ItemStack(Material.IRON_INGOT)
                })
                .register(plugin);
        new Pattern(SlimeAEItemGroups.MATERIAL, ENCODED_PATTERN, RecipeType.NULL, new ItemStack[0]).register(plugin);
        // Cells

        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_1K,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_1K},
                        1024)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_4K,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_4K},
                        4 * 1024)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_16K,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_16K},
                        16 * 1024)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_64K,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_64K},
                        64 * 1024)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_256K,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_256K},
                        256 * 1024)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_1M,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_1M},
                        1024 * 1024)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_4M,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_4M},
                        4 * 1024 * 1024)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_16M,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_16M},
                        16 * 1024 * 1024)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_64M,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_64M},
                        64 * 1024 * 1024)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_256M,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_256M},
                        256 * 1024 * 1024)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_1G,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_1G},
                        1024 * 1024 * 1024)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_4G,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_4G},
                        4L * 1024L * 1024L * 1024L)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_16G,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_16G},
                        16L * 1024L * 1024L * 1024L)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_64G,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_64G},
                        64L * 1024L * 1024L * 1024L)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_256G,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_256G},
                        256L * 1024L * 1024L * 1024L)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_1T,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_1T},
                        1024L * 1024L * 1024L * 1024L)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_4T,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_4T},
                        4L * 1024L * 1024L * 1024L * 1024L)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_16T,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_16T},
                        16L * 1024L * 1024L * 1024L * 1024L)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_64T,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_64T},
                        64L * 1024L * 1024L * 1024L * 1024L)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_256T,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_256T},
                        256L * 1024L * 1024L * 1024L * 1024L)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_1P,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_1P},
                        1024L * 1024L * 1024L * 1024L * 1024L)
                .register(plugin);
        new MEItemStorageCell(
                        SlimeAEItemGroups.CELL,
                        ME_ITEM_STORAGE_CELL_INFINITY,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {ME_STORAGE_HOUSING, ME_ITEM_STORAGE_COMPONENT_INFINITY},
                        Long.MAX_VALUE)
                .register(plugin);
        if (SlimeAEPlugin.getInstance().getConfig().getBoolean("enable_creative_cell", true)) {
            new MECreativeItemStorageCell(
                            SlimeAEItemGroups.CELL, ME_CREATIVE_ITEM_STORAGE_CELL, RecipeType.NULL, new ItemStack[0])
                    .register(plugin);
        }
        // TOOLS

        new MemoryCard(SlimeAEItemGroups.TOOL, MEMORY_CARD, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    LOGIC_PROCESSOR,
                    new ItemStack(Material.IRON_INGOT),
                    new ItemStack(Material.IRON_INGOT),
                    new ItemStack(Material.GOLD_INGOT),
                    new ItemStack(Material.REDSTONE),
                    new ItemStack(Material.GOLD_INGOT)
                })
                .register(plugin);
        new CardReplicator(
                        SlimeAEItemGroups.TOOL, CARD_REPLICATOR, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                            LOGIC_PROCESSOR,
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.GOLD_INGOT),
                            MEMORY_CARD,
                            new ItemStack(Material.GOLD_INGOT)
                        })
                .register(plugin);
        new CardInserterMachine(
                        SlimeAEItemGroups.MACHINE, CARD_INSERTER, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                            LOGIC_PROCESSOR,
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.IRON_INGOT),
                            new ItemStack(Material.GOLD_INGOT),
                            CARD_REPLICATOR,
                            new ItemStack(Material.GOLD_INGOT)
                        })
                .register(plugin);
        new WirelessTerminal(
                        SlimeAEItemGroups.TOOL, WIRELESS_TERMINAL, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                            WIRELESS_RECEIVER,
                            null,
                            null,
                            ME_TERMINAL,
                            null,
                            null,
                            SlimefunItems.CARBONADO_EDGED_CAPACITOR
                        })
                .register(plugin);
        new Wrench(SlimeAEItemGroups.TOOL, CERTUS_QUARTZ_WRENCH, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    CRYSTAL_CERTUS_QUARTZ,
                    null,
                    CRYSTAL_CERTUS_QUARTZ,
                    null,
                    CRYSTAL_CERTUS_QUARTZ,
                    null,
                    CRYSTAL_CERTUS_QUARTZ,
                    null,
                    CRYSTAL_CERTUS_QUARTZ
                })
                .register(plugin);
        new Wrench(SlimeAEItemGroups.TOOL, QUARTZ_WRENCH, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    new ItemStack(Material.QUARTZ),
                    null,
                    new ItemStack(Material.QUARTZ),
                    null,
                    new ItemStack(Material.QUARTZ),
                    null,
                    new ItemStack(Material.QUARTZ),
                    null,
                    new ItemStack(Material.QUARTZ)
                })
                .register(plugin);
        new NetworkTool(SlimeAEItemGroups.TOOL, NETWORK_TOOL, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    CERTUS_QUARTZ_WRENCH, QUARTZ_GLASS, null, CALCULATION_PROCESSOR, new ItemStack(Material.CHEST)
                })
                .register(plugin);
        RecipeType.ENHANCED_CRAFTING_TABLE.register(
                new ItemStack[] {QUARTZ_WRENCH, QUARTZ_GLASS, null, CALCULATION_PROCESSOR, new ItemStack(Material.CHEST)
                },
                NETWORK_TOOL);
        new SlimefunItem(
                        SlimeAEItemGroups.TOOL,
                        AE_TERMINAL_TOPPER,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            ME_GLASS_CABLE,
                            CHARGED_CRYSTAL_CERTUS_QUARTZ,
                            ME_GLASS_CABLE,
                            CHARGED_CRYSTAL_CERTUS_QUARTZ,
                            CHARGED_CRYSTAL_CERTUS_QUARTZ,
                            CHARGED_CRYSTAL_CERTUS_QUARTZ,
                            ME_GLASS_CABLE,
                            CHARGED_CRYSTAL_CERTUS_QUARTZ,
                            ME_GLASS_CABLE
                        })
                .register(plugin);
        new EntropyManipulator(
                        SlimeAEItemGroups.TOOL,
                        ENTROPY_MANIPULATOR,
                        RecipeType.ENHANCED_CRAFTING_TABLE,
                        new ItemStack[] {
                            CRYSTAL_FLUIX,
                            ENERGY_CELL,
                            null,
                            PRINTED_ENGINEERING_CIRCUIT,
                            new ItemStack(Material.IRON_INGOT),
                            null,
                            null,
                            null,
                            new ItemStack(Material.IRON_INGOT)
                        })
                .register(plugin);
        new ChargedStaff(SlimeAEItemGroups.TOOL, CHARGED_STAFF, RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[] {
                    CHARGED_CRYSTAL_CERTUS_QUARTZ,
                    ENERGY_CELL,
                    null,
                    null,
                    null,
                    new ItemStack(Material.IRON_INGOT),
                    null,
                    null,
                    null,
                    new ItemStack(Material.IRON_INGOT)
                })
                .register(plugin);
        new GenesisComputationUnit(
                        SlimeAEItemGroups.ADVANCED_MACHINE,
                        GENESIS_COMPUTATION_UNIT,
                        RecipeType.NULL,
                        new ItemStack[] {
                            null,
                            null,
                            null,
                            new AdvancedCustomItemStack(Material.BARRIER, "&c&l调试物品"),
                            null,
                            null,
                            null,
                            null,
                            null
                        })
                .register(plugin);
    }

    private static ItemStack[] energyCellRecipe(SlimefunItemStack previous, ItemStack capacitor) {
        return new ItemStack[] {
            previous, previous, previous,
            previous, capacitor, previous,
            previous, previous, previous
        };
    }
}
