package me.ddggdd135.slimeae.api.items;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;

/** 仅保存最近的失败摘要。等待名额和正在读取不会被判为故障，也不会持有异常、物品或库存。 */
final class ColdLoadDiagnostics {
    private static final long REPORT_INTERVAL_MS = TimeUnit.MINUTES.toMillis(1);
    private final Map<UUID, Failure> failures = BoundedCache.create(4096);
    private final Map<UUID, Long> viewReports = BoundedCache.create(4096);
    private final ColdLoadAdmission loads;
    private final ColdLoadCircuitBreaker breaker;
    private final long backoffMs;

    ColdLoadDiagnostics(ColdLoadAdmission loads, ColdLoadCircuitBreaker breaker, long backoffMs) {
        this.loads = loads;
        this.breaker = breaker;
        this.backoffMs = backoffMs;
    }

    private record Failure(String reason, int customCount, int processed, int total,
                           long failedAt, long reportedAt, int attempts, Long tplId, boolean open) {}

    /** 每次失败都要更新退避时间，但同一故障只定期输出。熔断开启时立即报告。 */
    boolean recordFailure(UUID uuid, ColdLoadAdmission.Ticket ticket, String reason, long now) {
        Failure previous = failures.get(uuid);
        Long tplId = breaker.getFailedTplId(uuid);
        boolean open = breaker.isOpen(uuid);
        boolean changed = previous == null || !reason.equals(previous.reason) || previous.open != open
                || !Objects.equals(tplId, previous.tplId);
        boolean report = changed || now - previous.reportedAt >= REPORT_INTERVAL_MS;
        failures.put(uuid, new Failure(reason, ticket.customCount, ticket.processedRows(), ticket.totalRows(),
                now, report ? now : previous.reportedAt, previous == null ? 1 : previous.attempts + 1, tplId, open));
        return report;
    }

    boolean inBackoff(UUID uuid, long now) {
        Failure failure = failures.get(uuid);
        return failure != null && now - failure.failedAt < backoffMs;
    }

    boolean hasFailed(UUID uuid) {
        return failures.containsKey(uuid) || breaker.isOpen(uuid);
    }

    /** 命令与后台读取分别限频，保证刚触发熔断后第一次手持查看也会有日志。 */
    boolean shouldReportView(UUID uuid, long now) {
        Long last = viewReports.get(uuid);
        if (last != null && now - last < REPORT_INTERVAL_MS) return false;
        viewReports.put(uuid, now);
        return true;
    }

    String describe(@Nullable UUID uuid, long now) {
        int busy = loads.inFlight();
        String slots = "，异步名额=" + busy + "/" + loads.limit() + "，排队=" + loads.queued();
        if (uuid == null) return "元件 UUID 无效" + slots;
        var ticket = loads.current(uuid);
        Failure failure = failures.get(uuid);
        int count = ticket != null ? ticket.customCount : failure != null ? failure.customCount : -1;
        int processed = ticket != null ? ticket.processedRows() : failure != null ? failure.processed : 0;
        int total = ticket != null ? ticket.totalRows() : failure != null ? failure.total : -1;
        long retryAt = Math.max(breaker.nextProbeAt(uuid), failure == null ? 0 : failure.failedAt + backoffMs);
        String stage;
        if (ticket != null) {
            stage = ticket.stage + "，本次耗时=" + Math.max(0, now - ticket.startedAt) + "ms";
        } else if (retryAt > now) {
            stage = breaker.isOpen(uuid) ? "等待熔断探测" : "失败退避";
        } else {
            stage = busy >= loads.limit() ? "等待异步名额" : "等待下次请求";
        }
        String details = "阶段=" + stage + slots;
        if (total >= 0) details += "，进度=" + processed + "/" + total;
        if (count >= 0) details += "，CUSTOM=" + count;
        if (failure != null) {
            details += "，最近失败=" + failure.reason + "，连续失败=" + failure.attempts;
        }
        Long tplId = breaker.getFailedTplId(uuid);
        if (tplId != null) details += "，上次解析失败 tpl_id=" + tplId + "，模板失败=" + breaker.getFailureCount(uuid);
        details += "，熔断=" + (breaker.isOpen(uuid) ? "开启" : "关闭");
        if (retryAt > now) details += "，下次可重试=" + (retryAt - now) + "ms 后";
        return details;
    }

    void clear(UUID uuid) {
        failures.remove(uuid);
        viewReports.remove(uuid);
    }

    void clearAll() {
        failures.clear();
        viewReports.clear();
    }
}
