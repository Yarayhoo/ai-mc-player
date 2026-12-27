package com.autopilot.client.pathfinding;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

/**
 * 寻路服务：把寻路移出渲染线程。
 * - 异步：主线程捕获世界快照 → 后台单线程执行 A*（带时间预算）→ 结果存于句柄供主线程轮询。
 * - 同步：{@link #findPathSync} 供关闭异步时回退（仍在主线程执行，请谨慎）。
 */
public final class AsyncPathfinder {
    private final Pathfinder pathfinder = new Pathfinder();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "autopilot-pathfinder");
        t.setDaemon(true);
        return t;
    });

    /** 主线程调用：提交异步寻路（内部捕获世界快照）。 */
    public PathRequest request(ClientLevel level, BlockPos start, BlockPos goal,
                               int maxNodes, long timeoutMillis, int snapshotRadius, boolean jps) {
        WorldView snapshot = SnapshotWorldView.capture(level, start, snapshotRadius);
        PathRequest req = new PathRequest(start, goal);
        this.worker.submit(() -> {
            if (req.isCancelled()) {
                return;
            }
            Path p = this.pathfinder.findPath(snapshot, start, goal, maxNodes, timeoutMillis, jps);
            if (!req.isCancelled()) {
                req.complete(p);
            }
        });
        return req;
    }

    /** 同步寻路（主线程，仅当关闭异步时使用）。 */
    public Path findPathSync(ClientLevel level, BlockPos start, BlockPos goal,
                             int maxNodes, long timeoutMillis, boolean jps) {
        return this.pathfinder.findPath(new LiveWorldView(level, start.getY()), start, goal, maxNodes, timeoutMillis, jps);
    }

    public void shutdown() {
        this.worker.shutdownNow();
    }
}
