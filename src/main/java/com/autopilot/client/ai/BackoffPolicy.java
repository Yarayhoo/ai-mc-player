package com.autopilot.client.ai;

/** 指数退避策略：连续失败后逐步拉长重试间隔，替代「5 次失败直接关闭」。 */
public final class BackoffPolicy {
    private int failures;
    private long nextAttemptAt;

    public void recordSuccess() {
        this.failures = 0;
        this.nextAttemptAt = 0L;
    }

    public void recordFailure(long baseMillis, double multiplier, long maxMillis) {
        this.failures++;
        double delay = (double) baseMillis * Math.pow(multiplier, (double) (this.failures - 1));
        this.nextAttemptAt = System.currentTimeMillis() + (long) Math.min(delay, (double) maxMillis);
    }

    public boolean shouldWait() {
        return System.currentTimeMillis() < this.nextAttemptAt;
    }

    public int failures() {
        return this.failures;
    }

    public void reset() {
        this.failures = 0;
        this.nextAttemptAt = 0L;
    }
}
