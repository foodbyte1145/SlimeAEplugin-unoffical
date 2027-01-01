package me.ddggdd135.slimeae.api.exceptions;

import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.api.items.ItemHashMap;

public class NoEnoughMaterialsException extends RuntimeException {
    private final ItemHashMap<Long> missingMaterials;
    private final long craftableBatches;
    private final long craftableProducts;

    public NoEnoughMaterialsException(@Nonnull ItemHashMap<Long> missingMaterials) {
        this(missingMaterials, 0);
    }

    public NoEnoughMaterialsException(@Nonnull ItemHashMap<Long> missingMaterials, long craftableBatches) {
        this(missingMaterials, craftableBatches, 0);
    }

    public NoEnoughMaterialsException(
            @Nonnull ItemHashMap<Long> missingMaterials, long craftableBatches, long craftableProducts) {
        super(null, null, true, false); // 禁用栈跟踪捕获，避免性能开销
        this.missingMaterials = missingMaterials;
        this.craftableBatches = craftableBatches;
        this.craftableProducts = craftableProducts;
    }

    public long getCraftableBatches() {
        return craftableBatches;
    }

    /** 成品订单的可选净增量。未请求试算或没有可行订单时为零。 */
    public long getCraftableProducts() {
        return craftableProducts;
    }

    @Nonnull
    public ItemHashMap<Long> getMissingMaterials() {
        return missingMaterials;
    }
}
