package com.autopilot.client.pathfinding;

import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 高度图世界快照：主线程一次性把 [center-radius, center+radius] 范围压成二维高度场，
 * 后台寻路线程只读该快照，避免跨线程读取 ClientLevel。
 *
 * <p>内部为扁平化数组：{@code short[] height}（脚部站立 y，Short.MIN_VALUE 表示 VOID）
 * 与 {@code byte[] flags}（bit0=头顶障碍，bit1=危险地面）。尺寸 (2r+1)^2，r=48 时约 1 万格。</p>
 *
 * <p>快照范围之外视为不可站立（{@link #inBounds} 返回 false），从而把寻路范围自然限制在已捕获区域。</p>
 */
public final class SnapshotWorldView implements WorldView {

    private static final byte TOP_BLOCKED = 0x01;
    private static final byte HAZARD = 0x02;

    /** 向上扫描上限（相对玩家脚部，跳上高处）。 */
    private static final int SCAN_UP = 6;
    /** 向下扫描下限（相对玩家脚部，走下/坠落）。 */
    private static final int SCAN_DOWN = 8;

    private final int cx;
    private final int cz;
    private final int radius;
    private final int size;
    private final short[] height;
    private final byte[] flags;

    private SnapshotWorldView(int cx, int cz, int radius) {
        this.cx = cx;
        this.cz = cz;
        this.radius = Math.max(1, radius);
        this.size = this.radius * 2 + 1;
        this.height = new short[this.size * this.size];
        this.flags = new byte[this.size * this.size];
        Arrays.fill(this.height, Short.MIN_VALUE);
    }

    /** 主线程调用：捕获以 center 为中心、radius 为半径的二维高度图。 */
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
        for (int y = yMax; y >= yMin; y--) {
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
            // 找到站立面（脚部 y）
            this.height[idx] = (short) y;
            if (isLava(ground) || ground.is(Blocks.CACTUS)) {
                this.flags[idx] |= HAZARD;
            }
            BlockPos headPos = new BlockPos(x, y + 1, z);
            BlockState head = level.getBlockState(headPos);
            if (!isPassable(level, head, headPos)) {
                this.flags[idx] |= TOP_BLOCKED;
            }
            return;
        }
        // 无有效站立面 → 保持 VOID（Short.MIN_VALUE）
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
    public int heightAt(int x, int z) {
        if (!inBounds(x, z)) {
            return VOID;
        }
        short h = this.height[idx(x, z)];
        return h == Short.MIN_VALUE ? VOID : h;
    }

    @Override
    public boolean isHazardous(int x, int z) {
        return inBounds(x, z) && (this.flags[idx(x, z)] & HAZARD) != 0;
    }

    @Override
    public boolean isHeadBlocked(int x, int z) {
        return inBounds(x, z) && (this.flags[idx(x, z)] & TOP_BLOCKED) != 0;
    }

    /** 是否可作为支撑：实体方块且非岩浆（岩浆碰撞箱为空，需显式排除）。 */
    private static boolean isSolid(ClientLevel level, BlockState s, BlockPos pos) {
        return !s.isAir() && !s.is(Blocks.LAVA) && !s.getCollisionShape(level, pos).isEmpty();
    }

    /** 是否可通行：空气 / 空碰撞箱 / 非岩浆。 */
    private static boolean isPassable(ClientLevel level, BlockState s, BlockPos pos) {
        if (s.isAir()) {
            return true;
        }
        if (s.is(Blocks.LAVA)) {
            return false; // 岩浆不可通行（碰撞箱为空，需显式排除）
        }
        return s.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean isLava(BlockState s) {
        return s.is(Blocks.LAVA);
    }
}
