package com.autopilot.client.pathfinding;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 实时读取 ClientLevel 的二维高度图视图（仅主线程使用，用于路径点校验与贪心降级）。
 * 每次 {@link #heightAt} 实时扫描一列（从参考高度附近向下），不做快照，保证看到最新世界状态。
 */
public final class LiveWorldView implements WorldView {

    private static final int SCAN_UP = 6;
    private static final int SCAN_DOWN = 8;

    private final ClientLevel level;
    private final int baseY;

    public LiveWorldView(ClientLevel level, double baseY) {
        this.level = level;
        this.baseY = (int) baseY;
    }

    @Override
    public boolean inBounds(int x, int z) {
        return this.level != null;
    }

    @Override
    public int heightAt(int x, int z) {
        if (this.level == null) {
            return VOID;
        }
        int yMax = this.baseY + SCAN_UP;
        int yMin = this.baseY - SCAN_DOWN;
        for (int y = yMax; y >= yMin; y--) {
            BlockPos groundPos = new BlockPos(x, y - 1, z);
            BlockState ground = this.level.getBlockState(groundPos);
            if (!isSolid(ground, groundPos)) {
                continue;
            }
            BlockPos feetPos = new BlockPos(x, y, z);
            BlockState feet = this.level.getBlockState(feetPos);
            if (!isPassable(feet, feetPos)) {
                continue;
            }
            return y;
        }
        return VOID;
    }

    @Override
    public boolean isHazardous(int x, int z) {
        if (this.level == null) {
            return false;
        }
        int y = heightAt(x, z);
        if (y == VOID) {
            return false;
        }
        BlockState ground = this.level.getBlockState(new BlockPos(x, y - 1, z));
        return isLava(ground) || ground.is(Blocks.CACTUS);
    }

    @Override
    public boolean isHeadBlocked(int x, int z) {
        if (this.level == null) {
            return false;
        }
        int y = heightAt(x, z);
        if (y == VOID) {
            return false;
        }
        BlockPos headPos = new BlockPos(x, y + 1, z);
        return !isPassable(this.level.getBlockState(headPos), headPos);
    }

    private boolean isSolid(BlockState s, BlockPos pos) {
        return !s.isAir() && !s.is(Blocks.LAVA) && !s.getCollisionShape(this.level, pos).isEmpty();
    }

    private boolean isPassable(BlockState s, BlockPos pos) {
        if (s.isAir()) {
            return true;
        }
        if (s.is(Blocks.LAVA)) {
            return false;
        }
        return s.getCollisionShape(this.level, pos).isEmpty();
    }

    private static boolean isLava(BlockState s) {
        return s.is(Blocks.LAVA);
    }
}
