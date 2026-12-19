package com.autopilot.client.task;

import com.autopilot.client.core.AutopilotContext;

/** 持续使用当前手持物品指定 tick（进食、蓄力拉弓、喝药水等）。 */
public final class HoldUseItemTask implements Task {
    private int remaining;

    public HoldUseItemTask(int ticks) {
        this.remaining = Math.max(1, ticks);
    }

    @Override
    public TaskResult tick(AutopilotContext ctx) {
        ctx.interaction.useSelectedItem();
        this.remaining--;
        return this.remaining <= 0 ? TaskResult.SUCCESS : TaskResult.RUNNING;
    }

    @Override
    public String describe() {
        return "HoldUse(" + this.remaining + ")";
    }
}
