package com.autopilot.client.pathfinding;

import net.minecraft.core.BlockPos;

/**
 * 寻路所需的只读世界视图。主线程用 {@link LiveWorldView} 直读 ClientLevel，
 * 后台线程用 {@link SnapshotWorldView} 读主线程捕获的快照，避免跨线程读取不安全的世界数据。
 */
public interface WorldView {
    boolean isPassable(BlockPos pos);

    /** 是否为不可站立的危险地面（岩浆 / 仙人掌等）。 */
    boolean isHazardous(BlockPos pos);

    /**
     * 是否可站立：自身与头顶可通行，且脚下是「安全支撑」（非空气、非危险方块）。
     * 脚下是岩浆/仙人掌时即使 {@code isPassable} 为 false（被当成实体方块），也判不可站。
     */
    default boolean isStandable(BlockPos pos) {
        return this.isPassable(pos)
                && this.isPassable(pos.above())
                && !this.isPassable(pos.below())
                && !this.isHazardous(pos.below());
    }
}
