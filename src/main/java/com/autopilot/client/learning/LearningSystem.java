package com.autopilot.client.learning;

import com.autopilot.AutopilotConfig;
import com.autopilot.client.core.AutopilotContext;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 内置学习系统总入口：经验采集 + 多臂老虎机 + 策略网络（MLP）+ Q 表 + 空间记忆 + 持久化 + 反哺。
 * 全程客户端轻量运行（无 GPU），学习结果反哺 BrainController（绕行方向/进食/战斗）与 LLM prompt。
 *
 * <p>v0.6.2 起决策主体从纯表格 Q 表升级为小型策略网络（{@link PolicyNetwork}），
 * 读连续情境特征向量、输出各动作 Q 值，用示范（监督）+ 奖励（TD）在线训练。</p>
 */
public final class LearningSystem {
    private static final int STATE_DIM = 6;
    private static final int HIDDEN_DIM = 24;
    private static final double POLICY_LR = 0.05;
    private static final double POLICY_EPSILON = 0.15;
    private static final double POLICY_GAMMA = 0.9;

    private final AutopilotConfig config;
    private final BanditModel bandit = new BanditModel();
    private final QTable qtable = new QTable();
    private final SpatialMemory memory = new SpatialMemory();
    private final RewardTracker reward = new RewardTracker();
    private final DemonstrationRecorder recorder;
    private final PolicyNetwork policy = new PolicyNetwork(STATE_DIM, HIDDEN_DIM, QTable.Action.values().length);

    private int tickCounter;
    private int stuckCount;
    private String terrainContext = "default";
    private String lastContext = "default";
    private QTable.Action lastAction;
    private double[] lastStateVector = new double[STATE_DIM];
    private double accumulatedReward;
    private boolean watchMode;

    public LearningSystem(AutopilotConfig config) {
        this.config = config;
        ExperienceStore.load(this.bandit, this.qtable, this.memory, this.policy);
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

    /** 监督式注入演示动作到 Q 表（供 DemonstrationRecorder 调用）。 */
    void supervise(String context, QTable.Action action, double reward) {
        this.qtable.supervise(context, action, reward);
    }

    /** 监督式训练策略网络（供 DemonstrationRecorder 调用）。 */
    void supervisePolicy(AutopilotContext ctx, QTable.Action action, double reward) {
        double[] s = stateVector(ctx);
        this.policy.train(s, action.ordinal(), reward, POLICY_LR * 0.5);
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
        this.accumulatedReward += this.reward.sample(p);
        this.memory.markExplored(p.blockPosition());
        BlockPos feet = p.blockPosition();
        this.terrainContext = ctx.level().getBlockState(feet.below()).getBlock().getName().getString();
        if (++this.tickCounter >= this.config.learningSaveIntervalTicks) {
            this.tickCounter = 0;
            this.save();
        }
    }

    /** 绕行方向偏好（反哺 Navigator 贪心侧向滑移）。 */
    public int detourPreference() {
        return this.bandit.bestArm(this.terrainContext);
    }

    public void recordDetourOutcome(String context, int dir, boolean success) {
        this.bandit.update(context, dir, success);
    }

    public void recordDetour(int dir, boolean success) {
        this.bandit.update(this.terrainContext, dir, success);
    }

    /** 任务结束：成败奖励 + 累积即时奖励作为反馈。 */
    public void onTaskEnd(boolean success, String actionName) {
        if (!this.config.learningEnabled) {
            return;
        }
        double r = (success ? 1.0 : -1.0) + this.accumulatedReward;
        this.accumulatedReward = 0.0;
        String next = this.terrainContext;
        if (this.lastAction != null) {
            this.qtable.update(this.lastContext, this.lastAction, r, next);
            double target = r + POLICY_GAMMA * maxQ(this.policy.forward(this.lastStateVector));
            this.policy.train(this.lastStateVector, this.lastAction.ordinal(), target, POLICY_LR);
        }
        this.lastAction = null;
    }

    public void onStuck() {
        this.stuckCount++;
    }

    public void onMined(BlockPos pos) {
        this.memory.markResource(pos);
    }

    public void onHazard(BlockPos pos) {
        this.memory.markHazard(pos);
    }

    /** 策略网络决策：读连续情境特征，ε-greedy 选宏观动作。 */
    public QTable.Action decide(AutopilotContext ctx) {
        this.lastContext = contextFor(ctx);
        this.lastStateVector = stateVector(ctx);
        int idx = this.policy.chooseAction(this.lastStateVector, POLICY_EPSILON);
        this.lastAction = QTable.Action.values()[idx];
        return this.lastAction;
    }

    /** 显式学习一次（供 BrainController 在动作执行后反馈奖励）。 */
    public void learn(AutopilotContext ctx, QTable.Action action, double reward) {
        this.qtable.update(this.lastContext, action, reward, contextFor(ctx));
        double[] next = stateVector(ctx);
        double target = reward + POLICY_GAMMA * maxQ(this.policy.forward(next));
        this.policy.train(this.lastStateVector, action.ordinal(), target, POLICY_LR);
        this.lastStateVector = next;
    }

    public boolean isKnownHazardChunk(BlockPos pos) {
        return this.memory.isKnownHazardChunk(pos);
    }

    public boolean isExploredChunk(BlockPos pos) {
        return this.memory.isExploredChunk(pos);
    }

    public int stuckCount() {
        return this.stuckCount;
    }

    /** 经验摘要（注入 LLM prompt）。 */
    public String experienceSummary() {
        return "已积累经验：绕行偏好 " + this.bandit.size() + " 条，决策情境 " + this.qtable.size()
                + " 条，危险区 " + this.memory.hazardCount() + " 处，资源点 " + this.memory.resourceCount()
                + " 处，本次卡住 " + this.stuckCount + " 次（策略网络在线更新中）。";
    }

    public void reset() {
        this.reward.reset();
        this.stuckCount = 0;
        this.lastAction = null;
        this.accumulatedReward = 0.0;
        // 空间记忆与模型保留（跨世界仍有参考价值）
    }

    public void save() {
        ExperienceStore.save(this.bandit, this.qtable, this.memory, this.policy);
    }

    /** 连续情境特征向量：血量/饥饿/威胁/昼夜/手持食物/脚下危险。 */
    double[] stateVector(AutopilotContext ctx) {
        LocalPlayer p = ctx.player();
        if (p == null || ctx.level() == null) {
            return new double[STATE_DIM];
        }
        double[] v = new double[STATE_DIM];
        v[0] = clamp01(p.getHealth() / Math.max(1.0, p.getMaxHealth()));
        v[1] = clamp01(p.getFoodData().getFoodLevel() / 20.0);
        v[2] = clamp01(countThreats(ctx, p) / 3.0);
        long t = ctx.level().getLevelData().getGameTime();
        v[3] = Math.floorMod(t, 24000L) >= 13000L ? 1.0 : 0.0;
        v[4] = isFood(p.getMainHandItem()) ? 1.0 : 0.0;
        BlockState below = ctx.level().getBlockState(p.blockPosition().below());
        v[5] = (below.is(Blocks.LAVA) || below.is(Blocks.CACTUS)) ? 1.0 : 0.0;
        return v;
    }

    /** 离散化情境特征：(血量桶, 饥饿桶, 威胁桶, 昼夜, 脚下地形)。 */
    String contextFor(AutopilotContext ctx) {
        LocalPlayer p = ctx.player();
        if (p == null || ctx.level() == null) {
            return "none";
        }
        int hpBucket = (int) (p.getHealth() / 6.0);
        int foodBucket = p.getFoodData().getFoodLevel() / 6;
        int threat = countThreats(ctx, p);
        boolean night = Math.floorMod(ctx.level().getLevelData().getGameTime(), 24000L) >= 13000L;
        String ground = ctx.level().getBlockState(p.blockPosition().below()).getBlock().getName().getString();
        return "hp" + hpBucket + "_f" + foodBucket + "_t" + threat + "_" + (night ? "n" : "d") + "_" + ground;
    }

    private static int countThreats(AutopilotContext ctx, LocalPlayer p) {
        int threat = 0;
        for (Entity e : ctx.level().entitiesForRendering()) {
            if (e instanceof Monster && p.distanceToSqr(e) < 256.0) {
                if (++threat >= 3) {
                    break;
                }
            }
        }
        return threat;
    }

    private static boolean isFood(ItemStack stack) {
        return !stack.isEmpty() && stack.has(DataComponents.FOOD);
    }

    private static double maxQ(double[] q) {
        double m = q[0];
        for (int i = 1; i < q.length; i++) {
            if (q[i] > m) {
                m = q[i];
            }
        }
        return m;
    }

    private static double clamp01(double v) {
        return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
    }
}
