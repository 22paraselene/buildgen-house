package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.Side;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;

/** 单栋真实地基的四邻边界距离，键为世界坐标。 */
final class FoundationTaper {
    private static final int EDGE_DEPTH = 12, DEPTH_PER_RING = 4, MAX_DEPTH = 48;

    private FoundationTaper() {}

    /** 一基圈数，0 表示不属于地基。 */
    static Long2IntOpenHashMap rings(CellSet foundation) {
        var rings = new Long2IntOpenHashMap(foundation.size());
        var pending = new LongArrayFIFOQueue();
        // 凹口和孔洞的边界也参与向内量距。
        for (var edge : foundation.boundaryEdges()) {
            long key = CellSet.columnKey(edge.x(), edge.z());
            if (rings.putIfAbsent(key, 1) == 0) pending.enqueue(key);
        }
        while (!pending.isEmpty()) {
            long key = pending.dequeueLong();
            int x = (int)(key >> 32), z = (int)key;
            int next = rings.get(key) + 1;
            for (var side : Side.values()) {
                int nx = x + side.dx(), nz = z + side.dz();
                long neighbor = CellSet.columnKey(nx, nz);
                if (!rings.containsKey(neighbor) && foundation.contains(nx, nz)) {
                    rings.put(neighbor, next);
                    pending.enqueue(neighbor);
                }
            }
        }
        return rings;
    }

    static int depthLimit(int ring) {
        return ring == 0 ? 0 : EDGE_DEPTH + DEPTH_PER_RING * Math.min(ring - 1, (MAX_DEPTH - EDGE_DEPTH) / DEPTH_PER_RING);
    }

    /** 两格宽的平滑过渡；随深度减小内收速度，避免坡脚缩成细尖。 */
    static double fillWeight(double inset, double depth) {
        double front = -2.75 + depth / 8.0 + .28 * depth / (1 + depth / 16.0);
        // Fade the outer shoulder between the second and third cell centres. A thin diagonal lip
        // otherwise crosses zero for a single Y sample with no face-connected support.
        double shoulder=TerrainGrade.fade(Math.clamp(-1.5-inset,0.0,1.0));
        return shoulder*TerrainGrade.fade(Math.clamp((front + 1 - inset) / 2, 0.0, 1.0));
    }

    /** 边缘沿用半深起衰，较深的内圈最多维持到三分之二；深度终点不变。 */
    static double fadeStart(int limit) {
        return .5 + Math.clamp((limit - EDGE_DEPTH) / 24.0, 0.0, 1.0) / 6;
    }
}
