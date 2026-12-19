package com.autopilot.client.ai;

import java.util.List;

/** LLM 一轮决策的结果：文本内容 + 动作列表。 */
public record AiResult(String content, List<AiAction> actions) {
}
