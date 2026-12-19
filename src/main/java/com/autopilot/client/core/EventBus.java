package com.autopilot.client.core;

import java.util.concurrent.atomic.AtomicBoolean;

/** 跨层事件标志（技能层/任务层 → 计划层/目标层），用于事件驱动决策，避免固定频率轮询 LLM。 */
public final class EventBus {
    public final AtomicBoolean stuck = new AtomicBoolean(false);
    public final AtomicBoolean taskFailed = new AtomicBoolean(false);
    public final AtomicBoolean hostileSpotted = new AtomicBoolean(false);
    public final AtomicBoolean healthDropped = new AtomicBoolean(false);
    public final AtomicBoolean nightfall = new AtomicBoolean(false);
    public final AtomicBoolean goalChanged = new AtomicBoolean(false);

    /** 读取并清除标志。 */
    public boolean consume(AtomicBoolean flag) {
        return flag.getAndSet(false);
    }

    public void resetAll() {
        this.stuck.set(false);
        this.taskFailed.set(false);
        this.hostileSpotted.set(false);
        this.healthDropped.set(false);
        this.nightfall.set(false);
        this.goalChanged.set(false);
    }
}
