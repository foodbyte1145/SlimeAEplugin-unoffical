package me.ddggdd135.slimeae.api.autocraft;

import java.util.UUID;
import java.util.logging.Level;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.utils.ColorService;
import me.ddggdd135.slimeae.utils.ToastUtils;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** 已提交订单的中断原因。持久化使用枚举名，不把设备异常或存档原文展示给玩家。 */
public enum CraftInterruption {
    CANCELLED("任务已取消"),
    MANUAL("手动取消"),
    FORCED("强制取消"),
    DEVICE_LOST("设备占用丢失"),
    INPUT_ROLLBACK("投料回收不全"),
    DEPENDENCY_BLOCKED("前置步骤受阻"),
    STALLED("合成长时间停滞"),
    SETTLEMENT_FAILED("任务结算失败"),
    SUSPEND_FAILED("任务挂起失败"),
    INVALID_RECIPE("配方失效"),
    RESTORE_FAILED("任务恢复失败"),
    EXPIRED("挂起超时");

    private final String reason;

    CraftInterruption(String reason) {
        this.reason = reason;
    }

    /** 只通知下单者。通知失败不能打断任务结算，也不能让恢复流程再次退款。 */
    public void notifyOwner(UUID taskId, @Nullable UUID owner, @Nullable CraftingRecipe recipe) {
        if (owner == null) return;
        try {
            if (Bukkit.isPrimaryThread()) {
                send(taskId, owner, recipe);
            } else {
                Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> send(taskId, owner, recipe));
            }
        } catch (RuntimeException | LinkageError e) {
            SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "无法安排合成中断通知 " + taskId, e);
        }
    }

    private void send(UUID taskId, UUID owner, @Nullable CraftingRecipe recipe) {
        try {
            Player player = Bukkit.getPlayer(owner);
            if (player == null || !player.isOnline()) return;
            try {
                ItemStack[] outputs = recipe == null ? null : recipe.getOutput();
                ItemStack icon = outputs != null && outputs.length > 0 && outputs[0] != null
                        ? outputs[0] : new ItemStack(Material.BARRIER);
                ToastUtils.sendToast(player, icon, "&c任务中断！原因：" + reason);
            } catch (RuntimeException | LinkageError e) {
                SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "无法显示合成中断提示 " + taskId, e);
            }
            player.playSound(player.getLocation(), "block.anvil.land", 1.0f, 1.0f);
            if (this == STALLED || this == DEPENDENCY_BLOCKED) {
                player.sendMessage(ColorService.component("&c合成任务无法推进，已停止并退回任务持有的物品。请检查设备与样板。"));
            }
        } catch (RuntimeException | LinkageError e) {
            SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "无法通知合成任务中断 " + taskId, e);
        }
    }
}
