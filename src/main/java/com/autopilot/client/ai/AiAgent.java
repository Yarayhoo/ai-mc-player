package com.autopilot.client.ai;

import com.autopilot.AutopilotConfig;
import com.autopilot.AutopilotMod;
import com.autopilot.client.brain.BrainController;
import com.autopilot.client.core.AutopilotContext;
import com.autopilot.client.core.AutopilotSession;
import com.autopilot.client.core.TaskQueue;
import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AI 智能体（目标层）：
 * - 事件驱动决策（由计划层传入 llmNeeded），而非固定频率轮询。
 * - 结构化观测 + 摘要式长记忆（已做过什么）。
 * - schema 校验：非法参数反馈回 LLM 自动重试（有上限）。
 * - ReAct 反思：无动作的「思考」结果会触发有界续推。
 * - 指数退避 + 备选模型切换 + 本地规则降级（不再「5 次失败直接关闭」）。
 */
public final class AiAgent {
    private static final Gson GSON = new Gson();

    private final AutopilotContext ctx;
    private final AutopilotSession session;
    private final AutopilotConfig config;
    private final BrainController brain;
    private final AiClient client = new AiClient();
    private final ObservationBuilder observer = new ObservationBuilder();
    private final SchemaValidator validator = new SchemaValidator();
    private final MemorySummarizer memory = new MemorySummarizer();
    private final BackoffPolicy backoff = new BackoffPolicy();
    private final ActionExecutor executor;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "autopilot-ai");
        t.setDaemon(true);
        return t;
    });
    private final Object historyLock = new Object();
    private final List<Map<String, Object>> history = new ArrayList<>();
    private final AtomicReference<AiResult> readyResult = new AtomicReference<>();

    private volatile State state = State.IDLE;
    private volatile String lastError;
    private volatile long lastDecisionAt;
    private volatile int consecutiveParamErrors;
    private volatile int consecutiveErrors;
    private volatile boolean fallbackModelActive;
    private volatile String goal;
    private volatile boolean enabled;
    private int reflectTurnsRemaining;

    public AiAgent(AutopilotContext ctx, AutopilotSession session, BrainController brain) {
        this.ctx = ctx;
        this.session = session;
        this.config = ctx.config;
        this.brain = brain;
        this.executor = new ActionExecutor(ctx, this);
        this.goal = this.config.aiGoal;
        this.brain.setGoal(this.goal);
        this.resetHistory();
    }

    public boolean isEnabled() {
        return this.enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            this.state = State.IDLE;
            this.readyResult.set(null);
        }
    }

    public String goal() {
        return this.goal;
    }

    public void setGoal(String goal) {
        if (goal != null && !goal.isBlank()) {
            this.config.aiGoal = this.goal = goal.trim();
            this.brain.setGoal(goal.trim());
            ConfigStore.save(this.config);
            this.resetHistory();
        }
    }

    public String lastError() {
        return this.lastError;
    }

    /** token 消耗统计（供游戏内 /autopilot tokens 查看）。 */
    public TokenUsage tokenUsage() {
        return this.client.tokenUsage();
    }

    public TaskQueue queue() {
        return this.session.queue();
    }

    public void stop() {
        this.setEnabled(false);
        this.session.setEnabled(false);
    }

    /** 配置热更新后调用：重置退避与历史，使新的模型/Key 立即生效。 */
    public void onConfigChanged() {
        this.fallbackModelActive = false;
        this.consecutiveErrors = 0;
        this.consecutiveParamErrors = 0;
        this.reflectTurnsRemaining = 0;
        this.backoff.reset();
        this.resetHistory();
    }

    /** 世界切换重置：清空历史、记忆、退避与在途结果。 */
    public void resetForNewWorld() {
        this.readyResult.set(null);
        this.state = State.IDLE;
        this.consecutiveParamErrors = 0;
        this.consecutiveErrors = 0;
        this.fallbackModelActive = false;
        this.reflectTurnsRemaining = 0;
        this.backoff.reset();
        this.memory.reset();
        this.resetHistory();
    }

    /** 供 HUD 显示当前状态与失败计数。 */
    public int consecutiveErrors() {
        return this.consecutiveErrors;
    }

    public boolean fallbackModelActive() {
        return this.fallbackModelActive;
    }

    public void onTick(boolean llmNeeded) {
        if (!this.enabled) {
            return;
        }

        if (this.state == State.READY) {
            AiResult result = this.readyResult.getAndSet(null);
            this.state = State.IDLE;
            if (result != null) {
                this.handleResult(result);
            }
            return;
        }

        boolean idle = this.session.queue().current() == null && this.session.queue().pendingCount() == 0;
        if (this.state != State.IDLE || !idle) {
            return;
        }
        if (this.backoff.shouldWait()) {
            return; // 退避中：依赖本地规则反射兜底
        }

        // ReAct 有界续推：上一次无动作的「思考」结果触发继续推理
        if (this.reflectTurnsRemaining > 0) {
            this.reflectTurnsRemaining--;
            this.requestDecision();
            return;
        }

        // 彻底事件化：LLM 仅在关键事件（目标变更/计划耗尽/濒死/敌对/入夜/卡住）时被调用，删除空闲兜底
        if (llmNeeded) {
            this.requestDecision();
        }
    }

    private void handleResult(AiResult result) {
        // 计划 JSON 解析（替代 function-calling 的 tool_calls）
        List<AiAction> actions = PlanParser.parse(result.content());
        List<String> errors = this.validator.validate(actions, this.ctx);
        if (!errors.isEmpty()) {
            this.consecutiveParamErrors++;
            AutopilotMod.LOGGER.warn("[AutoPilot] 计划参数非法（第 {} 次）：{}", this.consecutiveParamErrors, errors);
            if (this.consecutiveParamErrors <= this.config.aiMaxRetries) {
                this.appendRetryFeedback(errors);
                this.requestDecision();
            } else {
                this.consecutiveParamErrors = 0;
                this.lastError = "参数非法：" + String.join("; ", errors);
                this.appendAssistant(actions);
            }
            return;
        }

        this.consecutiveParamErrors = 0;
        this.appendAssistant(actions);
        this.recordMemory(actions);
        this.executor.execute(actions);

        // ReAct：有文本但无动作 → 触发有界续推
        if (this.config.aiReAct && actions.isEmpty()
                && result.content() != null && !result.content().isBlank()) {
            this.reflectTurnsRemaining = this.config.aiReActMaxTurns;
        }
    }

    private void recordMemory(List<AiAction> actions) {
        for (AiAction a : actions) {
            switch (a.name()) {
                case "mineBlock" -> this.memory.record("挖掘过方块 (" + a.int_("x", 0) + "," + a.int_("y", 0) + "," + a.int_("z", 0) + ")");
                case "placeBlock" -> this.memory.record("在 (" + a.int_("x", 0) + "," + a.int_("y", 0) + "," + a.int_("z", 0) + ") 放置了方块");
                case "moveTo" -> this.memory.record("移动到过 (" + (int) a.num("x", 0) + "," + (int) a.num("y", 0) + "," + (int) a.num("z", 0) + ")");
                default -> {
                }
            }
        }
    }

    private void requestDecision() {
        String obsText = this.config.aiStructuredObservation
                ? GSON.toJson(this.observer.buildMap(this.ctx))
                : this.observer.build(this.ctx);
        String summary = this.memory.summary();

        String content = "当前长期目标：" + this.goal + "\n\n[观测]\n" + obsText;
        if (!summary.isBlank()) {
            content += "\n\n[长记忆（已做过什么 / 资源在哪）]\n" + summary;
        }
        if (this.config.llmInjectExperience) {
            content += "\n\n[经验摘要（避免重复犯错）]\n" + this.ctx.learning.experienceSummary();
        }
        content += "\n\n请输出下一步计划，严格按 JSON 格式：{\"steps\":[{\"action\":\"动作名\", ...参数}]}。"
                + "可用动作：moveTo(x,y,z)、mineBlock(x,y,z)、placeBlock(x,y,z)、useItemOn(x,y,z)、interactBlock(x,y,z,face,crouch)、"
                + "useItemOnEntity(target,radius)、attack(左键攻击/挖掘准星)、attackNearest、openInventory(打开背包)、wait(ticks)、jump(ticks)、holdUse(ticks)、dropItem(slot)、"
                + "sneak(sneak)、selectSlot(slot)、useItem、swapHands、setGoal(goal)、stop。坐标须在观测可见范围内。";

        LinkedHashMap<String, Object> userMsg = new LinkedHashMap<>();
        userMsg.put("role", "user");
        userMsg.put("content", content);

        List<Map<String, Object>> snapshot;
        synchronized (this.historyLock) {
            this.history.add(userMsg);
            this.maybeCompressHistoryLocked();
            snapshot = new ArrayList<>(this.history);
        }

        this.state = State.IN_FLIGHT;
        this.lastDecisionAt = System.currentTimeMillis();

        this.worker.submit(() -> {
            try {
                AiResult result = this.client.chat(this.config, snapshot);
                this.backoff.recordSuccess();
                this.consecutiveErrors = 0;
                this.lastError = null;
                this.ctx.debug.aiStatus = "正常（模型=" + this.config.aiModel
                        + (this.fallbackModelActive ? "，已切备选" : "") + "）";
                this.ctx.debug.tokenStatus = this.client.tokenUsage().summary();
                this.readyResult.set(result);
                this.state = State.READY;
            } catch (Exception e) {
                this.consecutiveErrors++;
                this.lastError = e.getMessage();
                this.ctx.debug.aiStatus = "连续失败 " + this.consecutiveErrors + " 次：" + e.getMessage()
                        + (this.backoff.shouldWait() ? "（指数退避中）" : "");
                this.ctx.debug.tokenStatus = this.client.tokenUsage().summary();
                AutopilotMod.LOGGER.error("[AutoPilot] AI 请求失败（第 {} 次）：{}", this.consecutiveErrors, e.getMessage());
                this.backoff.recordFailure(this.config.aiBackoffBaseMillis, this.config.aiBackoffMultiplier, this.config.aiBackoffMaxMillis);

                if (this.consecutiveErrors >= this.config.aiMaxConsecutiveErrors && !this.fallbackModelActive
                        && this.config.aiFallbackModel != null && !this.config.aiFallbackModel.isBlank()) {
                    this.fallbackModelActive = true;
                    AutopilotMod.LOGGER.warn("[AutoPilot] 连续失败，切换备选模型：{}", this.config.aiFallbackModel);
                }

                synchronized (this.historyLock) {
                    if (!this.history.isEmpty()) {
                        Map<String, Object> last = this.history.get(this.history.size() - 1);
                        if ("user".equals(last.get("role"))) {
                            this.history.remove(this.history.size() - 1);
                        }
                    }
                }
                // 回到 IDLE：退避到期后自动重试；期间由本地规则反射兜底
                this.state = State.IDLE;
            }
        });
    }

    private void maybeCompressHistoryLocked() {
        int max = Math.max(2, this.config.aiMaxHistoryMessages);
        while (this.history.size() > max + 1) {
            this.history.remove(1); // 保留 system，裁剪最早的非 system 消息
        }
    }

    private void appendAssistant(List<AiAction> actions) {
        // 历史瘦身：assistant 消息只存计划摘要（步骤名），不存完整计划 JSON
        String content = actions.isEmpty() ? "(无动作)" : "计划：" + describe(actions);
        synchronized (this.historyLock) {
            LinkedHashMap<String, Object> m = new LinkedHashMap<>();
            m.put("role", "assistant");
            m.put("content", content);
            this.history.add(m);
        }
    }

    private void appendRetryFeedback(List<String> errors) {
        synchronized (this.historyLock) {
            LinkedHashMap<String, Object> m = new LinkedHashMap<>();
            m.put("role", "user");
            m.put("content", "你上一步的计划参数不合法，请修正后重新输出计划 JSON：\n" + String.join("\n", errors));
            this.history.add(m);
        }
    }

    private void resetHistory() {
        synchronized (this.historyLock) {
            this.history.clear();
            LinkedHashMap<String, Object> sys = new LinkedHashMap<>();
            sys.put("role", "system");
            sys.put("content", systemPrompt());
            this.history.add(sys);
        }
    }

    private static String systemPrompt() {
        return "你是一名在《我的世界》(Minecraft) 中自主游玩的 AI 智能体，负责顶层规划：根据观测摘要与记忆，输出一份结构化的子目标计划（JSON），由本地控制器执行。\n\n行动准则：\n1. 只做顶层决策，输出计划 JSON：{\"steps\":[{\"action\":\"动作名\", ...参数}]}，一次可给 1 到多个步骤。\n2. 优先保证生存：远离敌对生物、保持血量，避免坠落或进入岩浆。\n3. 详细地形由本地寻路/控制器处理，你只需给出目标坐标与动作。\n4. 若无需行动，输出空计划 {\"steps\":[]}。\n5. 严格按给定 JSON 格式输出，不要输出 JSON 以外的内容。";
    }

    private static String describe(List<AiAction> actions) {
        StringBuilder sb = new StringBuilder();
        for (AiAction a : actions) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(a.name());
        }
        return sb.toString();
    }

    private enum State {
        IDLE,
        IN_FLIGHT,
        READY
    }
}
