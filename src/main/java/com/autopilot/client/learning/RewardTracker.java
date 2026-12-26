package com.autopilot.client.learning;

import net.minecraft.client.player.LocalPlayer;

/**
 * 奖励信号采集：持续监测血量/饥饿/位置，产出即时奖励增量，
 * 供经验采集（情境, 动作, 奖励）使用——掉血惩罚、回血/进食奖励、坠落惩罚。
 */
public final class RewardTracker {
    private double lastHealth = -1;
    private int lastFood = -1;
    private double lastY = Double.NaN;

    public void reset() {
        this.lastHealth = -1;
        this.lastFood = -1;
        this.lastY = Double.NaN;
    }

    /** 采样一帧，返回本帧奖励增量。 */
    public double sample(LocalPlayer p) {
        if (p == null) {
            return 0.0;
        }
        double reward = 0.0;

        double hp = p.getHealth();
        if (this.lastHealth >= 0) {
            double d = hp - this.lastHealth;
            if (d < 0) {
                reward += d * 3.0;    // 掉血惩罚
            } else if (d > 0) {
                reward += d * 1.0;    // 回血奖励
            }
        }
        this.lastHealth = hp;

        int food = p.getFoodData().getFoodLevel();
        if (this.lastFood >= 0 && food > this.lastFood) {
            reward += (food - this.lastFood) * 0.5; // 进食奖励
        }
        this.lastFood = food;

        double y = p.getY();
        if (!Double.isNaN(this.lastY)) {
            double dy = y - this.lastY;
            if (dy < -4.0) {
                reward -= 5.0;        // 坠落惩罚
            }
        }
        this.lastY = y;

        return reward;
    }
}
