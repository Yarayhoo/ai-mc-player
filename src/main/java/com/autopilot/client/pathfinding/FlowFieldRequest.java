package com.autopilot.client.pathfinding;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** 一次异步距离场计算请求的句柄；主线程轮询 {@link #pollField()} 取结果。 */
public final class FlowFieldRequest {
    public enum Status { PENDING, DONE, CANCELLED }

    private final AtomicReference<Status> status = new AtomicReference<>(Status.PENDING);
    private final AtomicReference<FlowField> field = new AtomicReference<>();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    FlowFieldRequest() {
    }

    public void complete(FlowField f) {
        this.field.set(f);
        this.status.set(Status.DONE);
    }

    public void cancel() {
        this.cancelled.set(true);
        this.status.set(Status.CANCELLED);
    }

    public boolean isCancelled() {
        return this.cancelled.get();
    }

    public boolean isDone() {
        Status s = this.status.get();
        return s == Status.DONE || s == Status.CANCELLED;
    }

    /** 非阻塞取结果；未完成返回 null。 */
    public FlowField pollField() {
        return this.status.get() == Status.DONE ? this.field.get() : null;
    }
}
