package me.ddggdd135.slimeae.core.slimefun.terminals;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.handlers.BlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.IntStream;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.core.slimefun.CookingAllocator;
import me.ddggdd135.slimeae.core.slimefun.MEPatternInterface;
import me.ddggdd135.slimeae.core.slimefun.Pattern;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ChestMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * 流程配方管理器：按「机器类型」统一管理网络中绑定了流程分配器的样板接口。
 *
 * <p>一个绑定了流程分配器的样板接口最多可为六个流程分配器提供配方，且只能对应一种机器类型。
 * 管理器遍历每个这样的样板接口邻接的分配器，读取分配器朝向的目标机器作为显示图标；
 * 若一个接口指向了多种机器类型，则显示红石块警告。
 */
public class ProcessRecipeManagementTerminal extends METerminal {

    private static final String ICON_DATA_KEY = "process_recipe_manager_icon";
    private static final String NAMESPACE_SF = "sf:";
    private static final String NAMESPACE_MC = "mc:";

    private static final double[] CUBE_X = {0, 1, 0, 0, 1, 1, 0, 1};
    private static final double[] CUBE_Y = {0, 0, 1, 0, 1, 0, 1, 1};
    private static final double[] CUBE_Z = {0, 0, 0, 1, 0, 1, 1, 1};

    private static final List<String> GUIDE_LORE = List.of(
            "&e左键: 打开该样板接口",
            "&e右键: 高亮该样板接口",
            "&e手持编码样板左键: 放入该样板接口",
            "&e手持其他物品左键: 修改显示图标");

    public ProcessRecipeManagementTerminal(
            ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    @Override
    public int getInputSlot() {
        // 无输入槽：样板通过直接点击展示槽位放入
        return 8;
    }

    @Override
    public int[] getDisplaySlots() {
        return new int[] {
            0, 1, 2, 3, 4, 5, 6, 7,
            9, 10, 11, 12, 13, 14, 15, 16,
            18, 19, 20, 21, 22, 23, 24, 25,
            27, 28, 29, 30, 31, 32, 33, 34,
            36, 37, 38, 39, 40, 41, 42, 43,
            45, 46, 47, 48, 49, 50, 51, 52
        };
    }

    @Override
    protected void tick(@Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        me.ddggdd135.slimeae.utils.ItemUtils.runOnMainThread(block, () -> tickOnMainThread(block, item, data));
    }

    @Override
    protected void tickOnMainThread(
            @Nonnull Block block, @Nonnull SlimefunItem item, @Nonnull SlimefunBlockData data) {
        super.tickOnMainThread(block, item, data);
        BlockMenu blockMenu = StorageCacheUtils.getMenu(block.getLocation());
        if (blockMenu == null) return;
        if (blockMenu.hasViewer()) updateGui(block);
    }

    @Override
    public void updateGui(@Nonnull Block block) {
        BlockMenu blockMenu = StorageCacheUtils.getMenu(block.getLocation());
        if (blockMenu == null) return;
        if (!blockMenu.hasViewer()) return;

        NetworkInfo info = SlimeAEPlugin.getNetworkData().getNetworkInfo(block.getLocation());
        if (info == null) {
            clearDisplay(blockMenu);
            return;
        }

        String filter = getFilter(block).toLowerCase(Locale.ROOT);
        updateFilterButton(blockMenu, filter);

        List<InterfaceEntry> entries = collectInterfaces(info);
        if (!filter.isEmpty()) {
            entries.removeIf(entry -> {
                String name = ColorService.stripColor(entry.machineName);
                return name == null || !name.toLowerCase(Locale.ROOT).contains(filter);
            });
        }
        entries.sort((a, b) -> {
            String na = ColorService.stripColor(a.machineName);
            String nb = ColorService.stripColor(b.machineName);
            if (na == null) na = "";
            if (nb == null) nb = "";
            return na.compareToIgnoreCase(nb);
        });

        int[] slots = getDisplaySlots();
        int page = getPage(block);
        int maxPage = (int) Math.max(0, Math.ceil(entries.size() / (double) slots.length) - 1);
        if (page > maxPage) {
            page = maxPage;
            setPage(block, page);
        }
        updatePageButtons(blockMenu, page, maxPage);
        int startIndex = page * slots.length;

        for (int i = 0; i < slots.length; i++) {
            int slot = slots[i];
            int idx = startIndex + i;
            if (idx >= entries.size()) {
                blockMenu.replaceExistingItem(slot, MenuItems.EMPTY);
                blockMenu.addMenuClickHandler(slot, io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils
                        .getEmptyClickHandler());
                continue;
            }
            InterfaceEntry entry = entries.get(idx);
            blockMenu.replaceExistingItem(slot, createDisplayItem(entry));
            blockMenu.addMenuClickHandler(slot, handleClick(entry, info));
        }
    }

    /** 收集网络中所有绑定了流程分配器的样板接口，并解析其指向的机器类型。 */
    private List<InterfaceEntry> collectInterfaces(NetworkInfo info) {
        List<InterfaceEntry> result = new ArrayList<>();
        for (Location holderLoc : info.getCraftingHolders()) {
            SlimefunBlockData blockData =
                    Slimefun.getDatabaseManager().getBlockDataController().getBlockData(holderLoc);
            if (blockData == null) continue;
            SlimefunItem sfItem = SlimefunItem.getById(blockData.getSfId());
            if (!(sfItem instanceof MEPatternInterface)) continue;

            Set<String> machineTypes = new LinkedHashSet<>();
            ItemStack firstMachineIcon = null;
            for (BlockFace face : MEPatternInterface.VaildBlockFace) {
                Block relative = holderLoc.getBlock().getRelative(face);
                SlimefunBlockData relData = StorageCacheUtils.getBlock(relative.getLocation());
                if (relData == null) continue;
                SlimefunItem relItem = SlimefunItem.getById(relData.getSfId());
                if (!(relItem instanceof CookingAllocator allocator)) continue;
                Block target = allocator.getTargetBlock(relative);
                if (target == null || target.getType().isAir()) continue;

                SlimefunItem targetSf = StorageCacheUtils.getSfItem(target.getLocation());
                String typeKey;
                ItemStack icon;
                if (targetSf != null) {
                    typeKey = NAMESPACE_SF + targetSf.getId();
                    icon = targetSf.getItem().clone();
                } else {
                    typeKey = NAMESPACE_MC + target.getType().name();
                    icon = new ItemStack(target.getType());
                }
                machineTypes.add(typeKey);
                if (firstMachineIcon == null) firstMachineIcon = icon;
            }
            if (machineTypes.isEmpty()) continue;

            boolean multiple = machineTypes.size() > 1;
            String machineName = multiple
                    ? "&c连接到了一类以上的机器！"
                    : ItemUtils.getItemName(firstMachineIcon);
            ItemStack baseIcon = multiple ? new ItemStack(Material.REDSTONE_BLOCK) : firstMachineIcon.clone();
            result.add(new InterfaceEntry(holderLoc, machineTypes, multiple, machineName, baseIcon));
        }
        return result;
    }

    private ItemStack createDisplayItem(InterfaceEntry entry) {
        ItemStack custom = getCustomIcon(entry.location);
        ItemStack display = custom != null ? custom.clone() : entry.baseIcon.clone();
        ItemMeta meta = display.getItemMeta();
        if (meta == null) return display;

        meta.setDisplayName(entry.machineName);
        List<String> lore = new ArrayList<>();
        lore.add("");
        lore.add(ColorService.asLegacyString(
                "&7样板接口坐标: &f" + formatLocation(entry.location)));
        lore.add("");
        for (String line : GUIDE_LORE) lore.add(ColorService.asLegacyString(line));
        meta.setLore(lore);
        display.setItemMeta(meta);
        return display;
    }

    private String formatLocation(Location loc) {
        return loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ();
    }

    private ChestMenu.MenuClickHandler handleClick(
            InterfaceEntry entry, NetworkInfo info) {
        return (player, slot, cursor, action) -> {
            BlockMenu holderMenu = StorageCacheUtils.getMenu(entry.location);
            if (holderMenu == null) {
                player.sendMessage(ColorService.component("&c该样板接口已不存在"));
                return false;
            }

            if (action.isRightClicked()) {
                showParticleGuide(player, entry.location);
                return false;
            }

            ItemStack cursorItem = player.getItemOnCursor();
            if (cursorItem != null && !cursorItem.getType().isAir()) {
                if (ItemUtils.getSlimefunItemFast(cursorItem, Pattern.class) != null) {
                    placePattern(player, entry.location, holderMenu, cursorItem, info);
                } else {
                    setCustomIcon(player, entry.location, cursorItem);
                }
                return false;
            }

            holderMenu.open(player);
            return false;
        };
    }

    private void placePattern(
            Player player, Location interfaceLocation, BlockMenu holderMenu, ItemStack cursorItem, NetworkInfo info) {
        SlimefunItem sfItem = StorageCacheUtils.getSfItem(interfaceLocation);
        int[] patternSlots = sfItem instanceof MEPatternInterface mpi
                ? mpi.getPatternSlots()
                : IntStream.range(0, 54).toArray();
        for (int slot : patternSlots) {
            ItemStack existing = holderMenu.getItemInSlot(slot);
            if (existing != null
                    && !existing.getType().isAir()
                    && !SlimefunUtils.isItemSimilar(existing, MenuItems.PATTERN, true, false)) continue;
            holderMenu.replaceExistingItem(slot, cursorItem.asOne());
            cursorItem.subtract();
            info.setNeedsRecipeUpdate(true);
            return;
        }
        player.sendMessage(ColorService.component("&c槽位已满！"));
    }

    private void setCustomIcon(Player player, Location interfaceLocation, ItemStack cursorItem) {
        StorageCacheUtils.setData(interfaceLocation, ICON_DATA_KEY, serializeIcon(cursorItem));
        player.sendMessage(ColorService.component("&a已修改显示图标"));
    }

    private static String serializeIcon(@Nonnull ItemStack itemStack) {
        SlimefunItem sf = SlimefunItem.getByItem(itemStack);
        if (sf != null) return NAMESPACE_SF + sf.getId();
        return NAMESPACE_MC + itemStack.getType().name();
    }

    @Nullable
    private static ItemStack getCustomIcon(@Nonnull Location interfaceLocation) {
        String icon = StorageCacheUtils.getData(interfaceLocation, ICON_DATA_KEY);
        if (icon == null) return null;
        if (icon.startsWith(NAMESPACE_SF)) {
            SlimefunItem sf = SlimefunItem.getById(icon.substring(NAMESPACE_SF.length()));
            return sf != null ? sf.getItem().clone() : null;
        }
        if (icon.startsWith(NAMESPACE_MC)) {
            try {
                return new ItemStack(Material.valueOf(icon.substring(NAMESPACE_MC.length())));
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }

    /** 参考网络扩展 QuantumManager：从玩家视线向目标方块画粒子线并高亮方块，重复若干次。 */
    private void showParticleGuide(Player player, Location target) {
        for (int i = 0; i < 10; i++) {
            Bukkit.getScheduler().runTaskLater(SlimeAEPlugin.getInstance(), () -> {
                if (!player.isOnline()) return;
                Location from = player.getEyeLocation().clone().add(0D, -0.5D, 0D);
                World world = from.getWorld();
                if (world == null || target.getWorld() != world) return;
                Location to = target.clone().add(0.5D, 0.5D, 0.5D);
                drawParticleLine(world, from, to);
                drawHighlightCube(world, target);
            }, 20L * i);
        }
    }

    private static void drawParticleLine(World world, Location from, Location to) {
        double distance = from.distance(to);
        int count = Math.max(1, (int) (distance * 4));
        for (int i = 0; i <= count; i++) {
            double t = i / (double) count;
            world.spawnParticle(
                    Particle.WAX_OFF,
                    from.getX() + (to.getX() - from.getX()) * t,
                    from.getY() + (to.getY() - from.getY()) * t,
                    from.getZ() + (to.getZ() - from.getZ()) * t,
                    1, 0, 0, 0, 0);
        }
    }

    private static void drawHighlightCube(World world, Location target) {
        int x = target.getBlockX();
        int y = target.getBlockY();
        int z = target.getBlockZ();
        for (int i = 0; i < CUBE_X.length; i++) {
            world.spawnParticle(Particle.WAX_ON, x + CUBE_X[i], y + CUBE_Y[i], z + CUBE_Z[i], 1, 0, 0, 0, 0);
        }
    }

    private void clearDisplay(BlockMenu blockMenu) {
        for (int slot : getDisplaySlots()) {
            blockMenu.replaceExistingItem(slot, MenuItems.EMPTY);
            blockMenu.addMenuClickHandler(slot, io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils
                    .getEmptyClickHandler());
        }
    }

    @Override
    public void newInstance(@Nonnull BlockMenu menu, @Nonnull Block block) {
        super.newInstance(menu, block);

        // 第 8 槽位（输入槽位置）本机器不使用：放置 _AE_MN_EMPTY_ 菜单占位物品，
        // 并覆盖父类注册的「光标物品推入网络」处理器，避免占位槽误吞玩家手上的样板。
        menu.replaceExistingItem(getInputSlot(), MenuItems.EMPTY);
        menu.addMenuClickHandler(getInputSlot(), (player, slot, cursor, action) -> false);

        // 17 号槽位（JEG 高级搜索按钮）改为纯展示，填满按键指南，去掉搜索功能
        ItemStack guide = new ItemStack(Material.KNOWLEDGE_BOOK);
        ItemMeta meta = guide.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ColorService.asLegacyString("&b流程配方管理指南"));
            List<String> lore = new ArrayList<>();
            lore.add("");
            for (String line : GUIDE_LORE) lore.add(ColorService.asLegacyString(line));
            meta.setLore(lore);
            guide.setItemMeta(meta);
        }
        menu.replaceExistingItem(getJEGFindingButtonSlot(), guide);
        menu.addMenuClickHandler(
                getJEGFindingButtonSlot(),
                (player, slot, cursor, action) -> false);
    }

    @Override
    public boolean fastInsert() {
        return false;
    }

    /** 本机器不与网络进行物品交流：第 8 槽是菜单占位物品，不推入网络。 */
    @Override
    protected boolean pushInputToNetwork() {
        return false;
    }

    /** 第 8 槽是纯菜单占位物品（_AE_MN_EMPTY_），机器被破坏时不应掉落。 */
    @Override
    protected BlockBreakHandler onBlockBreak() {
        return new SimpleBlockBreakHandler() {
            @Override
            public void onBlockBreak(@Nonnull Block b) {
                // 不 dropItems(getInputSlot())：占位物品不属于玩家物品
                clearSortedItemsCache(b.getLocation());
            }
        };
    }

    private static class InterfaceEntry {
        final Location location;
        final Set<String> machineTypes;
        final boolean multiple;
        final String machineName;
        final ItemStack baseIcon;

        InterfaceEntry(
                Location location,
                Set<String> machineTypes,
                boolean multiple,
                String machineName,
                ItemStack baseIcon) {
            this.location = location;
            this.machineTypes = machineTypes;
            this.multiple = multiple;
            this.machineName = machineName;
            this.baseIcon = baseIcon;
        }
    }
}
