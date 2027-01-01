package com.autopilot.client.pathfinding;

import com.autopilot.client.core.AutopilotContext;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * 封装「异步距离场计算 + 沿距离下降跟随 + 分段目标 + 有状态沿墙降级」的导航状态机，
 * 供 MoveTo / Mine / Place / Attack 复用。
 *
 * <p>v0.6.1 起用距离场（{@link FlowField}）替代 A*：路径沿全场距离下降方向走，天然绕障；
 * 目标不可达时自动降级到全场最近可达点并明确上报，不再「两点一线」乱逛。</p>
 */
public final class Navigator {

    private FlowField field;
    private FlowFieldRequest request;
    private int repath;
    private ClientLevel lastLevel;
    private BlockPos lastGoal;

    /** 分段目标：目标超出快照半径时的中间子目标。 */
    private BlockPos subGoal;

    /** 有状态沿墙：绕行方向（+1 右 / -1 左）与已沿墙格数。 */
    private int wallDir = 0;
    private int wallSteps = 0;
    private static final int WALL_MAX_STEPS = 8;

    /** 不可达上报限频。 */
    private long lastUnreachableReportAt;

    /** 连续卡住 tick 计数（nextStep 无路），超过阈值重置距离场重算。 */
    private int stuckTicks;

    /** 当前寻路状态描述（供 /autopilot debug 定位问题）。 */
    private volatile String debugInfo = "未初始化";

    public void reset() {
        this.field = null;
        this.request = null;
        this.repath = 0;
        this.wallDir = 0;
        this.wallSteps = 0;
        this.subGoal = null;
        this.stuckTicks = 0;
    }

    /** 寻路状态描述（供调试）。 */
    public String debugStatus() {
        return this.debugInfo;
    }

    /**
     * 每 tick 调用。返回本 tick 应朝其移动的世界坐标点。
     * 有距离场返回沿距离下降的下一步；未就绪/卡住走有状态沿墙降级。
     */
    public Vec3 tick(AutopilotContext ctx, Vec3 pos, BlockPos goal, Vec3 fallbackTarget) {
        // 世界切换 / 目标变化 reset 钩子
        if (ctx.level() != this.lastLevel || !goal.equals(this.lastGoal)) {
            this.lastLevel = ctx.level();
            this.lastGoal = goal;
            this.reset();
        }

        BlockPos start = BlockPos.containing(pos.x, pos.y, pos.z);
        BlockPos effectiveGoal = resolveSubGoal(ctx, start, goal);

        // 取回异步结果
        if (this.request != null && this.request.isDone()) {
            this.field = this.request.pollField();
            this.request = null;
            this.repath = ctx.config.repathInterval;
        }

        // 发起距离场计算（用子目标/最终目标）
        if (this.field == null && this.request == null && --this.repath <= 0) {
            if (ctx.config.pathAsync) {
                this.request = ctx.pathfinder.request(ctx.level(), start, effectiveGoal,
                        ctx.config.pathTimeoutMillis, ctx.config.pathSnapshotRadius);
            } else {
                this.field = ctx.pathfinder.findSync(ctx.level(), start, effectiveGoal, ctx.config.pathTimeoutMillis);
            }
            this.repath = ctx.config.repathInterval;
        }

        if (this.field != null) {
            int cx = (int) Math.floor(pos.x);
            int cz = (int) Math.floor(pos.z);
            if (this.field.isReachable(cx, cz)) {
                int dist = this.field.distance(cx, cz);
                if (dist == 0) {
                    this.debugInfo = "已到达目标附近(dist=0)";
                    this.field = null;
                    return fallbackTarget;
                }
                BlockPos step = this.field.nextStep(cx, cz, (int) Math.floor(pos.y));
                if (step != null) {
                    this.stuckTicks = 0;
                    this.debugInfo = "沿距离场下降 dist=" + dist + " → (" + step.getX() + "," + step.getY() + "," + step.getZ() + ")";
                    return new Vec3(step.getX() + 0.5, step.getY() + 0.5, step.getZ() + 0.5);
                }
                // 卡住：nextStep 无更近邻居 → 重置重算 + 沿墙，返回非 null 交给 StuckRecovery
                this.stuckTicks++;
                this.debugInfo = "卡住：nextStep 无路(dist=" + dist + ", 连续 " + this.stuckTicks + " tick)";
                if (this.stuckTicks > ctx.config.repathInterval) {
                    this.field = null;
                    this.stuckTicks = 0;
                    this.debugInfo = "卡住超时，重置距离场重算";
                }
                Vec3 g = greedyMove(ctx, pos, fallbackTarget);
                return g != null ? g : fallbackTarget;
            }
            // 不可达降级：全场最近可达点 + 明确上报
            BlockPos best = this.field.bestReachable();
            reportUnreachable(ctx, best);
            this.debugInfo = "当前位置不可达，降级到最近可达点 " + (best != null ? best.toShortString() : "(无)");
            Vec3 toward = best != null
                    ? new Vec3(best.getX() + 0.5, best.getY() + 0.5, best.getZ() + 0.5)
                    : fallbackTarget;
            Vec3 g = greedyMove(ctx, pos, toward != null ? toward : fallbackTarget);
            return g != null ? g : (toward != null ? toward : fallbackTarget);
        }

        this.debugInfo = this.request != null ? "距离场计算中..." : "距离场未就绪";
        return greedyMove(ctx, pos, fallbackTarget);
    }

    /** 分段目标：目标超出快照半径时，取半径内中间点作子目标。 */
    private BlockPos resolveSubGoal(AutopilotContext ctx, BlockPos start, BlockPos goal) {
        double dx = goal.getX() - start.getX();
        double dz = goal.getZ() - start.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        double limit = ctx.config.pathSnapshotRadius * 0.8;

        if (this.subGoal != null) {
            double sdx = this.subGoal.getX() - start.getX();
            double sdz = this.subGoal.getZ() - start.getZ();
            if (sdx * sdx + sdz * sdz < 4.0) {
                this.subGoal = null; // 到达子目标，下一 tick 重算
                this.field = null;   // 触发重算到下一个子目标/最终目标
            }
        }
        if (this.subGoal == null && dist > limit) {
            int subX = start.getX() + (int) Math.round(dx / dist * limit);
            int subZ = start.getZ() + (int) Math.round(dz / dist * limit);
            this.subGoal = new BlockPos(subX, start.getY(), subZ);
        }
        return this.subGoal != null ? this.subGoal : goal;
    }

    private void reportUnreachable(AutopilotContext ctx, BlockPos best) {
        long now = System.currentTimeMillis();
        if (now - this.lastUnreachableReportAt < 5000) {
            return;
        }
        this.lastUnreachableReportAt = now;
        LocalPlayer p = ctx.player();
        if (p != null) {
            p.sendSystemMessage(Component.literal(best != null
                    ? "[AutoPilot] 目标不可达，最近可达点在 " + best.toShortString()
                    : "[AutoPilot] 目标不可达（无可达格）"));
        }
    }

    /**
     * 有状态沿墙降级：直行被挡时记录绕行方向并持续侧向滑移，直到绕过障碍才恢复直行。
     */
    private Vec3 greedyMove(AutopilotContext ctx, Vec3 pos, Vec3 fallbackTarget) {
        if (!ctx.config.pathGreedyFallback || fallbackTarget == null) {
            return null;
        }
        WorldView world = new LiveWorldView(ctx.level(), pos.y);

        double dx = fallbackTarget.x - pos.x;
        double dz = fallbackTarget.z - pos.z;
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 0.001) {
            return fallbackTarget;
        }
        double nx = dx / len;
        double nz = dz / len;

        BlockPos feet = BlockPos.containing(pos.x, pos.y, pos.z);

        if (this.wallDir != 0) {
            if (standableForward(world, feet, nx, nz)) {
                this.wallDir = 0;
                this.wallSteps = 0;
                return forwardPoint(pos, nx, nz);
            }
            Vec3 side = slidePoint(pos, nx, nz, this.wallDir);
            if (this.wallSteps < WALL_MAX_STEPS && standableAt(world, side)) {
                this.wallSteps++;
                return side;
            }
            this.wallDir = 0;
            this.wallSteps = 0;
            return null;
        }

        if (standableForward(world, feet, nx, nz)) {
            return forwardPoint(pos, nx, nz);
        }

        int preferred = ctx.learning != null ? ctx.learning.detourPreference() : (Math.random() < 0.5 ? 1 : -1);
        for (int s : new int[]{preferred, -preferred}) {
            Vec3 side = slidePoint(pos, nx, nz, s);
            if (standableAt(world, side)) {
                this.wallDir = s;
                this.wallSteps = 1;
                return side;
            }
        }
        return null;
    }

    private static boolean standableForward(WorldView world, BlockPos feet, double nx, double nz) {
        int tx = feet.getX() + (int) Math.round(nx);
        int tz = feet.getZ() + (int) Math.round(nz);
        return world.levelCount(tx, tz) > 0;
    }

    private static Vec3 forwardPoint(Vec3 pos, double nx, double nz) {
        return new Vec3(pos.x + nx, pos.y, pos.z + nz);
    }

    private static Vec3 slidePoint(Vec3 pos, double nx, double nz, int dir) {
        return new Vec3(pos.x + (-nz) * dir, pos.y, pos.z + (nx) * dir);
    }

    private static boolean standableAt(WorldView world, Vec3 v) {
        return world.levelCount((int) Math.floor(v.x), (int) Math.floor(v.z)) > 0;
    }
}
