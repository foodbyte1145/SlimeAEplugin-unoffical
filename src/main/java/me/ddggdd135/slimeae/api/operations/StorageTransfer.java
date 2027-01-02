package me.ddggdd135.slimeae.api.operations;

import java.util.function.Consumer;
import java.util.logging.Level;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IStorage;
import me.ddggdd135.slimeae.api.items.ItemHashMap;
import me.ddggdd135.slimeae.api.items.ItemInfo;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemRequest;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.api.items.MEStorageCellCache;
import me.ddggdd135.slimeae.api.items.StorageCollection;
import me.ddggdd135.slimeae.core.NetworkInfo;

/** 搬运只持有本次实际取出的物品。每次交付扣减余额，未交付的部分在退出时统一退回。 */
public final class StorageTransfer {
    private StorageTransfer() {}

    public static void deliver(IStorage source, NetworkInfo info, ItemRequest[] requests,
                               Consumer<ItemHashMap<Long>> transfer) {
        ItemStorage held = new ItemStorage();
        try {
            if (source instanceof StorageCollection collection) collection.takeInto(requests, held);
            else held = source.takeItem(requests);
            transfer.accept(held.getStorageUnsafe());
        } finally {
            for (var entry : held.getStorageUnsafe().keyEntrySet()) {
                if (entry.getValue() <= 0) continue;
                ItemInfo remainder = new ItemInfo(entry.getKey(), entry.getValue());
                try {
                    if (source instanceof StorageCollection collection) collection.returnItem(remainder);
                    else if (source instanceof MEStorageCellCache cell) cell.returnItem(remainder);
                    else source.pushItem(remainder);
                } catch (RuntimeException e) {
                    SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "搬运余量退回失败，转入网络临时库存", e);
                } finally {
                    if (!remainder.isEmpty()) holdRemainder(info, entry.getKey(), remainder.getAmount());
                }
            }
        }
    }

    static void holdRemainder(NetworkInfo info, ItemKey key, long amount) {
        info.getTempStorage().addItem(key, amount, true);
        info.getStorage().invalidateStorageCache();
    }
}
