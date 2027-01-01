package com.autopilot.client.pathfinding;

import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 多层高度图世界快照：主线程一次性把 [center-radius, center+radius] 范围压成多层高度场，
 * 后台距离场线程只读该快照，避免跨线程读取 ClientLevel。
 *
 * <p>每列最多记录 {@link WorldView#MAX_LEVELS} 层可站面（脚部 y，降序），而非旧版单高度——
 * 洞穴、桥、树冠下、多层建筑都保留下来，不再被压平。</p>
 *
 * <p>扫描窗口向上/向下均放宽，避免「高 6 格以上的山、深 8 格以下的谷」被误判为不可达。</p>
 */
public final class SnapshotWorldView implements WorldView {

    private static final byte TOP_BLOCKED = 0x01;
    private static final byte HAZARD = 0x02;

    /** 向上扫描上限（相对玩家脚部，覆盖高台/山坡）。 */
    private static final int SCAN_UP = 12;
    /** 向下扫描下限（相对玩家脚部，覆盖山谷/洞穴底）。 */
    private static final int SCAN_DOWN = 16;

    private final int cx;
    private final int cz;
    private final int radius;
    private final int size;
    private final short[][] heights;   // [col][level]
    private final byte[][] flags;      // [col][level]
    private final byte[] levelCount;   // [col]

    private SnapshotWorldView(int cx, int cz, int radius) {
        this.cx = cx;
        this.cz = cz;
        this.radius = Math.max(1, radius);
        this.size = this.radius * 2 + 1;
        int cols = this.size * this.size;
        this.heights = new short[cols][MAX_LEVELS];
        this.flags = new byte[cols][MAX_LEVELS];
        this.levelCount = new byte[cols];
        for (short[] row : this.heights) {
            Arrays.fill(row, Short.MIN_VALUE);
        }
    }

    /** 主线程调用：捕获以 center 为中心、radius 为半径的多层高度图。 */
    public static SnapshotWorldView capture(ClientLevel level, BlockPos center, int radius) {
        SnapshotWorldView view = new SnapshotWorldView(center.getX(), center.getZ(), radius);
        if (level == null || center == null) {
            return view;
        }
        int yMax = center.getY() + SCAN_UP;
        int yMin = center.getY() - SCAN_DOWN;
        for (int dx = -view.radius; dx <= view.radius; dx++) {
            for (int dz = -view.radius; dz <= view.radius; dz++) {
                view.scanColumn(level, center.getX() + dx, center.getZ() + dz, yMax, yMin);
            }
        }
        return view;
    }

    private void scanColumn(ClientLevel level, int x, int z, int yMax, int yMin) {
        int idx = idx(x, z);
        int cnt = 0;
        for (int y = yMax; y >= yMin && cnt < MAX_LEVELS; y--) {
            BlockPos groundPos = new BlockPos(x, y - 1, z);
            BlockState ground = level.getBlockState(groundPos);
            if (!isSolid(level, ground, groundPos)) {
                continue; // 支撑必须是实体且非岩浆
            }
            BlockPos feetPos = new BlockPos(x, y, z);
            BlockState feet = level.getBlockState(feetPos);
            if (!isPassable(level, feet, feetPos)) {
                continue; // 脚格必须可通行
            }
            this.heights[idx][cnt] = (short) y;
            byte f = 0;
            if (isLava(ground) || ground.is(Blocks.CACTUS)) {
                f |= HAZARD;
            }
            BlockPos headPos = new BlockPos(x, y + 1, z);
            if (!isPassable(level, level.getBlockState(headPos), headPos)) {
                f |= TOP_BLOCKED;
            }
            this.flags[idx][cnt] = f;
            cnt++;
        }
        this.levelCount[idx] = (byte) cnt;
    }

    private int idx(int x, int z) {
        return (x - this.cx + this.radius) * this.size + (z - this.cz + this.radius);
    }

    @Override
    public boolean inBounds(int x, int z) {
        int dx = x - this.cx;
        int dz = z - this.cz;
        return dx >= -this.radius && dx <= this.radius && dz >= -this.radius && dz <= this.radius;
    }

    @Override
    public int radius() {
        return this.radius;
    }

    @Override
    public int centerX() {
        return this.cx;
    }

    @Override
    public int centerZ() {
        return this.cz;
    }

    @Override
    public int levelCount(int x, int z) {
        return inBounds(x, z) ? (this.levelCount[idx(x, z)] & 0xFF) : 0;
    }

    @Override
    public int heightAt(int x, int z, int level) {
        if (!inBounds(x, z) || level < 0 || level >= MAX_LEVELS || level >= levelCount(x, z)) {
            return VOID;
        }
        short h = this.heights[idx(x, z)][level];
        return h == Short.MIN_VALUE ? VOID : h;
    }

    @Override
    public boolean isHazardous(int x, int z, int level) {
        return inBounds(x, z) && level >= 0 && level < MAX_LEVELS
                && (this.flags[idx(x, z)][level] & HAZARD) != 0;
    }

    @Override
    public boolean isHeadBlocked(int x, int z, int level) {
        return inBounds(x, z) && level >= 0 && level < MAX_LEVELS
                && (this.flags[idx(x, z)][level] & TOP_BLOCKED) != 0;
    }

    private static boolean isSolid(ClientLevel level, BlockState s, BlockPos pos) {
        return !s.isAir() && !s.is(Blocks.LAVA) && !s.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean isPassable(ClientLevel level, BlockState s, BlockPos pos) {
        if (s.isAir()) {
            return true;
        }
        if (s.is(Blocks.LAVA)) {
            return false;
        }
        return s.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean isLava(BlockState s) {
        return s.is(Blocks.LAVA);
    }
}
