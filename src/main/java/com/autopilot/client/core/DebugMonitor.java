package com.autopilot.client.core;

/**
 * 集中式调试监测器：各模块（寻路/AI/token/任务）把自身状态写入，
 * {@link #report()} 汇总成一份诊断文本，供 /autopilot debug 输出到聊天栏，
 * 让玩家直观看到「到底哪里出错」，而非只给「卡住/不动」的判断。
 */
public final class DebugMonitor {

    /** 寻路状态（Navigator 写入）。 */
    public volatile String navigator = "";

    /** AI 状态（AiAgent 写入：最近错误 / 连续失败 / 退避）。 */
    public volatile String aiStatus = "";

    /** token 消耗（AiClient 写入）。 */
    public volatile String tokenStatus = "";

    /** 当前任务与卡住原因（Session 写入）。 */
    public volatile String taskStatus = "";

    public String report() {
        StringBuilder sb = new StringBuilder();
        sb.append("[寻路] ").append(empty(this.navigator)).append('\n');
        sb.append("[AI] ").append(empty(this.aiStatus)).append('\n');
        sb.append("[Token] ").append(empty(this.tokenStatus)).append('\n');
        sb.append("[任务] ").append(empty(this.taskStatus));
        return sb.toString();
    }

    private static String empty(String s) {
        return (s == null || s.isBlank()) ? "无" : s;
    }
}
