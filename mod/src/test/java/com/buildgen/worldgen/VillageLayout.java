package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import java.util.*;
import java.util.function.BiFunction;
import net.minecraft.core.Direction;

/** 三维落块回归的逐栋寻路对照夹具。 */
public final class VillageLayout {
    public record Layout(GridPos center, List<Direction> arms, VillageGradePlan plan, List<BuildingSite> sites,
                         List<List<GridPos>> lanes, RectInt bounds, int nodes, List<List<GridPos>> links,
                         Set<GridPos> squareWalk, int expanded) {
        public Layout {
            arms = List.copyOf(arms);
            sites = List.copyOf(sites);
            lanes = lanes.stream().map(List::copyOf).toList();
            links = links.stream().map(List::copyOf).toList();
            squareWalk = Set.copyOf(squareWalk);
        }
        public List<List<GridPos>> streets() { return lanes.subList(0,lanes.size()-sites.size()+nodes); }
        public List<List<GridPos>> branches() { return lanes.subList(streets().size(),lanes.size()); }
    }

    static final List<Direction> DIRECTIONS = List.of(Direction.EAST,Direction.SOUTH,Direction.WEST,Direction.NORTH);
    private record Candidate(BuildingSite shape, RectInt box, int dx,int dz,GridPos exit,int run,long cost) {}
    private record Corridor(int x,int z,Direction facing) {}
    private final PredictionGrid grid;
    private final GridPos center;
    private final RectInt support;
    private final BiFunction<String,Direction,BuildingSite> factory;
    private final List<BuildingSite> sites = new ArrayList<>();
    private final List<List<GridPos>> lanes = new ArrayList<>(), links = new ArrayList<>();
    private final List<RectInt> plots = new ArrayList<>();
    private final List<Direction> arms = new ArrayList<>();
    private final Set<GridPos> walk = new HashSet<>();
    private final VillageRoads roads;
    private int nodes;

    private VillageLayout(PredictionGrid grid, TerrainSurvey.Sample anchor, BiFunction<String,Direction,BuildingSite> factory) {
        this.grid = grid;
        this.factory = factory;
        center = new GridPos(anchor.x(),anchor.floorY(),anchor.z());
        var points = grid.columns().values();
        support = new RectInt(points.stream().mapToInt(TerrainSurvey.Sample::x).min().orElseThrow(),
                points.stream().mapToInt(TerrainSurvey.Sample::x).max().orElseThrow()+1,
                points.stream().mapToInt(TerrainSurvey.Sample::z).min().orElseThrow(),
                points.stream().mapToInt(TerrainSurvey.Sample::z).max().orElseThrow()+1);
        roads = new VillageRoads(grid,support);
    }

    public static Optional<Layout> plan(VillagePredictor.Result survey,List<String> ids,
                                        BiFunction<String,Direction,BuildingSite> factory) {
        return plan(survey,ids,factory,ignored -> {});
    }

    record Failure(String id,String stage,int candidates,int exits,int tried,int limited,int expanded) {}

    static Optional<Layout> plan(VillagePredictor.Result survey,List<String> ids,
                                 BiFunction<String,Direction,BuildingSite> factory,java.util.function.Consumer<Failure> report) {
        if (Collections.frequency(ids,"meeting_point")!=1) throw new IllegalArgumentException("Expected one meeting point");
        if (survey.status()!=VillagePredictor.Status.SELECTED) return Optional.empty();
        var planner = new VillageLayout(survey.grid().orElseThrow(),survey.site().orElseThrow().center(),factory);
        if (!planner.square()) {
            report.accept(new Failure("meeting_point","square",0,0,0,0,0));
            return Optional.empty();
        }
        var ordered = order(ids);
        for (var id : ordered.subList(1,ordered.size())) if (!planner.add(id,report)) return Optional.empty();
        return Optional.of(planner.assemble());
    }

    static List<String> order(List<String> ids) {
        return ids.stream().sorted(Comparator.comparingInt(id -> id.equals("meeting_point") ? 0 : node(id) ? 1 : 2)).toList();
    }

    private static boolean node(String id) { return id.equals("garden") || id.equals("fountain"); }
    private static CellSet occupied(BuildingSite site) {
        return site.projection().union(site.approach()).union(site.landing());
    }
    static GridPos move(GridPos p,Direction d,int steps) {
        return p.offset(d.getStepX()*steps,0,d.getStepZ()*steps);
    }
    private static GridPos exit(BuildingSite site) {
        var cells = new ArrayList<CellSet.Cell>();
        site.approach().difference(site.landing()).forEach(cells::add);
        var c = cells.get(cells.size()/2);
        return new GridPos(c.x(),site.groundY(),c.z());
    }
    private static int distance(GridPos p,Direction d,RectInt box) {
        return switch (d) {
            case EAST -> box.x1()-p.x(); case WEST -> p.x()-box.x0()+1;
            case SOUTH -> box.z1()-p.z(); case NORTH -> p.z()-box.z0()+1;
            default -> throw new IllegalArgumentException("Vertical street");
        };
    }

    private boolean square() {
        var shape = factory.apply("meeting_point",Direction.NORTH);
        if (!shape.obstructions().isEmpty()) return false;
        var r = occupied(shape).bounds().orElseThrow();
        var site = shape.translate(center.x()-r.x0()-r.width()/2,center.y()-shape.groundY(),center.z()-r.z0()-r.height()/2);
        var box = occupied(site).bounds().orElseThrow();
        for (var c : site.foundation()) if (!roads.land(c.x(),c.z())) return false;
        var entry = exit(site);
        var blocked = new HashSet<GridPos>();
        for (var b : site.blocks()) {
            int dy = b.pos().y()-center.y();
            if ((dy==0 || dy==1) && !b.state().equals(BlockSpec.AIR) || dy==-1 && b.state().equals(BlockSpec.AIR))
                blocked.add(new GridPos(b.pos().x(),center.y(),b.pos().z()));
        }
        // 只借用由入口可达的无阻挡列，保留模板地面和空隙中的草地，绝不铺外接矩形。
        var parent = new HashMap<GridPos,GridPos>();
        var queue = new ArrayDeque<GridPos>();
        queue.add(entry); parent.put(entry,entry);
        while (!queue.isEmpty()) {
            var p = queue.remove();
            for (var d : DIRECTIONS) {
                var q = move(p,d,1);
                if (box.contains(q.x(),q.z()) && !blocked.contains(q) && !parent.containsKey(q) && roads.land(q.x(),q.z())) {
                    parent.put(q,p); queue.add(q);
                }
            }
        }
        var link = new ArrayList<GridPos>();
        for (var d : DIRECTIONS) {
            var start = d==site.outward() ? entry : center;
            var edge = move(start,d,distance(start,d,box)-1);
            if (!parent.containsKey(edge)) continue;
            var arm = new ArrayList<List<GridPos>>();
            for (int off=-1; off<=1; off++) {
                var row = new ArrayList<GridPos>();
                for (int j=1; j<=6; j++) {
                    var p = move(move(edge,d,j),d.getClockWise(),off);
                    if (!roads.land(p.x(),p.z())) break;
                    row.add(p);
                }
                if (row.size()==6) arm.add(row);
            }
            if (arm.size()!=3) continue;
            for (var p=edge; !p.equals(entry); p=parent.get(p)) walk.add(p);
            if (d==site.outward()) {
                for (int i=0; i<=distance(entry,d,box); i++) link.add(move(entry,d,i));
            }
            arms.add(d); lanes.addAll(arm);
        }
        if (link.size()<2) return false;
        walk.removeAll(link);
        sites.add(site); plots.add(box); links.add(link); nodes=1;
        roads.publish(lanes); roads.publish(List.of(link));
        roads.reserve(box.expand(2));
        return true;
    }

    private boolean add(String id,java.util.function.Consumer<Failure> report) {
        boolean node = node(id);
        var candidates = new ArrayList<Candidate>();
        // 候选网格只查插值；按建筑投影中心布点，入口不要求落在任何街道轴线上。
        for (var facing : DIRECTIONS) {
            var shape = factory.apply(id,facing);
            if (!shape.obstructions().isEmpty()) continue;
            var rect = occupied(shape).bounds().orElseThrow().expand(node ? 2 : 0);
            var door = exit(shape);
            int run = distance(door,shape.outward(),rect)+(node ? -1 : 2);
            for (int z=support.z0()+rect.height()/2; z<support.z1(); z+=8) {
                for (int x=support.x0()+rect.width()/2; x<support.x1(); x+=8) {
                    int dx=x-rect.x0()-rect.width()/2, dz=z-rect.z0()-rect.height()/2;
                    var box=rect.translate(dx,dz);
                    if (box.x1()>support.x1() || box.z1()>support.z1() || !roads.clear(box.expand(2))) continue;
                    int[] levels=new int[shape.foundation().size()];
                    int n=0;
                    for (var c : shape.foundation()) {
                        int xx=c.x()+dx, zz=c.z()+dz;
                        if (!roads.land(xx,zz)) break;
                        levels[n++]=roads.height(xx,zz);
                    }
                    if (n!=levels.length) continue;
                    Arrays.sort(levels);
                    int y=levels[n/2];
                    var start=new GridPos(door.x()+dx,y,door.z()+dz);
                    var end=move(start,shape.outward(),run);
                    long cost=0;
                    for (int h : levels) cost+=Math.abs(h-y);
                    cost=cost*12/n+Math.abs(center.x()-x)+Math.abs(center.z()-z)+2L*roads.approachCost(end,shape.outward());
                    candidates.add(new Candidate(shape,box,dx,dz,start,run,cost));
                }
            }
        }
        candidates.sort(Comparator.comparingLong(Candidate::cost));
        // 相邻平移的同向出口常被同一障碍封死，先让不同走廊各有一次机会。
        var corridors = new HashSet<Corridor>();
        var deferred = new ArrayList<Candidate>();
        var distinct = new ArrayList<Candidate>();
        for (var candidate : candidates) {
            var d=candidate.shape.outward();
            var tip=move(candidate.exit,d,candidate.run);
            if (!roads.canStart(tip,d,candidate.box)) { deferred.add(candidate); continue; }
            var corridor=new Corridor(Math.floorDiv(tip.x(),16),Math.floorDiv(tip.z(),16),d);
            (corridors.add(corridor) ? distinct : deferred).add(candidate);
        }
        // 以入口前方而非房屋中心估计绕行距离，已占地块另一侧的街道不能按直线距离计费。
        distinct.sort(Comparator.comparingLong(c -> c.cost+2L*roads.distanceToNetwork(move(c.exit,c.shape.outward(),c.run+2))));
        distinct.addAll(deferred);
        int tried=0, exits=0, before=roads.expanded, limits=roads.limited;
        for (var c : distinct) {
            var route = new ArrayList<GridPos>();
            var d=c.shape.outward();
            var footprint = occupied(c.shape);
            for (int i=0; i<=c.run; i++) {
                var p=move(c.exit,d,i);
                if (i>0 && footprint.contains(p.x()-c.dx,p.z()-c.dz)) break;
                if (!roads.free(p)) {
                    if (!node && i>=2) route.add(p);
                    break;
                }
                route.add(p);
            }
            if (!node && route.size()>=3 && roads.direct(route)) {
                sites.add(c.shape.translate(c.dx,c.exit.y()-c.shape.groundY(),c.dz));
                plots.add(c.box); links.add(route);
                roads.reserve(c.box); roads.protect(route);
                return true;
            }
            if (route.size()!=c.run+1 || !roads.free(route.getLast())) continue;
            exits++;
            if (!roads.canStart(route.getLast(),d,c.box)) continue;
            var edges = node ? perimeter(c.box,c.exit.y()) : List.<List<GridPos>>of();
            if (edges.stream().flatMap(List::stream).anyMatch(p -> !roads.free(p))) continue;
            if (tried==8) break;
            tried++;
            var path=roads.connect(route,d,c.box,node);
            if (path.isEmpty()) continue;
            var site=c.shape.translate(c.dx,c.exit.y()-c.shape.groundY(),c.dz);
            sites.add(site); plots.add(c.box); links.add(route);
            roads.reserve(c.box);
            lanes.addAll(path); roads.publish(path);
            if (node) {
                nodes++; lanes.addAll(edges); roads.publish(edges); roads.publish(List.of(route));
            } else roads.protect(route);
            return true;
        }
        report.accept(new Failure(id,candidates.isEmpty()?"land":exits==0?"exit":tried==0?"width":"route",
                candidates.size(),exits,tried,roads.limited-limits,roads.expanded-before));
        return false;
    }

    private static List<List<GridPos>> perimeter(RectInt box,int y) {
        var edges = new ArrayList<List<GridPos>>();
        for (int x : new int[]{box.x0(),box.x1()-1}) {
            var line = new ArrayList<GridPos>();
            for (int z=box.z0(); z<box.z1(); z++) line.add(new GridPos(x,y,z));
            edges.add(line);
        }
        for (int z : new int[]{box.z0(),box.z1()-1}) {
            var line = new ArrayList<GridPos>();
            for (int x=box.x0(); x<box.x1(); x++) line.add(new GridPos(x,y,z));
            edges.add(line);
        }
        return edges;
    }

    private Layout assemble() {
        var builder = new VillageGradePlan.Builder();
        for (var site : sites) builder.building(site);
        builder.squareWalk(sites.getFirst(),walk);
        for (var lane : lanes) builder.road(lane);
        for (int i=0; i<nodes; i++) builder.nodeLink(sites.get(i),links.get(i));
        for (int i=nodes; i<sites.size(); i++) builder.branch(sites.get(i),links.get(i),links.get(i).getLast());
        lanes.addAll(links);
        var bounds=CellSet.builder();
        for (var box : plots) bounds.add(box);
        for (var lane : lanes) for (var p : lane) bounds.add(new RectInt(p.x(),p.x()+1,p.z(),p.z()+1));
        return new Layout(center,arms,builder.build(),sites,lanes,bounds.build().bounds().orElseThrow(),nodes,links,walk,roads.expanded);
    }
}
