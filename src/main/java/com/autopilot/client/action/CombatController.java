package com.autopilot.client.action;

import com.autopilot.client.core.AutopilotContext;
import java.util.function.Predicate;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Monster;

/** 战斗与实体检索：攻击、按谓词查找最近实体（供战斗、右键实体、撤退复用）。 */
public final class CombatController {
    public void attack(Entity target, AutopilotContext ctx) {
        if (target != null && ctx.player() != null) {
            ctx.rotation.lookAt(ctx.player().getEyePosition(), target.getEyePosition());
            ctx.interaction.attack(target);
        }
    }

    public LivingEntity findNearestHostile(ClientLevel level, LocalPlayer p, double radius) {
        Entity e = this.findNearest(level, p, radius,
                en -> en instanceof Monster || (en instanceof Mob m && m.isAggressive()));
        return e instanceof LivingEntity le ? le : null;
    }

    /** 按谓词查找最近的实体（排除玩家自身）。 */
    public Entity findNearest(ClientLevel level, LocalPlayer p, double radius, Predicate<Entity> predicate) {
        if (level == null || p == null) {
            return null;
        }
        Entity best = null;
        double bestDist = radius * radius;
        for (Entity e : level.entitiesForRendering()) {
            if (e == p || !e.isAlive()) {
                continue;
            }
            if (!predicate.test(e)) {
                continue;
            }
            double d = p.distanceToSqr(e);
            if (d < bestDist) {
                bestDist = d;
                best = e;
            }
        }
        return best;
    }
}
