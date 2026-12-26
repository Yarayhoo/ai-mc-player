package com.autopilot.client.learning;

import java.util.HashMap;
import java.util.Map;

/**
 * 多臂老虎机（增量平均 + 简单探索）：
 * 学「这种地形下左绕 vs 右绕哪个更常脱困」，直接反哺寻路的卡住/绕障问题，越玩越会绕。
 */
public final class BanditModel {
    private final Map<String, double[]> values = new HashMap<>(); // context -> [左臂均值, 右臂均值]
    private final Map<String, int[]> counts = new HashMap<>();    // context -> [左尝试, 右尝试]

    /** 返回该情境下当前最优绕行方向（+1 右 / -1 左）；无经验时随机。 */
    public int bestArm(String context) {
        double[] v = this.values.get(context);
        if (v == null || (v[0] == 0.0 && v[1] == 0.0)) {
            return Math.random() < 0.5 ? 1 : -1;
        }
        return v[1] > v[0] ? 1 : -1;
    }

    /** 记录一次绕行结果：dir（+1/-1），是否成功脱困。 */
    public void update(String context, int dir, boolean success) {
        int arm = dir > 0 ? 1 : 0;
        double[] v = this.values.computeIfAbsent(context, k -> new double[2]);
        int[] c = this.counts.computeIfAbsent(context, k -> new int[2]);
        double reward = success ? 1.0 : 0.0;
        c[arm]++;
        v[arm] += (reward - v[arm]) / c[arm]; // 增量平均
    }

    public Map<String, double[]> snapshot() {
        return new HashMap<>(this.values);
    }

    public Map<String, int[]> countSnapshot() {
        return new HashMap<>(this.counts);
    }

    public void restore(Map<String, double[]> v, Map<String, int[]> c) {
        this.values.clear();
        if (v != null) {
            this.values.putAll(v);
        }
        this.counts.clear();
        if (c != null) {
            this.counts.putAll(c);
        }
    }

    public int size() {
        return this.values.size();
    }
}
