package com.autopilot.client.pathfinding;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

/**
 * 寻路服务：把距离场计算移出渲染线程。
 * - 异步：主线程捕获多层高度图快照 → 后台单线程反向 BFS 计算距离场（带时间预算）→ 结果存于句柄供主线程轮询。
 * - 同步：{@link #findSync} 供关闭异步时回退（仍在主线程执行，请谨慎）。
 */
public final class AsyncPathfinder {
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "autopilot-pathfinder");
        t.setDaemon(true);
        return t;
    });

    /** 主线程调用：提交异步距离场计算（内部捕获世界快照）。 */
    public FlowFieldRequest request(ClientLevel level, BlockPos start, BlockPos goal,
                                    long timeoutMillis, int snapshotRadius) {
        WorldView snapshot = SnapshotWorldView.capture(level, start, snapshotRadius);
        FlowFieldRequest req = new FlowFieldRequest();
        this.worker.submit(() -> {
            if (req.isCancelled()) {
                return;
            }
            FlowField f = FlowField.compute(snapshot, goal, timeoutMillis);
            if (!req.isCancelled()) {
                req.complete(f);
            }
        });
        return req;
    }

    /** 同步计算距离场（主线程，仅当关闭异步时使用）。 */
    public FlowField findSync(ClientLevel level, BlockPos start, BlockPos goal, long timeoutMillis) {
        return FlowField.compute(new LiveWorldView(level, start.getY()), goal, timeoutMillis);
    }

    public void shutdown() {
        this.worker.shutdownNow();
    }
}
