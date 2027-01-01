package me.ddggdd135.slimeae.api.interfaces;

import java.util.UUID;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import org.bukkit.block.Block;

public interface IMERealCraftDevice extends IMECraftDevice {
    boolean canStartCrafting(@Nonnull Block block, @Nonnull CraftingRecipe recipe);

    boolean startCrafting(@Nonnull Block block, @Nonnull CraftingRecipe recipe);

    /**
     * 交接已经从任务扣除的一批材料。返回 false 时，batch 只能保留未投入或实际回收的物品。
     * 原有设备沿用整批接收或整批拒绝的约定。
     */
    default boolean startCrafting(@Nonnull Block block, @Nonnull CraftingRecipe recipe, @Nonnull ItemStorage batch) {
        return startCrafting(block, recipe);
    }

    /** 新设备可记录订单身份，旧实现仍按原有整批交接约定启动。 */
    default boolean startCrafting(
            @Nonnull Block block, @Nonnull CraftingRecipe recipe, @Nonnull ItemStorage batch, @Nullable UUID taskId) {
        return startCrafting(block, recipe, batch);
    }

    /** 只在设备数据已加载时调用。旧实现可能只在完成时才公开配方，不能将其空值视为失联。 */
    default boolean ownsCraft(@Nonnull Block block, @Nonnull CraftingRecipe recipe, @Nonnull UUID taskId) {
        return true;
    }

    boolean isFinished(@Nonnull Block block);

    @Nullable CraftingRecipe getFinishedCraftingRecipe(@Nonnull Block block);

    @Nonnull
    ItemStorage finishCrafting(@Nonnull Block block);

    /** 取消正在进行的合成任务：清理设备侧占用状态，不销毁设备容器内已放入的物品。 */
    default void cancelCrafting(@Nonnull Block block) {}
}
