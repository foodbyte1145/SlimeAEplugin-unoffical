package me.ddggdd135.slimeae.api.autocraft;

import static me.ddggdd135.slimeae.api.autocraft.CraftPlanningException.Reason.*;

/** 整个订单共享，分支回退、缺料模拟和可合成量探测均不重置额度。 */
final class PlanningBudget {
    private int remaining;

    PlanningBudget() {
        this(1_000_000);
    }

    PlanningBudget(int remaining) {
        this.remaining = remaining;
    }

    void spend() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CraftPlanningException(INTERRUPTED, "合成规划已中断");
        }
        if (--remaining < 0) {
            throw new CraftPlanningException(BUDGET, "合成规划超出计算上限，请减少数量或简化样板链");
        }
    }
}
