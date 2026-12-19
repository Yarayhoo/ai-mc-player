package com.autopilot.client.task;

import com.autopilot.client.core.AutopilotContext;

/** 丢弃物品（Q 键）；slot 为 -1 表示当前手持。 */
public final class DropItemTask implements Task {
    private final int slot;

    public DropItemTask(int slot) {
        this.slot = slot;
    }

    @Override
    public TaskResult tick(AutopilotContext ctx) {
        ctx.inventory.dropItem(this.slot);
        return TaskResult.SUCCESS;
    }

    @Override
    public String describe() {
        return "DropItem(slot=" + this.slot + ")";
    }
}
