package com.autopilot.client.brain;

import com.autopilot.client.task.Task;

/** 计划层的一个可执行步骤：由目标拆分而来，包装一个底层技能（Task）。 */
public final class PlanStep {
    public enum Kind { MOVE, MINE, PLACE, USE, ATTACK, COLLECT, WAIT, EXPLORE, EAT, FLEE }

    private final Kind kind;
    private final String description;
    private final Task task;

    public PlanStep(Kind kind, String description, Task task) {
        this.kind = kind;
        this.description = description;
        this.task = task;
    }

    public Kind kind() {
        return this.kind;
    }

    public String description() {
        return this.description;
    }

    public Task task() {
        return this.task;
    }

    @Override
    public String toString() {
        return this.kind + ":" + this.description;
    }
}
