package com.buildgen.worldgen;

import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.worldgen.TerrainSurvey.Sample;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

/** 方块坐标。每组 3×3 区块只预测中间区块的中心，所有插值查询均不持有生成器。 */
public final class PredictionGrid {
    public static final int STEP = 48;
    private static final int OFFSET = STEP / 2;
    static final int HIGHLAND_RISE = 4;
    static final int HIGHLAND_RELIEF = 6;
    private static final int HIGHLAND_PROBES = 4;
    public record Estimate(int groundY, boolean dry, boolean mixed, boolean missing) {}
    private final Map<Long, Sample> columns;
    private final int borderCount;
    private final RectInt support;
    private final RectInt ordinarySupport;
    private final RectInt growArea;
    private final RectInt highlandArea;
    private final boolean refined;

    private PredictionGrid(Map<Long, Sample> columns, int borderCount, RectInt support, RectInt growArea) {
        this(columns, borderCount, support, support, growArea, growArea);
    }

    private PredictionGrid(Map<Long, Sample> columns, int borderCount, RectInt support, RectInt ordinarySupport,
                           RectInt growArea, RectInt highlandArea) {
        this(columns,borderCount,support,ordinarySupport,growArea,highlandArea,false);
    }

    private PredictionGrid(Map<Long, Sample> columns,int borderCount,RectInt support,RectInt ordinarySupport,
                           RectInt growArea,RectInt highlandArea,boolean refined){
        this.refined=refined;
        this.columns = Map.copyOf(columns);
        this.borderCount = borderCount;
        this.support = support;
        this.ordinarySupport = ordinarySupport;
        this.growArea = growArea;
        this.highlandArea = highlandArea;
    }

    public Map<Long, Sample> columns() { return columns; }
    public int borderCount() { return borderCount; }
    RectInt growArea() { return growArea; }
    RectInt highlandArea() { return highlandArea; }
    boolean supports(int x, int z) { return support.contains(x, z); }

    /** A complete 48-block cell adds twelve unique chunk centres at most. Freeze before path search. */
    PredictionGrid refineRoad(List<Cell> cells,int limit,BiFunction<Integer,Integer,Sample> predict){
        var points=new HashMap<>(columns);
        for(var cell:cells){
            int x=cell.x(),z=cell.z();
            if(!supports(x,z)||!supports(x+STEP,z+STEP))continue;
            int missing=0;
            for(int i=0;i<=STEP;i+=16)for(int j=0;j<=STEP;j+=16)
                if(!points.containsKey(ChunkPos.asLong(x+i,z+j)))missing++;
            if(points.size()+missing>limit)continue;
            for(int i=0;i<=STEP;i+=16)for(int j=0;j<=STEP;j+=16){
                int px=x+i,pz=z+j;
                points.computeIfAbsent(ChunkPos.asLong(px,pz),k->checkedPrediction(predict,px,pz));
            }
        }
        return points.size()==columns.size()?this:new PredictionGrid(points,borderCount,support,ordinarySupport,growArea,highlandArea,true);
    }

    boolean roadNode(int x,int z){return refined && column(x,z)!=null;}
    private static int fineLow(int x){return Math.floorDiv(x-8,16)*16+8;}
    private boolean fineAt(int x,int z){
        if(!refined)return false;
        int a=fineLow(x),b=fineLow(z);
        for(int i=0;i<4;i++){
            int px=a+(i&1)*16,pz=b+(i>>1)*16;
            if((lower(px)!=px || lower(pz)!=pz) && column(px,pz)!=null)return true;
        }
        return false;
    }

    // Interpolate the outer strip back to the coarse model; never make these virtual points A* nodes.
    private Sample fineColumn(int x,int z){
        var exact=column(x,z);if(exact!=null)return exact;
        var h=estimateAt(x,z,this::column);var s=nearest(x,z,this::column);
        if(!h.dry() || h.missing())return s;
        return new Sample(x,z,h.groundY(),h.groundY(),s.biome(),TerrainSurvey.Source.INTERPOLATED,true);
    }

    boolean isSquare(int side) {
        return ordinarySupport.width() == (side - 1) * STEP + 1 && ordinarySupport.height() == ordinarySupport.width();
    }

    PredictionGrid within(RectInt limit) {
        return new PredictionGrid(columns, borderCount, support, ordinarySupport,
                ordinarySupport.intersection(limit).orElseThrow(), support.intersection(limit).orElseThrow());
    }

    PredictionGrid grow(RectInt limit, int maxColumns, BiFunction<Integer, Integer, Sample> predict) {
        return new Sampling(predict, this).grow(this, limit, maxColumns)
                .orElseThrow(() -> new IllegalArgumentException("Prediction window cannot grow within its bounds and budget"));
    }

    private RectInt nextOrdinary(RectInt limit) {
        var s = ordinarySupport;
        int dx = outward(s.x0(), s.x1() - 1, limit.x0(), limit.x1() - 1, true);
        int dz = outward(s.z0(), s.z1() - 1, limit.z0(), limit.z1() - 1, false);
        return new RectInt(s.x0() + Math.min(0, dx) * STEP, s.x1() + Math.max(0, dx) * STEP,
                s.z0() + Math.min(0, dz) * STEP, s.z1() + Math.max(0, dz) * STEP);
    }

    private static RectInt enclosing(RectInt a, RectInt b) {
        return new RectInt(Math.min(a.x0(), b.x0()), Math.max(a.x1(), b.x1()),
                Math.min(a.z0(), b.z0()), Math.max(a.z1(), b.z1()));
    }

    private int outward(int low, int high, int limitLow, int limitHigh, boolean xAxis) {
        int lowGain = Math.clamp(low - limitLow, 0, STEP);
        int highGain = Math.clamp(limitHigh - high, 0, STEP);
        if (lowGain == 0 && highGain == 0) return 0;
        if (lowGain == 0 || highGain == 0) return lowGain > highGain ? -1 : 1;
        double left = lowGain * edgeQuality(low, STEP, xAxis);
        double right = highGain * edgeQuality(high, -STEP, xAxis);
        if (left != right) return left > right ? -1 : 1;
        return lowGain >= highGain ? -1 : 1;
    }

    private double edgeQuality(int edge, int inward, boolean xAxis) {
        double score = 0;
        int start = xAxis ? ordinarySupport.z0() : ordinarySupport.x0();
        int end = xAxis ? ordinarySupport.z1() : ordinarySupport.x1();
        for (int along = start; along < end; along += STEP) {
            var outer = xAxis ? column(edge, along) : column(along, edge);
            var inner = xAxis ? column(edge + inward, along) : column(along, edge + inward);
            if (!outer.dryCandidate() || waterBiome(outer)) continue;
            if (inner.dryCandidate() && !waterBiome(inner))
                score += 1 + (double) STEP / (STEP + Math.abs((long) outer.floorY() - inner.floorY()));
            else score += 0.5;
        }
        return score;
    }

    // 仅用于同等可达性的候选：先避开水陆混合点，再偏好有近距离地形证据的位置。
    int uncertainty(Sample center) {
        int x = center.x(), z = center.z();
        int dx = Math.floorMod(x - OFFSET, STEP), dz = Math.floorMod(z - OFFSET, STEP);
        dx = Math.min(dx, STEP - dx);
        dz = Math.min(dz, STEP - dz);
        return (at(x, z).mixed() ? STEP * STEP : 0) + dx * dx + dz * dz;
    }

    private static int lower(int block) {
        return Math.toIntExact(Math.floorDiv((long) block - OFFSET, STEP) * STEP + OFFSET);
    }

    private record HighlandEdge(Cell a, Cell b, Direction direction, int rise) {
        Cell outer(Cell edge) {
            return new Cell(edge.x() + direction.getStepX() * STEP, edge.z() + direction.getStepZ() * STEP);
        }

        RectInt extend(RectInt bounds) {
            var next = outer(a);
            return enclosing(bounds, new RectInt(next.x(), next.x() + 1, next.z(), next.z() + 1));
        }
    }

    private List<HighlandEdge> highlandEdges(int referenceY) {
        var result = new ArrayList<HighlandEdge>();
        for (var direction : List.of(Direction.NORTH, Direction.WEST, Direction.SOUTH, Direction.EAST)) {
            boolean xAxis = direction.getStepX() != 0;
            int dx = direction.getStepX() * STEP, dz = direction.getStepZ() * STEP;
            int edge = switch (direction) {
                case NORTH -> support.z0();
                case WEST -> support.x0();
                case SOUTH -> support.z1() - 1;
                case EAST -> support.x1() - 1;
                default -> throw new IllegalArgumentException("Expected a horizontal direction");
            };
            int start = xAxis ? support.z0() : support.x0();
            int end = xAxis ? support.z1() : support.x1();
            for (int v = start; v + STEP < end; v += STEP) {
                var a = xAxis ? new Cell(edge, v) : new Cell(v, edge);
                var b = xAxis ? new Cell(edge, v + STEP) : new Cell(v + STEP, edge);
                var left = column(a.x(), a.z());
                var right = column(b.x(), b.z());
                if (!dryLand(left) || !dryLand(right)) continue;
                int rise = Math.max(edgeRise(left, dx, dz, referenceY), edgeRise(right, dx, dz, referenceY));
                if (rise >= HIGHLAND_RISE) result.add(new HighlandEdge(a, b, direction, rise));
            }
        }
        result.sort(Comparator.comparingInt(HighlandEdge::rise).reversed());
        return result;
    }

    private int edgeRise(Sample edge, int dx, int dz, int referenceY) {
        var inside = column(edge.x() - dx, edge.z() - dz);
        return dryLand(inside) ? edge.floorY() - Math.max(referenceY, inside.floorY()) : 0;
    }

    private static boolean dryLand(Sample s) {
        return s != null && s.dryCandidate() && !waterBiome(s);
    }

    boolean hasHighland(int referenceY) {
        for (int z = support.z0(); z + STEP < support.z1(); z += STEP) {
            for (int x = support.x0(); x + STEP < support.x1(); x += STEP) {
                if (platform(x, z, referenceY, highlandArea, this::column)) return true;
            }
        }
        return false;
    }

    // 粗证据只判断半步方窗的四角；建筑实际基础和道路仍需各自校验。
    private static boolean platform(int x, int z, int referenceY, RectInt area, ColumnLookup lookup) {
        for (int bz = z; bz <= z + STEP; bz += STEP) {
            for (int bx = x; bx <= x + STEP; bx += STEP) {
                if (!dryLand(lookup.get(bx, bz))) return false;
            }
        }
        int half = STEP / 2;
        for (int bz = z; bz < z + STEP; bz += half) {
            for (int bx = x; bx < x + STEP; bx += half) {
                if (!area.contains(bx, bz) || !area.contains(bx + half, bz + half)) continue;
                int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
                for (int cz = bz; cz <= bz + half; cz += half) {
                    for (int cx = bx; cx <= bx + half; cx += half) {
                        int y = estimateAt(cx, cz, lookup).groundY();
                        min = Math.min(min, y);
                        max = Math.max(max, y);
                    }
                }
                if (min - referenceY >= HIGHLAND_RISE && max - min <= HIGHLAND_RELIEF) return true;
            }
        }
        return false;
    }

    /** 缓存一次调查内的支点；先复核锚点，通过后再补齐布局需要的网格。 */
    static final class Sampling {
        private final Map<Long, Sample> sampled = new HashMap<>();
        private final BiFunction<Integer, Integer, Sample> predict;

        Sampling(BiFunction<Integer, Integer, Sample> predict) {
            this.predict = predict;
        }

        Sampling(BiFunction<Integer, Integer, Sample> predict, PredictionGrid initial) {
            this(predict);
            sampled.putAll(initial.columns);
        }

        private Sample column(int x, int z) {
            return sampled.computeIfAbsent(ChunkPos.asLong(x, z), key -> checkedPrediction(predict, x, z));
        }

        private Sample cached(int x, int z) {
            return sampled.get(ChunkPos.asLong(x, z));
        }

        Optional<PredictionGrid> grow(PredictionGrid grid, RectInt limit, int maxColumns) {
            var ordinary = grid.nextOrdinary(limit);
            if (ordinary.equals(grid.ordinarySupport)) return Optional.empty();
            var bounds = enclosing(grid.support, ordinary);
            var missing = missing(bounds);
            if (!affordable(missing, maxColumns)) return Optional.empty();
            var growArea = ordinary.intersection(limit).orElseThrow();
            var highlandArea = enclosing(growArea, grid.highlandArea);
            return Optional.of(complete(bounds, ordinary, growArea, highlandArea));
        }

        Optional<PredictionGrid> highland(PredictionGrid grid, RectInt limit, int referenceY, int maxColumns) {
            int probes = 0;
            for (var edge : grid.highlandEdges(referenceY)) {
                var bounds = edge.extend(grid.support);
                var outside = bounds.subtract(grid.support);
                if (outside.stream().anyMatch(r -> r.intersection(limit).filter(r::equals).isEmpty())) continue;
                // 没有预算补齐整片时，试探所得也无法用于选址。
                if (!affordable(missing(bounds), maxColumns)) continue;
                var a = edge.outer(edge.a());
                var b = edge.outer(edge.b());
                int needed = (cached(a.x(), a.z()) == null ? 1 : 0) + (cached(b.x(), b.z()) == null ? 1 : 0);
                if (probes + needed > HIGHLAND_PROBES) continue;
                probes += needed;
                column(a.x(), a.z());
                column(b.x(), b.z());
                int x = Math.min(a.x(), edge.a().x()), z = Math.min(a.z(), edge.a().z());
                var scanArea = bounds.intersection(limit).orElseThrow();
                if (platform(x, z, referenceY, scanArea, this::cached)) {
                    return Optional.of(complete(bounds, grid.ordinarySupport, grid.growArea,
                            enclosing(grid.highlandArea, scanArea)));
                }
            }
            return Optional.empty();
        }

        int remainingColumns(){return Math.max(0,PlainsPlanner.MAX_COLUMNS-sampled.size());}
        Sample routeColumn(int x,int z){
            if(cached(x,z)==null && remainingColumns()==0)throw new IllegalStateException("Village column budget");
            return column(x,z);
        }

        private int missing(RectInt bounds) {
            int missing = 0;
            for (int z = bounds.z0(); z < bounds.z1(); z += STEP) {
                for (int x = bounds.x0(); x < bounds.x1(); x += STEP) {
                    if (cached(x, z) == null) missing++;
                }
            }
            return missing;
        }

        private boolean affordable(int missing, int maxColumns) {
            return sampled.size() + missing <= Math.min(PlainsPlanner.MAX_COLUMNS, maxColumns);
        }

        private PredictionGrid complete(RectInt bounds, RectInt ordinary, RectInt growArea, RectInt highlandArea) {
            var columns = new HashMap<Long, Sample>();
            for (int z = bounds.z0(); z < bounds.z1(); z += STEP) {
                for (int x = bounds.x0(); x < bounds.x1(); x += STEP) {
                    columns.put(ChunkPos.asLong(x, z), column(x, z));
                }
            }
            return new PredictionGrid(columns, 0, bounds, ordinary, growArea, highlandArea);
        }

        Optional<Estimate> landAt(int x, int z) {
            var nearest = nearest(x, z, this::column);
            // 最大插值权重的支点与最近支点相同，平局都取较低坐标。
            if (!nearest.dryCandidate() || waterBiome(nearest)) return Optional.empty();
            var estimate = estimateAt(x, z, this::column);
            return estimate.missing() ? Optional.empty() : Optional.of(estimate);
        }

        Optional<PredictionGrid> grid(RectInt blocks, int maxColumns) {
            if (!affordable(missing(supportingBlocks(blocks)), maxColumns)) return Optional.empty();
            return sample(blocks, maxColumns, this::column);
        }
    }

    private static Sample checkedPrediction(BiFunction<Integer, Integer, Sample> predict, int x, int z) {
        var s = predict.apply(x, z);
        if (s.x() != x || s.z() != z || (s.source() != TerrainSurvey.Source.BASE_HEIGHT_WG
                && s.source() != TerrainSurvey.Source.NOISE_COLUMN && s.source() != TerrainSurvey.Source.ROAD_ESTIMATE
                && s.source() != TerrainSurvey.Source.UNSUPPORTED)) {
            throw new IllegalArgumentException("Expected an independent prediction at " + x + "," + z);
        }
        return s;
    }

    /** 先算出所有支点再决定是否开销可接受，避免半张图也参与选址。 */
    static Optional<PredictionGrid> sample(RectInt blocks, int maxColumns, BiFunction<Integer, Integer, Sample> predict) {
        var support = supportingBlocks(blocks);
        int x0 = support.x0(), z0 = support.z0(), x1 = support.x1() - 1, z1 = support.z1() - 1;
        long count = (((long) x1 - x0) / STEP + 1) * (((long) z1 - z0) / STEP + 1);
        if (count > maxColumns) return Optional.empty();
        var columns = new HashMap<Long, Sample>();
        int border = 0;
        for (long z = z0; z <= z1; z += STEP) {
            for (long x = x0; x <= x1; x += STEP) {
                Sample s = checkedPrediction(predict, (int) x, (int) z);
                columns.put(ChunkPos.asLong(s.x(), s.z()), s);
                if (!blocks.contains(s.x(), s.z())) border++;
            }
        }
        return Optional.of(new PredictionGrid(columns, border, support, support));
    }

    private static RectInt supportingBlocks(RectInt blocks) {
        return new RectInt(lower(blocks.x0()), Math.addExact(upper(blocks.x1() - 1), 1),
                lower(blocks.z0()), Math.addExact(upper(blocks.z1() - 1), 1));
    }

    private static int upper(int block) {
        int lo = lower(block);
        return lo == block ? lo : Math.addExact(lo, STEP);
    }

    boolean land(int x, int z, Estimate h) {
        return h.dry() && !h.missing() && !waterBiome(nearest(x, z));
    }

    private static boolean waterBiome(Sample s) {
        return s.biome().map(VillagePredictor::waterBiome).orElse(false);
    }

    Sample nearest(int x, int z) {
        if(fineAt(x,z)){
            int a=fineLow(x),b=fineLow(z);
            return fineColumn(x-a>8?a+16:a,z-b>8?b+16:b);
        }
        return nearest(x, z, this::column);
    }

    private static Sample nearest(int x, int z, ColumnLookup columns) {
        int loX = lower(x), loZ = lower(z);
        int px = x - loX > STEP/2 ? loX + STEP : loX;
        int pz = z - loZ > STEP/2 ? loZ + STEP : loZ;
        var sample = columns.get(px, pz);
        if (sample == null) throw new IllegalArgumentException("Outside predicted support: " + x + "," + z);
        return sample;
    }

    @FunctionalInterface
    private interface ColumnLookup { Sample get(int x, int z); }

    private Sample column(int x, int z) {
        return columns.get(ChunkPos.asLong(x, z));
    }

    /** 最近支点决定干湿，参考标高只用陆地；缺失和海岸混合单独报告。 */
    public Estimate at(int x, int z) {
        if(fineAt(x,z))return estimateAt(x,z,this::fineColumn,fineLow(x),fineLow(z),16);
        return estimateAt(x, z, this::column);
    }

    private static Estimate estimateAt(int x, int z, ColumnLookup columns) {
        return estimateAt(x,z,columns,lower(x),lower(z),STEP);
    }

    private static Estimate estimateAt(int x,int z,ColumnLookup columns,int x0,int z0,int step){
        int dx = x - x0, dz = z - z0;
        long sum = 0, weight = 0;
        int nearest = -1;
        boolean dry = false, mixed = false, missing = false;
        for (int i = 0; i < 4; i++) {
            int wx = (i & 1) == 0 ? step - dx : dx;
            int wz = (i & 2) == 0 ? step - dz : dz;
            int w = wx * wz;
            if (w == 0) continue;
            var s = columns.get(x0 + (i & 1) * step, z0 + (i >> 1) * step);
            if (s == null) throw new IllegalArgumentException("Outside predicted support: " + x + "," + z);
            if (!s.valid()) { missing = true; continue; }
            if (nearest >= 0 && dry != s.dryCandidate()) mixed = true;
            if (w > nearest) {
                nearest = w;
                dry = s.dryCandidate();
            }
            if (s.dryCandidate()) {
                weight += w;
                sum += (long) w * s.floorY();
            }
        }
        return new Estimate(weight == 0 ? 0 : (int) Math.round((double) sum / weight), dry, mixed, missing);
    }
}
