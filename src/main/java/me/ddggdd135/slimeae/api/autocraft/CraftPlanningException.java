package me.ddggdd135.slimeae.api.autocraft;

/** 可直接给下单者展示的规划失败。材料不足另带缺口明细。 */
public final class CraftPlanningException extends RuntimeException {
    public enum Reason {
        INVALID, UNAVAILABLE, CYCLE, OVERFLOW, BUDGET, INTERRUPTED, CHANGED, BUSY
    }

    private final Reason reason;

    public CraftPlanningException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
