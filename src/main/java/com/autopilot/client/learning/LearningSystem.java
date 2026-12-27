package com.autopilot.client.learning;

import com.autopilot.AutopilotConfig;
import com.autopilot.client.core.AutopilotContext;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Monster;

/**
 * 内置学习系统总入口：经验采集 + 多臂老虎机 + Q 表 + 空间记忆 + 持久化 + 反哺。
 * 全程客户端轻量运行（无 GPU），学习结果反哺 BrainController（绕行方向/进食/战斗）与 LLM prompt。
 */
public final class LearningSystem {
    private final AutopilotConfig config;
    private final BanditModel bandit = new BanditModel();
    private final QTable qtable = new QTable();
    private final SpatialMemory memory = new SpatialMemory();
    private final RewardTracker reward = new RewardTracker();
    private final DemonstrationRecorder recorder;

    private int tickCounter;
    private int stuckCount;
    private String terrainContext = "default";
    private String lastContext = "default";
    private QTable.Action lastAction;
    private double accumulatedReward;
    private boolean watchMode;

    public LearningSystem(AutopilotConfig config) {
        this.config = config;
        ExperienceStore.load(this.bandit, this.qtable, this.memory);
        this.recorder = new DemonstrationRecorder(this);
    }

    /** 观察模式开关（/autopilot watch）：玩家正常玩，模组静默学习。 */
    public void setWatchMode(boolean on) {
        if (this.watchMode && !on) {
            this.save(); // 退出观察时持久化学习数据
        }
        this.watchMode = on;
    }

    public boolean isWatchMode() {
        return this.watchMode;
    }

    /** 观察模式：每 tick 记录演示（独立于接管状态，玩家正常玩时静默学习）。 */
    public void recordDemonstration(AutopilotContext ctx) {
        if (!this.config.learningEnabled || !this.watchMode) {
            return;
        }
        this.recorder.onTick(ctx);
    }

    /** 监督式注入演示动作（供 DemonstrationRecorder 调用）。 */
    void supervise(String context, QTable.Action action, double reward) {
        this.qtable.supervise(context, action, reward);
    }

    /** 每 tick：采样奖励、标记已探索、更新地形上下文、周期性持久化。 */
    public void onTick(AutopilotContext ctx) {
        if (!this.config.learningEnabled) {
            return;
        }
        LocalPlayer p = ctx.player();
        if (p == null || ctx.level() == null) {
            return;
        }
        // 奖励信号采样（掉血/坠落/进食），累积到任务结束反馈
        this.accumulatedReward += this.reward.sample(p);
        // 空间记忆：标记已探索区块
        this.memory.markExplored(p.blockPosition());
        // 更新地形上下文（供 bandit 绕行偏好）
        BlockPos feet = p.blockPosition();
        this.terrainContext = ctx.level().getBlockState(feet.below()).getBlock().getName().getString();
        // 周期性持久化
        if (++this.tickCounter >= this.config.learningSaveIntervalTicks) {
            this.tickCounter = 0;
            this.save();
        }
    }

    /** 绕行方向偏好（反哺 Navigator 贪心侧向滑移）。 */
    public int detourPreference() {
        return this.bandit.bestArm(this.terrainContext);
    }

    /** 记录一次绕行脱困结果（反哺 bandit）。 */
    public void recordDetourOutcome(String context, int dir, boolean success) {
        this.bandit.update(context, dir, success);
    }

    /** 便捷：用当前地形上下文记录绕行结果（供任务层调用）。 */
    public void recordDetour(int dir, boolean success) {
        this.bandit.update(this.terrainContext, dir, success);
    }

    /** 任务结束：成败奖励 + 累积即时奖励（掉血/坠落/进食）作为反馈。 */
    public void onTaskEnd(boolean success, String actionName) {
        if (!this.config.learningEnabled) {
            return;
        }
        double r = (success ? 1.0 : -1.0) + this.accumulatedReward;
        this.accumulatedReward = 0.0;
        String next = this.terrainContext;
        if (this.lastAction != null) {
            this.qtable.update(this.lastContext, this.lastAction, r, next);
        }
        this.lastAction = null;
    }

    /** 卡住事件（StuckRecovery 触发 / 停滞检测）。 */
    public void onStuck() {
        this.stuckCount++;
    }

    /** 采集成功：标记资源点。 */
    public void onMined(BlockPos pos) {
        this.memory.markResource(pos);
    }

    /** 记录危险区（发现岩浆/坠落点/刷怪点）。 */
    public void onHazard(BlockPos pos) {
        this.memory.markHazard(pos);
    }

    /** Q 决策：根据当前情境选择宏观动作（进攻/撤退/进食/躲避/采集/探索）。 */
    public QTable.Action decide(AutopilotContext ctx) {
        this.lastContext = contextFor(ctx);
        this.lastAction = this.qtable.choose(this.lastContext);
        return this.lastAction;
    }

    /** 显式学习一次（供 BrainController 在动作执行后反馈奖励）。 */
    public void learn(AutopilotContext ctx, QTable.Action action, double reward) {
        this.qtable.update(this.lastContext, action, reward, contextFor(ctx));
    }

    /** 是否已知危险区块（空间记忆，供 OfflineAgent 避让）。 */
    public boolean isKnownHazardChunk(BlockPos pos) {
        return this.memory.isKnownHazardChunk(pos);
    }

    public boolean isExploredChunk(BlockPos pos) {
        return this.memory.isExploredChunk(pos);
    }

    public int stuckCount() {
        return this.stuckCount;
    }

    /** 经验摘要（注入 LLM prompt，让云端大模型少重复犯错）。 */
    public String experienceSummary() {
        return "已积累经验：绕行偏好 " + this.bandit.size() + " 条，决策情境 " + this.qtable.size()
                + " 条，危险区 " + this.memory.hazardCount() + " 处，资源点 " + this.memory.resourceCount()
                + " 处，本次卡住 " + this.stuckCount + " 次。";
    }

    public void reset() {
        this.reward.reset();
        this.stuckCount = 0;
        this.lastAction = null;
        this.accumulatedReward = 0.0;
        // 空间记忆与模型保留（跨世界仍有参考价值）
    }

    public void save() {
        ExperienceStore.save(this.bandit, this.qtable, this.memory);
    }

    /** 离散化情境特征：(血量桶, 饥饿桶, 威胁桶, 昼夜, 脚下地形)。 */
    String contextFor(AutopilotContext ctx) {
        LocalPlayer p = ctx.player();
        if (p == null || ctx.level() == null) {
            return "none";
        }
        int hpBucket = (int) (p.getHealth() / 6.0);
        int foodBucket = p.getFoodData().getFoodLevel() / 6;
        int threat = 0;
        for (Entity e : ctx.level().entitiesForRendering()) {
            if (e instanceof Monster && p.distanceToSqr(e) < 256.0) {
                if (++threat >= 3) {
                    break;
                }
            }
        }
        boolean night = Math.floorMod(ctx.level().getLevelData().getGameTime(), 24000L) >= 13000L;
        String ground = ctx.level().getBlockState(p.blockPosition().below()).getBlock().getName().getString();
        return "hp" + hpBucket + "_f" + foodBucket + "_t" + threat + "_" + (night ? "n" : "d") + "_" + ground;
    }
}
