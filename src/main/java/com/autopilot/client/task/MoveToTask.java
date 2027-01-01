package com.autopilot.client.task;

import com.autopilot.client.control.StuckRecovery;
import com.autopilot.client.core.AutopilotContext;
import com.autopilot.client.pathfinding.Navigator;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/** 移动到世界坐标：异步寻路 + 贪心降级 + 卡住脱困 + 安全护栏。 */
public final class MoveToTask implements Task {
    private final Vec3 target;
    private final float speed;
    private final Navigator nav = new Navigator();
    private final StuckRecovery stuck = new StuckRecovery();
    private StuckRecovery.Phase lastPhase = StuckRecovery.Phase.NONE;

    public MoveToTask(Vec3 target) {
        this(target, 1.0F);
    }

    public MoveToTask(Vec3 target, float speed) {
        this.target = target;
        this.speed = speed;
    }

    @Override
    public TaskResult tick(AutopilotContext ctx) {
        LocalPlayer p = ctx.player();
        if (p == null || ctx.level() == null) {
            return TaskResult.FAILURE;
        }

        // 安全护栏：目标落入岩浆/虚空则放弃
        if (!ctx.safety.isSafeDestination(ctx.level(), this.target)) {
            announce(p, "目标不安全（岩浆/虚空），已取消移动");
            ctx.learning.onHazard(BlockPos.containing(this.target.x, this.target.y, this.target.z));
            ctx.movement.reset();
            ctx.events.taskFailed.set(true);
            return TaskResult.FAILURE;
        }

        Vec3 pos = p.position();
        double dx = this.target.x - pos.x;
        double dz = this.target.z - pos.z;
        double radius = ctx.config.arrivalRadius;
        if (dx * dx + dz * dz <= radius * radius) {
            ctx.movement.reset();
            return TaskResult.SUCCESS;
        }

        BlockPos goal = BlockPos.containing(this.target.x, this.target.y, this.target.z);
        Vec3 moveTarget = this.nav.tick(ctx, pos, goal, this.target);
        ctx.debug.navigator = this.nav.debugStatus();
        if (moveTarget == null) {
            ctx.movement.reset();
            return TaskResult.RUNNING; // 异步寻路尚未完成
        }

        // 先声明移动意图，再检测卡住（否则 wantsMove 恒为 false，卡住检测失效）
        ctx.rotation.lookAtHorizontal(p.getEyePosition(), moveTarget);
        move(ctx, p, moveTarget);

        if (this.stuck.tick(p, ctx.movement.hasIntent())) {
            announce(p, "目标不可达（多次脱困失败），已放弃");
            ctx.movement.reset();
            ctx.events.taskFailed.set(true);
            return TaskResult.FAILURE;
        }
        // 学习反哺：记录绕行脱困结果（左绕 vs 右绕 多臂老虎机）
        StuckRecovery.Phase now = this.stuck.phase();
        if (this.lastPhase == StuckRecovery.Phase.DETOUR && now == StuckRecovery.Phase.NONE) {
            ctx.learning.recordDetour(this.stuck.detourSide(), true);
        } else if (now == StuckRecovery.Phase.GIVE_UP) {
            ctx.learning.recordDetour(this.stuck.detourSide(), false);
        }
        this.lastPhase = now;
        String ann = this.stuck.pollAnnouncement();
        if (ann != null) {
            announce(p, ann);
        }
        if (this.stuck.consumeRepathFlag()) {
            this.nav.reset();
        }
        this.stuck.applyRecovery(p, moveTarget, ctx.movement, ctx.rotation);
        return TaskResult.RUNNING;
    }

    private void move(AutopilotContext ctx, LocalPlayer p, Vec3 wp) {
        Vec3 pos = p.position();
        double dy = wp.y - pos.y;
        double dx = wp.x - pos.x;
        double dz = wp.z - pos.z;
        double horizSq = dx * dx + dz * dz;
        ctx.movement.moveToward(wp, p, this.speed, ctx.rotation.previewYaw(p));
        ctx.movement.setSprint(ctx.config.autoSprint);
        if (ctx.config.autoJump && dy > 0.6 && horizSq < 2.25) {
            ctx.movement.jump();
        }
    }

    private static void announce(LocalPlayer p, String msg) {
        if (p != null) {
            p.sendSystemMessage(Component.literal(msg));
        }
    }

    @Override
    public String describe() {
        return "MoveTo(" + this.target.x + ", " + this.target.y + ", " + this.target.z + ")";
    }
}
