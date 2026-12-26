package com.autopilot.client.brain;

import com.autopilot.AutopilotConfig;
import com.autopilot.AutopilotMod;
import com.autopilot.client.action.InventoryManager;
import com.autopilot.client.core.AutopilotContext;
import com.autopilot.client.core.AutopilotSession;
import com.autopilot.client.learning.QTable;
import com.autopilot.client.safety.SafetyGuardrails;
import com.autopilot.client.task.AttackNearestTask;
import com.autopilot.client.task.MoveToTask;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.phys.Vec3;

/**
 * 三层大脑的中枢（目标层 → 计划层 → 技能层）：
 * - 目标层：长期目标由 LLM / 用户设定（AiAgent.goal），仅在关键节点介入。
 * - 计划层：本类负责「事件检测 + 本地规则反射 + 步骤排序」，把态势拆成有序步骤。
 * - 技能层：底层 Task / 控制器（复用现有技能）。
 *
 * 实现「事件驱动 + 本地规则反射」：血量突变、发现敌对、卡住、入夜、饥饿、目标变更等
 * 事件在此被识别，优先级高于 LLM 的固定轮询，从而大幅减少无效 LLM 调用。
 */
public final class BrainController {
    private final AutopilotContext ctx;
    private final AutopilotSession session;
    private final AutopilotConfig config;
    private final SafetyGuardrails safety;
    private final OfflineAgent offline;
    private final Deque<PlanStep> plan = new ArrayDeque<>();
    private volatile String activeGoal;

    private double lastHealth = -1;
    private long lastNightWarnAt;
    private long lastHungerWarnAt;

    public BrainController(AutopilotContext ctx, AutopilotSession session, SafetyGuardrails safety) {
        this.ctx = ctx;
        this.session = session;
        this.config = ctx.config;
        this.safety = safety;
        this.offline = new OfflineAgent(ctx, session);
    }

    /** 供 HUD 显示离线智能体当前阶段。 */
    public OfflineAgent.Phase offlinePhase() {
        return this.offline.phase();
    }

    public void setGoal(String goal) {
        this.activeGoal = goal;
        this.plan.clear();
        this.ctx.events.goalChanged.set(true);
    }

    public String activeGoal() {
        return this.activeGoal;
    }

    public boolean hasPlan() {
        return !this.plan.isEmpty();
    }

    public int planSize() {
        return this.plan.size();
    }

    public void clearPlan() {
        this.plan.clear();
        this.offline.reset();
    }

    /** 计划层：把一组技能步骤放入计划队列，替换旧计划。 */
    public void adoptPlan(List<PlanStep> steps) {
        this.plan.clear();
        if (steps != null) {
            this.plan.addAll(steps);
        }
    }

    /**
     * 每 tick：事件检测 + 本地规则反射（技能层，不消耗 LLM）。
     * 返回本 tick 是否发生「需要 LLM 介入」的事件（供 AiAgent 事件驱动决策）。
     */
    public boolean tick() {
        LocalPlayer p = this.ctx.player();
        ClientLevel lvl = this.ctx.level();
        if (p == null || lvl == null) {
            return false;
        }

        boolean llmNeeded = false;

        // 1) 事件：血量突变（受伤）→ 需要 LLM 或本地反射
        double hp = p.getHealth();
        if (this.lastHealth >= 0 && hp < this.lastHealth - 1.5) {
            this.ctx.events.healthDropped.set(true);
            llmNeeded = true;
        }
        this.lastHealth = hp;

        // 2) 反射：低血量 → 进食或远离威胁（本地规则，不请求 LLM）
        if (this.safety.shouldFlee(lvl, p.position(), hp)) {
            this.reflexSurvival(p, lvl);
        }

        // 3) 反射：饥饿 → 进食（本地规则）
        FoodData food = p.getFoodData();
        if (food.getFoodLevel() <= 6) {
            long now = System.currentTimeMillis();
            if (now - this.lastHungerWarnAt > 10000) {
                this.lastHungerWarnAt = now;
                if (!this.tryEat(p)) {
                    llmNeeded = true; // 没食物，需要 LLM 规划找食物
                }
            }
        }

        // 4) 事件：发现敌对生物 → 需要 LLM（或本地迎战/逃跑）
        LivingEntity hostile = this.ctx.combat.findNearestHostile(lvl, p, 16.0);
        if (hostile != null) {
            this.ctx.events.hostileSpotted.set(true);
            llmNeeded = true;
        }

        // 5) 事件：入夜 → 需要 LLM 规划（找庇护所/插火把）
        long t = lvl.getLevelData().getGameTime();
        long dayTicks = Math.floorMod(t, 24000L);
        if (dayTicks >= 13000L && dayTicks < 14000L) {
            long now = System.currentTimeMillis();
            if (now - this.lastNightWarnAt > 10000) {
                this.lastNightWarnAt = now;
                this.ctx.events.nightfall.set(true);
                llmNeeded = true;
            }
        }

        // 6) 计划层推进：队列空闲且有计划步骤 → 交给技能层执行
        if (this.session.queue().current() == null && this.session.queue().pendingCount() == 0 && !this.plan.isEmpty()) {
            PlanStep step = this.plan.pollFirst();
            this.session.submit(step.task());
            AutopilotMod.LOGGER.info("[AutoPilot] 计划步骤：{}", step);
        }

        // 7) 离线脚本智能体（无 LLM 接管时驱动采集/建造/探索，形成离线闭环）
        if (!this.session.ai().isEnabled() && this.config.offlineAiEnabled) {
            this.offline.tick();
        }

        return llmNeeded;
    }

    /** 本地生存反射：优先进食，其次用 Q 决策「进攻 vs 撤退」。 */
    private void reflexSurvival(LocalPlayer p, ClientLevel lvl) {
        if (this.tryEat(p)) {
            return;
        }
        LivingEntity hostile = this.ctx.combat.findNearestHostile(lvl, p, 12.0);
        if (hostile == null || this.session.queue().current() != null) {
            return;
        }
        QTable.Action action = this.ctx.learning.decide(this.ctx);
        if (action == QTable.Action.FLEE || action == QTable.Action.HIDE) {
            Vec3 away = p.position().subtract(hostile.position());
            if (away.lengthSqr() < 0.001) {
                away = new Vec3(1.0, 0.0, 0.0);
            }
            away = away.normalize().scale(8.0).add(p.position());
            this.session.submit(new MoveToTask(new Vec3(away.x, p.position().y, away.z)));
            this.ctx.learning.learn(this.ctx, action, 0.5);
        } else {
            this.session.submit(new AttackNearestTask());
            this.ctx.learning.learn(this.ctx, action, 0.2);
        }
    }

    private boolean tryEat(LocalPlayer p) {
        InventoryManager inv = this.ctx.inventory;
        int slot = inv.findFoodSlot();
        if (slot < 0) {
            return false;
        }
        inv.selectSlot(slot);
        this.ctx.interaction.useSelectedItem();
        return true;
    }
}
