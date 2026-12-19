package com.autopilot.client.pathfinding;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;

/** 一次异步寻路请求的句柄；主线程轮询 {@link #pollPath()} 取结果。 */
public final class PathRequest {
    public enum Status { PENDING, DONE, CANCELLED }

    private final BlockPos start;
    private final BlockPos goal;
    private final AtomicReference<Status> status = new AtomicReference<>(Status.PENDING);
    private final AtomicReference<Path> path = new AtomicReference<>();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    PathRequest(BlockPos start, BlockPos goal) {
        this.start = start;
        this.goal = goal;
    }

    public void complete(Path p) {
        this.path.set(p);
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
    public Path pollPath() {
        return this.status.get() == Status.DONE ? this.path.get() : null;
    }

    public BlockPos start() {
        return this.start;
    }

    public BlockPos goal() {
        return this.goal;
    }
}
