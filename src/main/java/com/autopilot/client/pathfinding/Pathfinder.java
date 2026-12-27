package com.autopilot.client.pathfinding;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * 二维高度图 A* 寻路（带时间预算）。
 *
 * <p>基于 {@link WorldView} 的高度场在 (x, z) 网格上做 4 方向 A*，节点即 (x, z)（高度由
 * {@code heightAt} 派生）。isStandable 已是 O(1) 数组访问，因此朴素 A* 在 97x97 网格上即可
 * 秒级出结果，无需再依赖 JPS 展开。</p>
 *
 * <p>相对旧实现保留：时间预算（超时返回距目标最近已展开节点的部分路径）；新增：单格跳跃跨沟。</p>
 */
public final class Pathfinder {

    private static final int[] DX = {1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 1, -1};

    public Path findPath(WorldView world, BlockPos start, BlockPos goal, int maxNodes, long timeoutMillis, boolean jps) {
        if (world == null || start == null || goal == null) {
            return null;
        }
        int gx = goal.getX();
        int gz = goal.getZ();
        long deadline = System.nanoTime() + Math.max(1L, timeoutMillis) * 1_000_000L;

        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(n -> n.f));
        Map<Long, Node> best = new HashMap<>();

        Node startNode = new Node(start.getX(), start.getZ(), 0.0, heuristic(start.getX(), start.getZ(), gx, gz), null);
        open.add(startNode);
        best.put(key(startNode.x, startNode.z), startNode);

        int explored = 0;
        Node bestApproach = startNode;

        while (!open.isEmpty() && explored < maxNodes) {
            if (System.nanoTime() > deadline) {
                break; // 超时：返回次优部分路径
            }
            Node cur = open.poll();
            if (cur == null) {
                break;
            }
            explored++;
            if (cur.h < bestApproach.h) {
                bestApproach = cur;
            }
            if (cur.x == gx && cur.z == gz) {
                return reconstruct(cur, world);
            }
            for (Node nb : expand(world, cur, gx, gz)) {
                long k = key(nb.x, nb.z);
                Node existing = best.get(k);
                if (existing == null || nb.g < existing.g) {
                    best.put(k, nb);
                    open.add(nb);
                }
            }
        }
        return reconstruct(bestApproach, world);
    }

    private List<Node> expand(WorldView world, Node cur, int gx, int gz) {
        List<Node> out = new ArrayList<>(4);
        int cy = world.heightAt(cur.x, cur.z);
        for (int i = 0; i < 4; i++) {
            int nx = cur.x + DX[i];
            int nz = cur.z + DZ[i];

            if (world.isStandable(nx, nz)) {
                int ny = world.heightAt(nx, nz);
                int dy = ny - cy;
                if (dy > 1 || dy < -1) {
                    continue; // 高差超过 1 格：无法跨越（避免坠落/爬不上去）
                }
                double cost = dy == 0 ? 1.0 : 1.5;
                out.add(new Node(nx, nz, cur.g + cost, heuristic(nx, nz, gx, gz), cur));
            } else if (world.inBounds(nx, nz) && world.heightAt(nx, nz) == WorldView.VOID) {
                // 单格跳跃跨沟：前方是沟，但再前一格可站且高度合适
                int jx = nx + DX[i];
                int jz = nz + DZ[i];
                if (world.isStandable(jx, jz)) {
                    int jy = world.heightAt(jx, jz);
                    if (Math.abs(jy - cy) <= 1) {
                        out.add(new Node(jx, jz, cur.g + 2.0, heuristic(jx, jz, gx, gz), cur));
                    }
                }
            }
        }
        return out;
    }

    private Path reconstruct(Node end, WorldView world) {
        if (end == null) {
            return null;
        }
        List<Vec3> points = new ArrayList<>();
        for (Node n = end; n != null; n = n.parent) {
            int y = world.heightAt(n.x, n.z);
            points.add(new Vec3(n.x + 0.5, y + 0.5, n.z + 0.5));
        }
        Collections.reverse(points);
        return new Path(points);
    }

    private static int heuristic(int x, int z, int gx, int gz) {
        return Math.abs(x - gx) + Math.abs(z - gz);
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    private static final class Node {
        final int x;
        final int z;
        final double g;
        final double h;
        final double f;
        final Node parent;

        Node(int x, int z, double g, double h, Node parent) {
            this.x = x;
            this.z = z;
            this.g = g;
            this.h = h;
            this.f = g + h;
            this.parent = parent;
        }
    }
}
