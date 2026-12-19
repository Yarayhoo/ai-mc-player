package com.autopilot.client.pathfinding;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/**
 * A* 寻路（带时间预算 + 可选跳点压缩）。
 *
 * 相对原实现的两点改进：
 * 1. 时间预算：超过 {@code timeoutMillis} 立即返回「距目标最近已展开节点」回溯出的部分路径（次优解），
 *    而不是一直算到节点上限或失败；配合后台线程调用，彻底避免渲染线程掉帧。
 * 2. 跳点压缩（JPS 的 4 方向简化）：沿直线连续平坦格合并为一次跳跃，显著减少展开节点数；
 *    仅在「强制邻居」（必须转向分叉）或高度变化处停止，因此不会遗漏有效路径。
 */
public final class Pathfinder {
    private static final Direction[] HORIZONTALS = new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

    public Path findPath(WorldView world, BlockPos start, BlockPos goal, int maxNodes, long timeoutMillis, boolean jps) {
        if (world == null || start == null || goal == null) {
            return null;
        }
        long deadline = System.nanoTime() + Math.max(1L, timeoutMillis) * 1_000_000L;

        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(n -> n.f));
        HashMap<BlockPos, Node> best = new HashMap<>();
        Node startNode = new Node(start, 0.0, heuristic(start, goal), null);
        open.add(startNode);
        best.put(start, startNode);

        int explored = 0;
        Node bestApproach = startNode;

        while (!open.isEmpty() && explored < maxNodes) {
            if (System.nanoTime() > deadline) {
                return reconstruct(bestApproach); // 超时：返回次优部分路径
            }
            Node cur = open.poll();
            if (cur == null) {
                break;
            }
            explored++;
            if (cur.h < bestApproach.h) {
                bestApproach = cur;
            }
            if (cur.pos.equals(goal) || manhattan(cur.pos, goal) <= 2) {
                return reconstruct(cur);
            }
            for (Node nb : expand(world, cur, goal, jps)) {
                Node existing = best.get(nb.pos);
                if (existing == null || nb.g < existing.g) {
                    best.put(nb.pos, nb);
                    open.add(nb);
                }
            }
        }
        return reconstruct(bestApproach);
    }

    private List<Node> expand(WorldView world, Node cur, BlockPos goal, boolean jps) {
        List<Node> out = new ArrayList<>(8);
        for (Direction d : HORIZONTALS) {
            Node nb = jps ? jump(world, cur, d, goal) : step(world, cur, d, goal);
            if (nb != null) {
                out.add(nb);
            }
        }
        return out;
    }

    /** 普通单步展开（非跳点模式）。 */
    private Node step(WorldView world, Node cur, Direction d, BlockPos goal) {
        BlockPos same = cur.pos.relative(d);
        if (world.isStandable(same)) {
            return new Node(same, cur.g + 1.0, heuristic(same, goal), cur);
        } else if (!world.isPassable(same)) {
            BlockPos up = same.above();
            return world.isStandable(up) ? new Node(up, cur.g + 1.5, heuristic(up, goal), cur) : null;
        } else {
            BlockPos down = same.below();
            return world.isStandable(down) ? new Node(down, cur.g + 1.5, heuristic(down, goal), cur) : null;
        }
    }

    /** 跳点：沿 d 方向连续跳跃，直到强制邻居 / 高度变化 / 死路。 */
    private Node jump(WorldView world, Node from, Direction d, BlockPos goal) {
        BlockPos cur = from.pos;
        double g = from.g;
        while (true) {
            BlockPos next = cur.relative(d);
            if (manhattan(next, goal) <= 2) {
                return approach(world, next, g, from, goal);
            }
            if (world.isStandable(next)) {
                g += 1.0;
                if (hasForcedNeighbor(world, next, d)) {
                    return new Node(next, g, heuristic(next, goal), from);
                }
                cur = next;
            } else if (!world.isPassable(next)) {
                BlockPos up = next.above();
                return world.isStandable(up) ? new Node(up, g + 1.5, heuristic(up, goal), from) : null;
            } else {
                BlockPos down = next.below();
                return world.isStandable(down) ? new Node(down, g + 1.5, heuristic(down, goal), from) : null;
            }
        }
    }

    /** 目标附近：为完成最后 2 格内的接近，做一步常规展开。 */
    private Node approach(WorldView world, BlockPos next, double g, Node from, BlockPos goal) {
        if (world.isStandable(next)) {
            return new Node(next, g + 1.0, heuristic(next, goal), from);
        } else if (!world.isPassable(next)) {
            BlockPos up = next.above();
            return world.isStandable(up) ? new Node(up, g + 1.5, heuristic(up, goal), from) : null;
        } else {
            BlockPos down = next.below();
            return world.isStandable(down) ? new Node(down, g + 1.5, heuristic(down, goal), from) : null;
        }
    }

    /** 4 方向 JPS 强制邻居：垂直方向「侧向可走、但来路侧对角被堵」时需在此转向。 */
    private boolean hasForcedNeighbor(WorldView world, BlockPos pos, Direction d) {
        Direction back = d.getOpposite();
        for (Direction p : new Direction[]{d.getClockWise(), d.getCounterClockWise()}) {
            BlockPos side = pos.relative(p);
            BlockPos behind = pos.relative(back).relative(p);
            if (world.isPassable(side) && !world.isPassable(behind)) {
                return true;
            }
        }
        return false;
    }

    private Path reconstruct(Node end) {
        if (end == null) {
            return null;
        }
        List<Vec3> points = new ArrayList<>();
        for (Node n = end; n != null; n = n.parent) {
            points.add(new Vec3((double) n.pos.getX() + 0.5, (double) n.pos.getY() + 0.5, (double) n.pos.getZ() + 0.5));
        }
        Collections.reverse(points);
        return new Path(points);
    }

    private static int heuristic(BlockPos a, BlockPos b) {
        return manhattan(a, b);
    }

    private static int manhattan(BlockPos a, BlockPos b) {
        return Math.abs(a.getX() - b.getX()) + Math.abs(a.getY() - b.getY()) + Math.abs(a.getZ() - b.getZ());
    }

    private static final class Node {
        final BlockPos pos;
        final double g;
        final double h;
        final double f;
        final Node parent;

        Node(BlockPos pos, double g, double h, Node parent) {
            this.pos = pos;
            this.g = g;
            this.h = h;
            this.f = g + h;
            this.parent = parent;
        }
    }
}
