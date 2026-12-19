package com.autopilot.client.pathfinding;

import com.autopilot.client.core.AutopilotContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * 封装「异步寻路 + 路径跟随 + 贪心降级」的导航状态机，供 MoveTo / Mine / Place / Attack 复用。
 * 客户端 ClientLevel 只有已加载区块的数据，跨区块无法全局规划——退化为
 * 「朝目标方向走 + 到达后局部重新寻路」的贪心模式，保证永不卡死。
 */
public final class Navigator {
    private Path path;
    private PathRequest request;
    private int repath;

    public void reset() {
        this.path = null;
        this.request = null;
        this.repath = 0;
    }

    public boolean hasPath() {
        return this.path != null;
    }

    /** 供 HUD 调试显示当前路径。 */
    public Path path() {
        return this.path;
    }

    /**
     * 每 tick 调用。返回本 tick 应朝其移动的世界坐标点。
     * 有完整路径返回路径点；路径未就绪或不可达时返回贪心目标 {@code fallbackTarget}。
     */
    public Vec3 tick(AutopilotContext ctx, Vec3 pos, BlockPos goal, Vec3 fallbackTarget) {
        if (this.request != null && this.request.isDone()) {
            this.path = this.request.pollPath();
            this.request = null;
            this.repath = ctx.config.repathInterval;
        }
        if (this.path == null && this.request == null && --this.repath <= 0) {
            BlockPos start = BlockPos.containing(pos.x, pos.y, pos.z);
            if (ctx.config.pathAsync) {
                this.request = ctx.pathfinder.request(ctx.level(), start, goal,
                        ctx.config.pathMaxNodes, ctx.config.pathTimeoutMillis,
                        ctx.config.pathSnapshotRadius, ctx.config.pathJumpPoint);
            } else {
                this.path = ctx.pathfinder.findPathSync(ctx.level(), start, goal,
                        ctx.config.pathMaxNodes, ctx.config.pathTimeoutMillis, ctx.config.pathJumpPoint);
            }
            this.repath = ctx.config.repathInterval;
        }
        if (this.path != null) {
            Vec3 wp = this.path.follow(pos);
            if (wp == null) {
                this.path = null;
                ctx.debugPath = null;
                return ctx.config.pathGreedyFallback ? fallbackTarget : null;
            }
            ctx.debugPath = this.path.points();
            return wp;
        }
        return ctx.config.pathGreedyFallback ? fallbackTarget : null;
    }
}
