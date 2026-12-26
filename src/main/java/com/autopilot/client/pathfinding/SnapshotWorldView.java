package com.autopilot.client.pathfinding;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 世界快照视图：在主线程一次性捕获某区域所有非空气方块的通行性与危险性，
 * 后台寻路线程只读该快照，避免跨线程读取 ClientLevel。
 * 快照范围之外视为空气（可通行），从而把寻路范围自然限制在已捕获区域。
 */
public final class SnapshotWorldView implements WorldView {
    private final Map<BlockPos, Boolean> passable = new HashMap<>();
    private final Set<BlockPos> hazardous = new HashSet<>();

    private SnapshotWorldView() {
    }

    /** 主线程调用：捕获 [center-radius, center+radius] 范围内的通行性与危险方块。 */
    public static SnapshotWorldView capture(ClientLevel level, BlockPos center, int radius) {
        SnapshotWorldView view = new SnapshotWorldView();
        if (level == null || center == null) {
            return view;
        }
        int r = Math.max(1, radius);
        BlockPos min = center.offset(-r, -r, -r);
        BlockPos max = center.offset(r, r, r);
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) {
                continue; // 默认可通行
            }
            BlockPos imm = pos.immutable();
            if (state.is(Blocks.LAVA) || state.is(Blocks.FLOWING_LAVA) || state.is(Blocks.CACTUS)) {
                view.passable.put(imm, false);
                view.hazardous.add(imm);
                continue;
            }
            VoxelShape shape = state.getCollisionShape(level, pos);
            view.passable.put(imm, shape.isEmpty());
        }
        return view;
    }

    @Override
    public boolean isPassable(BlockPos pos) {
        Boolean p = this.passable.get(pos);
        return p == null || p;
    }

    @Override
    public boolean isHazardous(BlockPos pos) {
        return this.hazardous.contains(pos);
    }
}
