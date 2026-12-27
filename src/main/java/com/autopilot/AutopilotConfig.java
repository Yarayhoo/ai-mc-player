package com.autopilot;

/**
 * AutoPilot 运行配置。字段通过 {@code ConfigStore} 反射读写 JSON（config/autopilot.json），
 * API Key 可选加密存储。GUI 面板与命令可即时修改并热更新到运行中的会话。
 */
public final class AutopilotConfig {

    // ===== 移动 / 底层控制 =====
    public float moveSpeed = 1.0F;
    public float reachDistance = 4.5F;
    public double arrivalRadius = 0.5;
    public int repathInterval = 20;
    public boolean autoJump = true;
    public boolean autoSprint = true;
    public int scanRadius = 16;
    public float rotationSpeed = 20.0F;

    // ===== 寻路（重构后）=====
    /** 是否在后台线程异步寻路（快照 + 时间预算），避免阻塞渲染线程掉帧。 */
    public boolean pathAsync = true;
    /** 是否启用跳点/走廊压缩，显著减少 A* 展开节点数。 */
    public boolean pathJumpPoint = true;
    /** 单次寻路时间预算（毫秒），超时返回已找到的最优部分路径（次优解）。 */
    public long pathTimeoutMillis = 250;
    /** 最大探索节点数上限。 */
    public int pathMaxNodes = 20000;
    /** 无完整路径时退化为「朝目标方向走 + 局部重寻路」的贪心模式。 */
    public boolean pathGreedyFallback = true;
    /** 世界快照半径（格），决定跨区块全局规划范围；客户端已加载区块有限时自动收缩。 */
    public int pathSnapshotRadius = 48;
    /** 移动前是否做视线（clip）校验，被挡立即重寻而非等卡住脱困。 */
    public boolean pathLineOfSight = true;
    /** 路径点推进失败计数阈值（tick）：连续 N tick 无法靠近当前点则强制推进。 */
    public int pathFollowFailTicks = 15;
    /** 路径抽样重验证间隔（tick）：每 N tick 校验前方几个 waypoint 是否仍可通行。 */
    public int pathVerifyIntervalTicks = 20;

    // ===== AI 大模型 =====
    public boolean aiEnabled = false;
    public String aiApiBaseUrl = "https://api.openai.com/v1";
    public String aiApiKey = "";
    public String aiModel = "gpt-4o-mini";
    /** 连续失败退避后切换的备选模型（留空则不切换）。 */
    public String aiFallbackModel = "";
    public double aiTemperature = 0.2;
    public int aiMaxTokens = 1024;
    /** 事件驱动关闭时，作为兜底的固定决策间隔（tick）。 */
    public int aiDecisionIntervalTicks = 40;
    public int aiObservationRadius = 6;
    public int aiMaxHistoryMessages = 10;
    public int aiHttpTimeoutMillis = 30000;
    public String aiGoal = "探索周围环境，收集基础资源（木头、石头），躲避危险并保证生存。";

    // ===== AI 工程 =====
    /** SSE 流式响应（减少等待）；端点不支持时自动回退非流式。 */
    public boolean aiStreaming = true;
    /** 事件驱动决策（血量突变/发现敌对/卡住/入夜/目标变更），而非固定频率轮询。 */
    public boolean aiEventDriven = true;
    /** 事件驱动模式下的兜底最小决策间隔（tick），空闲太久也会请求一次。 */
    public int aiIdleMinIntervalTicks = 120;
    /** 参数非法时的自动重试次数。 */
    public int aiMaxRetries = 3;
    /** 连续失败退避阈值（超过后进入指数退避 + 备选模型 + 本地规则降级，而非直接关闭）。 */
    public int aiMaxConsecutiveErrors = 8;
    public long aiBackoffBaseMillis = 1000;
    public double aiBackoffMultiplier = 2.0;
    public long aiBackoffMaxMillis = 30000;
    /** ReAct 反思循环：执行后根据结果在单轮内继续推理（有上限）。 */
    public boolean aiReAct = true;
    public int aiReActMaxTurns = 3;
    /** 结构化 JSON 观测（省 token、便于校验）。 */
    public boolean aiStructuredObservation = true;
    /** 每 N 轮把历史压缩为摘要式长记忆（已做过什么 / 资源在哪）。 */
    public int aiMemorySummarizeEvery = 20;
    /** 计划层最大步骤数。 */
    public int aiMaxPlanSteps = 8;

    // ===== 安全护栏 =====
    public boolean safetyEnabled = true;
    public boolean safetyAvoidLava = true;
    public boolean safetyAvoidVoid = true;
    /** 允许到达的最低 Y 坐标（防止坠入虚空）。 */
    public int safetyMinSafeY = -55;
    /** 血量低于此值时触发撤退/进食反射。 */
    public double safetyFleeHealth = 6.0;
    /** 保护玩家自建方块（mod 放置的方块、箱子/床等默认受保护），避免误拆建筑。 */
    public boolean safetyProtectPlayerBlocks = true;
    /** 单次 AI 动作坐标与玩家距离上限（格），超距参数判非法。 */
    public double safetyMaxActionDistance = 96.0;

    // ===== 内置学习 AI（离线脚本智能体 + 增量学习，无 LLM 也能采集/建造/生存）=====
    /** 无 LLM 接管时启用离线 FSM 智能体（目标栈驱动，自动采集/建造/生存）。 */
    public boolean offlineAiEnabled = true;
    /** 增量学习开关（经验采集 + 多臂老虎机 + Q 表 + 空间记忆）。 */
    public boolean learningEnabled = true;
    /** 经验/学习模型持久化间隔（tick，20 tick=1 秒）。 */
    public int learningSaveIntervalTicks = 1200;
    /** 有网时把「经验摘要」注入 LLM prompt，让云端大模型少重复犯错。 */
    public boolean llmInjectExperience = true;
    /** 观察模式：玩家正常玩，模组静默学习（把演示动作监督式注入 Q 表与绕障方向）。 */
    public boolean watchMode = false;

    // ===== UI / 工程 =====
    /** 调试 HUD 开关（默认关闭；调试信息由 /autopilot debug 输出到聊天栏）。 */
    public boolean hudEnabled = false;
    /** API Key 加密存储（AES-GCM，密钥派生自本机用户；失败时回退明文并告警）。 */
    public boolean encryptApiKey = true;
}
