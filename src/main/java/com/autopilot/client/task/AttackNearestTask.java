package com.autopilot.client.task;

import com.autopilot.client.control.StuckRecovery;
import com.autopilot.client.core.AutopilotContext;
import com.autopilot.client.pathfinding.Navigator;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** 攻击并追击最近敌对生物。 */
public final class AttackNearestTask implements Task {
    private Entity target;
    private int retargetCooldown;
    private final Navigator nav = new Navigator();
    private final StuckRecovery stuck = new StuckRecovery();

    @Override
    public TaskResult tick(AutopilotContext ctx) {
        LocalPlayer p = ctx.player();
        if (p == null || ctx.level() == null) {
            return TaskResult.FAILURE;
        }

        if (--this.retargetCooldown <= 0 || this.target == null || !this.target.isAlive()) {
            this.target = ctx.combat.findNearestHostile(ctx.level(), p, 24.0);
            this.retargetCooldown = 20;
            this.nav.reset();
        }
        if (this.target == null) {
            return TaskResult.SUCCESS;
        }

        double reach = (double) ctx.config.reachDistance;
        if ((double) p.distanceTo(this.target) <= reach) {
            ctx.combat.attack(this.target, ctx);
            return TaskResult.RUNNING;
        }

        Vec3 targetPos = this.target.position();
        Vec3 moveTarget = this.nav.tick(ctx, p.position(), this.target.blockPosition(), targetPos);
        if (moveTarget == null) {
            ctx.movement.reset();
            return TaskResult.RUNNING;
        }
        ctx.rotation.lookAtHorizontal(p.getEyePosition(), moveTarget);
        ctx.movement.moveToward(moveTarget, p, 1.0F, ctx.rotation.previewYaw(p));
        ctx.movement.setSprint(true);

        if (this.stuck.tick(p, ctx.movement.hasIntent())) {
            p.sendSystemMessage(Component.literal("[AutoPilot] 无法接近目标（多次脱困失败），已放弃攻击"));
            ctx.movement.reset();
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
        return "AttackNearest";
    }
}
