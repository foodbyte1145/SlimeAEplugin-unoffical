package me.ddggdd135.slimeae.api.events;

import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.api.enums.AETaskType;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public class AEPostTaskEvent extends Event {
    private static HandlerList handlerList = new HandlerList();
    private AETaskType taskType;

    public AEPostTaskEvent(@Nonnull AETaskType taskType) {
        // 与 AEPreTaskEvent 一致：主线程任务为同步事件，数据保存等异步任务为异步事件
        super(!Bukkit.isPrimaryThread());
        this.taskType = taskType;
    }

    @Override
    public @Nonnull HandlerList getHandlers() {
        return handlerList;
    }

    @Nonnull
    public AETaskType getTaskType() {
        return taskType;
    }
}
