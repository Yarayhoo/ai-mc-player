package com.autopilot.client.task;

import com.autopilot.client.core.AutopilotContext;
import java.util.function.Predicate;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;

/** 右键指定类型的实体（喂食动物、与村民交易、给马装鞍等）。 */
public final class UseItemOnEntityTask implements Task {
    private final String targetKeyword;
    private final double radius;
    private Entity target;
    private int retargetCooldown;
    private int attempts;

    public UseItemOnEntityTask(String targetKeyword, double radius) {
        this.targetKeyword = targetKeyword == null ? "nearest" : targetKeyword.trim().toLowerCase();
        this.radius = radius;
    }

    @Override
    public TaskResult tick(AutopilotContext ctx) {
        LocalPlayer p = ctx.player();
        if (p == null || ctx.level() == null) {
            return TaskResult.FAILURE;
        }

        if (--this.retargetCooldown <= 0 || this.target == null || !this.target.isAlive()) {
            this.target = findTarget(ctx, p);
            this.retargetCooldown = 20;
        }
        if (this.target == null) {
            return TaskResult.FAILURE;
        }

        double reach = (double) ctx.config.reachDistance;
        if ((double) p.distanceTo(this.target) > reach) {
            ctx.rotation.lookAtHorizontal(p.getEyePosition(), this.target.position());
            ctx.movement.moveToward(this.target.position(), p, 1.0F, ctx.rotation.previewYaw(p));
            return TaskResult.RUNNING;
        }

        ctx.rotation.lookAt(p.getEyePosition(), this.target.getEyePosition());
        ctx.interaction.useItemOnEntity(p, this.target);
        this.attempts++;
        return this.attempts >= 3 ? TaskResult.SUCCESS : TaskResult.RUNNING;
    }

    private Entity findTarget(AutopilotContext ctx, LocalPlayer p) {
        Predicate<Entity> pred;
        if ("nearest".equals(this.targetKeyword)) {
            pred = e -> true;
        } else {
            pred = e -> {
                String name = e.getName().getString().toLowerCase();
                String type = e.getType().toString().toLowerCase();
                return name.contains(this.targetKeyword) || type.contains(this.targetKeyword);
            };
        }
        return ctx.combat.findNearest(ctx.level(), p, this.radius, pred);
    }

    @Override
    public String describe() {
        return "UseItemOnEntity(" + this.targetKeyword + ")";
    }
}
