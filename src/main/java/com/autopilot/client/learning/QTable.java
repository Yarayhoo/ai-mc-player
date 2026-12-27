package com.autopilot.client.learning;

import java.util.HashMap;
import java.util.Map;

/**
 * 情境 → 动作 Q 表（表格 Q-learning，离散化特征，客户端轻量可跑、无需 GPU）。
 * 特征情境由（血量、威胁数、饥饿、时间、脚下地形）离散化而来，
 * 学习「何时进攻/撤退/进食/躲避/采集」。
 */
public final class QTable {
    public enum Action { ATTACK, FLEE, EAT, HIDE, MINE, EXPLORE }

    private static final double ALPHA = 0.2;
    private static final double GAMMA = 0.9;
    private static final double EPSILON = 0.15;

    private final Map<String, double[]> q = new HashMap<>();

    /** epsilon-greedy 选择动作。 */
    public Action choose(String context) {
        double[] qv = this.q.computeIfAbsent(context, k -> new double[Action.values().length]);
        if (Math.random() < EPSILON) {
            return Action.values()[(int) (Math.random() * Action.values().length)];
        }
        int best = 0;
        for (int i = 1; i < qv.length; i++) {
            if (qv[i] > qv[best]) {
                best = i;
            }
        }
        return Action.values()[best];
    }

    /** 更新 Q 值。 */
    public void update(String context, Action action, double reward, String nextContext) {
        double[] qv = this.q.computeIfAbsent(context, k -> new double[Action.values().length]);
        double[] nq = this.q.computeIfAbsent(nextContext, k -> new double[Action.values().length]);
        double maxNext = 0.0;
        for (double x : nq) {
            if (x > maxNext) {
                maxNext = x;
            }
        }
        int a = action.ordinal();
        qv[a] += ALPHA * (reward + GAMMA * maxNext - qv[a]);
    }

    /** 监督式更新：把演示动作以「示范奖励」直接注入 Q 值（等价于监督初始化），加速收敛。 */
    public void supervise(String context, Action action, double reward) {
        double[] qv = this.q.computeIfAbsent(context, k -> new double[Action.values().length]);
        int a = action.ordinal();
        qv[a] += ALPHA * (reward - qv[a]);
    }

    public Map<String, double[]> snapshot() {
        return new HashMap<>(this.q);
    }

    public void restore(Map<String, double[]> m) {
        this.q.clear();
        if (m != null) {
            this.q.putAll(m);
        }
    }

    public int size() {
        return this.q.size();
    }
}
