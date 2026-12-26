package me.ddggdd135.slimeae.integrations.networks;

/** 只记成功同步过的状态。变化时总要写前校验，空闲时每 20 个服务器 tick 重新确认。 */
final class QuantumSyncState {
    private boolean synced;
    private int checkedTick;
    private long amount;
    private boolean voidExcess;
    private long customMax;

    boolean changed(long amount, boolean voidExcess, long customMax) {
        return !synced || this.amount != amount || this.voidExcess != voidExcess || this.customMax != customMax;
    }

    boolean recheckDue(int tick) {
        return !synced || tick - checkedTick >= 20;
    }

    void confirm(int tick, long amount, boolean voidExcess, long customMax) {
        synced = true;
        checkedTick = tick;
        this.amount = amount;
        this.voidExcess = voidExcess;
        this.customMax = customMax;
    }
}
