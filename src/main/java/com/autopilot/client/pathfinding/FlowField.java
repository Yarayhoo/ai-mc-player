package com.autopilot.client.pathfinding;

import java.util.ArrayDeque;
import java.util.Arrays;
import net.minecraft.core.BlockPos;

/**
 * 距离场（flow field）导航：从目标反向 BFS，给场内每个可走格算一个「到目标距离」，
 * 路径沿距离下降方向走——这就是「识别全场、综合分析后定路线」，天然绕开障碍，不再两点一线。
 *
 * <p>关键特性：</p>
 * <ul>
 *   <li><b>全场综合分析</b>：一次 BFS 覆盖整个快照，路径永远沿距离下降，不会朝墙硬撞。</li>
 *   <li><b>不可达自动降级</b>：目标不可达时，{@link #bestReachable()} 返回全场「到目标距离最小」的可达格，
 *       玩家会走过去并上报，而非默默乱逛。</li>
 *   <li><b>天然多目标</b>：资源点、安全点都可作为源（见 {@link #compute(WorldView, BlockPos, BlockPos, long)}）。</li>
 * </ul>
 */
public final class FlowField {

    private static final int[] DX = {1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 1, -1};

    private final WorldView world;
    private final int cx;
    private final int cz;
    private final int radius;
    private final int size;
    private final int[] dist;      // size*size，到目标步数，-1 = 不可达
    private final int bestIdx;     // 全场 dist 最小的可达格索引（-1 = 全不可达）

    private FlowField(WorldView world, int[] dist, int bestIdx) {
        this.world = world;
        this.cx = world.centerX();
        this.cz = world.centerZ();
        this.radius = world.radius();
        this.size = this.radius * 2 + 1;
        this.dist = dist;
        this.bestIdx = bestIdx;
    }

    /** 以 goal 为源计算距离场；带时间预算，超时返回已展开的部分距离场。 */
    public static FlowField compute(WorldView world, BlockPos goal, long timeoutMillis) {
        int radius = world.radius();
        int cx = world.centerX();
        int cz = world.centerZ();
        int size = radius * 2 + 1;
        int[] dist = new int[size * size];
        Arrays.fill(dist, -1);

        int gx = clamp(goal.getX(), cx - radius, cx + radius);
        int gz = clamp(goal.getZ(), cz - radius, cz + radius);

        ArrayDeque<Integer> queue = new ArrayDeque<>();
        long deadline = System.nanoTime() + Math.max(1L, timeoutMillis) * 1_000_000L;

        // 种子：目标列 + 4 邻居中「有可站面」的列，dist = 0
        if (world.inBounds(gx, gz) && world.levelCount(gx, gz) > 0) {
            dist[idx(gx, gz, cx, cz, radius, size)] = 0;
            queue.add(idx(gx, gz, cx, cz, radius, size));
        }
        for (int i = 0; i < 4; i++) {
            int nx = gx + DX[i];
            int nz = gz + DZ[i];
            if (world.inBounds(nx, nz) && world.levelCount(nx, nz) > 0) {
                int n = idx(nx, nz, cx, cz, radius, size);
                if (dist[n] == -1) {
                    dist[n] = 0;
                    queue.add(n);
                }
            }
        }

        while (!queue.isEmpty() && System.nanoTime() < deadline) {
            int cur = queue.poll();
            int x = cx - radius + cur / size;
            int z = cz - radius + cur % size;
            int d = dist[cur] + 1;
            for (int i = 0; i < 4; i++) {
                int nx = x + DX[i];
                int nz = z + DZ[i];
                if (!world.inBounds(nx, nz)) {
                    continue;
                }
                int n = idx(nx, nz, cx, cz, radius, size);
                if (dist[n] != -1) {
                    continue;
                }
                // 反向 BFS：dist[n] 表示「从 n 走到目标」的步数，故判断「从 next 走向 cur」的可跨越性
                if (world.reachable(nx, nz, x, z)) {
                    dist[n] = d;
                    queue.add(n);
                }
            }
        }

        int best = -1;
        int bestD = Integer.MAX_VALUE;
        for (int i = 0; i < dist.length; i++) {
            if (dist[i] >= 0 && dist[i] < bestD) {
                bestD = dist[i];
                best = i;
            }
        }
        return new FlowField(world, dist, best);
    }

    /** 该列到目标的步数；不可达返回 -1。 */
    public int distance(int x, int z) {
        if (!this.world.inBounds(x, z)) {
            return -1;
        }
        return this.dist[idx(x, z, this.cx, this.cz, this.radius, this.size)];
    }

    /** 该列是否在目标连通分量内。 */
    public boolean isReachable(int x, int z) {
        return distance(x, z) >= 0;
    }

    /**
     * 沿距离下降走一步：返回 4 邻居中 dist 最小且可达的目标格（含最佳层 y）。
     * 已到最低点（无更近邻居）返回 null。
     */
    public BlockPos nextStep(int x, int z, int currentY) {
        int cur = distance(x, z);
        if (cur < 0) {
            return null;
        }
        // 第一遍：严格沿距离下降（d < cur）
        BlockPos r = scan(x, z, currentY, cur, true);
        if (r != null) {
            return r;
        }
        // 第二遍：同层绕路（d == cur），防御「严格下降无路」导致的卡死
        return scan(x, z, currentY, cur, false);
    }

    private BlockPos scan(int x, int z, int currentY, int cur, boolean strict) {
        int bestX = 0;
        int bestZ = 0;
        int bestD = Integer.MAX_VALUE;
        boolean found = false;
        for (int i = 0; i < 4; i++) {
            int nx = x + DX[i];
            int nz = z + DZ[i];
            if (!this.world.inBounds(nx, nz)) {
                continue;
            }
            int d = this.dist[idx(nx, nz, this.cx, this.cz, this.radius, this.size)];
            if (d < 0) {
                continue;
            }
            if (strict && d >= cur) {
                continue; // 严格下降：只 d < cur
            }
            if (!strict && d != cur) {
                continue; // 同层绕路：只 d == cur
            }
            if (!this.world.reachable(x, z, nx, nz)) {
                continue;
            }
            if (d < bestD) {
                bestD = d;
                bestX = nx;
                bestZ = nz;
                found = true;
            }
        }
        if (!found) {
            return null;
        }
        int y = this.world.climbLevel(x, z, bestX, bestZ, currentY);
        return new BlockPos(bestX, y == WorldView.VOID ? currentY : y, bestZ);
    }

    /** 全场「到目标距离最小」的可达格（不可达降级的最佳落脚点）；全不可达返回 null。 */
    public BlockPos bestReachable() {
        if (this.bestIdx < 0) {
            return null;
        }
        int x = this.cx - this.radius + this.bestIdx / this.size;
        int z = this.cz - this.radius + this.bestIdx % this.size;
        return new BlockPos(x, this.world.heightAt(x, z, 0), z);
    }

    private static int idx(int x, int z, int cx, int cz, int radius, int size) {
        return (x - (cx - radius)) * size + (z - (cz - radius));
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
