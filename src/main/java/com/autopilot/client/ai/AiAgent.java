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
    private final Grounder grounder = new Grounder();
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
    private List<Grounder.Candidate> candidates = List.of();
    private volatile String lastTaskResult = "";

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
        // 候选选择解析：LLM 只回 id，坐标/动作由模组候选表回填，杜绝幻觉
        List<Integer> picks = PlanParser.parsePicks(result.content());
        List<AiAction> actions = Grounder.resolve(this.candidates, picks);

        // 校验：id 是否都有效（选了不存在的 id = 幻觉，反馈重试）
        if (picks.isEmpty() || actions.size() < picks.size()) {
            this.consecutiveParamErrors++;
            AutopilotMod.LOGGER.warn("[AutoPilot] 候选 id 无效（第 {} 次）：picks={}", this.consecutiveParamErrors, picks);
            if (this.consecutiveParamErrors <= this.config.aiMaxRetries) {
                this.appendRetryFeedback("你选择的候选 id 无效或为空，请从候选菜单中重新选择（输出 {\"pick\":[id,...]}）");
                this.requestDecision();
            } else {
                this.consecutiveParamErrors = 0;
                this.lastError = "候选 id 无效：" + picks;
                this.appendAssistant(picks, actions);
            }
            return;
        }

        this.consecutiveParamErrors = 0;
        this.appendAssistant(picks, actions);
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
        // 生成候选菜单（模组扫描，真实坐标 + 类型 + 距离）
        this.candidates = this.grounder.generate(this.ctx);
        String menu = Grounder.toMenu(this.candidates);

        String obsText = this.config.aiStructuredObservation
                ? GSON.toJson(this.observer.buildMap(this.ctx))
                : this.observer.build(this.ctx);
        String summary = this.memory.summary();

        String content = "当前长期目标：" + this.goal + "\n\n[观测摘要]\n" + obsText;
        if (!summary.isBlank()) {
            content += "\n\n[长记忆（已做过什么 / 资源在哪）]\n" + summary;
        }
        if (this.config.llmInjectExperience) {
            content += "\n\n[经验摘要（避免重复犯错）]\n" + this.ctx.learning.experienceSummary();
        }
        if (!this.lastTaskResult.isEmpty()) {
            content += "\n\n[上次执行结果]\n" + this.lastTaskResult;
        }
        content += "\n\n[候选菜单（只能选 id，不要写坐标或发明动作）]\n" + menu;
        content += "\n\n请从菜单选择 1 到多个候选 id，只输出 JSON：{\"pick\":[id,...]}。";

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

    private void appendAssistant(List<Integer> picks, List<AiAction> actions) {
        // 历史瘦身：assistant 消息只存选中的候选摘要，不存坐标 JSON
        String content = actions.isEmpty() ? "(未选)" : "选择：" + describePicks(this.candidates, picks);
        synchronized (this.historyLock) {
            LinkedHashMap<String, Object> m = new LinkedHashMap<>();
            m.put("role", "assistant");
            m.put("content", content);
            this.history.add(m);
        }
    }

    private void appendRetryFeedback(String message) {
        synchronized (this.historyLock) {
            LinkedHashMap<String, Object> m = new LinkedHashMap<>();
            m.put("role", "user");
            m.put("content", message);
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
        return "你是一名在《我的世界》(Minecraft) 中自主游玩的 AI 智能体，负责顶层决策。\n\n"
                + "工作方式：模组会给你一份「候选菜单」，每项是已由模组扫描验证好的真实动作（带 id、真实坐标、真实类型、距离）。你只从菜单里选 id，不要自己写坐标、不要发明动作。\n\n"
                + "行动准则：\n"
                + "1. 只输出选择 JSON：{\"pick\":[id,...]}，id 必须是菜单里出现过的。\n"
                + "2. 优先保证生存：远离敌对、保持血量、避免坠落或进入岩浆。\n"
                + "3. 根据长期目标与上次执行结果做选择（如目标是采集木头就选挖木头的候选）。\n"
                + "4. 无需行动可输出 {\"pick\":[]}。\n"
                + "5. 严格按 JSON 格式输出，不要输出 JSON 以外的内容。";
    }

    private static String describePicks(List<Grounder.Candidate> candidates, List<Integer> picks) {
        StringBuilder sb = new StringBuilder();
        for (int pid : picks) {
            for (Grounder.Candidate c : candidates) {
                if (c.id() == pid) {
                    if (sb.length() > 0) {
                        sb.append("; ");
                    }
                    sb.append('#').append(pid).append(' ').append(c.label());
                    break;
                }
            }
        }
        return sb.toString();
    }

    /** 任务执行结果回填（供 Session 在任务结束时调用，纠正 LLM 认知）。 */
    public void recordTaskResult(String taskDesc, boolean success) {
        this.lastTaskResult = "上次执行：" + taskDesc + " → " + (success ? "成功" : "失败");
    }

    private enum State {
        IDLE,
        IN_FLIGHT,
        READY
    }
}
