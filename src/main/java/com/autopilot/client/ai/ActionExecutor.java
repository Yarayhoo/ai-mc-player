package com.autopilot.client.ai;

import com.autopilot.AutopilotMod;
import com.autopilot.client.core.AutopilotContext;
import com.autopilot.client.task.AttackNearestTask;
import com.autopilot.client.task.DropItemTask;
import com.autopilot.client.task.HoldUseItemTask;
import com.autopilot.client.task.JumpTask;
import com.autopilot.client.task.MineBlockTask;
import com.autopilot.client.task.MoveToTask;
import com.autopilot.client.task.PlaceBlockTask;
import com.autopilot.client.task.SneakTask;
import com.autopilot.client.task.UseItemOnEntityTask;
import com.autopilot.client.task.UseItemOnTask;
import com.autopilot.client.task.WaitTask;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** 把 LLM 返回的动作映射为底层任务/技能，并接入安全护栏。 */
public final class ActionExecutor {
    private final AutopilotContext ctx;
    private final AiAgent agent;

    public ActionExecutor(AutopilotContext ctx, AiAgent agent) {
        this.ctx = ctx;
        this.agent = agent;
    }

    public void execute(List<AiAction> actions) {
        if (actions == null || actions.isEmpty()) {
            return;
        }
        for (AiAction a : actions) {
            try {
                executeOne(a);
            } catch (Exception e) {
                AutopilotMod.LOGGER.error("[AutoPilot] 执行动作 {} 失败：{}", a.name(), e.toString());
            }
        }
    }

    private void executeOne(AiAction a) {
        String name = a.name();
        switch (name) {
            case "moveTo" -> {
                Vec3 target = new Vec3(a.num("x", 0.0), a.num("y", 0.0), a.num("z", 0.0));
                if (this.ctx.safety.isSafeDestination(this.ctx.level(), target)) {
                    this.agent.queue().enqueue(new MoveToTask(target));
                } else {
                    AutopilotMod.LOGGER.warn("[AutoPilot] 安全护栏拒绝了 moveTo 目标：{}", target);
                }
            }
            case "mineBlock" -> {
                BlockPos pos = new BlockPos(a.int_("x", 0), a.int_("y", 0), a.int_("z", 0));
                if (this.ctx.safety.isSafeToBreak(this.ctx.level(), pos)) {
                    this.agent.queue().enqueue(new MineBlockTask(pos));
                } else {
                    AutopilotMod.LOGGER.warn("[AutoPilot] 安全护栏拒绝了 mineBlock 目标：{}", pos.toShortString());
                }
            }
            case "placeBlock" -> {
                BlockPos pos = new BlockPos(a.int_("x", 0), a.int_("y", 0), a.int_("z", 0));
                if (this.ctx.safety.isSafeToPlace(this.ctx.level(), pos)) {
                    this.agent.queue().enqueue(new PlaceBlockTask(pos));
                } else {
                    AutopilotMod.LOGGER.warn("[AutoPilot] 安全护栏拒绝了 placeBlock 目标：{}", pos.toShortString());
                }
            }
            case "useItemOn" -> this.agent.queue().enqueue(
                    new UseItemOnTask(new BlockPos(a.int_("x", 0), a.int_("y", 0), a.int_("z", 0))));
            case "interactBlock" -> this.agent.queue().enqueue(
                    new UseItemOnTask(new BlockPos(a.int_("x", 0), a.int_("y", 0), a.int_("z", 0)),
                            parseFace(a.str("face", "")), a.bool("crouch", false)));
            case "useItemOnEntity" -> this.agent.queue().enqueue(
                    new UseItemOnEntityTask(a.str("target", "nearest"), a.num("radius", 8.0)));
            case "attackNearest" -> this.agent.queue().enqueue(new AttackNearestTask());
            case "attack" -> attackCrosshair();
            case "openInventory" -> openInventory();
            case "wait" -> this.agent.queue().enqueue(new WaitTask(a.int_("ticks", 20)));
            case "jump" -> this.agent.queue().enqueue(new JumpTask(a.int_("ticks", 8)));
            case "holdUse" -> this.agent.queue().enqueue(new HoldUseItemTask(a.int_("ticks", 40)));
            case "dropItem" -> this.agent.queue().enqueue(new DropItemTask(a.int_("slot", -1)));
            case "sneak" -> this.agent.queue().enqueue(new SneakTask(a.bool("sneak", true)));
            case "selectSlot" -> this.ctx.inventory.selectSlot(a.int_("slot", 0));
            case "useItem" -> this.ctx.interaction.useSelectedItem();
            case "swapHands" -> this.ctx.interaction.swapHands();
            case "setGoal" -> {
                String goal = a.str("goal", "");
                if (!goal.isBlank()) {
                    this.agent.setGoal(goal);
                }
            }
            case "stop" -> this.agent.stop();
            default -> AutopilotMod.LOGGER.warn("[AutoPilot] 未知动作：{}", a.name());
        }
    }

    /** 左键：攻击准星指向的实体，或开始挖掘准星指向的方块。 */
    private void attackCrosshair() {
        LocalPlayer p = this.ctx.player();
        if (p == null || this.ctx.level() == null) {
            return;
        }
        HitResult hit = p.pick(this.ctx.config.reachDistance, 0.0F, false);
        if (hit instanceof EntityHitResult ehr) {
            this.ctx.interaction.attack(ehr.getEntity());
        } else if (hit instanceof BlockHitResult bhr) {
            this.ctx.interaction.startBreaking(bhr.getBlockPos());
        }
    }

    /** 打开背包界面。 */
    private void openInventory() {
        LocalPlayer p = this.ctx.player();
        if (p != null) {
            this.ctx.minecraft.setScreenAndShow(new InventoryScreen(p));
        }
    }

    private static Direction parseFace(String s) {
        if (s == null) {
            return null;
        }
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "up" -> Direction.UP;
            case "down" -> Direction.DOWN;
            case "north" -> Direction.NORTH;
            case "south" -> Direction.SOUTH;
            case "east" -> Direction.EAST;
            case "west" -> Direction.WEST;
            default -> null;
        };
    }
}
