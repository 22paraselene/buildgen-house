package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.ChunkPos;

/** 仅从规划列生成分块密度权重。分片限制临时数组大小，也避免扫描远隔地块之间的空白。 */
final class GradeField {
    private static final int TILE = 64, SMOOTH = 3;
    private final int radius, halo, width;
    private final double[] distance, height, scratch, roadWeight;
    private final int[] centers;
    private final double[] starts, costs, levels;
    private final boolean[] foundation, sources;

    private GradeField(int radius, boolean merge, boolean taper) {
        this.radius = radius;
        halo = radius + SMOOTH;
        width = TILE + 2 * halo;
        distance = new double[width*width];
        height = new double[distance.length];
        scratch = new double[distance.length];
        roadWeight = merge ? new double[TILE*TILE] : null;
        centers = new int[width];
        starts = new double[width];
        costs = new double[width];
        levels = new double[width];
        foundation = taper ? new boolean[distance.length] : null;
        sources = taper ? new boolean[width] : null;
    }

    static Map<ChunkPos,TerrainGrade> compile(Long2ObjectOpenHashMap<Integer> pins, LongSet roads,
                                             int radius, int clearance, boolean merge, boolean narrowFill) {
        return compile(pins, roads, radius, clearance, merge, narrowFill, null);
    }

    static Map<ChunkPos,TerrainGrade> compile(Long2ObjectOpenHashMap<Integer> pins, LongSet roads,
                                             int radius, int clearance, boolean merge, boolean narrowFill,
                                             Long2IntMap rings) {
        if (radius < 0 || radius > TILE || clearance < 1) throw new IllegalArgumentException("Invalid grade range");
        boolean roadField=!merge && narrowFill && !roads.isEmpty();
        int roadRadius=roadField?Math.min(16,radius):radius;
        boolean split=roadField && roads.size()!=pins.size();
        if(roadField && !split)radius=roadRadius;
        var tiles = new HashSet<ChunkPos>();
        for (long k : pins.keySet()) {
            int x = (int)(k >> 32), z = (int)k;
            for (int j = Math.floorDiv(z-radius,TILE); j <= Math.floorDiv(z+radius,TILE); j++)
                for (int i = Math.floorDiv(x-radius,TILE); i <= Math.floorDiv(x+radius,TILE); i++)
                    tiles.add(new ChunkPos(i,j));
        }
        var field = new GradeField(radius,merge || split,rings != null && !rings.isEmpty());
        var result = new HashMap<ChunkPos,TerrainGrade>();
        for (var tile : tiles) {
            int x0 = tile.x*TILE, z0 = tile.z*TILE;
            if (merge || split) {
                field.transform(pins,roads,x0,z0,true,null);
                for (int z=0; z<TILE; z++) for (int x=0; x<TILE; x++)
                    field.roadWeight[z*TILE+x] = field.weight(field.index(x,z),roadRadius);
            }
            field.transform(pins,merge || split ? roads : null,x0,z0,false,merge || split ? null : rings);
            if (merge || split) {
                // 合并只改变强度，标高始终从所有约束中选最近源，再在分界处平滑。
                for (int z=0; z<TILE; z++) for (int x=0; x<TILE; x++) {
                    int i = z*TILE+x;
                    double building=field.weight(field.index(x,z),radius);
                    field.roadWeight[i]=split?Math.max(field.roadWeight[i],building):field.roadWeight[i]+(1-field.roadWeight[i])*building;
                }
                field.transform(pins,null,x0,z0,false,rings);
            }
            field.smooth();
            for (int z=0; z<TILE; z++) for (int x=0; x<TILE; x++) {
                int i = field.index(x,z);
                double w = merge || split ? field.roadWeight[z*TILE+x] : field.weight(i,radius);
                if (w == 0) continue;
                int bx = x0+x, bz = z0+z;
                var pos = new ChunkPos(bx>>4,bz>>4);
                var grade = result.computeIfAbsent(pos,p -> new TerrainGrade(p,12,clearance,.2,narrowFill));
                grade.set(bx,bz,field.height[i],w);
                if (field.foundation != null && field.foundation[i]) {
                    int ring = rings.get(CellSet.columnKey(bx,bz));
                    // 格心为采样位置，边界在边缘格心与外侧格心的中间。
                    double inset = ring > 0 ? ring - .5 : .5 - Math.sqrt(field.distance[i]);
                    grade.support(bx,bz,FoundationTaper.depthLimit(ring),inset);
                }
            }
        }
        return Map.copyOf(result);
    }

    private int index(int x,int z) { return (z+halo)*width + x+halo; }

    private double weight(int i,int reach) {
        return distance[i] > reach*reach ? 0 : TerrainGrade.fade(Math.sqrt(distance[i])/(reach+1.0));
    }

    private void transform(Long2ObjectOpenHashMap<Integer> pins, LongSet roads, int x0,int z0,boolean road,
                           Long2IntMap rings) {
        boolean trackFoundation = foundation != null && rings != null;
        for (int z=0,i=0; z<width; z++) for (int x=0; x<width; x++,i++) {
            long k = CellSet.columnKey(x0+x-halo,z0+z-halo);
            Integer y = pins.get(k);
            boolean source = y != null && (roads == null || roads.contains(k) == road);
            distance[i] = source ? 0 : Double.POSITIVE_INFINITY;
            height[i] = source ? y : 0;
            if (trackFoundation) foundation[i] = source && rings.containsKey(k);
        }
        for (int i=0; i<width; i++) line(i*width,1,trackFoundation);
        for (int i=0; i<width; i++) line(i,width,trackFoundation);
    }

    // 一维平方距离变换：保留下包络上的抛物线及交点，平局取坐标较小的源。
    private void line(int base,int stride,boolean trackFoundation) {
        int last = -1;
        for (int q=0; q<width; q++) {
            int i = base+q*stride;
            if (!Double.isFinite(distance[i])) continue;
            double start = Double.NEGATIVE_INFINITY;
            while (last >= 0) {
                int p = centers[last];
                start = (distance[i]+q*q-costs[last]-p*p)/(2.0*(q-p));
                if (start > starts[last]) break;
                last--;
            }
            centers[++last] = q;
            starts[last] = start;
            costs[last] = distance[i];
            levels[last] = height[i];
            if (trackFoundation) sources[last] = foundation[i];
        }
        if (last < 0) return;
        for (int q=0,k=0; q<width; q++) {
            while (k < last && starts[k+1] < q) k++;
            int d = q-centers[k], i = base+q*stride;
            distance[i] = costs[k]+d*d;
            height[i] = levels[k];
            if (trackFoundation) foundation[i] = sources[k];
        }
    }

    private void smooth() {
        // 只在有效圆域内交换标高；外圈若使用更远的源，会令分片接缝依赖邻片范围。
        for (int pass=0; pass<SMOOTH; pass++) {
            for (int z=1; z<width-1; z++) for (int x=1; x<width-1; x++) {
                int i = z*width+x;
                scratch[i] = distance[i] == 0 ? height[i] : (4*height[i]+neighbor(i,i-1)+neighbor(i,i+1)
                        +neighbor(i,i-width)+neighbor(i,i+width))/8;
            }
            System.arraycopy(scratch,0,height,0,height.length);
        }
    }

    private double neighbor(int i,int j) { return distance[j] <= radius*radius ? height[j] : height[i]; }
}
