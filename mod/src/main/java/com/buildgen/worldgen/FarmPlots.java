package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;

/** 农庄两翼及对街沿既有地表布置耕地，不改变各列标高。 */
public final class FarmPlots {
    private static final Side[] SIDES = Side.values();
    private static final int MIN_CROPS = 36, WATER_REACH = 4, WATER_STEP = 8, MAX_BINS = 2, MAX_MOUTH = 4;
    private static final int SLOPE_RUN = 4, MAX_LOCAL_RISE = 3;
    private static final Comparator<Cell> POSITION = Comparator.comparingInt(Cell::z).thenComparingInt(Cell::x);
    private static final CellSet ENCLOSURE = CellSet.of(new RectInt(0, 1, 0, 1)).dilate8();
    private static final CellSet BROAD_CORE = ENCLOSURE.dilate8();

    private FarmPlots() {}

    /** {@code y} 是入口首空格；{@code heights} 给出全部田块列各自的首空格。 */
    public record Field(int y, Set<Cell> crops, Set<Cell> water, Set<Cell> fence, Set<Cell> path,
                        Cell entrance, Set<Cell> composters, Map<Cell, Integer> heights) {}

    public record Parcel(Cell center,CellSet interior,CellSet boundary) {}

    /** 在地形生成前锁定可耕边界。只查询已有粗筛网格，不加载区块。 */
    public static List<Parcel> parcels(VillageSkeleton.Plan village, RoadNetwork.Result roads, PredictionGrid grid) {
        if (roads.tiles().isEmpty() || !roads.issues().isEmpty()) return List.of();
        var bounds = support(grid);
        var slope = new Slope(c -> contains(bounds,c) ? forecast(grid,c) : Land.UNUSABLE);
        return parcels(village,roads,grid,slope);
    }

    /** 修坡场编译前只锁定候选窗口，不能用天然坡度抢先排除施工后变缓的列。 */
    static List<Parcel> candidates(VillageSkeleton.Plan village, RoadNetwork.Result roads, PredictionGrid grid) {
        return parcels(village,roads,grid,null);
    }

    private static List<Parcel> parcels(VillageSkeleton.Plan village, RoadNetwork.Result roads, PredictionGrid grid, Slope slope) {
        if (roads.tiles().isEmpty() || !roads.issues().isEmpty()) return List.of();
        var farms = village.plots().stream().filter(p -> p.site() != null
                && (p.request().id().equals("small_farm") || p.request().id().equals("large_farm")
                        || p.request().id().equals("outpost_farm"))).toList();
        if (farms.isEmpty()) return List.of();
        var excluded=exclusions(village);
        var land = new Land(grid, roads.tiles(), excluded, c->forecast(grid,c));
        var parcels=new ArrayList<Parcel>();
        for (var farm : farms) {
            if (farm.site().outward() == null || farm.access() == null) continue;
            var direction = farm.site().outward();
            int dx = direction.getStepX(), dz = direction.getStepZ();
            if (dx == 0 && dz == 0) continue;
            var body = farm.bounds();
            var center = new Cell(body.x0() + body.width() / 2, body.z0() + body.height() / 2);
            int width = dx == 0 ? body.width() : body.height();
            int depth = dx == 0 ? body.height() : body.width();
            int frontage = (farm.access().x() - center.x()) * dx + (farm.access().z() - center.z()) * dz;
            int across = (farm.access().z() - center.z()) * dx - (farm.access().x() - center.x()) * dz;
            frontage = Math.clamp(frontage, depth / 2, depth);
            across = Math.clamp(across, -width / 2, width / 2);
            int wing = Math.clamp(width / 2 + 9, 13, 23);
            int run = Math.clamp((depth + frontage) / 2 + 4, 14, 25);
            var zones = List.of(new Zone(-wing, frontage / 2, wing, run),
                    new Zone(wing, frontage / 2, wing, run),
                    new Zone(across, frontage + run / 2, wing + 1, run));
            var district = new District(center, dx, dz, zones);
            for (var zone : zones) {
                var parcel=parcel(land,district,zone,slope);
                if (!parcel.interior().isEmpty()) parcels.add(parcel);
            }
        }
        return List.copyOf(parcels);
    }

    static List<RectInt> exclusions(VillageSkeleton.Plan village) {
        int center=village.plots().stream().filter(p->p.request().role()==VillageSkeleton.Role.CENTER)
                .mapToInt(p->p.access().y()).findFirst().orElse(Integer.MAX_VALUE);
        return village.plots().stream().map(p->{
            if (p.request().role()!=VillageSkeleton.Role.LANDMARK) return p.bounds();
            int rise=p.site().groundY()-center;
            return rise<4 ? p.bounds() : p.bounds().expand(Math.clamp(rise,8,24));
        }).toList();
    }

    private static int forecast(PredictionGrid grid,Cell c) {
        var h=grid.at(c.x(),c.z());
        if (!grid.land(c.x(),c.z(),h)) return Land.UNUSABLE;
        return h.groundY();
    }

    public static List<Field> plant(List<Parcel> parcels,RoadNetwork.Result roads,PredictionGrid grid,long seed,
                                    ToIntFunction<Cell> surface) {
        if (parcels.isEmpty()) return List.of();
        var bounds = support(grid);
        return plant(parcels,roads,grid,seed,surface,c -> contains(bounds,c) ? forecast(grid,c) : Land.UNUSABLE);
    }

    static List<Field> plant(List<Parcel> parcels,RoadNetwork.Result roads,PredictionGrid grid,long seed,
                             ToIntFunction<Cell> surface,ToIntFunction<Cell> grade) {
        if (parcels.isEmpty()) return List.of();
        var allowed=CellSet.builder();
        for (var p:parcels) for (var rect:p.boundary().rectangles()) allowed.add(rect);
        var permitted=allowed.build();
        var land=new Land(grid,roads.tiles(),List.of(),c->contains(permitted,c)?surface.applyAsInt(c):Land.UNUSABLE);
        var slope=new Slope(grade);
        var approaches=approaches(land);
        long pattern=SeedResolver.derive(seed,"village.farm_plots");
        var fields=new ArrayList<Field>();
        int bins=MAX_BINS;
        for (var parcel:parcels) {
            var field=field(land,slope,parcel,approaches,pattern,bins>0);
            if (field==null) continue;
            fields.add(field);
            bins-=field.composters().size();
        }
        return List.copyOf(fields);
    }

    private record Approach(Cell entrance, Side inward, int y) {
        Cell first() { return step(entrance, inward); }
    }

    private record Zone(int u, int v, int span, int run) {
        double cost(int across, int depth) {
            double a = (double) Math.abs(across - u) / span, b = (double) Math.abs(depth - v) / run;
            return Math.max(a, b) + Math.min(a, b) * 0.55;
        }
    }

    private record District(Cell center, int dx, int dz, List<Zone> zones) {
        Cell at(int u, int v) {
            return new Cell(center.x() - u * dz + v * dx, center.z() + u * dx + v * dz);
        }

        boolean owns(Zone zone, int u, int v) {
            double score = zone.cost(u, v);
            if (score > 1) return false;
            for (var other : zones) if (other != zone && other.cost(u, v) < score + 0.06) return false;
            return true;
        }
    }

    private static List<Approach> approaches(Land land) {
        var result = new ArrayList<Approach>();
        for (var cell : land.roads.keySet().stream().sorted(POSITION).toList()) {
            var tile = land.roads.get(cell);
            if (tile.surface() != RoadProfile.Surface.FULL) continue;
            for (var side : SIDES) {
                var entrance = step(cell, side);
                int y = tile.blockY() + 1;
                if (land.height(entrance) != y || !walkable(entrance, step(entrance, side), land)) continue;
                int street = 0;
                for (var neighbor : SIDES) if (land.roads.containsKey(step(entrance, neighbor))) street++;
                if (street == 1) {
                    result.add(new Approach(entrance, side, y));
                }
            }
        }
        return result;
    }

    private static Parcel parcel(Land land, District district, Zone zone, Slope slope) {
        var raw = CellSet.builder();
        for (int v = zone.v() - zone.run(); v <= zone.v() + zone.run(); v++) {
            for (int u = zone.u() - zone.span(); u <= zone.u() + zone.span(); u++) {
                if (!district.owns(zone, u, v)) continue;
                var cell = district.at(u, v);
                boolean enclosed = true;
                for (var offset : ENCLOSURE) {
                    var column = new Cell(cell.x() + offset.x(), cell.z() + offset.z());
                    if (land.height(column) == Land.UNUSABLE || (slope != null && !slope.stable(column))) {
                        enclosed = false;
                        break;
                    }
                }
                if (enclosed) raw.add(column(cell));
            }
        }
        var area=raw.build();
        return new Parcel(district.at(zone.u(),zone.v()),area,area.dilate8());
    }

    private static Field field(Land land, Slope slope, Parcel parcel,List<Approach> approaches,long pattern,boolean placeBin) {
        // 先留出急坎带及围栏所需的外圈，后续形态扩张不能把围栏放回坎上。
        var raw=CellSet.builder();
        for (var cell:parcel.interior()) {
            boolean usable=true;
            for (var offset:ENCLOSURE) {
                var column = new Cell(cell.x() + offset.x(), cell.z() + offset.z());
                if (!slope.stable(column) || land.height(column) == Land.UNUSABLE) {
                    usable=false;
                    break;
                }
            }
            if (usable) raw.add(column(cell));
        }
        var available = raw.build();
        var cores = CellSet.builder();
        // 双圈开运算整段剥掉窄尾，而不是只裁尖端；只对当前入口恢复短接道。
        for (var c : available) {
            boolean fits = true;
            for (var offset : BROAD_CORE) if (!available.contains(c.x() + offset.x(), c.z() + offset.z())) {
                fits = false;
                break;
            }
            if (fits) cores.add(column(c));
        }
        var components = new ArrayList<>(cores.build().dilate8().dilate8().components4());
        components.sort(Comparator.comparingInt(CellSet::size).reversed());
        var center = parcel.center();
        var entrances = approaches.stream().filter(a -> contains(available, a.first())
                && land.height(a.entrance()) == a.y())
                .sorted(Comparator.comparingInt(a -> distance(a.entrance(), center))).toList();
        for (var broad : components) {
            if (broad.size() + MAX_MOUTH < MIN_CROPS) break;
            for (var entry : entrances) {
                var mouth = mouth(entry, available, broad, land);
                if (mouth == null) continue;
                var candidate = broad.union(mouth);
                var interior = reachable(entry.first(), candidate, Set.of(), land);
                if (interior.size() < MIN_CROPS || contains(interior, entry.entrance())) continue;
                int openings = 0;
                for (var side : SIDES) if (contains(interior, step(entry.entrance(), side))) openings++;
                if (openings != 1) continue;
                var rim=interior.dilate8().difference(interior);
                var outer=rim.floodFill4(entry.entrance().x(),entry.entrance().z());
                var footprint=interior.union(outer);
                var fence = outer.difference(CellSet.of(column(entry.entrance())));
                if (!fence.isConnected()) continue;
                var field = irrigate(entry, interior, fence, footprint, land, pattern, placeBin);
                if (field == null) continue;
                land.reserve(footprint);
                return field;
            }
        }
        return null;
    }

    private static CellSet mouth(Approach entry, CellSet available, CellSet broad, Land land) {
        var mouth = CellSet.builder();
        var current = entry.first();
        for (int run = 0; run <= MAX_MOUTH; run++) {
            if (contains(broad, current)) return mouth.build();
            if (!contains(available, current)) break;
            var next = step(current, entry.inward());
            if (!walkable(current, next, land)) break;
            mouth.add(column(current));
            current = next;
        }
        return null;
    }

    private static Field irrigate(Approach entry, CellSet interior, CellSet fence, CellSet footprint,
                                  Land land, long pattern, boolean placeBin) {
        var walk = CellSet.builder().add(column(entry.entrance()));
        var current = entry.first();
        int run = laneLength(interior.size());
        for (int i = 0; i < run && contains(interior, current); i++) {
            walk.add(column(current));
            var next = step(current, entry.inward());
            if (!walkable(current, next, land)) break;
            current = next;
        }
        var lane = walk.build();
        var wells = new HashMap<Cell, Set<Cell>>();
        var sowable = interior.difference(lane);
        for (var cell : sowable) if (canHoldWater(cell, interior, land::height)) {
            wells.put(cell, wettedBy(cell, sowable, land::height));
        }
        var water = new LinkedHashSet<Cell>();
        var wet = new HashSet<Cell>();
        int phaseX = (int) (pattern & 7), phaseZ = (int) ((pattern >>> 3) & 7);
        for (var cell : interior) if (wells.containsKey(cell) && Math.floorMod(cell.x() - phaseX, WATER_STEP) == 0
                && Math.floorMod(cell.z() - phaseZ, WATER_STEP) == 0) {
            water.add(cell);
            wet.addAll(wells.get(cell));
        }
        for (var cell : interior) {
            if (wet.contains(cell) || contains(lane, cell)) continue;
            var well = nearbyWell(cell, wells, water, wet);
            if (well != null) {
                water.add(well);
                wet.addAll(wells.get(well));
            }
        }
        restoreCrossings(entry, interior, water, land);
        wet.clear();
        for (var well : water) wet.addAll(wells.get(well));
        var crops = CellSet.builder();
        var waterCells = CellSet.builder();
        for (var cell : interior) {
            if (water.contains(cell)) waterCells.add(column(cell));
            else if (!wet.contains(cell)) walk.add(column(cell));
            else crops.add(column(cell));
        }
        var path = walk.build();
        var planted = crops.build();
        if (planted.size() < MIN_CROPS) return null;
        var pools = waterCells.build();
        Set<Cell> bins = Set.of();
        if (placeBin) {
            var chosen = chooseBin(entry, interior, path, lane, planted, pools, water, land);
            if (chosen != null) {
                var bin = CellSet.of(column(chosen));
                planted = planted.difference(bin);
                path = path.difference(bin);
                bins = Set.of(chosen);
            }
        }
        var heights = new LinkedHashMap<Cell, Integer>();
        for (var cell : footprint) heights.put(cell, land.height(cell));
        return new Field(entry.y(), ordered(planted), ordered(pools), ordered(fence), ordered(path), entry.entrance(),
                bins, Collections.unmodifiableMap(heights));
    }

    static int laneLength(int area) { return Math.min(10, Math.max(4, (int) Math.sqrt(area) / 2)); }

    static boolean canHoldWater(Cell well, CellSet interior, ToIntFunction<Cell> height) {
        for (var offset : ENCLOSURE) if (!interior.contains(well.x() + offset.x(), well.z() + offset.z())) return false;
        int y = height.applyAsInt(well);
        // 侧壁只能依赖调用方已验证的表土及其下一格。
        for (var side : SIDES) {
            int sideY = height.applyAsInt(step(well, side));
            if (sideY < y || sideY > y + 1) return false;
        }
        return true;
    }

    static Cell nearbyWell(Cell cell, Map<Cell, Set<Cell>> wells, Set<Cell> water, Set<Cell> wet) {
        Cell best = null;
        int bestScore = -1;
        for (int dz = -WATER_REACH; dz <= WATER_REACH; dz++) {
            for (int dx = -WATER_REACH; dx <= WATER_REACH; dx++) {
                var well = new Cell(cell.x() + dx, cell.z() + dz);
                var coverage = wells.get(well);
                if (coverage == null || !coverage.contains(cell)) continue;
                if (clearOfWells(well, water)) {
                    int gain = 0;
                    for (var crop : coverage) if (!wet.contains(crop)) gain++;
                    int score = 100 * gain - dx * dx - dz * dz;
                    if (score > bestScore) { best = well; bestScore = score; }
                }
            }
        }
        return best;
    }

    static boolean clearOfWells(Cell well, Set<Cell> water) {
        for (var offset : ENCLOSURE) {
            if (water.contains(new Cell(well.x() + offset.x(), well.z() + offset.z()))) return false;
        }
        return true;
    }

    static Set<Cell> wettedBy(Cell well, CellSet sowable, ToIntFunction<Cell> height) {
        var wet = new HashSet<Cell>();
        int waterY = height.applyAsInt(well);
        for (int dz = -WATER_REACH; dz <= WATER_REACH; dz++) {
            for (int dx = -WATER_REACH; dx <= WATER_REACH; dx++) {
                var crop = new Cell(well.x() + dx, well.z() + dz);
                if (!contains(sowable, crop)) continue;
                int farmY = height.applyAsInt(crop);
                // 水和耕地都在各自首空格下方，无需另换算 Y。
                if (waterY == farmY || waterY == farmY + 1) wet.add(crop);
            }
        }
        return wet;
    }

    private static void restoreCrossings(Approach entry, CellSet interior, Set<Cell> water, Land land) {
        // 坡地即使留有八邻绕行空间，绕行各边也可能跨不过高差；恢复通行割点为陆地。
        for (int remaining = water.size(); remaining >= 0; remaining--) {
            var reached = reachable(entry.first(), interior, water, land);
            if (reached.size() + water.size() == interior.size()) return;
            var sources = water.iterator();
            while (sources.hasNext()) {
                var well = sources.next();
                boolean near = false, beyond = false;
                for (var side : SIDES) {
                    var next = step(well, side);
                    if (!contains(interior, next) || water.contains(next) || !walkable(well, next, land)) continue;
                    if (contains(reached, next)) near = true;
                    else beyond = true;
                }
                if (near && beyond) {
                    sources.remove();
                    break;
                }
            }
        }
        throw new IllegalStateException("Field access disconnected before adding water at " + entry.entrance());
    }

    private static Cell chooseBin(Approach entry, CellSet interior, CellSet path, CellSet lane, CellSet planted,
                                  CellSet pools, Set<Cell> water, Land land) {
        var edge = pools.dilate8();
        var accessPath = reachable(entry.entrance(), path, Set.of(), land);
        var candidates = interior.intersection(accessPath.ring4()).difference(edge).difference(lane);
        var ordered = new ArrayList<Cell>();
        candidates.forEach(ordered::add);
        ordered.sort(Comparator.comparingInt(c -> distance(c, entry.entrance())));
        for (var c : ordered) {
            if (planted.size() == MIN_CROPS && contains(planted, c)) continue;
            boolean adjacent = false;
            for (var side : SIDES) {
                var next = step(c, side);
                if (contains(accessPath, next) && walkable(c, next, land)) adjacent = true;
            }
            if (!adjacent) continue;
            var blocked = new HashSet<>(water);
            blocked.add(c);
            if (reachable(entry.first(), interior, blocked, land).size() + blocked.size() == interior.size()) return c;
        }
        return null;
    }

    private static CellSet reachable(Cell start, CellSet cells, Set<Cell> blocked, Land land) {
        var queue = new ArrayDeque<Cell>();
        var seen = new HashSet<Cell>();
        var result = CellSet.builder();
        queue.add(start);
        seen.add(start);
        while (!queue.isEmpty()) {
            var cell = queue.removeFirst();
            result.add(column(cell));
            for (var side : SIDES) {
                var next = step(cell, side);
                if (contains(cells, next) && !blocked.contains(next) && walkable(cell, next, land) && seen.add(next)) {
                    queue.addLast(next);
                }
            }
        }
        return result.build();
    }

    private static boolean walkable(Cell a, Cell b, Land land) {
        int first = land.height(a), next = land.height(b);
        return first != Land.UNUSABLE && next != Land.UNUSABLE && Math.abs((long) first - next) <= 1;
    }

    private static int distance(Cell a, Cell b) { return Math.max(Math.abs(a.x() - b.x()), Math.abs(a.z() - b.z())); }
    private static boolean contains(CellSet cells, Cell cell) { return cells.contains(cell.x(), cell.z()); }
    private static boolean contains(RectInt bounds, Cell cell) { return bounds.contains(cell.x(), cell.z()); }
    private static Cell step(Cell cell, Side side) { return new Cell(cell.x() + side.dx(), cell.z() + side.dz()); }
    static RectInt column(Cell c) { return new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1); }

    private static Set<Cell> ordered(CellSet cells) {
        var result = new LinkedHashSet<Cell>();
        cells.forEach(result::add);
        return Collections.unmodifiableSet(result);
    }

    static RectInt support(PredictionGrid grid) {
        var xs = grid.columns().values().stream().mapToInt(TerrainSurvey.Sample::x).summaryStatistics();
        var zs = grid.columns().values().stream().mapToInt(TerrainSurvey.Sample::z).summaryStatistics();
        return new RectInt(xs.getMin(), xs.getMax() + 1, zs.getMin(), zs.getMax() + 1);
    }

    private static final class Slope {
        private final ToIntFunction<Cell> grade;
        private final Map<Cell, Integer> heights = new HashMap<>();
        private final Map<Cell, Boolean> stable = new HashMap<>();

        Slope(ToIntFunction<Cell> grade) { this.grade = grade; }

        private int height(Cell c) { return heights.computeIfAbsent(c, grade::applyAsInt); }

        boolean stable(Cell cell) { return stable.computeIfAbsent(cell, this::inspect); }

        private boolean inspect(Cell cell) {
            int y = height(cell);
            if (y == Land.UNUSABLE) return false;
            for (var side : SIDES) {
                int adjacent = height(step(cell,side));
                if (adjacent == Land.UNUSABLE) continue;
                if (Math.abs((long) adjacent - y) > 1) return false;
                int near = height(new Cell(cell.x() + side.dx()*SLOPE_RUN, cell.z() + side.dz()*SLOPE_RUN));
                if (near != Land.UNUSABLE && Math.abs((long) near - y) > MAX_LOCAL_RISE) return false;
            }
            return true;
        }
    }

    private static final class Land {
        private static final int UNUSABLE = Integer.MIN_VALUE;
        private final Map<Cell, RoadProfile.Tile> roads;
        private final RectInt support;
        private final List<RectInt> plots;
        private final ToIntFunction<Cell> surface;
        private final Set<Cell> reserved = new HashSet<>();
        private final Map<Cell, Integer> heights = new HashMap<>();

        Land(PredictionGrid grid, Map<Cell, RoadProfile.Tile> roads, List<RectInt> plots, ToIntFunction<Cell> surface) {
            this.roads = roads;
            this.plots = plots;
            this.surface = surface;
            support = support(grid);
        }

        void reserve(CellSet footprint) { footprint.dilate8().forEach(reserved::add); }

        int height(Cell cell) {
            return reserved.contains(cell) ? UNUSABLE : heights.computeIfAbsent(cell, this::actualHeight);
        }

        private int actualHeight(Cell cell) {
            int x = cell.x(), z = cell.z();
            if (!support.contains(x, z) || roads.containsKey(cell)) return UNUSABLE;
            for (var plot : plots) if (plot.contains(x, z)) return UNUSABLE;
            return surface.applyAsInt(cell);
        }
    }
}
