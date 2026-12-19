package com.autopilot.client.ai;

/**
 * 摘要式长记忆：把历史压缩为「已做过什么 / 资源在哪 / 已知位置」的事实列表，
 * 替换被截断的早期消息，避免历史上限下丢失上下文，同时省 token。
 */
public final class MemorySummarizer {
    private static final int MAX_LENGTH = 4000;
    private final StringBuilder facts = new StringBuilder();

    public void record(String fact) {
        if (fact == null || fact.isBlank()) {
            return;
        }
        if (this.facts.indexOf(fact) >= 0) {
            return;
        }
        if (this.facts.length() > MAX_LENGTH) {
            this.facts.delete(0, this.facts.length() / 2);
        }
        this.facts.append("- ").append(fact).append('\n');
    }

    public String summary() {
        return this.facts.length() == 0 ? "" : this.facts.toString();
    }

    public boolean isEmpty() {
        return this.facts.length() == 0;
    }

    public void reset() {
        this.facts.setLength(0);
    }
}
