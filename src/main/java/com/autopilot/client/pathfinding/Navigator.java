package com.autopilot.client.pathfinding;

import com.autopilot.client.core.AutopilotContext;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 封装「异步寻路 + 路径跟随 + 贪心降级」的导航状态机，供 MoveTo / Mine / Place / Attack 复用。
 *
 * 相对初版的增强：
 * - 视线校验：路径点前做 clip 检测，被挡立即重寻，而非等 StuckRecovery 慢悠悠自救。
 * - 路径重验证：每 N tick 抽样校验前方 waypoint 是否仍可通行；世界切换自动 reset。
 * - 贪心侧向滑移：无完整路径时「朝目标走一格 + 障碍侧向滑移（沿墙走）」，不直线硬撞。
 *   侧向滑移方向可被学习系统（多臂老虎机）反哺。
 */
public final class Navigator {
    private Path path;
    private PathRequest request;
    private int repath;
    private int verifyTick;
    private int slideDir = 1;
    private ClientLevel lastLevel;

    public void reset() {
        this.path = null;
        this.request = null;
        this.repath = 0;
        this.verifyTick = 0;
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
     * 有完整路径返回路径点；路径未就绪/被挡/不可达时走贪心侧向滑移。
     */
    public Vec3 tick(AutopilotContext ctx, Vec3 pos, BlockPos goal, Vec3 fallbackTarget) {
        // 世界切换 reset 钩子
        if (ctx.level() != this.lastLevel) {
            this.lastLevel = ctx.level();
            this.reset();
        }

        // 取回异步结果
        if (this.request != null && this.request.isDone()) {
            Path p = this.request.pollPath();
            this.path = p;
            if (p != null) {
                p.setMaxFailTicks(ctx.config.pathFollowFailTicks);
            }
            this.request = null;
            this.repath = ctx.config.repathInterval;
        }

        // 发起寻路
        if (this.path == null && this.request == null && --this.repath <= 0) {
            BlockPos start = BlockPos.containing(pos.x, pos.y, pos.z);
            if (ctx.config.pathAsync) {
                this.request = ctx.pathfinder.request(ctx.level(), start, goal,
                        ctx.config.pathMaxNodes, ctx.config.pathTimeoutMillis,
                        ctx.config.pathSnapshotRadius, ctx.config.pathJumpPoint);
            } else {
                this.path = ctx.pathfinder.findPathSync(ctx.level(), start, goal,
                        ctx.config.pathMaxNodes, ctx.config.pathTimeoutMillis, ctx.config.pathJumpPoint);
                if (this.path != null) {
                    this.path.setMaxFailTicks(ctx.config.pathFollowFailTicks);
                }
            }
            this.repath = ctx.config.repathInterval;
        }

        // 路径重验证：每 N tick 抽样前方 waypoint 是否仍可通行
        if (this.path != null) {
            if (++this.verifyTick >= ctx.config.pathVerifyIntervalTicks) {
                this.verifyTick = 0;
                if (!verifyPath(ctx)) {
                    this.path = null;
                    ctx.debugPath = null;
                }
            }
        }

        if (this.path != null) {
            Vec3 wp = this.path.follow(pos);
            if (wp == null) {
                this.path = null;
                ctx.debugPath = null;
                return greedyMove(ctx, pos, fallbackTarget);
            }
            ctx.debugPath = this.path.points();
            // 视线校验：被挡立即重寻（不必等卡住脱困）
            if (ctx.config.pathLineOfSight && !hasLineOfSight(ctx, pos, wp)) {
                this.path = null;
                ctx.debugPath = null;
                return greedyMove(ctx, pos, fallbackTarget);
            }
            return wp;
        }

        return greedyMove(ctx, pos, fallbackTarget);
    }

    /** 抽样校验当前路径前方几个 waypoint 是否仍可站（世界可能被破坏/改变）。 */
    private boolean verifyPath(AutopilotContext ctx) {
        if (this.path == null) {
            return false;
        }
        List<Vec3> pts = this.path.points();
        if (pts.isEmpty()) {
            return false;
        }
        WorldView world = new LiveWorldView(ctx.level());
        int start = Math.min(this.path.index(), pts.size() - 1);
        int checked = 0;
        for (int i = start; i < pts.size() && checked < 4; i += 2) {
            Vec3 wp = pts.get(i);
            BlockPos bp = BlockPos.containing(wp.x, wp.y, wp.z);
            if (!world.isStandable(bp)) {
                return false;
            }
            checked++;
        }
        return true;
    }

    /**
     * 贪心移动：朝目标方向走一格；前方不可站时侧向滑移（沿墙走/绕障碍）。
     * 滑移方向受学习系统偏好（多臂老虎机）反哺。
     */
    private Vec3 greedyMove(AutopilotContext ctx, Vec3 pos, Vec3 fallbackTarget) {
        if (!ctx.config.pathGreedyFallback) {
            return null;
        }
        WorldView world = new LiveWorldView(ctx.level());

        double dx = fallbackTarget.x - pos.x;
        double dz = fallbackTarget.z - pos.z;
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 0.001) {
            return fallbackTarget;
        }
        double nx = dx / len;
        double nz = dz / len;

        // 直行一格
        Vec3 straight = new Vec3(pos.x + nx, pos.y, pos.z + nz);
        if (standableAt(world, straight)) {
            return straight;
        }

        // 侧向滑移：先试学习偏好方向，再试反方向
        int preferred = ctx.learning != null ? ctx.learning.detourPreference() : this.slideDir;
        for (int s : new int[]{preferred, -preferred}) {
            Vec3 side = new Vec3(pos.x + (-nz) * s, pos.y, pos.z + (nx) * s);
            if (standableAt(world, side)) {
                this.slideDir = s;
                return side;
            }
        }

        // 两侧都被堵：保持朝目标走（交给 autoJump / StuckRecovery 处理）
        return straight;
    }

    private static boolean standableAt(WorldView world, Vec3 v) {
        BlockPos bp = BlockPos.containing(v.x, v.y, v.z);
        return world.isStandable(bp);
    }

    /** 视线/射线校验：从 from 到 to 之间被实体方块遮挡则返回 false。 */
    public static boolean hasLineOfSight(AutopilotContext ctx, Vec3 from, Vec3 to) {
        ClientLevel level = ctx.level();
        LocalPlayer p = ctx.player();
        if (level == null || p == null) {
            return true;
        }
        ClipContext cc = new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p);
        BlockHitResult hit = level.clip(cc);
        if (hit.getType() != HitResult.Type.BLOCK) {
            return true;
        }
        double hitDist = hit.getLocation().distanceToSqr(from);
        double toDist = to.distanceToSqr(from);
        // 命中点接近目标 → 命中的是目标本身，视为可见；否则中间有障碍
        return hitDist >= toDist - 0.5;
    }
}
