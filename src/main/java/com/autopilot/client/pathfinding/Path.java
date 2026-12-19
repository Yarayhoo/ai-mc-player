package com.autopilot.client.pathfinding;

import java.util.List;
import net.minecraft.world.phys.Vec3;

/** 一条寻路结果：世界坐标路径点序列，按顺序跟随。 */
public final class Path {
    private final List<Vec3> points;
    private int index;

    public Path(List<Vec3> points) {
        this.points = points;
        this.index = points.isEmpty() ? 0 : 1;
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

    /** 返回当前应跟随的路径点；到达当前点后自动推进到下一个。 */
    public Vec3 follow(Vec3 pos) {
        if (this.index >= this.points.size()) {
            return null;
        }
        Vec3 wp = this.points.get(this.index);
        double dx = wp.x - pos.x;
        double dz = wp.z - pos.z;
        if (dx * dx + dz * dz < 0.09) {
            this.index++;
            if (this.index >= this.points.size()) {
                return null;
            }
            wp = this.points.get(this.index);
        }
        return wp;
    }
}
