package com.autopilot.client.task;

import com.autopilot.client.core.AutopilotContext;

/** 潜行指定 tick（用于边缘安全放置或避免坠落）；结束时自动释放。 */
public final class SneakTask implements Task {
    private final boolean sneak;
    private int remaining;

    public SneakTask(boolean sneak) {
        this(sneak, 20);
    }

    public SneakTask(boolean sneak, int ticks) {
        this.sneak = sneak;
        this.remaining = Math.max(1, ticks);
    }

    @Override
    public TaskResult tick(AutopilotContext ctx) {
        ctx.interaction.setSneaking(this.sneak);
        this.remaining--;
        if (this.remaining <= 0 && this.sneak) {
            ctx.interaction.setSneaking(false);
        }
        return this.remaining <= 0 ? TaskResult.SUCCESS : TaskResult.RUNNING;
    }

    @Override
    public String describe() {
        return "Sneak(" + this.sneak + ")";
    }
}
