package com.autopilot.client.task;

import com.autopilot.client.core.AutopilotContext;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** 右键指定方块（可选指定面 + 潜行，用于开容器、开关门、按按钮、安全放置等）。 */
public final class UseItemOnTask implements Task {
    private final BlockPos pos;
    private final Direction face;
    private final boolean crouch;
    private int ticks;

    public UseItemOnTask(BlockPos pos) {
        this(pos, null, false);
    }

    public UseItemOnTask(BlockPos pos, Direction face, boolean crouch) {
        this.pos = pos;
        this.face = face;
        this.crouch = crouch;
    }

    @Override
    public TaskResult tick(AutopilotContext ctx) {
        LocalPlayer p = ctx.player();
        if (p == null || ctx.level() == null) {
            return TaskResult.FAILURE;
        }

        Vec3 eye = p.getEyePosition();
        Vec3 center = Vec3.atCenterOf(this.pos);
        double reach = (double) ctx.config.reachDistance;
        if (eye.distanceToSqr(center) > reach * reach) {
            ctx.rotation.lookAtHorizontal(eye, center);
            ctx.movement.moveToward(center, p, 1.0F, ctx.rotation.previewYaw(p));
            return TaskResult.RUNNING;
        }

        Direction face = this.face != null ? this.face : pickFace(center.subtract(eye));
        BlockHitResult hit = new BlockHitResult(center, face, this.pos, false);
        ctx.rotation.lookAt(eye, center);
        if (this.crouch) {
            ctx.interaction.setSneaking(true);
        }
        ctx.interaction.useItemOn(p, hit);
        this.ticks++;
        if (this.ticks >= 3) {
            if (this.crouch) {
                ctx.interaction.setSneaking(false);
            }
            return TaskResult.SUCCESS;
        }
        return TaskResult.RUNNING;
    }

    private static Direction pickFace(Vec3 delta) {
        double ax = Math.abs(delta.x);
        double ay = Math.abs(delta.y);
        double az = Math.abs(delta.z);
        if (ax >= ay && ax >= az) {
            return delta.x >= 0.0 ? Direction.EAST : Direction.WEST;
        }
        if (ay >= az) {
            return delta.y >= 0.0 ? Direction.UP : Direction.DOWN;
        }
        return delta.z >= 0.0 ? Direction.SOUTH : Direction.NORTH;
    }

    @Override
    public String describe() {
        return "UseItemOn(" + this.pos.toShortString() + ")";
    }
}
