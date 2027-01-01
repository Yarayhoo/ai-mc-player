package com.autopilot.client.learning;

import com.autopilot.client.core.AutopilotContext;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;

/**
 * 观察模式演示录制器：玩家正常游玩时，每 tick 读取玩家输入
 * （前进/侧移/跳/潜行/疾跑 + 攻击/使用），连同情境一起映射为 (s, a) 演示元组，
 * 以「示范奖励」注入 Q 表（监督式初始化），并把绕障方向直接计入多臂老虎机。
 *
 * <p>效果：玩家玩得越久，模型越贴近玩家打法，比纯随机 ε-greedy 试错收敛快一个量级，
 * 还能学出「绕行方向、战斗节奏、何时进食」这类试错难以学到的策略。</p>
 */
public final class DemonstrationRecorder {

    /** 单段演示动作的最大累计 tick，超过即周期性注入一次，避免长时间单动作只记一次。 */
    private static final int FLUSH_TICKS = 200;

    private final LearningSystem learning;

    private QTable.Action lastAction;
    private String lastContext;
    private int sameActionTicks;

    public DemonstrationRecorder(LearningSystem learning) {
        this.learning = learning;
    }

    public void onTick(AutopilotContext ctx) {
        LocalPlayer p = ctx.player();
        if (p == null || ctx.level() == null || p.input == null) {
            return;
        }
        Input in = p.input.keyPresses;
        if (in == null) {
            return;
        }

        boolean attack = ctx.minecraft.options.keyAttack.isDown();
        boolean use = ctx.minecraft.options.keyUse.isDown();

        QTable.Action action = mapAction(ctx, p, in, attack, use);
        if (action == null) {
            flush(ctx); // 静止：结束上一段演示
            return;
        }

        String context = this.learning.contextFor(ctx);

        if (action != this.lastAction || !context.equals(this.lastContext)) {
            flush(ctx); // 动作切换：注入上一段
            this.lastAction = action;
            this.lastContext = context;
            this.sameActionTicks = 1;
        } else if (++this.sameActionTicks >= FLUSH_TICKS) {
            inject(ctx, this.lastContext, this.lastAction, this.sameActionTicks);
            this.sameActionTicks = 1;
        }

        // 绕障方向：纯侧移（左/右）记录绕行方向，喂给多臂老虎机
        if (in.right() && !in.left()) {
            this.learning.recordDetour(1, true);
        } else if (in.left() && !in.right()) {
            this.learning.recordDetour(-1, true);
        }
    }

    private void flush(AutopilotContext ctx) {
        if (this.lastAction != null) {
            inject(ctx, this.lastContext, this.lastAction, this.sameActionTicks);
        }
        this.lastAction = null;
        this.lastContext = null;
        this.sameActionTicks = 0;
    }

    private void inject(AutopilotContext ctx, String context, QTable.Action action, int ticks) {
        double reward = Math.min(1.0, 0.2 + ticks * 0.01);
        this.learning.supervise(context, action, reward);
        this.learning.supervisePolicy(ctx, action, reward);
    }

    /** 把连续输入离散化到 QTable.Action 空间：移动+攻击→ATTACK、背向敌对→FLEE、进食→EAT、挖掘→MINE、潜行→HIDE、游走→EXPLORE。 */
    private QTable.Action mapAction(AutopilotContext ctx, LocalPlayer p, Input in, boolean attack, boolean use) {
        LivingEntity hostile = ctx.combat.findNearestHostile(ctx.level(), p, 12.0);
        if (hostile != null) {
            Vec3 toHostile = hostile.position().subtract(p.position()).normalize();
            double facing = p.getLookAngle().dot(toHostile);
            if (attack || facing > 0.2) {
                return QTable.Action.ATTACK;
            }
            if (facing < -0.2 || moving(in)) {
                return QTable.Action.FLEE;
            }
        }
        if (use) {
            return QTable.Action.EAT;
        }
        if (attack) {
            return QTable.Action.MINE;
        }
        if (in.shift()) {
            return QTable.Action.HIDE;
        }
        if (moving(in)) {
            return QTable.Action.EXPLORE;
        }
        return null; // 静止
    }

    private static boolean moving(Input in) {
        return in.forward() || in.backward() || in.left() || in.right();
    }
}
