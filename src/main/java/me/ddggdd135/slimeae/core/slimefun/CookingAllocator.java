package me.ddggdd135.slimeae.core.slimefun;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.core.handlers.BlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.implementation.handlers.SimpleBlockBreakHandler;
import io.github.thebusybiscuit.slimefun4.libraries.dough.inventory.InvUtils;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.abstracts.MEBus;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.interfaces.IMERealCraftDevice;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.BlockMenuStorage;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.SerializeUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.item_transport.ItemTransportFlow;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.inventory.ItemStack;

public class CookingAllocator extends MEBus implements IMERealCraftDevice {

    private static final String DATA_KEY_RUNNING = "cooking_running";
    private static final String DATA_KEY_RECIPE_TYPE = "cooking_recipe_type";
    private static final String DATA_KEY_RECIPE_INPUT = "cooking_recipe_input";
    private static final String DATA_KEY_RECIPE_OUTPUT = "cooking_recipe_output";
    private static final String DATA_KEY_OUTPUT_BASELINE = "cooking_output_baseline";
    private static final String DATA_KEY_TASK = "cooking_task";

    /** 旧存档无任务 ID，按原有配方匹配。新订单即使使用同一样板也不能相互收取或取消。 */
    private record RunningCraft(CraftingRecipe recipe, ItemHashMap<Long> baseline, @Nullable UUID taskId) {}
    private static final Map<Location, RunningCraft> running = new ConcurrentHashMap<>();

    public CookingAllocator(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);

        addItemHandler(onBlockBreak());
    }

    private void saveState(@Nonnull Location location, @Nonnull RunningCraft craft) {
        SlimefunBlockData blockData = StorageCacheUtils.getBlock(location);
        if (blockData == null) throw new IllegalStateException("CookingAllocator disappeared at " + location);
        CraftingRecipe recipe = craft.recipe();
        if (craft.taskId() != null) StorageCacheUtils.setData(location, DATA_KEY_TASK, craft.taskId().toString());
        else StorageCacheUtils.removeData(location, DATA_KEY_TASK);
        StorageCacheUtils.setData(
                location, DATA_KEY_RECIPE_TYPE, recipe.getCraftType().name());

        // 与任务存档保留相同的槽位。实际投料时才移除空槽，避免重启后配方身份改变。
        ItemStack[] inputs = recipe.getInput();
        StringBuilder inputBuilder = new StringBuilder();
        for (int i = 0; i < inputs.length; i++) {
            if (i > 0) inputBuilder.append("|");
            inputBuilder.append(serializeItemStack(inputs[i]));
        }
        StorageCacheUtils.setData(location, DATA_KEY_RECIPE_INPUT, inputBuilder.toString());

        ItemStack[] outputs = recipe.getOutput();
        StringBuilder outputBuilder = new StringBuilder();
        for (int i = 0; i < outputs.length; i++) {
            if (i > 0) outputBuilder.append("|");
            outputBuilder.append(serializeItemStack(outputs[i]));
        }
        StorageCacheUtils.setData(location, DATA_KEY_RECIPE_OUTPUT, outputBuilder.toString());
        StorageCacheUtils.setData(location, DATA_KEY_OUTPUT_BASELINE, serializeBaseline(recipe.getOutput(), craft.baseline()));
        StorageCacheUtils.setData(location, DATA_KEY_RUNNING, "true");
    }

    private void clearState(@Nonnull Location location) {
        running.remove(location);
        SlimefunBlockData blockData = StorageCacheUtils.getBlock(location);
        if (blockData == null) return;
        StorageCacheUtils.removeData(location, DATA_KEY_RUNNING);
        StorageCacheUtils.removeData(location, DATA_KEY_TASK);
        StorageCacheUtils.removeData(location, DATA_KEY_RECIPE_TYPE);
        StorageCacheUtils.removeData(location, DATA_KEY_RECIPE_INPUT);
        StorageCacheUtils.removeData(location, DATA_KEY_RECIPE_OUTPUT);
        StorageCacheUtils.removeData(location, DATA_KEY_OUTPUT_BASELINE);
    }

    private void restoreState(@Nonnull Location location) {
        SlimefunBlockData blockData = StorageCacheUtils.getBlock(location);
        if (blockData == null) {
            clearState(location);
            return;
        }
        if (!"true".equals(blockData.getData(DATA_KEY_RUNNING))) {
            clearState(location);
            return;
        }
        String recipeTypeName = blockData.getData(DATA_KEY_RECIPE_TYPE);
        String inputStr = blockData.getData(DATA_KEY_RECIPE_INPUT);
        String outputStr = blockData.getData(DATA_KEY_RECIPE_OUTPUT);
        String baselineStr = blockData.getData(DATA_KEY_OUTPUT_BASELINE);
        if (recipeTypeName == null || inputStr == null || outputStr == null || baselineStr == null || baselineStr.isBlank()) {
            clearState(location);
            return;
        }
        try {
            me.ddggdd135.slimeae.api.autocraft.CraftType craftType =
                    me.ddggdd135.slimeae.api.autocraft.CraftType.fromName(recipeTypeName);
            if (craftType == null) {
                clearState(location);
                return;
            }
            List<ItemStack> inputList = new ArrayList<>();
            for (String s : inputStr.split("\\|")) {
                ItemStack item = (ItemStack) SerializeUtils.string2Object(s);
                if (item != null) inputList.add(item);
            }
            List<ItemStack> outputList = new ArrayList<>();
            for (String s : outputStr.split("\\|")) {
                ItemStack item = (ItemStack) SerializeUtils.string2Object(s);
                if (item != null) outputList.add(item);
            }
            if (inputList.isEmpty() || outputList.isEmpty()) {
                clearState(location);
                return;
            }
            CraftingRecipe recipe = new CraftingRecipe(
                    craftType, inputList.toArray(new ItemStack[0]), outputList.toArray(new ItemStack[0]));
            String task = blockData.getData(DATA_KEY_TASK);
            running.put(location, new RunningCraft(recipe, deserializeBaseline(recipe.getOutput(), baselineStr),
                    task == null ? null : UUID.fromString(task)));
        } catch (Exception e) {
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .log(Level.WARNING, "Failed to restore CookingAllocator state at " + location, e);
            clearState(location);
        }
    }

    @Nonnull
    static String serializeItemStack(@Nonnull ItemStack itemStack) {
        // 分配器的旧记录以 | 分隔，未另存数量。多件粘液物品不能缩写成仅含 ID 的字符串。
        if (itemStack.getType().isAir()) return "VANILLA_AIR";
        return itemStack.getAmount() == 1
                ? SerializeUtils.object2String(itemStack)
                : SerializeUtils.object2StringFull(itemStack);
    }

    @Nonnull
    private String serializeBaseline(@Nonnull ItemStack[] outputs, @Nonnull ItemHashMap<Long> baseline) {
        ItemStack[] items = ItemUtils.trimItems(outputs);
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < items.length; i++) {
            if (i > 0) builder.append("|");
            builder.append(baseline.getOrDefault(new ItemKey(items[i]), 0L));
        }
        return builder.toString();
    }

    @Nonnull
    private ItemHashMap<Long> deserializeBaseline(@Nonnull ItemStack[] outputs, @Nullable String data) {
        ItemHashMap<Long> baseline = new ItemHashMap<>();
        if (data == null || data.isBlank()) return baseline;
        String[] values = data.split("\\|");
        ItemStack[] items = ItemUtils.trimItems(outputs);
        for (int i = 0; i < items.length && i < values.length; i++) {
            try {
                baseline.putKey(new ItemKey(items[i]), Long.parseLong(values[i]));
            } catch (NumberFormatException ignored) {
                baseline.putKey(new ItemKey(items[i]), 0L);
            }
        }
        return baseline;
    }

    @Nullable private int[] getTransportSlots(
            @Nonnull BlockMenu blockMenu, @Nonnull ItemTransportFlow flow, @Nullable ItemStack itemStack) {
        try {
            int[] slots = blockMenu.getPreset().getSlotsAccessedByItemTransport(blockMenu, flow, itemStack);
            if (slots != null && slots.length > 0) return slots;
        } catch (IllegalArgumentException ignored) {
        }
        try {
            int[] slots = blockMenu.getPreset().getSlotsAccessedByItemTransport(flow);
            if (slots != null && slots.length > 0) return slots;
        } catch (IllegalArgumentException ignored) {
        }
        return null;
    }

    private long getItemAmount(@Nonnull BlockMenu blockMenu, @Nonnull ItemStack itemStack) {
        int[] slots = getTransportSlots(blockMenu, ItemTransportFlow.WITHDRAW, itemStack);
        if (slots == null) return 0;
        ItemKey expected = new ItemKey(itemStack);
        long amount = 0;
        for (int slot : slots) {
            ItemStack item = blockMenu.getItemInSlot(slot);
            if (item == null || item.getType().isAir()) continue;
            if (new ItemKey(item).equals(expected)) amount += item.getAmount();
        }
        return amount;
    }

    @Nonnull
    private ItemHashMap<Long> getOutputAmounts(@Nonnull BlockMenu blockMenu, @Nonnull CraftingRecipe recipe) {
        ItemHashMap<Long> amounts = new ItemHashMap<>();
        for (ItemStack output : ItemUtils.trimItems(recipe.getOutput())) {
            amounts.putKey(new ItemKey(output), getItemAmount(blockMenu, output));
        }
        return amounts;
    }

    /**
     * 回滚已部分写入目标机器的输入。仅回收本次实际写入的数量，保留机器原有内容，
     * 避免旧实现用快照整体覆盖导致“已写入的输入凭空消失”。
     */
    void rollbackInsertedInputs(
            @Nonnull BlockMenu targetMenu,
            @Nonnull IStorage targetStorage,
            @Nonnull ItemStorage batch,
            @Nonnull ItemStack[] afterPush) {
        ItemHashMap<Long> originalAmounts = batch.getStorageUnsafe();
        ItemHashMap<Long> remainingAmounts = ItemUtils.getAmounts(ItemUtils.trimItems(afterPush));
        ItemHashMap<Long> inserted = new ItemHashMap<>();
        for (Map.Entry<ItemKey, Long> entry : originalAmounts.keyEntrySet()) {
            long remaining = remainingAmounts.getOrDefault(entry.getKey(), 0L);
            long pushed = entry.getValue() - remaining;
            if (pushed > 0) inserted.putKey(entry.getKey(), pushed);
        }
        if (inserted.isEmpty()) return;
        // 先把已投部分移出可退款清单，再逐项记回确实取出的物品。回收途中抛错也不能退整批。
        ItemRequest[] requests = ItemUtils.createRequests(inserted);
        batch.takeItem(requests);
        try {
            recoverInsertedInputs(targetMenu, targetStorage, batch, inserted, requests);
        } catch (RuntimeException e) {
            SlimeAEPlugin.getInstance().getLogger().log(Level.SEVERE,
                    "CookingAllocator could not recover all inputs at " + targetMenu.getLocation(), e);
        }
    }

    private void recoverInsertedInputs(BlockMenu targetMenu, IStorage targetStorage, ItemStorage batch,
            ItemHashMap<Long> inserted, ItemRequest[] requests) {
        if (targetStorage instanceof BlockMenuStorage) {
            // 不从输出槽补差，里面可能已有同物品的旧产物。
            for (Map.Entry<ItemKey, Long> entry : inserted.keyEntrySet()) {
                ItemKey key = entry.getKey();
                long need = entry.getValue();
                int[] slots = getTransportSlots(targetMenu, ItemTransportFlow.INSERT, key.getItemStack());
                if (slots != null) {
                    for (int slot : slots) {
                        if (need <= 0) break;
                        ItemStack item = targetMenu.getItemInSlot(slot);
                        if (item == null || item.getType().isAir()) continue;
                        if (!new ItemKey(item).equals(key)) continue;
                        long taken = Math.min(item.getAmount(), need);
                        if (taken >= item.getAmount()) {
                            targetMenu.replaceExistingItem(slot, null);
                        } else {
                            item.setAmount((int) (item.getAmount() - taken));
                        }
                        batch.addItem(key, taken);
                        need -= taken;
                    }
                }
            }
            targetMenu.markDirty();
        } else {
            ItemStorage recovered = targetStorage.takeItem(requests);
            for (Map.Entry<ItemKey, Long> entry : inserted.keyEntrySet()) {
                ItemKey key = entry.getKey();
                long taken = Math.min(entry.getValue(), recovered.getStorageUnsafe().getOrDefault(key, 0L));
                if (taken > 0) batch.addItem(key, taken);
            }
        }
    }

    /** 将撤回失败/回滚失败的产物尽量放回目标机器的 WITHDRAW 槽，放不下则掉落，避免销毁。 */
    private void returnTakenToTarget(
            @Nonnull Block target,
            @Nonnull BlockMenu targetMenu,
            @Nonnull IStorage targetStorage,
            @Nonnull ItemStorage taken) {
        ItemHashMap<Long> toReturn = new ItemHashMap<>(taken.getStorageUnsafe());
        ItemUtils.trim(toReturn);
        if (toReturn.isEmpty()) return;

        if (targetStorage instanceof BlockMenuStorage) {
            for (Map.Entry<ItemKey, Long> entry : toReturn.keyEntrySet()) {
                ItemKey key = entry.getKey();
                int[] slots = getTransportSlots(targetMenu, ItemTransportFlow.WITHDRAW, key.getItemStack());
                for (ItemStack stack : ItemUtils.createItems(key.getItemStack(), entry.getValue())) {
                    ItemStack leftover;
                    if (slots != null) {
                        leftover = targetMenu.pushItem(stack, slots);
                    } else {
                        leftover = stack;
                    }
                    if (leftover != null && !leftover.getType().isAir() && leftover.getAmount() > 0) {
                        target.getWorld().dropItemNaturally(target.getLocation().add(0.5, 1.0, 0.5), leftover);
                    }
                }
            }
            targetMenu.markDirty();
        } else {
            targetStorage.pushItem(toReturn);
            ItemUtils.trim(toReturn);
            dropItemMap(target, toReturn);
        }
    }

    private void dropItemMap(@Nonnull Block block, @Nonnull ItemHashMap<Long> items) {
        ItemUtils.trim(items);
        for (Map.Entry<ItemKey, Long> entry : items.keyEntrySet()) {
            for (ItemStack stack : ItemUtils.createItems(entry.getKey().getItemStack(), entry.getValue())) {
                block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 1.0, 0.5), stack);
            }
        }
    }

    /** 该分配器朝向的目标方块（流程配方实际作用的机器），SELF 视为未配置。 */
    @Nullable public Block getTargetBlock(@Nonnull Block block) {
        BlockMenu blockMenu = StorageCacheUtils.getMenu(block.getLocation());
        if (blockMenu == null) return null;
        BlockFace direction = getDirection(blockMenu);
        if (direction == BlockFace.SELF) return null;
        return block.getRelative(direction);
    }

    private boolean checkAndCleanup(@Nonnull Location location) {
        if (!running.containsKey(location)) return false;
        if (StorageCacheUtils.getMenu(location) == null) return true;
        Block block = location.getBlock();
        Block target = getTargetBlock(block);
        if (target != null && !target.getLocation().isChunkLoaded()) return true;
        if (target == null || target.getType().isAir()) {
            SlimeAEPlugin.getInstance()
                    .getLogger()
                    .log(Level.WARNING, "CookingAllocator at {0} lost target block, clearing state", location);
            clearState(location);
            return false;
        }

        return true;
    }

    @Override
    public void setDirection(@Nonnull BlockMenu blockMenu, @Nonnull BlockFace blockFace) {
        // 变更目标时解除旧占用，避免在新机器上按旧基线领取同种产物。
        if (running.containsKey(blockMenu.getLocation()) && getDirection(blockMenu) != blockFace) {
            clearState(blockMenu.getLocation());
        }
        super.setDirection(blockMenu, blockFace);
    }

    @Nonnull
    protected BlockBreakHandler onBlockBreak() {
        return new SimpleBlockBreakHandler() {

            @Override
            public void onBlockBreak(@Nonnull Block block) {
                Location loc = block.getLocation();
                clearState(loc);

                BlockMenu blockMenu = StorageCacheUtils.getMenu(loc);
                if (blockMenu == null) return;

                for (int slot : getCardSlots()) {
                    ItemStack itemStack = blockMenu.getItemInSlot(slot);
                    if (itemStack != null
                            && itemStack.getType() != Material.AIR
                            && !(SlimefunUtils.isItemSimilar(itemStack, MenuItems.CARD, true, false))) {
                        block.getWorld().dropItemNaturally(loc, itemStack);
                    }
                }
            }
        };
    }

    @Override
    public void newInstance(@Nonnull BlockMenu menu, @Nonnull Block block) {
        super.newInstance(menu, block);
        restoreState(block.getLocation());
    }

    @Override
    public boolean isSynchronized() {
        return false;
    }

    @Override
    public boolean isSupport(@Nonnull Block block, @Nonnull CraftingRecipe recipe) {
        return recipe.getCraftType().isProcess();
    }

    @Override
    public boolean canStartCrafting(@Nonnull Block block, @Nonnull CraftingRecipe recipe) {
        if (!isSupport(block, recipe)) return false;

        Location loc = block.getLocation();

        if (checkAndCleanup(loc)) return false;
        Block target = getTargetBlock(block);
        if (target == null || !target.getLocation().isChunkLoaded()) return false;
        if (target.getType().isAir()) return false;

        BlockMenu targetMenu = StorageCacheUtils.getMenu(target.getLocation());
        if (targetMenu == null) return false;

        ItemStack[] inputs = ItemUtils.trimItems(recipe.getInput());
        if (inputs.length == 0) return false;
        ItemStack[] outputs = ItemUtils.trimItems(recipe.getOutput());
        if (outputs.length == 0) return false;

        for (ItemStack input : inputs) {
            int[] inputSlots = getTransportSlots(targetMenu, ItemTransportFlow.INSERT, input);
            if (inputSlots == null
                    || !InvUtils.fitAll(targetMenu.getInventory(), new ItemStack[] {input}, inputSlots)) {
                return false;
            }
        }
        for (ItemStack output : outputs) {
            int[] outputSlots = getTransportSlots(targetMenu, ItemTransportFlow.WITHDRAW, output);
            if (outputSlots == null
                    || !InvUtils.fitAll(targetMenu.getInventory(), new ItemStack[] {output}, outputSlots)) {
                return false;
            }
        }

        return true;
    }

    @Override
    public boolean startCrafting(@Nonnull Block block, @Nonnull CraftingRecipe recipe) {
        return startCrafting(block, recipe, new ItemStorage(recipe.getInputAmounts()));
    }

    @Override
    public boolean startCrafting(@Nonnull Block block, @Nonnull CraftingRecipe recipe, @Nonnull ItemStorage batch) {
        return startCrafting(block, recipe, batch, null);
    }

    @Override
    public boolean startCrafting(
            @Nonnull Block block, @Nonnull CraftingRecipe recipe, @Nonnull ItemStorage batch, @Nullable UUID taskId) {
        Location loc;
        BlockMenu targetMenu;
        IStorage targetStorage;
        ItemStack[] inputs;
        ItemHashMap<Long> baseline;
        try {
            loc = block.getLocation();
            if (running.containsKey(loc)) return false;
            Block target = getTargetBlock(block);
            if (target == null || !target.getLocation().isChunkLoaded()) return false;
            targetMenu = StorageCacheUtils.getMenu(target.getLocation());
            if (targetMenu == null) return false;
            targetStorage = ItemUtils.getStorage(target, false, false);
            if (targetStorage == null) return false;
            inputs = Arrays.stream(ItemUtils.trimItems(recipe.getInput()))
                    .map(ItemStack::clone)
                    .toArray(ItemStack[]::new);
            baseline = getOutputAmounts(targetMenu, recipe);
        } catch (RuntimeException e) {
            // 尚未投料，保留完整 batch 交回任务。开始写入后只能按实际余量回滚。
            SlimeAEPlugin.getInstance().getLogger().log(Level.SEVERE,
                    "CookingAllocator failed to prepare craft for task " + taskId, e);
            return false;
        }
        try {
            targetStorage.pushItem(inputs);
            if (Arrays.stream(inputs).noneMatch(item -> item != null && !item.getType().isAir() && item.getAmount() > 0)) {
                RunningCraft craft = new RunningCraft(recipe, baseline, taskId);
                // saveState 最后写入运行标记。持久化失败时不发布占用，也不能遗失本批投料。
                saveState(loc, craft);
                running.put(loc, craft);
                return true;
            }
        } catch (RuntimeException e) {
            SlimeAEPlugin.getInstance().getLogger().log(Level.SEVERE,
                    "CookingAllocator failed to start craft at " + loc, e);
        }
        rollbackInsertedInputs(targetMenu, targetStorage, batch, inputs);
        return false;
    }

    @Override
    public boolean ownsCraft(@Nonnull Block block, @Nonnull CraftingRecipe recipe, @Nonnull UUID taskId) {
        RunningCraft craft = running.get(block.getLocation());
        return craft != null && (craft.taskId() == null || craft.taskId().equals(taskId))
                && craft.recipe().equals(recipe);
    }

    @Override
    public boolean isFinished(@Nonnull Block block) {
        Location loc = block.getLocation();
        RunningCraft craft = running.get(loc);
        if (craft == null || StorageCacheUtils.getMenu(loc) == null) return false;
        CraftingRecipe recipe = craft.recipe();
        if (!isSupport(block, recipe)) return false;
        Block target = getTargetBlock(block);
        if (target != null && !target.getLocation().isChunkLoaded()) return false;
        if (target == null || target.getType().isAir()) {
            clearState(loc);
            return false;
        }

        BlockMenu targetMenu = StorageCacheUtils.getMenu(target.getLocation());
        if (targetMenu == null) return false;

        ItemHashMap<Long> baseline = craft.baseline();
        for (Map.Entry<ItemKey, Long> entry : recipe.getOutputAmounts().keyEntrySet()) {
            long current = getItemAmount(targetMenu, entry.getKey().getItemStack());
            long start = baseline.getOrDefault(entry.getKey(), 0L);
            if (current - start < entry.getValue()) return false;
        }
        return true;
    }

    @Override
    @Nullable public CraftingRecipe getFinishedCraftingRecipe(@Nonnull Block block) {
        RunningCraft craft = running.get(block.getLocation());
        return craft == null ? null : craft.recipe();
    }

    @Override
    @Nonnull
    public ItemStorage finishCrafting(@Nonnull Block block) {
        Location loc = block.getLocation();
        RunningCraft craft = running.get(loc);
        if (craft == null || StorageCacheUtils.getMenu(loc) == null) return new ItemStorage();
        CraftingRecipe recipe = craft.recipe();

        Block target = getTargetBlock(block);
        if (target == null || !target.getLocation().isChunkLoaded()) return new ItemStorage();

        IStorage targetStorage = ItemUtils.getStorage(target, false, false);
        if (targetStorage == null) return new ItemStorage();
        BlockMenu targetMenu = StorageCacheUtils.getMenu(target.getLocation());
        ItemRequest[] requests = ItemUtils.createRequests(recipe.getOutputAmounts());
        ItemStorage taken = targetStorage.takeItem(requests);
        if (!taken.contains(requests)) {
            if (targetMenu != null) {
                returnTakenToTarget(target, targetMenu, targetStorage, taken);
            } else {
                ItemHashMap<Long> toReturn = new ItemHashMap<>(taken.getStorageUnsafe());
                ItemUtils.trim(toReturn);
                dropItemMap(target, toReturn);
            }
            return new ItemStorage();
        }
        clearState(loc);
        return taken;
    }

    @Override
    public void cancelCrafting(@Nonnull Block block) {
        clearState(block.getLocation());
    }

    @Override
    public void onMEBusTick(Block block, SlimefunItem item, SlimefunBlockData data) {
        checkAndCleanup(block.getLocation());
    }

    @Override
    public void onMEBusTick(
            Block block,
            SlimefunItem item,
            SlimefunBlockData data,
            me.ddggdd135.slimeae.api.abstracts.BusTickContext context) {
        checkAndCleanup(block.getLocation());
    }

    @Override
    public void onNetworkTick(Block block, NetworkInfo networkInfo) {}
}
