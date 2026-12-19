package me.ddggdd135.slimeae.api.events;

import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.api.enums.AETaskType;
import org.bukkit.event.Cancellable;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public class AEPreTaskEvent extends Event implements Cancellable {
    private static HandlerList handlerList = new HandlerList();
    private boolean cancelled;
    private AETaskType taskType;

    public AEPreTaskEvent(@Nonnull AETaskType taskType) {
        // 网络任务在主线程触发、数据保存任务在异步线程触发：按当前线程动态标记，
        // 避免 Paper 的 "may only be triggered asynchronously" 校验拒绝主线程触发
        super(!Bukkit.isPrimaryThread());
        this.taskType = taskType;
    }

    @Override
    public @Nonnull HandlerList getHandlers() {
        return handlerList;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean b) {
        cancelled = b;
    }

    @Nonnull
    public AETaskType getTaskType() {
        return taskType;
    }
}
