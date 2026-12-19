package com.autopilot.client.pathfinding;

import net.minecraft.core.BlockPos;

/**
 * 寻路所需的只读世界视图。主线程用 {@link LiveWorldView} 直读 ClientLevel，
 * 后台线程用 {@link SnapshotWorldView} 读主线程捕获的快照，避免跨线程读取不安全的世界数据。
 */
public interface WorldView {
    boolean isPassable(BlockPos pos);

    boolean isStandable(BlockPos pos);
}
