package com.autopilot.client.task;

import com.autopilot.client.action.BlockPlacer;
import com.autopilot.client.control.StuckRecovery;
import com.autopilot.client.core.AutopilotContext;
import com.autopilot.client.pathfinding.Navigator;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** 放置方块：异步寻路靠近 + 安全护栏 + 放置后登记为受保护。 */
public final class PlaceBlockTask implements Task {
    private static final int MAX_ATTEMPTS = 10;
    private final BlockPos target;
    private final Navigator nav = new Navigator();
    private int attempts;
    private final StuckRecovery stuck = new StuckRecovery();

    public PlaceBlockTask(BlockPos target) {
        this.target = target;
    }

    @Override
    public TaskResult tick(AutopilotContext ctx) {
        LocalPlayer p = ctx.player();
        if (p == null || ctx.level() == null) {
            return TaskResult.FAILURE;
        }

        if (!ctx.safety.isSafeToPlace(ctx.level(), this.target)) {
            p.sendSystemMessage(Component.literal("[AutoPilot] 安全护栏拒绝放置: " + this.target.toShortString()));
            ctx.events.taskFailed.set(true);
            return TaskResult.FAILURE;
        }

        if (!BlockPlacer.isPlaceable(p.getMainHandItem())) {
            int slot = ctx.inventory.findPlaceableSlot();
            if (slot < 0) {
                ctx.events.taskFailed.set(true);
                return TaskResult.FAILURE;
            }
            ctx.inventory.selectSlot(slot);
        }

        BlockHitResult hit = BlockPlacer.findPlacementFace(ctx.level(), this.target);
        if (hit == null) {
            ctx.events.taskFailed.set(true);
            return TaskResult.FAILURE;
        }

        double reach = (double) ctx.config.reachDistance;
        if (p.getEyePosition().distanceToSqr(hit.getLocation()) <= reach * reach) {
            ctx.rotation.lookAt(p.getEyePosition(), hit.getLocation());
            ctx.interaction.useItemOn(p, hit);
            this.attempts++;
            boolean placed = !ctx.level().getBlockState(this.target).isAir();
            if (placed) {
                ctx.safety.protectedBlocks().markOwned(this.target);
                return TaskResult.SUCCESS;
            }
            return this.attempts < MAX_ATTEMPTS ? TaskResult.RUNNING : TaskResult.FAILURE;
        }

        Vec3 center = Vec3.atCenterOf(this.target);
        Vec3 moveTarget = this.nav.tick(ctx, p.position(), this.target, center);
        if (moveTarget == null) {
            ctx.movement.reset();
            return TaskResult.RUNNING;
        }
        ctx.rotation.lookAtHorizontal(p.getEyePosition(), moveTarget);
        move(ctx, p, moveTarget);

        if (this.stuck.tick(p, ctx.movement.hasIntent())) {
            p.sendSystemMessage(Component.literal("[AutoPilot] 放置点不可达（多次脱困失败），已放弃: " + this.target.toShortString()));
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

    private void move(AutopilotContext ctx, LocalPlayer p, Vec3 wp) {
        Vec3 pos = p.position();
        double dy = wp.y - pos.y;
        double dx = wp.x - pos.x;
        double dz = wp.z - pos.z;
        ctx.movement.moveToward(wp, p, 1.0F, ctx.rotation.previewYaw(p));
        ctx.movement.setSprint(ctx.config.autoSprint);
        if (ctx.config.autoJump && dy > 0.6 && dx * dx + dz * dz < 2.25) {
            ctx.movement.jump();
        }
    }

    @Override
    public String describe() {
        return "PlaceBlock(" + this.target.toShortString() + ")";
    }
}
