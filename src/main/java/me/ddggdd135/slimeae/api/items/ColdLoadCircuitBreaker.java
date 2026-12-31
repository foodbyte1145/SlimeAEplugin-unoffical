package me.ddggdd135.slimeae.api.items;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;

/**
 * 存储元件冷加载熔断器。
 *
 * <p>针对「某元件引用的 tpl_id 无法解析」这类不会随重试自愈的永久性故障：
 * 连续失败达到阈值后打开熔断，停止自动重试，仅每隔 probeIntervalMs 放行一次半开探测；
 * 探测成功则自动闭合，管理命令清缓存时也可显式复位。
 *
 * <p>纯内存状态机，不依赖 Bukkit 调度器，可直接单测。
 */
public final class ColdLoadCircuitBreaker {
    private static final int MAX_TRACKED_CELLS = 4096;

    private final int failureThreshold;
    private final long probeIntervalMs;
    private final ConcurrentHashMap<UUID, State> states = new ConcurrentHashMap<>();

    public ColdLoadCircuitBreaker(int failureThreshold, long probeIntervalMs) {
        if (failureThreshold < 1) throw new IllegalArgumentException("failureThreshold must be >= 1");
        if (probeIntervalMs < 0) throw new IllegalArgumentException("probeIntervalMs must be >= 0");
        this.failureThreshold = failureThreshold;
        this.probeIntervalMs = probeIntervalMs;
    }

    /** 记录一次故障处理后的结果，供调用方决定是否输出一次性报告。 */
    public record FailureOutcome(boolean firstReport, boolean newlyOpened, int failures, long tplId) {}

    private static final class State {
        long tplId;
        long lastFailureMs;
        long lastProbeMs;
        int failures;
        boolean open;

        State(long tplId, long nowMs) {
            this.tplId = tplId;
            this.lastFailureMs = nowMs;
            this.lastProbeMs = nowMs;
        }
    }

    /** 返回是否允许本次冷加载尝试；熔断打开时仅在探测间隔到期后放行一次半开探测。 */
    public boolean allowAttempt(@Nonnull UUID uuid, long nowMs) {
        State state = states.get(uuid);
        if (state == null || !state.open) return true;
        synchronized (state) {
            if (!state.open) return true;
            if (nowMs - state.lastProbeMs < probeIntervalMs) return false;
            state.lastProbeMs = nowMs;
            return true;
        }
    }

    /** 记录一次永久性的模板解析失败。 */
    @Nonnull public FailureOutcome recordTemplateFailure(@Nonnull UUID uuid, long tplId, long nowMs) {
        evictIfNeeded(uuid);
        State state = states.computeIfAbsent(uuid, key -> new State(tplId, nowMs));
        synchronized (state) {
            state.tplId = tplId;
            state.lastFailureMs = nowMs;
            state.failures++;
            boolean firstReport = state.failures == 1;
            boolean newlyOpened = false;
            if (!state.open && state.failures >= failureThreshold) {
                state.open = true;
                state.lastProbeMs = nowMs;
                newlyOpened = true;
            }
            return new FailureOutcome(firstReport, newlyOpened, state.failures, state.tplId);
        }
    }

    /** 冷加载成功：闭合熔断并清除失败计数。 */
    public void recordSuccess(@Nonnull UUID uuid) {
        states.remove(uuid);
    }

    /** 管理命令清缓存或修复数据后手动复位。 */
    public void reset(@Nonnull UUID uuid) {
        states.remove(uuid);
    }

    public void resetAll() {
        states.clear();
    }

    public boolean isOpen(@Nonnull UUID uuid) {
        State state = states.get(uuid);
        return state != null && state.open;
    }

    /** 只读探测时间，诊断不能像 allowAttempt 那样消耗半开探测机会。 */
    long nextProbeAt(@Nonnull UUID uuid) {
        State state = states.get(uuid);
        if (state == null) return 0;
        synchronized (state) {
            return state.open ? state.lastProbeMs + probeIntervalMs : 0;
        }
    }

    /** 返回该元件最近一次解析失败的 tplId，未记录时返回 null。 */
    public Long getFailedTplId(@Nonnull UUID uuid) {
        State state = states.get(uuid);
        return state == null ? null : state.tplId;
    }

    public int getFailureCount(@Nonnull UUID uuid) {
        State state = states.get(uuid);
        return state == null ? 0 : state.failures;
    }

    /** 返回已触发熔断的元件 UUID 快照，供诊断使用。 */
    @Nonnull public Set<UUID> getOpenCells() {
        Set<UUID> result = new HashSet<>();
        for (var entry : states.entrySet()) {
            if (entry.getValue().open) result.add(entry.getKey());
        }
        return result;
    }

    private void evictIfNeeded(@Nonnull UUID uuid) {
        if (states.size() < MAX_TRACKED_CELLS || states.containsKey(uuid)) return;
        UUID oldest = null;
        long oldestMs = Long.MAX_VALUE;
        for (var entry : states.entrySet()) {
            State state = entry.getValue();
            synchronized (state) {
                if (state.lastFailureMs < oldestMs) {
                    oldestMs = state.lastFailureMs;
                    oldest = entry.getKey();
                }
            }
        }
        if (oldest != null) states.remove(oldest);
    }
}
