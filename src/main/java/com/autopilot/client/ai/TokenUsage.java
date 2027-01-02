package com.autopilot.client.ai;

/**
 * LLM token 消耗统计：从 API 响应的 usage 字段累计 prompt/completion/total tokens 与请求次数，
 * 供游戏内 /autopilot tokens 查看。
 */
public final class TokenUsage {

    private long promptTokens;
    private long completionTokens;
    private long totalTokens;
    private int requests;

    public void add(long prompt, long completion) {
        this.promptTokens += prompt;
        this.completionTokens += completion;
        this.totalTokens += prompt + completion;
        this.requests++;
    }

    public String summary() {
        if (this.requests == 0) {
            return "尚无请求";
        }
        return "请求 " + this.requests + " 次 | 输入 " + this.promptTokens
                + " | 输出 " + this.completionTokens + " | 合计 " + this.totalTokens + " token";
    }

    public long total() {
        return this.totalTokens;
    }

    public long promptTokens() {
        return this.promptTokens;
    }

    public long completionTokens() {
        return this.completionTokens;
    }

    public int requests() {
        return this.requests;
    }

    public void reset() {
        this.promptTokens = 0;
        this.completionTokens = 0;
        this.totalTokens = 0;
        this.requests = 0;
    }
}
