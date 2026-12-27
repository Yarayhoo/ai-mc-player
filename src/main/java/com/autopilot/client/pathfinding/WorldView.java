package com.autopilot.client.pathfinding;

/**
 * 二维高度图寻路的只读世界视图。
 *
 * <p>Minecraft 地面移动基本贴地，因此把世界压成单值高度场：每个 (x, z) 只存一个「可站立脚部 y」，
 * 寻路在二维网格上进行，{@link #isStandable} 退化为 O(1) 数组访问，比原来的 3D 立方体 + HashMap
 * 快 1~2 个数量级，内存从约 91 万格降到约 1 万格。</p>
 *
 * <p>主线程用 {@link LiveWorldView} 实时读 ClientLevel；后台寻路线程用 {@link SnapshotWorldView}
 * 读主线程捕获的高度图快照，避免跨线程读取不安全的世界数据。</p>
 */
public interface WorldView {

    /** 无有效站立面（虚空 / 无实体支撑）。 */
    int VOID = Integer.MIN_VALUE;

    /** 坐标 (x, z) 是否在视图范围内。 */
    boolean inBounds(int x, int z);

    /** 该列的脚部站立 y（玩家脚所在方块 y）；无有效站立面返回 {@link #VOID}。 */
    int heightAt(int x, int z);

    /** 该列站立面是否为危险方块（岩浆 / 仙人掌）。 */
    boolean isHazardous(int x, int z);

    /** 该列站立后头顶（y+1）是否被实体方块堵住。 */
    boolean isHeadBlocked(int x, int z);

    /** 是否可站立：在范围内、有有效高度、非危险、头顶无遮挡。 */
    default boolean isStandable(int x, int z) {
        return inBounds(x, z) && heightAt(x, z) != VOID && !isHazardous(x, z) && !isHeadBlocked(x, z);
    }
}
