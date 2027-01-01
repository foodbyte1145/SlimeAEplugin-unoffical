package me.ddggdd135.slimeae.api.autocraft;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import org.bukkit.Location;

public class CraftStep {
    private final CraftingRecipe recipe;
    private long amount;
    private final Set<Location> runningDevices = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private int virtualRunning;
    private int virtualProcess;

    public CraftStep(@Nonnull CraftingRecipe recipe, long amount) {
        this.recipe = recipe;
        this.amount = amount;
    }

    @Nonnull
    public CraftingRecipe getRecipe() {
        return recipe;
    }

    public long getAmount() {
        return amount;
    }

    public void setAmount(long amount) {
        this.amount = amount;
    }

    public void decreaseAmount(long value) {
        this.amount -= value;
    }

    public int getRunning() {
        return runningDevices.size();
    }

    public void addRunningDevice(@Nonnull Location location) {
        runningDevices.add(location);
    }

    public void removeRunningDevice(@Nonnull Location location) {
        runningDevices.remove(location);
    }

    @Nonnull
    public Set<Location> getRunningDevices() {
        return Collections.unmodifiableSet(runningDevices);
    }

    public void setRunning(int running) {
        // no-op kept for compatibility
    }

    public void incrementRunning() {
        // no-op - use addRunningDevice instead
    }

    public void decrementRunning() {
        // no-op - use removeRunningDevice instead
    }

    public int getVirtualRunning() {
        return virtualRunning;
    }

    public void setVirtualRunning(int virtualRunning) {
        this.virtualRunning = virtualRunning;
    }

    public int getVirtualProcess() {
        return virtualProcess;
    }

    public void setVirtualProcess(int virtualProcess) {
        this.virtualProcess = virtualProcess;
    }

    public void addVirtualProcess(int value) {
        this.virtualProcess = (int) Math.min((long) this.virtualProcess + Math.max(0, value), Integer.MAX_VALUE);
    }

    /** 已经完成但暂时缺电的批次不能继续占用速度，也不能将多余进度留给下一批。 */
    int advanceVirtual(int available, int maxDevices) {
        if (available <= 0 || maxDevices <= 0 || virtualRunning <= 0) return 0;
        long outstanding = Math.min(Integer.MAX_VALUE, virtualRunning * 4L) - virtualProcess;
        if (outstanding <= 0) return 0;
        int granted = (int) Math.min(Math.min(available, maxDevices * 4L), outstanding);
        virtualProcess += granted;
        return granted;
    }

    /** 任务锁内调用。按实际持有量限制并发，返还的模具在上一批完成后才能再次投入。 */
    boolean launchVirtual(ItemStorage storage, int maxDevices) {
        long batches = Math.min(amount, (long) maxDevices - virtualRunning);
        if (batches <= 0) return false;
        ItemHashMap<Long> inputs = recipe.getInputAmounts();
        for (Map.Entry<ItemKey, Long> entry : inputs.keyEntrySet()) {
            long cost = entry.getValue();
            if (cost <= 0) throw new IllegalArgumentException("配方输入数量必须为正数");
            batches = Math.min(batches, storage.getStorageUnsafe().getOrDefault(entry.getKey(), 0L) / cost);
            if (batches <= 0) return false;
        }
        ItemRequest[] requests = new ItemRequest[inputs.size()];
        int i = 0;
        for (Map.Entry<ItemKey, Long> entry : inputs.keyEntrySet()) {
            requests[i++] = new ItemRequest(entry.getKey(), Math.multiplyExact(entry.getValue(), batches));
        }
        storage.takeItem(requests);
        virtualRunning = Math.toIntExact(virtualRunning + batches);
        amount -= batches;
        return true;
    }

    void completeVirtual(ItemStorage storage, int batches) {
        if (batches <= 0 || batches > virtualRunning || batches > virtualProcess / 4) {
            throw new IllegalArgumentException("虚拟合成完成次数超过已投入的批次或进度");
        }
        credit(storage, recipe.getOutputAmounts(), batches);
        virtualProcess -= batches * 4;
        virtualRunning -= batches;
        if (virtualRunning == 0) virtualProcess = 0;
    }

    /** 挂起、恢复和取消共用。已经完成的批次只保留产物，真实设备的投料不在此处退还。 */
    public void rewindVirtual(ItemStorage storage) {
        if (virtualRunning <= 0) return;
        long pending = Math.addExact(amount, virtualRunning);
        credit(storage, recipe.getInputAmounts(), virtualRunning);
        amount = pending;
        virtualRunning = 0;
        virtualProcess = 0;
    }

    /** 先校验整批再入账，防止某种材料溢出时留下部分退款或产物。 */
    static void credit(ItemStorage storage, ItemHashMap<Long> items, int batches) {
        checkCredit(storage, items, batches);
        for (Map.Entry<ItemKey, Long> entry : items.keyEntrySet()) {
            storage.addItem(entry.getKey(), Math.multiplyExact(entry.getValue(), batches));
        }
    }

    static void checkCredit(ItemStorage storage, ItemHashMap<Long> items, int batches) {
        if (batches <= 0) throw new IllegalArgumentException("合成批次必须为正数");
        for (Map.Entry<ItemKey, Long> entry : items.keyEntrySet()) {
            if (entry.getValue() <= 0) throw new IllegalArgumentException("入账物品数量必须为正数");
            long added = Math.multiplyExact(entry.getValue(), batches);
            Math.addExact(storage.getStorageUnsafe().getOrDefault(entry.getKey(), 0L), added);
        }
    }

    public boolean isIdle() {
        return runningDevices.isEmpty() && virtualRunning <= 0;
    }

    public boolean isCompleted() {
        return amount <= 0 && isIdle();
    }
}
