package com.autopilot.client.pathfinding;

import java.util.List;
import net.minecraft.world.phys.Vec3;

/**
 * 一条寻路结果：世界坐标路径点序列，按顺序跟随。
 * 跟随逻辑用「推进失败计数」而非固定距离阈值：连续若干 tick 无法靠近当前路径点
 * （被障碍挡住、无法精确到达），就强制推进到下一个点，避免在同一个点前死等。
 */
public final class Path {
    private static final double ARRIVE_SQ = 0.09;   // 0.3 格内视为到达
    private static final double STALL_SQ = 0.01;    // 0.1 格内视为"没动"

    private final List<Vec3> points;
    private int index;
    private Vec3 lastPos;
    private int failCount;
    private int maxFailTicks = 15;

    public Path(List<Vec3> points) {
        this.points = points;
        this.index = points.isEmpty() ? 0 : 1;
    }

    public void setMaxFailTicks(int ticks) {
        this.maxFailTicks = Math.max(3, ticks);
    }

    public Vec3 current() {
        return this.index < this.points.size() ? this.points.get(this.index) : null;
    }

    public void advance() {
        this.index++;
    }

    public boolean done() {
        return this.index >= this.points.size();
    }

    public List<Vec3> points() {
        return this.points;
    }

    public int index() {
        return this.index;
    }

    /** 返回当前应跟随的路径点；到达后推进；连续推进失败则强制推进。 */
    public Vec3 follow(Vec3 pos) {
        if (this.index >= this.points.size()) {
            return null;
        }
        Vec3 wp = this.points.get(this.index);
        double dx = wp.x - pos.x;
        double dz = wp.z - pos.z;
        if (dx * dx + dz * dz < ARRIVE_SQ) {
            return advanceToNext();
        }

        // 推进失败计数：几乎没动则累计，超过阈值强制推进
        if (this.lastPos != null) {
            double mx = pos.x - this.lastPos.x;
            double mz = pos.z - this.lastPos.z;
            if (mx * mx + mz * mz < STALL_SQ) {
                if (++this.failCount >= this.maxFailTicks) {
                    return advanceToNext();
                }
            } else {
                this.failCount = 0;
            }
        }
        this.lastPos = pos;
        return wp;
    }

    private Vec3 advanceToNext() {
        this.index++;
        this.failCount = 0;
        this.lastPos = null;
        return this.index < this.points.size() ? this.points.get(this.index) : null;
    }
}
