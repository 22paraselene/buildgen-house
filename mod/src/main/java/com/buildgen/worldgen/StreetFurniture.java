package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.Orientation;
import com.buildgen.plan.PublicRoom;
import com.buildgen.plan.WorldIntent;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialPalette;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

/** Plans point fixtures against compiled road edges without cutting or filling ground. */
public final class StreetFurniture {
    private static final int INVALID = Integer.MIN_VALUE;
    private static final Comparator<Cell> COLUMNS = Comparator.comparingInt(Cell::z).thenComparingInt(Cell::x);

    public record Layout(List<WorldIntent> blocks, Set<Cell> reserved) {
        public Layout { blocks = List.copyOf(blocks); reserved = Set.copyOf(reserved); }
    }

    private record Edge(Cell bank, Cell road, Direction inward) {}
    private record Spot(Cell at, int y, int landing) {}
    private record Seat(PublicRoom.Bench module, Set<Cell> body) {}

    record Selection(List<Fixture> fixtures, Set<Cell> reserved) {}

    record Fixture(Cell origin, List<WorldIntent> module, int y, int landing, String owner,
                   Set<Cell> clearance, boolean bench) implements Roadside.Group {
        @Override public ChunkPos chunk() { return ownerChunk(module,origin); }

        @Override public List<WorldIntent> fit(ToIntFunction<Cell> surface) {
            int actual=bench?landing:surface.applyAsInt(origin);
            if (actual==INVALID || Math.abs(actual-landing)>(bench?0:2)
                    || !heightFits(module,origin,actual,bench,surface)) return List.of();
            for (var c:clearance) if (surface.applyAsInt(c)!=actual) return List.of();
            return blocksAt(actual);
        }

        List<WorldIntent> blocksAt(int firstAir) {
            return module.stream().map(b -> new WorldIntent(b.pos().offset(origin.x(),firstAir,origin.z()),
                    b.state(),owner,b.priority(),b.onlyIfReplaceable())).toList();
        }
    }

    private final Map<Cell,RoadProfile.Tile> roads;
    private final ToIntFunction<Cell> surface;
    private final boolean singleChunk;
    private final Set<Cell> reserved = new HashSet<>();
    private final List<Fixture> fixtures = new ArrayList<>();
    private final List<Cell> lights = new ArrayList<>();
    private final List<Cell> benches = new ArrayList<>();

    private StreetFurniture(RoadNetwork.Result roads, ToIntFunction<Cell> surface, boolean singleChunk) {
        this.roads = roads.tiles();
        this.singleChunk = singleChunk;
        var heights = new HashMap<Cell,Integer>();
        this.surface = c -> this.roads.containsKey(c) ? INVALID : heights.computeIfAbsent(c,surface::applyAsInt);
    }

    /** surface supplies the first empty block of a supported, unobstructed off-road column. */
    public static Layout plan(VillageSkeleton.Plan village, RoadNetwork.Result roads, MaterialPalette palette,
                              long seed, ToIntFunction<Cell> surface) {
        var selection=select(village,roads,palette,seed,surface,false);
        return new Layout(selection.fixtures().stream().flatMap(f->f.blocksAt(f.y()).stream()).toList(),selection.reserved());
    }

    static Selection select(VillageSkeleton.Plan village, RoadNetwork.Result roads, MaterialPalette palette,
                            long seed, ToIntFunction<Cell> surface, boolean singleChunk) {
        return select(village,roads,palette,seed,surface,singleChunk,null);
    }

    static Selection select(VillageSkeleton.Plan village, RoadNetwork.Result roads, MaterialPalette palette,
                            long seed, ToIntFunction<Cell> surface, boolean singleChunk, GenerationRuntime runtime) {
        var planner = new StreetFurniture(roads,surface,singleChunk);
        var center = village.plots().stream().filter(p -> p.request().role()==VillageSkeleton.Role.CENTER).findFirst();
        if (center.isEmpty() || roads.tiles().isEmpty()) return new Selection(List.of(),Set.of());
        var source = center.orElseThrow();
        var modules = PublicRoom.streetModules(source.request().id(),source.site().plan(),palette,seed,runtime);
        var edges = planner.edges();
        var rank = new HashMap<Cell,Long>();
        var order = Comparator.comparingLong((Cell c) -> rank.computeIfAbsent(c,
                k -> SeedResolver.derive(seed,"street.site."+k.x()+"."+k.z())))
                .thenComparing(COLUMNS);
        planner.waymarks(village,modules.waymarks(),edges,order);
        planner.benches(modules.benches(),edges,order);
        planner.lamps(village,modules.waymarks(),edges,order);
        return new Selection(List.copyOf(planner.fixtures),Set.copyOf(planner.reserved));
    }

    private List<Edge> edges() {
        var out = new ArrayList<Edge>();
        for (var road : roads.keySet().stream().sorted(COLUMNS).toList()) {
            for (var side : Side.values()) {
                var bank = new Cell(road.x()+side.dx(),road.z()+side.dz());
                if (!roads.containsKey(bank)) out.add(new Edge(bank,road,Orientation.directionOf(side).getOpposite()));
            }
        }
        return out;
    }

    private void waymarks(VillageSkeleton.Plan village, List<PublicRoom.Waymark> modules, List<Edge> edges,
                          Comparator<Cell> order) {
        int[] degree = new int[village.nodes().size()];
        for (var street : village.streets()) { degree[street.a()]++; degree[street.b()]++; }
        var nodes = new ArrayList<Integer>();
        for (int i=0; i<degree.length; i++) {
            var role = village.nodes().get(i).role();
            if (role!=VillageSkeleton.Role.CENTER && (degree[i]>=3 || role==VillageSkeleton.Role.JUNCTION && degree[i]>=2))
                nodes.add(i);
        }
        nodes.sort(Comparator.<Integer>comparingInt(i -> -degree[i])
                .thenComparing(i -> column(village.nodes().get(i).point()),order));
        for (int i : nodes) {
            var junction = column(village.nodes().get(i).point());
            if (distanceTo(junction,lights)<16) continue;
            var nearby = edges.stream().filter(e -> distance(e.road(),junction)<=8)
                    .sorted(Comparator.comparingDouble((Edge e) -> distance(e.bank(),junction)).thenComparing(Edge::bank,order))
                    .toList();
            boolean placed = false;
            for (var edge : nearby) {
                if (distanceTo(edge.bank(),lights)<16) continue;
                var facing = modules.stream().filter(m -> m.inward()==edge.inward()).toList();
                for (var module : facing) {
                    int y = surface.applyAsInt(edge.bank());
                    var tile = roads.get(edge.road());
                    if (y==INVALID || Math.abs(y-landing(tile))>2 || !canPlace(module.beam(),edge.bank(),y,false)) continue;
                    place(module.beam(),edge.bank(),y,landing(tile),"street.waymark",Set.of(),false);
                    lights.add(edge.bank());
                    placed = true;
                    break;
                }
                if (placed) break;
            }
        }
    }

    private void lamps(VillageSkeleton.Plan village, List<PublicRoom.Waymark> modules, List<Edge> edges,
                       Comparator<Cell> order) {
        if (modules.isEmpty()) return;
        var module = modules.getFirst().post();
        var spots = new ArrayList<Spot>();
        for (var edge : edges) {
            var c = edge.bank();
            int y = surface.applyAsInt(c);
            int landing=landing(roads.get(edge.road()));
            if (y!=INVALID && Math.abs(y-landing)<=2 && canPlace(module,c,y,false))
                spots.add(new Spot(c,y,landing));
        }
        double streetLength = village.streets().stream().mapToDouble(VillageSkeleton.Edge::length).sum();
        int budget = Math.max(1,(int)Math.round(streetLength/20));
        var bySpacing = Comparator.<Spot>comparingDouble(spot -> distanceTo(spot.at(),lights)).reversed()
                .thenComparing(Spot::at,order);
        for (int n=0; n<budget; n++) {
            var next = spots.stream().filter(s -> distanceTo(s.at(),lights)>=16).min(bySpacing);
            if (next.isEmpty()) break;
            var spot = next.orElseThrow();
            place(module,spot.at(),spot.y(),spot.landing(),"street.lamp",Set.of(),false);
            lights.add(spot.at());
        }
    }

    private void benches(List<PublicRoom.Bench> modules, List<Edge> edges, Comparator<Cell> order) {
        var seats = modules.stream().map(bench -> new Seat(bench,
                Set.copyOf(bench.blocks().stream().map(b -> column(b.pos())).toList()))).toList();
        var ordered = edges.stream().sorted(Comparator.comparing(Edge::bank,order)).toList();
        int count = Math.clamp(roads.size()/250,1,3);
        for (var edge : ordered) {
            if (benches.size()>=count) break;
            var tile = roads.get(edge.road());
            if (tile.surface()!=RoadProfile.Surface.FULL) continue;
            int y = landing(tile);
            for (var seat : seats) {
                if (seat.module().inward()!=edge.inward()) continue;
                boolean placed = false;
                for (int setback=0; setback<=1 && !placed; setback++) for (var access : seat.module().access()) {
                    var stop = step(edge.road(),edge.inward().getOpposite(),setback);
                    var origin = new Cell(stop.x()-access.x(),stop.z()-access.z());
                    if (distanceTo(stop,benches)<12 || distanceTo(stop,lights)<4 || !fits(seat,origin,y)) continue;
                    var offRoad=new HashSet<Cell>();
                    for (var clearance : seat.module().clearance()) {
                        var c=add(origin,clearance);
                        reserved.add(c);
                        if (!roads.containsKey(c)) offRoad.add(c);
                    }
                    place(seat.module().blocks(),origin,y,y,"street.bench",Set.copyOf(offRoad),true);
                    benches.add(stop);
                    placed = true;
                    break;
                }
                if (placed) break;
            }
        }
    }

    private boolean fits(Seat seat, Cell origin, int y) {
        if (!canPlace(seat.module().blocks(),origin,y,true)) return false;
        var chunk=ownerChunk(seat.module().blocks(),origin);
        var walk = CellSet.builder();
        var ports = CellSet.builder();
        var access = CellSet.builder();
        for (var p : seat.module().clearance()) {
            var c = add(origin,p);
            if (reserved.contains(c) || !flat(c,y) || (singleChunk && !roads.containsKey(c)
                    && !chunk.equals(Roadside.chunk(c)))) return false;
            if (seat.body().contains(p)) continue;
            var column = new RectInt(c.x(),c.x()+1,c.z(),c.z()+1);
            walk.add(column);
            if (roads.containsKey(c)) ports.add(column);
            if (seat.module().access().contains(p.x(),p.z())) access.add(column);
        }
        var operating = access.build();
        var entries = ports.build();
        if (operating.size()!=seat.module().access().size()) return false;
        for (var component : walk.build().components4()) {
            if (!component.intersection(operating).isEmpty() && component.intersection(entries).isEmpty()) return false;
        }
        return true;
    }

    private boolean flat(Cell c, int y) {
        var tile = roads.get(c);
        return tile==null ? surface.applyAsInt(c)==y : tile.surface()==RoadProfile.Surface.FULL && landing(tile)==y;
    }

    private boolean canPlace(List<WorldIntent> module, Cell origin, int y, boolean flat) {
        var chunk=ownerChunk(module,origin);
        if (singleChunk && !flat && !chunk.equals(Roadside.chunk(origin))) return false;
        for (var block : module) {
            var c = add(origin,column(block.pos()));
            if (reserved.contains(c) || (singleChunk && !chunk.equals(Roadside.chunk(c)))) return false;
        }
        return heightFits(module,origin,y,flat,surface);
    }

    private static boolean heightFits(List<WorldIntent> module, Cell origin, int y, boolean flat, ToIntFunction<Cell> surface) {
        for (var block : module) {
            var c = add(origin,column(block.pos()));
            int ground = surface.applyAsInt(c);
            if (ground==INVALID || (flat && ground!=y)) return false;
            int dy = y+block.pos().y()-ground;
            if (dy<0 || dy>=5 || block.pos().y()==0 && dy!=0) return false;
        }
        return true;
    }

    private void place(List<WorldIntent> module, Cell origin, int y, int landing, String owner,
                       Set<Cell> clearance, boolean bench) {
        fixtures.add(new Fixture(origin,module,y,landing,owner,clearance,bench));
        for (var b : module) reserved.add(add(origin,column(b.pos())));
    }

    private static int landing(RoadProfile.Tile tile) { return tile.blockY()+1; }
    private static ChunkPos ownerChunk(List<WorldIntent> module,Cell origin) {
        return Roadside.chunk(add(origin,column(module.getFirst().pos())));
    }
    private static Cell column(GridPos p) { return new Cell(p.x(),p.z()); }
    private static Cell add(Cell a, Cell b) { return new Cell(a.x()+b.x(),a.z()+b.z()); }
    private static Cell step(Cell a, Direction d, int n) { return new Cell(a.x()+n*d.getStepX(),a.z()+n*d.getStepZ()); }
    private static double distance(Cell a, Cell b) { return Math.hypot(a.x()-b.x(),a.z()-b.z()); }
    private static double distanceTo(Cell at, List<Cell> others) {
        return others.stream().mapToDouble(c -> distance(at,c)).min().orElse(Double.POSITIVE_INFINITY);
    }
}
