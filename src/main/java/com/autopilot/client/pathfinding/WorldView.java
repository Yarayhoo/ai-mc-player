package com.autopilot.client.pathfinding;

/**
 * 多层高度图寻路的只读世界视图。
 *
 * <p>Minecraft 地面移动基本贴地，但洞穴、桥、树冠下、多层建筑会形成同一 (x,z) 的多个可站面。
 * 因此每列存最多 {@link #MAX_LEVELS} 层可站面（脚部 y），而非旧版单高度（会把多层地形压平）。</p>
 *
 * <p>距离场（{@link FlowField}）在二维网格上做全场 BFS：相邻列只要存在「跳上 1 格、走下带坠落惩罚」
 * 的可跨越高度对即视为连通，天然绕开障碍，并在目标不可达时自动降级到全场最近可达格。</p>
 *
 * <p>主线程用 {@link LiveWorldView} 实时读 ClientLevel；后台线程用 {@link SnapshotWorldView} 读快照。</p>
 */
public interface WorldView {

    /** 无有效站立面（虚空 / 无实体支撑）。 */
    int VOID = Integer.MIN_VALUE;

    /** 每列最多记录的可站面层数。 */
    int MAX_LEVELS = 4;

    /** 可跨越的最大「走上」落差（跳上 1 格）。 */
    int MAX_STEP_UP = 1;

    /** 可跨越的最大「走下」落差（带坠落惩罚，最多下 3 格）。 */
    int MAX_STEP_DOWN = 3;

    /** 坐标 (x, z) 是否在视图范围内。 */
    boolean inBounds(int x, int z);

    /** 快照半径（格）；实时视图返回默认值。 */
    int radius();

    /** 快照中心 X。 */
    int centerX();

    /** 快照中心 Z。 */
    int centerZ();

    /** 该列可站面的层数（0 表示无有效站立面）。 */
    int levelCount(int x, int z);

    /** 该列第 level 层的脚部 y；越界返回 {@link #VOID}。 */
    int heightAt(int x, int z, int level);

    /** 该列第 level 层站立面是否为危险方块（岩浆 / 仙人掌）。 */
    boolean isHazardous(int x, int z, int level);

    /** 该列第 level 层头顶（y+1）是否被实体方块堵住。 */
    boolean isHeadBlocked(int x, int z, int level);

    /** 相邻两列之间是否存在可跨越的高度对（跳上 ≤1 格，走下 ≤3 格）。 */
    default boolean reachable(int x1, int z1, int x2, int z2) {
        if (!inBounds(x1, z1) || !inBounds(x2, z2)) {
            return false;
        }
        int a = levelCount(x1, z1);
        int b = levelCount(x2, z2);
        for (int i = 0; i < a; i++) {
            if (isHazardous(x1, z1, i) || isHeadBlocked(x1, z1, i)) {
                continue;
            }
            int ya = heightAt(x1, z1, i);
            for (int j = 0; j < b; j++) {
                if (isHazardous(x2, z2, j) || isHeadBlocked(x2, z2, j)) {
                    continue;
                }
                int dy = heightAt(x2, z2, j) - ya;
                if (dy <= MAX_STEP_UP && dy >= -MAX_STEP_DOWN) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 从 (x1,z1) 的 currentY 出发，返回可跨越到 (x2,z2) 的最佳目标层 y（走下带坠落惩罚）；无则 {@link #VOID}。 */
    default int climbLevel(int x1, int z1, int x2, int z2, int currentY) {
        if (!inBounds(x1, z1) || !inBounds(x2, z2)) {
            return VOID;
        }
        int bestY = VOID;
        double bestPenalty = Double.MAX_VALUE;
        int b = levelCount(x2, z2);
        for (int j = 0; j < b; j++) {
            if (isHazardous(x2, z2, j) || isHeadBlocked(x2, z2, j)) {
                continue;
            }
            int yb = heightAt(x2, z2, j);
            int dy = yb - currentY;
            if (dy > MAX_STEP_UP || dy < -MAX_STEP_DOWN) {
                continue;
            }
            double penalty = dy >= 0 ? dy : (-dy) * 1.5; // 走下带坠落惩罚，偏好少坠落
            if (penalty < bestPenalty) {
                bestPenalty = penalty;
                bestY = yb;
            }
        }
        return bestY;
    }
}
