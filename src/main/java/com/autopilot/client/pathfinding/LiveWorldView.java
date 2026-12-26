package com.autopilot.client.pathfinding;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/** 直读 ClientLevel 的世界视图（仅主线程使用）。 */
public final class LiveWorldView implements WorldView {
    private final ClientLevel level;

    public LiveWorldView(ClientLevel level) {
        this.level = level;
    }

    @Override
    public boolean isPassable(BlockPos pos) {
        BlockState state = this.level.getBlockState(pos);
        if (state.isAir()) {
            return true;
        }
        if (isLava(state)) {
            return false; // 岩浆不可通行（碰撞箱为空，需显式排除）
        }
        VoxelShape shape = state.getCollisionShape(this.level, pos);
        return shape.isEmpty();
    }

    @Override
    public boolean isHazardous(BlockPos pos) {
        BlockState state = this.level.getBlockState(pos);
        return isLava(state) || state.is(Blocks.CACTUS);
    }

    private static boolean isLava(BlockState s) {
        return s.is(Blocks.LAVA) || s.is(Blocks.FLOWING_LAVA);
    }
}
