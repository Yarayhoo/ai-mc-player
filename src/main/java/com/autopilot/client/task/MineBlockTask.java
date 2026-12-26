package com.autopilot.client.task;

import com.autopilot.client.control.StuckRecovery;
import com.autopilot.client.core.AutopilotContext;
import com.autopilot.client.pathfinding.Navigator;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** 挖掘指定方块：异步寻路靠近 + 安全护栏 + 卡住脱困。 */
public final class MineBlockTask implements Task {
    private final BlockPos pos;
    private final Navigator nav = new Navigator();
    private final StuckRecovery stuck = new StuckRecovery();

    public MineBlockTask(BlockPos pos) {
        this.pos = pos;
    }

    @Override
    public TaskResult tick(AutopilotContext ctx) {
        LocalPlayer p = ctx.player();
        if (p == null || ctx.level() == null) {
            return TaskResult.FAILURE;
        }

        // 安全护栏：受保护方块 / 会挖开岩浆
        if (!ctx.safety.isSafeToBreak(ctx.level(), this.pos)) {
            p.sendSystemMessage(Component.literal("[AutoPilot] 安全护栏拒绝挖掘: " + this.pos.toShortString()));
            ctx.learning.onHazard(this.pos);
            ctx.interaction.stopBreaking();
            ctx.mining.reset();
            ctx.events.taskFailed.set(true);
            return TaskResult.FAILURE;
        }

        BlockState state = ctx.level().getBlockState(this.pos);
        if (state.isAir()) {
            ctx.interaction.stopBreaking();
            ctx.mining.reset();
            ctx.learning.onMined(this.pos); // 记录资源点
            return TaskResult.SUCCESS;
        }

        Vec3 center = Vec3.atCenterOf(this.pos);
        double reach = (double) ctx.config.reachDistance;
        if (p.getEyePosition().distanceToSqr(center) <= reach * reach) {
            return ctx.mining.setTarget(this.pos).tick(ctx);
        }

        ctx.mining.reset();
        Vec3 moveTarget = this.nav.tick(ctx, p.position(), this.pos, center);
        if (moveTarget == null) {
            ctx.movement.reset();
            return TaskResult.RUNNING;
        }

        Vec3 cur = p.position();
        double dy = moveTarget.y - cur.y;
        double dx = moveTarget.x - cur.x;
        double dz = moveTarget.z - cur.z;
        ctx.rotation.lookAtHorizontal(p.getEyePosition(), moveTarget);
        ctx.movement.moveToward(moveTarget, p, 1.0F, ctx.rotation.previewYaw(p));
        ctx.movement.setSprint(ctx.config.autoSprint);
        if (ctx.config.autoJump && dy > 0.6 && dx * dx + dz * dz < 2.25) {
            ctx.movement.jump();
        }
        if (this.stuck.tick(p, ctx.movement.hasIntent())) {
            p.sendSystemMessage(Component.literal("[AutoPilot] 目标方块不可达（多次脱困失败），已放弃挖掘: " + this.pos.toShortString()));
            ctx.movement.reset();
            ctx.events.taskFailed.set(true);
            return TaskResult.FAILURE;
        }
        String ann = this.stuck.pollAnnouncement();
        if (ann != null) {
            p.sendSystemMessage(Component.literal(ann));
        }
        if (this.stuck.consumeRepathFlag()) {
            this.nav.reset();
        }
        this.stuck.applyRecovery(p, moveTarget, ctx.movement, ctx.rotation);
        return TaskResult.RUNNING;
    }

    @Override
    public String describe() {
        return "MineBlock(" + this.pos.toShortString() + ")";
    }
}
