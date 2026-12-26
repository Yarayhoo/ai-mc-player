package com.autopilot.client.learning;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;

/**
 * 空间记忆：把危险区（岩浆/悬崖/刷怪点）、资源点、已探索区块持久化，
 * 避免反复踩同一个坑。按区块坐标聚合。
 */
public final class SpatialMemory {
    public enum Marker { HAZARD, RESOURCE, EXPLORED, MOB_SPAWN }

    private final Map<String, Set<Marker>> chunks = new HashMap<>();
    private final Set<BlockPos> hazards = new HashSet<>();
    private final Set<BlockPos> resources = new HashSet<>();

    public void markHazard(BlockPos pos) {
        this.hazards.add(pos.immutable());
        mark(pos, Marker.HAZARD);
    }

    public void markResource(BlockPos pos) {
        this.resources.add(pos.immutable());
        mark(pos, Marker.RESOURCE);
    }

    public void markExplored(BlockPos pos) {
        mark(pos, Marker.EXPLORED);
    }

    public void markMobSpawn(BlockPos pos) {
        mark(pos, Marker.MOB_SPAWN);
    }

    private void mark(BlockPos pos, Marker m) {
        this.chunks.computeIfAbsent(chunkKey(pos), k -> new HashSet<>()).add(m);
    }

    public boolean isHazard(BlockPos pos) {
        return this.hazards.contains(pos);
    }

    public boolean isResource(BlockPos pos) {
        return this.resources.contains(pos);
    }

    public boolean isKnownHazardChunk(BlockPos pos) {
        Set<Marker> s = this.chunks.get(chunkKey(pos));
        return s != null && (s.contains(Marker.HAZARD) || s.contains(Marker.MOB_SPAWN));
    }

    public boolean isExploredChunk(BlockPos pos) {
        Set<Marker> s = this.chunks.get(chunkKey(pos));
        return s != null && s.contains(Marker.EXPLORED);
    }

    public int hazardCount() {
        return this.hazards.size();
    }

    public int resourceCount() {
        return this.resources.size();
    }

    public void clear() {
        this.chunks.clear();
        this.hazards.clear();
        this.resources.clear();
    }

    // ---- 持久化快照 ----

    public Set<String> hazardSnapshot() {
        Set<String> out = new HashSet<>();
        for (BlockPos p : this.hazards) {
            out.add(p.getX() + "," + p.getY() + "," + p.getZ());
        }
        return out;
    }

    public Set<String> resourceSnapshot() {
        Set<String> out = new HashSet<>();
        for (BlockPos p : this.resources) {
            out.add(p.getX() + "," + p.getY() + "," + p.getZ());
        }
        return out;
    }

    public void restoreHazards(Set<String> in) {
        this.hazards.clear();
        if (in != null) {
            for (String s : in) {
                BlockPos p = parse(s);
                if (p != null) {
                    this.hazards.add(p);
                    mark(p, Marker.HAZARD);
                }
            }
        }
    }

    public void restoreResources(Set<String> in) {
        this.resources.clear();
        if (in != null) {
            for (String s : in) {
                BlockPos p = parse(s);
                if (p != null) {
                    this.resources.add(p);
                    mark(p, Marker.RESOURCE);
                }
            }
        }
    }

    private static BlockPos parse(String s) {
        try {
            String[] parts = s.split(",");
            if (parts.length == 3) {
                return new BlockPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
            }
        } catch (NumberFormatException ignored) {
        }
        return null;
    }

    private static String chunkKey(BlockPos pos) {
        return (pos.getX() >> 4) + "," + (pos.getZ() >> 4);
    }
}
