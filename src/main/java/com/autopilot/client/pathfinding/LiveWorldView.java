package com.autopilot.client.pathfinding;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 实时读取 ClientLevel 的多层高度图视图（仅主线程使用，用于路径点校验与贪心降级）。
 * 每次查询实时扫描一列（从参考高度附近向下），收集多层可站面，保证看到最新世界状态。
 */
public final class LiveWorldView implements WorldView {

    private static final int SCAN_UP = 12;
    private static final int SCAN_DOWN = 16;
    private static final byte TOP_BLOCKED = 0x01;
    private static final byte HAZARD = 0x02;

    private final ClientLevel level;
    private final int baseY;

    // 缓存最近查询的列（同 tick 内查询相邻几列时减少重复扫描）
    private int cacheX = Integer.MIN_VALUE;
    private int cacheZ = Integer.MIN_VALUE;
    private final int[] cacheHeights = new int[MAX_LEVELS];
    private final byte[] cacheFlags = new byte[MAX_LEVELS];
    private int cacheCount;

    public LiveWorldView(ClientLevel level, double baseY) {
        this.level = level;
        this.baseY = (int) baseY;
    }

    @Override
    public boolean inBounds(int x, int z) {
        return this.level != null;
    }

    @Override
    public int radius() {
        return 48;
    }

    @Override
    public int centerX() {
        return 0;
    }

    @Override
    public int centerZ() {
        return 0;
    }

    private void ensure(int x, int z) {
        if (x == this.cacheX && z == this.cacheZ) {
            return;
        }
        this.cacheX = x;
        this.cacheZ = z;
        this.cacheCount = 0;
        if (this.level == null) {
            return;
        }
        int yMax = this.baseY + SCAN_UP;
        int yMin = this.baseY - SCAN_DOWN;
        for (int y = yMax; y >= yMin && this.cacheCount < MAX_LEVELS; y--) {
            BlockPos gp = new BlockPos(x, y - 1, z);
            BlockState ground = this.level.getBlockState(gp);
            if (!isSolid(ground, gp)) {
                continue;
            }
            BlockPos fp = new BlockPos(x, y, z);
            BlockState feet = this.level.getBlockState(fp);
            if (!isPassable(feet, fp)) {
                continue;
            }
            this.cacheHeights[this.cacheCount] = y;
            byte f = 0;
            if (isLava(ground) || ground.is(Blocks.CACTUS)) {
                f |= HAZARD;
            }
            BlockPos hp = new BlockPos(x, y + 1, z);
            if (!isPassable(this.level.getBlockState(hp), hp)) {
                f |= TOP_BLOCKED;
            }
            this.cacheFlags[this.cacheCount] = f;
            this.cacheCount++;
        }
    }

    @Override
    public int levelCount(int x, int z) {
        ensure(x, z);
        return this.cacheCount;
    }

    @Override
    public int heightAt(int x, int z, int level) {
        ensure(x, z);
        return level < this.cacheCount ? this.cacheHeights[level] : VOID;
    }

    @Override
    public boolean isHazardous(int x, int z, int level) {
        ensure(x, z);
        return level < this.cacheCount && (this.cacheFlags[level] & HAZARD) != 0;
    }

    @Override
    public boolean isHeadBlocked(int x, int z, int level) {
        ensure(x, z);
        return level < this.cacheCount && (this.cacheFlags[level] & TOP_BLOCKED) != 0;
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
