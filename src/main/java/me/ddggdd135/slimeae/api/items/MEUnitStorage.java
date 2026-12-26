package me.ddggdd135.slimeae.api.items;

import java.util.HashMap;
import java.util.Map;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/**
 * MEUnit 的增量缓存存储。
 *
 * <p>借鉴 NetworksExpansion 的 CellLedger：在内存中维护按 {@link ItemKey} 聚合的账本与只读视图，
 * 读库存不再每次全量遍历槽位并重做 {@code ItemStack.asOne()} 深拷贝；记录每个槽位的键与哈希，
 * 只有数量或元数据确实变化的槽位才重新构造 {@link ItemKey}，并按差值增量维护聚合账本。
 */
public final class MEUnitStorage implements IStorage {
    private final BlockMenu menu;
    private final int[] slots;
    private final ItemKey[] slotKeys;
    private final int[] slotAmounts;
    private final int[] slotHashes;
    private final ItemHashMap<Long> cached = new ItemHashMap<>();
    private boolean initialized;

    public MEUnitStorage(@Nonnull BlockMenu menu, @Nonnull int[] slots) {
        this.menu = menu;
        this.slots = slots.clone();
        this.slotKeys = new ItemKey[slots.length];
        this.slotAmounts = new int[slots.length];
        this.slotHashes = new int[slots.length];
    }

    @Nonnull public BlockMenu getMenu() {
        return menu;
    }

    /** 未变化的槽位只做一次廉价 hash 比较，不构造 ItemKey、不做 asOne 深拷贝。 */
    private synchronized void syncSlots() {
        for (int i = 0; i < slots.length; i++) {
            ItemStack item = menu.getItemInSlot(slots[i]);
            int amount = item == null || item.getType().isAir() ? 0 : item.getAmount();
            int hash = amount == 0 ? 0 : item.hashCode();
            if (initialized && amount == slotAmounts[i] && hash == slotHashes[i]) continue;

            ItemKey oldKey = slotKeys[i];
            int oldAmount = slotAmounts[i];
            if (oldKey != null && oldAmount > 0) adjust(oldKey, -oldAmount);

            ItemKey newKey = amount == 0 ? null : new ItemKey(item);
            if (newKey != null) adjust(newKey, amount);
            slotKeys[i] = newKey;
            slotAmounts[i] = amount;
            slotHashes[i] = hash;
        }
        initialized = true;
    }

    private void adjust(@Nonnull ItemKey key, long delta) {
        Long current = cached.getKey(key);
        long next = (current != null ? current : 0L) + delta;
        if (next <= 0) cached.removeKey(key);
        else cached.putKey(key, next);
    }

    @Override
    public synchronized void pushItem(@Nonnull ItemStackCache itemStackCache) {
        syncSlots();
        ItemStack itemStack = itemStackCache.getItemStack();
        ItemKey key = itemStackCache.getItemKey();
        int remaining = itemStack.getAmount();
        if (remaining <= 0 || itemStack.getType().isAir()) return;
        int maxStack = itemStack.getMaxStackSize();

        // 先叠加已有同类槽，再占用空槽；只更新受影响槽位的账本。
        for (int pass = 0; pass < 2 && remaining > 0; pass++) {
            for (int i = 0; i < slots.length && remaining > 0; i++) {
                int current = slotAmounts[i];
                if (pass == 0) {
                    if (current <= 0 || current >= maxStack || !key.equals(slotKeys[i])) continue;
                    int add = Math.min(remaining, maxStack - current);
                    ItemStack live = menu.getItemInSlot(slots[i]);
                    live.setAmount(current + add);
                    slotAmounts[i] = current + add;
                    slotHashes[i] = live.hashCode();
                    adjust(key, add);
                    remaining -= add;
                } else {
                    if (current > 0) continue;
                    int add = Math.min(remaining, maxStack);
                    ItemStack copy = itemStack.clone();
                    copy.setAmount(add);
                    menu.replaceExistingItem(slots[i], copy);
                    slotKeys[i] = key;
                    slotAmounts[i] = add;
                    slotHashes[i] = copy.hashCode();
                    adjust(key, add);
                    remaining -= add;
                }
            }
        }
        if (remaining != itemStack.getAmount()) {
            itemStack.setAmount(remaining);
            menu.markDirty();
        }
    }

    @Override
    public synchronized boolean contains(@Nonnull ItemRequest[] requests) {
        syncSlots();
        for (ItemRequest request : requests) {
            if (request.getAmount() <= 0) continue;
            Long have = cached.getKey(request.getKey());
            if (have == null || have < request.getAmount()) return false;
        }
        return true;
    }

    @Override
    public synchronized @Nonnull ItemStorage takeItem(@Nonnull ItemRequest[] requests) {
        syncSlots();
        // 与其他 IStorage.takeItem 一致：尽力取走本存储实际拥有的部分。
        // 网络总库存可能分散在 ME 单元与存储元件等多个存储中，若这里要求单一存储
        // 满足全部需求，StorageCollection 就无法把各存储的部分库存合并起来。
        Map<ItemKey, Long> needed = new HashMap<>();
        for (ItemRequest request : requests) {
            if (request.getAmount() > 0) {
                needed.merge(request.getKey(), request.getAmount(), Long::sum);
            }
        }
        Map<ItemKey, Long> remaining = new HashMap<>();
        for (Map.Entry<ItemKey, Long> entry : needed.entrySet()) {
            Long have = cached.getKey(entry.getKey());
            if (have != null && have > 0) {
                remaining.put(entry.getKey(), Math.min(have, entry.getValue()));
            }
        }
        if (remaining.isEmpty()) return new ItemStorage();

        ItemStorage found = new ItemStorage();
        boolean changed = false;
        for (int i = 0; i < slots.length && !remaining.isEmpty(); i++) {
            ItemKey key = slotKeys[i];
            if (key == null) continue;
            Long need = remaining.get(key);
            if (need == null || need <= 0) continue;

            int current = slotAmounts[i];
            int taken = (int) Math.min(current, need);
            if (taken <= 0) continue;
            if (taken >= current) {
                menu.replaceExistingItem(slots[i], new ItemStack(Material.AIR));
                slotKeys[i] = null;
                slotAmounts[i] = 0;
                slotHashes[i] = 0;
            } else {
                ItemStack live = menu.getItemInSlot(slots[i]);
                live.setAmount(current - taken);
                slotAmounts[i] = current - taken;
                slotHashes[i] = live.hashCode();
            }
            adjust(key, -taken);
            found.addItem(key, taken);
            long left = need - taken;
            if (left <= 0) remaining.remove(key);
            else remaining.put(key, left);
            changed = true;
        }
        if (changed) menu.markDirty();
        return found;
    }

    @Override
    public synchronized @Nonnull ItemHashMap<Long> getStorageUnsafe() {
        syncSlots();
        return cached;
    }
}
