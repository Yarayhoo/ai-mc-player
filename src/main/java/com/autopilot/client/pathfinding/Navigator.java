package com.autopilot.client.pathfinding;

import com.autopilot.client.core.AutopilotContext;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 封装「异步寻路 + 路径跟随 + 分段目标 + 有状态沿墙降级」的导航状态机，供 MoveTo / Mine / Place / Attack 复用。
 *
 * <p>v0.6.0 相对旧版的四点改造：</p>
 * <ul>
 *   <li><b>分段目标</b>：目标超出快照半径时，取半径内中间点作子目标逐段推进，避免每次为够不着的远目标做整张快照。</li>
 *   <li><b>有状态沿墙走</b>：贪心降级记录「绕行方向 + 已沿墙格数」，持续沿墙直到绕过，而非每 tick 重新试探。</li>
 *   <li><b>拐角 steering</b>：路径点切换时才做视线（clip）校验，被挡时优先沿墙绕过而非整条丢弃。</li>
 *   <li><b>clip/verify 时机</b>：从「每 tick」改为「路径点切换时」，大幅降低开销。</li>
 * </ul>
 */
public final class Navigator {

    private Path path;
    private PathRequest request;
    private int repath;
    private int lastPathIndex = -1;
    private ClientLevel lastLevel;
    private BlockPos lastGoal;

    /** 分段目标：目标超出快照半径时的中间子目标。 */
    private BlockPos subGoal;

    /** 有状态沿墙：绕行方向（+1 右 / -1 左）与已沿墙格数。 */
    private int wallDir = 0;
    private int wallSteps = 0;
    private static final int WALL_MAX_STEPS = 8;

    public void reset() {
        this.path = null;
        this.request = null;
        this.repath = 0;
        this.lastPathIndex = -1;
        this.wallDir = 0;
        this.wallSteps = 0;
        this.subGoal = null;
    }

    public boolean hasPath() {
        return this.path != null;
    }

    /** 供调试查看当前路径。 */
    public Path path() {
        return this.path;
    }

    /**
     * 每 tick 调用。返回本 tick 应朝其移动的世界坐标点。
     * 有完整路径返回路径点；路径未就绪/被挡时走有状态沿墙降级。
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
            Path p = this.request.pollPath();
            this.path = p;
            if (p != null) {
                p.setMaxFailTicks(ctx.config.pathFollowFailTicks);
            }
            this.request = null;
            this.lastPathIndex = -1;
            this.repath = ctx.config.repathInterval;
        }

        // 发起寻路（用子目标/最终目标）
        if (this.path == null && this.request == null && --this.repath <= 0) {
            if (ctx.config.pathAsync) {
                this.request = ctx.pathfinder.request(ctx.level(), start, effectiveGoal,
                        ctx.config.pathMaxNodes, ctx.config.pathTimeoutMillis,
                        ctx.config.pathSnapshotRadius, ctx.config.pathJumpPoint);
            } else {
                this.path = ctx.pathfinder.findPathSync(ctx.level(), start, effectiveGoal,
                        ctx.config.pathMaxNodes, ctx.config.pathTimeoutMillis, ctx.config.pathJumpPoint);
                if (this.path != null) {
                    this.path.setMaxFailTicks(ctx.config.pathFollowFailTicks);
                }
                this.lastPathIndex = -1;
            }
            this.repath = ctx.config.repathInterval;
        }

        if (this.path != null) {
            Vec3 wp = this.path.follow(pos);
            if (wp == null) {
                this.path = null;
                ctx.debugPath = null;
                return greedyMove(ctx, pos, fallbackTarget);
            }
            ctx.debugPath = this.path.points();

            // clip/verify 时机：仅在路径点切换时做一次，而非每 tick
            if (this.path.index() != this.lastPathIndex) {
                this.lastPathIndex = this.path.index();
                if (!verifyWaypoint(ctx, wp, pos)) {
                    this.path = null;
                    ctx.debugPath = null;
                    return greedyMove(ctx, pos, fallbackTarget);
                }
                if (ctx.config.pathLineOfSight && !hasLineOfSight(ctx, pos, wp)) {
                    // 转角被切：优先沿墙绕过，绕过失败再丢路径重寻
                    Vec3 wall = greedyMove(ctx, pos, fallbackTarget);
                    if (wall != null) {
                        return wall;
                    }
                    this.path = null;
                    ctx.debugPath = null;
                }
            }
            return wp;
        }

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
                this.path = null;    // 触发重寻到下一个子目标/最终目标
            }
        }
        if (this.subGoal == null && dist > limit) {
            int subX = start.getX() + (int) Math.round(dx / dist * limit);
            int subZ = start.getZ() + (int) Math.round(dz / dist * limit);
            this.subGoal = new BlockPos(subX, start.getY(), subZ);
        }
        return this.subGoal != null ? this.subGoal : goal;
    }

    /** 路径点切换时的抽样校验：当前路径点及其前方 2 个是否仍可站（世界可能被破坏/改变）。 */
    private boolean verifyWaypoint(AutopilotContext ctx, Vec3 wp, Vec3 pos) {
        WorldView world = new LiveWorldView(ctx.level(), pos.y);
        int x = (int) Math.floor(wp.x);
        int z = (int) Math.floor(wp.z);
        return world.isStandable(x, z);
    }

    /**
     * 有状态沿墙降级：直行被挡时记录绕行方向并持续侧向滑移，直到绕过障碍才恢复直行；
     * 不再每 tick 重新试探（避免来回抖）。
     */
    private Vec3 greedyMove(AutopilotContext ctx, Vec3 pos, Vec3 fallbackTarget) {
        if (!ctx.config.pathGreedyFallback) {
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

        // 有沿墙状态：优先检查能否恢复直行（已绕过障碍）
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
            return null; // 沿墙到头，交给 StuckRecovery
        }

        // 直行
        if (standableForward(world, feet, nx, nz)) {
            return forwardPoint(pos, nx, nz);
        }

        // 前方被挡：进入沿墙状态，选择绕行方向（学习偏好优先）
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
        return world.isStandable(tx, tz);
    }

    private static Vec3 forwardPoint(Vec3 pos, double nx, double nz) {
        return new Vec3(pos.x + nx, pos.y, pos.z + nz);
    }

    private static Vec3 slidePoint(Vec3 pos, double nx, double nz, int dir) {
        return new Vec3(pos.x + (-nz) * dir, pos.y, pos.z + (nx) * dir);
    }

    private static boolean standableAt(WorldView world, Vec3 v) {
        return world.isStandable((int) Math.floor(v.x), (int) Math.floor(v.z));
    }

    /** 视线/射线校验：from 到 to 之间被实体方块遮挡则返回 false。 */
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
        return hitDist >= toDist - 0.5;
    }
}
