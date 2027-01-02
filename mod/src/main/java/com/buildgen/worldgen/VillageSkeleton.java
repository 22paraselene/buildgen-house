package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import com.buildgen.geom.CellSet;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

/** 二维草案。标高为行走首格；连线是中心线，不是已验收的方块施工清单。 */
public final class VillageSkeleton {
    static final String UNBUILDABLE_STREETS="unbuildable streets";
    public enum Role { CENTER, LANDMARK, PUBLIC, JUNCTION, HOUSE }
    public record Request(String id,Role role,boolean required,boolean highland,int flatFallbackAfter,int slot) {
        public Request(String id,Role role) { this(id,role,true,false,-1); }
        public Request(String id,Role role,boolean required,boolean highland,int flatFallbackAfter) {
            this(id,role,required,highland,flatFallbackAfter,-1);
        }

        public Request {
            if (id.isBlank() || role==null || role==Role.JUNCTION || slot< -1) throw new IllegalArgumentException("Invalid plot");
        }

        boolean drivesStreetGrowth() { return required || role!=Role.PUBLIC; }

        @Override public String toString() {
            // The legacy string is part of the revision-7 save fingerprint.
            return "Request[id="+id+", role="+role+", required="+required+", highland="+highland
                    +", flatFallbackAfter="+flatFallbackAfter+(slot<0?"]":", slot="+slot+"]");
        }
    }
    public record Node(String id,Role role,GridPos point) {}
    public record Plot(Request request,BuildingSite site,RectInt bounds,GridPos exit,GridPos access) {}
    public record Edge(int a,int b,List<GridPos> path,double length,double cost) {
        public Edge { path=List.copyOf(path); }
    }
    public record Plan(List<Node> nodes,List<Edge> streets,List<Plot> plots,List<String> missing,int removed,int rerouted) {
        public Plan {
            nodes=List.copyOf(nodes); streets=List.copyOf(streets); plots=List.copyOf(plots); missing=List.copyOf(missing);
        }
        public boolean complete() { return missing.isEmpty(); }
        Optional<Plot> centerPlot() { return plots.stream().filter(p -> p.request.role==Role.CENTER).findFirst(); }
        GridPos roadPoint(Node node) {
            return node.role==Role.CENTER?centerPlot().map(Plot::access).orElse(node.point):node.point;
        }
    }
    private record Choice(Request request,BuildingSite shape,RectInt box,int dx,int dz,GridPos exit,GridPos point,double score) {}
    private record SizedRequest(Request request,int columns) {}
    record Experiment(boolean relaxedSlope,boolean optionalRepeatedHouses,int houseGradeRange) {
        static final Experiment BASELINE=new Experiment(false,false,0);
        Experiment {
            if (houseGradeRange<0 || houseGradeRange>2) throw new IllegalArgumentException("House grade range");
        }
    }
    private static final List<Direction> SIDES=List.of(Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST);
    private final PredictionGrid grid;
    private final RectInt area;
    interface LegacyFrontage extends BiFunction<Request,Direction,BuildingSite>{}
    interface PlacementFactory extends BiFunction<Request,Direction,BuildingSite>{
        default boolean legacy(){return false;}
        default List<RectInt> exclusions(){return List.of();}
        void begin(Request request,int ordinal);
    }
    private void beginPlacement(Request request){
        if(factory instanceof PlacementFactory numbered)numbered.begin(request,plots.size()+1);
    }
    private final BiFunction<Request,Direction,BuildingSite> factory;
    private boolean courtFront(Request r){
        return r.role==Role.PUBLIC && !(factory instanceof LegacyFrontage)
                && !(factory instanceof PlacementFactory f && f.legacy());
    }
    private final List<Node> nodes=new ArrayList<>();
    private final List<Plot> plots=new ArrayList<>();
    private final List<Edge> streets=new ArrayList<>();
    private final List<String> missing=new ArrayList<>();
    private final List<RectInt> excluded=new ArrayList<>();
    private final List<RectInt> excludedRoad=new ArrayList<>();
    private final Map<BuildingSite,CellSet> publicColumns=new IdentityHashMap<>();
    private static final GridPos NO_LAND=new GridPos(0,0,0);
    private GridPos[] landCache;
    private final GridPos center;
    private int high,removed,rerouted;
    private boolean extending;
    private final Experiment experiment;
    private final boolean growing;
    private Predicate<ChunkPos> ownsChunk;
    private byte[] ownershipCache;

    private VillageSkeleton(VillagePredictor.Result survey,BiFunction<Request,Direction,BuildingSite> factory,Experiment experiment) {
        this(survey,factory,experiment,null);
    }

    private VillageSkeleton(VillagePredictor.Result survey,BiFunction<Request,Direction,BuildingSite> factory,
                            Experiment experiment,RectInt growthArea) {
        grid=survey.grid().orElseThrow();
        this.factory=factory;
        this.experiment=experiment;
        growing=growthArea!=null;
        var anchor=survey.site().orElseThrow().center();
        center=new GridPos(anchor.x(),anchor.floorY(),anchor.z());
        high=center.y();
        var xs=grid.columns().values().stream().mapToInt(TerrainSurvey.Sample::x).summaryStatistics();
        var zs=grid.columns().values().stream().mapToInt(TerrainSurvey.Sample::z).summaryStatistics();
        area=growing?growthArea:new RectInt(xs.getMin(),xs.getMax()+1,zs.getMin(),zs.getMax()+1);
        if(factory instanceof PlacementFactory numbered)for(var box:numbered.exclusions())if(box.expand(2).intersects(area)){
            excluded.add(box.expand(2));excludedRoad.add(box.expand(1));
        }
        int half=PredictionGrid.STEP/2;
        for (var s : grid.columns().values()) if (!s.dryCandidate() || s.biome().map(VillagePredictor::waterBiome).orElse(false)) {
            // 最近支点在等距时取较小坐标。矩形相交能检出固定间距抽查漏掉的切角。
            var rect=new RectInt(s.x()-half+1,s.x()+half+1,s.z()-half+1,s.z()+half+1);
            excluded.add(rect);
            if (growing) excludedRoad.add(rect.expand(1));
        }
    }

    public static Optional<Plan> plan(VillagePredictor.Result survey,List<Request> requests,
                                      BiFunction<String,Direction,BuildingSite> factory) {
        return plan(survey,requests,factory,Experiment.BASELINE);
    }

    static Optional<Plan> plan(VillagePredictor.Result survey,List<Request> requests,
                               BiFunction<String,Direction,BuildingSite> factory,Experiment experiment) {
        return planRequests(survey,requests,byId(factory),experiment);
    }

    private static BiFunction<Request,Direction,BuildingSite> byId(BiFunction<String,Direction,BuildingSite> factory) {
        return (request,direction)->factory.apply(request.id,direction);
    }

    static Optional<Plan> planRequests(VillagePredictor.Result survey,List<Request> requests,
                                       BiFunction<Request,Direction,BuildingSite> factory,Experiment experiment) {
        if (requests.stream().filter(r -> r.role==Role.CENTER).count()!=1) throw new IllegalArgumentException("One center required");
        if (survey.status()!=VillagePredictor.Status.SELECTED) return Optional.empty();
        var planner=new VillageSkeleton(survey,factory,experiment);
        return Optional.of(planner.build(requests));
    }

    static Optional<Plan> grow(VillagePredictor.Result survey,List<Request> requests,
                                BiFunction<String,Direction,BuildingSite> factory) {
        return growRequests(survey,requests,byId(factory));
    }

    static Optional<Plan> growRequests(VillagePredictor.Result survey,List<Request> requests,
                                       BiFunction<Request,Direction,BuildingSite> factory) {
        return growRequests(survey,requests,factory,-1,null);
    }

    static Optional<Plan> growCore(VillagePredictor.Result survey,List<Request> requests,
                                    BiFunction<String,Direction,BuildingSite> factory,int demand) {
        return growCore(survey,requests,factory,demand,null);
    }

    static Optional<Plan> growCore(VillagePredictor.Result survey,List<Request> requests,
                                    BiFunction<String,Direction,BuildingSite> factory,int demand,
                                    Predicate<ChunkPos> ownsChunk) {
        return growCoreRequests(survey,requests,byId(factory),demand,ownsChunk);
    }

    static Optional<Plan> growCoreRequests(VillagePredictor.Result survey,List<Request> requests,
                                           BiFunction<Request,Direction,BuildingSite> factory,int demand,
                                           Predicate<ChunkPos> ownsChunk) {
        if (demand<0) throw new IllegalArgumentException("Invalid street demand");
        return growRequests(survey,requests,factory,demand,ownsChunk);
    }

    private static Optional<Plan> growRequests(VillagePredictor.Result survey,List<Request> requests,
                                        BiFunction<Request,Direction,BuildingSite> factory,int demand,
                                        Predicate<ChunkPos> ownsChunk) {
        if (requests.stream().filter(r -> r.role==Role.CENTER).count()!=1) throw new IllegalArgumentException("One center required");
        if (survey.status()!=VillagePredictor.Status.SELECTED) return Optional.empty();
        var anchor=survey.site().orElseThrow().center();
        var chunk=new ChunkPos(Math.floorDiv(anchor.x(),16),Math.floorDiv(anchor.z(),16));
        var safe=survey.grid().orElseThrow().growArea();
        // 即使网格提供了更远的插值支点，规划仍须给密度过渡留出施工边界。
        return safe.intersection(PlainsPlanner.buildableArea(chunk)).filter(b -> b.contains(anchor.x(),anchor.z()))
                .map(b -> {
                    var planner=new VillageSkeleton(survey,factory,Experiment.BASELINE,b);
                    planner.ownsChunk=ownsChunk;
                    return demand<0?planner.build(requests):planner.buildCore(requests,demand);
                });
    }

    private Plan buildCore(List<Request> requests,int demand) {
        extending=true;
        var root=requests.stream().filter(r -> r.role==Role.CENTER).findFirst().orElseThrow();
        beginPlacement(root);
        var centerChoices=choices(root);
        if (centerChoices.isEmpty()) {
            missing.add(root.id);
            return snapshot();
        }
        var choice=centerChoices.getFirst();
        accept(choice,choice.point);
        nodes.add(new Node(root.id,Role.CENTER,center));
        var districts=new Districts(null);
        districts.addStreets(Math.max(1,demand));
        districts.place(requests.stream().filter(r -> r.role!=Role.CENTER).toList(),true,Placement.ORDINARY,factory);
        districts.finish();
        if (missing.isEmpty() && streets.isEmpty()) missing.add(UNBUILDABLE_STREETS);
        return snapshot();
    }

    static Optional<Plan> extend(VillagePredictor.Result survey,Plan base,List<Request> additions,
                                  BiFunction<String,Direction,BuildingSite> factory,boolean flat) {
        return extend(survey,base,additions,factory,factory,flat,null);
    }

    static Optional<Plan> extend(VillagePredictor.Result survey,Plan base,List<Request> additions,
                                   BiFunction<String,Direction,BuildingSite> projected,
                                   BiFunction<String,Direction,BuildingSite> actual,boolean flat,
                                   Predicate<ChunkPos> ownsChunk) {
        return extendRequests(survey,base,additions,byId(projected),byId(actual),flat,ownsChunk);
    }

    /** An optional order's shape factory may return null for an unbuildable candidate direction. */
    static Optional<Plan> extendRequests(VillagePredictor.Result survey,Plan base,List<Request> additions,
                                        BiFunction<Request,Direction,BuildingSite> projected,
                                        BiFunction<Request,Direction,BuildingSite> actual,boolean flat,
                                        Predicate<ChunkPos> ownsChunk) {
        if (survey.status()!=VillagePredictor.Status.SELECTED || !base.complete() || base.plots.isEmpty())
            return Optional.empty();
        if (additions.stream().anyMatch(r -> r.required || r.role==Role.CENTER))
            throw new IllegalArgumentException("Only optional non-center plots can extend a village");
        var anchor=survey.site().orElseThrow().center();
        var limit=PlainsPlanner.buildableArea(new ChunkPos(anchor.x()>>4,anchor.z()>>4));
        var grid=survey.grid().orElseThrow();
        var modes=flat?List.of(Placement.FLAT):List.of(Placement.HIGHLAND,Placement.ORDINARY,Placement.HIGHLAND);
        var remaining=new ArrayList<>(additions);
        boolean ordinaryStreetsAdded=false;
        for (int i=0;i<modes.size();i++) {
            var mode=modes.get(i);
            if (i==2 && !ordinaryStreetsAdded) break;
            var requests=remaining.stream().filter(r -> r.highland==(mode!=Placement.ORDINARY)).toList();
            if (requests.isEmpty()) continue;
            var window=(mode==Placement.HIGHLAND?grid.highlandArea():grid.growArea()).intersection(limit);
            if (window.isEmpty() || !window.get().contains(anchor.x(),anchor.z())) continue;
            // 干地插值不会超出参与支点的最高值；更窄的高地仍交给实际地基判据。
            if (mode==Placement.HIGHLAND && grid.columns().values().stream().noneMatch(s -> s.dryCandidate()
                    && s.floorY()-anchor.floorY()>=PredictionGrid.HIGHLAND_RISE)) continue;
            var planner=new VillageSkeleton(survey,mode==Placement.ORDINARY?projected:actual,Experiment.BASELINE,window.get());
            planner.extending=true;
            planner.ownsChunk=ownsChunk;
            planner.nodes.addAll(base.nodes);
            planner.streets.addAll(base.streets);
            planner.plots.addAll(base.plots);
            planner.removed=base.removed;
            planner.rerouted=base.rerouted;
            var roads=planner.compileRoads();
            if (!roads.issues().isEmpty()) return Optional.empty();
            if (mode==Placement.ORDINARY || mode==Placement.FLAT) {
                var districts=planner.new Districts(roads);
                districts.addStreets((int)requests.stream().filter(Request::drivesStreetGrowth).count());
                districts.place(requests,false,mode,actual);
                districts.finish();
            } else {
                var growth=planner.new Growth();
                growth.refresh(roads);
                growth.placeHighland(requests);
            }
            planner.plots.subList(base.plots.size(),planner.plots.size()).forEach(p -> remaining.remove(p.request));
            if (mode==Placement.ORDINARY) ordinaryStreetsAdded=!planner.streets.equals(base.streets);
            base=planner.snapshot();
        }
        return Optional.of(base);
    }

    private Plan build(List<Request> requests) {
        var ordered=requests.stream().sorted(Comparator.comparing(Request::role)).toList();
        for (var r : ordered) {
            if (r.role==Role.HOUSE) continue;
            if (nodes.isEmpty() && r.role!=Role.CENTER) { missing.add(r.id); continue; }
            beginPlacement(r);
            var candidates=choices(r);
            boolean placed=false;
            for (var c : candidates) {
                if (r.role!=Role.CENTER && !reachableWith(c)) continue;
                accept(c,c.point);
                nodes.add(new Node(r.id,r.role,r.role==Role.CENTER?center:c.point));
                if (r.role==Role.CENTER) junctions();
                if (r.role==Role.LANDMARK) high=c.point.y();
                placed=true;
                break;
            }
            if (!placed) missing.add(r.id);
        }
        if (!nodes.isEmpty()) {
            connect();
        }
        var houses=largestFirst(ordered.stream().filter(r -> r.role==Role.HOUSE).toList());
        if (growing) {
            new Growth().place(houses);
            if (plots.size()==1 && missing.isEmpty()) keepCenterExit();
            else prune();
            if (missing.isEmpty() && !compileRoads().issues().isEmpty()) missing.add(UNBUILDABLE_STREETS);
            return snapshot();
        }
        boolean hasSmallHouse=false;
        for (var r : houses) {
            beginPlacement(r);
            if (!streets.isEmpty() && house(r)) {
                if (r.id.equals("small_house")) hasSmallHouse=true;
            } else if (!experiment.optionalRepeatedHouses || !r.id.equals("small_house")) missing.add(r.id);
        }
        if (experiment.optionalRepeatedHouses && !hasSmallHouse && houses.stream().anyMatch(r -> r.id.equals("small_house")))
            missing.add("small_house");
        prune();
        return snapshot();
    }

    private Plan snapshot() {
        return new Plan(nodes,streets,plots,missing,removed,rerouted);
    }

    // 新地块不能封住先选地标的唯一上山走廊。只检查节点，不展开道路方块。
    private boolean reachableWith(Choice c) {
        var reached=new HashSet<Integer>();
        for (int i=1;i<nodes.size();i++) if (nodes.get(i).role==Role.JUNCTION &&
                route(centerService(),nodes.get(i).point,c.box)!=null) reached.add(i);
        boolean changed;
        do {
            changed=false;
            for (int i=1;i<nodes.size();i++) if (!reached.contains(i)) {
                var p=nodes.get(i).point;
                if (reached.stream().anyMatch(j -> route(p,nodes.get(j).point,c.box)!=null)) {
                    reached.add(i); changed=true;
                }
            }
        } while (changed);
        return reached.size()==nodes.size()-1 && reached.stream().anyMatch(i -> route(c.point,nodes.get(i).point,c.box)!=null);
    }

    private void accept(Choice c,GridPos access) {
        var site=c.shape.translate(c.dx,c.exit.y()-c.shape.groundY(),c.dz);
        plots.add(new Plot(c.request,site,c.box,c.exit,access));
    }

    private GridPos centerService() { return plots.getFirst().access; }

    private CellSet publicColumns(BuildingSite site) {
        return publicColumns.computeIfAbsent(site,RoadRaster::authoredColumns);
    }

    private GridPos land(int x,int z) {
        if (!area.contains(x,z) || !grid.supports(x,z)) return null;
        if (!extending) return estimateLand(x,z);
        // 每个增量骨架的预测网格和窗口固定；已查询的非陆地也可复用。
        if (landCache==null) landCache=new GridPos[area.area()];
        int index=(z-area.z0())*area.width()+x-area.x0();
        var point=landCache[index];
        if (point==null) {
            point=estimateLand(x,z);
            landCache[index]=point==null?NO_LAND:point;
        }
        return point==NO_LAND?null:point;
    }

    private GridPos estimateLand(int x,int z) {
        var h=grid.at(x,z);
        return grid.land(x,z,h) ? new GridPos(x,h.groundY(),z) : null;
    }

    private static double length(GridPos a,GridPos b) { return Math.hypot(a.x()-b.x(),a.z()-b.z()); }
    private static GridPos move(GridPos p,Direction d,int distance) {
        return p.offset(distance*d.getStepX(),0,distance*d.getStepZ());
    }

    // 对向采样的二阶差分消除线性坡度。缺失方向不视为低地，避免海岸虚增突出度。
    record Relief(double prominence,double roughness) {}
    private Relief relief(GridPos p,int radius) {
        double sum=0,rough=0;
        int pairs=0;
        for (var d : List.of(Direction.NORTH,Direction.EAST)) {
            var a=move(p,d,radius); var b=move(p,d,-radius);
            var u=land(a.x(),a.z()); var v=land(b.x(),b.z());
            if (u==null || v==null) continue;
            double residual=p.y()-(u.y()+v.y())*.5;
            sum+=residual; rough+=Math.abs(residual); pairs++;
        }
        return pairs==0 ? new Relief(0,0) : new Relief(sum/pairs,rough/pairs);
    }

    private List<Choice> choices(Request r) {
        return choices(r,Placement.LEGACY);
    }

    private enum Placement { LEGACY, ORDINARY, HIGHLAND, FLAT }

    private List<Request> largestFirst(List<Request> requests) {
        // Exact area depends on the next accepted ordinal. Rank by the blueprint before drawing any layout.
        if(factory instanceof PlacementFactory)return requests.stream().sorted(Comparator.comparingInt((Request r)->
                com.buildgen.plan.BuildingBlueprintRegistry.configFor(r.id()).requiredRooms().stream()
                        .mapToInt(com.buildgen.config.BuildingConfig.RoomCount::count).sum()).reversed()).toList();
        return requests.stream().map(request -> {
            for(var facing:SIDES){
                var site=factory.apply(request,facing);
                if(site!=null)return new SizedRequest(request,site.projection().size());
            }
            return new SizedRequest(request,-1);
        }).sorted(Comparator.comparingInt(SizedRequest::columns).reversed()).map(SizedRequest::request).toList();
    }

    private List<Choice> choices(Request r,Placement mode) {
        var result=new ArrayList<Choice>();
        boolean square=r.role==Role.CENTER;
        boolean special=mode==Placement.HIGHLAND || mode==Placement.FLAT;
        for (var facing : SIDES) {
            var shape=factory.apply(r,facing);
            if (shape==null || !shape.obstructions().isEmpty()) continue;
            var footprint=shape.projection().union(shape.landing()).union(shape.approach());
            if (special) footprint=footprint.union(shape.foundation()).union(shape.opening());
            var box=footprint.bounds().orElseThrow();
            var exits=RoadRaster.publicPlot(r.role)?publicExits(shape):shape.roadApproaches();
            if (exits.isEmpty()) continue;
            var door=exits.iterator().next();
            int step=8;
            for (int z=square?center.z():area.z0()+box.height()/2;z<(square?center.z()+1:area.z1());z+=step)
                for (int x=square?center.x():area.x0()+box.width()/2;x<(square?center.x()+1:area.x1());x+=step) {
                    int dx=x-box.x0()-box.width()/2, dz=z-box.z0()-box.height()/2;
                    var rect=box.translate(dx,dz);
                    if (rect.intersection(area).filter(rect::equals).isEmpty()) continue;
                    if (growing && excluded.stream().anyMatch(rect::intersects)) continue;
                    var padded=rect.expand(2);
                    if (plots.stream().anyMatch(p -> p.bounds.intersects(padded) || crosses(padded,p.exit,p.access))
                            || nodes.stream().anyMatch(n -> inside(padded,n.point))) continue;
                    var mid=land(x,z);
                    if (mid==null) continue;
                    if (special && !matchesElevation(mid,mode)) continue;
                    int min=mid.y(),max=min;
                    boolean dry=true;
                    if (!special) for (int bx : new int[]{rect.x0(),x,rect.x1()-1}) for (int bz : new int[]{rect.z0(),z,rect.z1()-1}) {
                        var h=land(bx,bz);
                        if (h==null) dry=false;
                        else { min=Math.min(min,h.y()); max=Math.max(max,h.y()); }
                    }
                    if (!dry) continue;
                    if (special) {
                        var platform=platform(shape,footprint,dx,dz,mode);
                        if (platform==null) continue;
                        min=platform.low; max=platform.high;
                        mid=new GridPos(x,platform.grade,z);
                    }
                    if (special || RoadRaster.publicPlot(r.role)) {
                        for (var d : exits) addChoice(result,r,shape,rect,dx,dz,d,mid,min,max,square,mode);
                        continue;
                    }
                    addChoice(result,r,shape,rect,dx,dz,door,mid,min,max,square,mode);
                }
            if (square && !result.isEmpty()) break;
        }
        result.sort(Comparator.comparingDouble(Choice::score));
        return result;
    }

    private record Platform(int low,int high,int grade) {}

    private boolean matchesElevation(GridPos p,Placement mode) {
        int rise=p.y()-center.y();
        return mode==Placement.HIGHLAND?rise>=PredictionGrid.HIGHLAND_RISE:Math.abs(rise)<PredictionGrid.HIGHLAND_RISE;
    }

    private Platform platform(BuildingSite shape,CellSet footprint,int dx,int dz,Placement mode) {
        int min=Integer.MAX_VALUE,max=Integer.MIN_VALUE;
        long sum=0;
        for (var c:shape.foundation()) {
            var p=land(c.x()+dx,c.z()+dz);
            if (p==null || !matchesElevation(p,mode)) return null;
            min=Math.min(min,p.y()); max=Math.max(max,p.y());
            if (max-min>PredictionGrid.HIGHLAND_RELIEF) return null;
            sum+=p.y();
        }
        int grade=(int)Math.round((double)sum/shape.foundation().size());
        var entrance=shape.opening().union(shape.landing()).union(shape.approach());
        for (var c:footprint) {
            var p=land(c.x()+dx,c.z()+dz);
            if (p==null) return null;
            if (entrance.contains(c.x(),c.z()) && (Math.abs(p.y()-grade)>PredictionGrid.HIGHLAND_RELIEF/2
                    || !matchesElevation(p,mode))) return null;
            if (shape.foundation().contains(c.x(),c.z())) for (var side:List.of(Direction.EAST,Direction.SOUTH)) {
                if (!shape.foundation().contains(c.x()+side.getStepX(),c.z()+side.getStepZ())) continue;
                var q=move(p,side,1);
                var neighbor=land(q.x(),q.z());
                if (neighbor==null || Math.abs(p.y()-neighbor.y())>1) return null;
            }
        }
        return new Platform(min,max,grade);
    }

    private void addChoice(List<Choice> result,Request r,BuildingSite shape,RectInt rect,int dx,int dz,
                           CellSet.Cell door,GridPos mid,int min,int max,boolean square,Placement mode) {
        var padded=rect.expand(2);
        var exit=new GridPos(door.x()+dx,mid.y(),door.z()+dz);
        var point=exit;
        if (!square) while (inside(padded,point)) point=move(point,shape.outward(),1);
        var access=point;
        if (land(point.x(),point.z())==null || plots.stream().anyMatch(p -> crosses(p.bounds.expand(1),exit,access))) return;
        if (growing && !square && !strokeFits(exit,access)) return;
        var local=relief(mid,Math.max(4,Math.min(rect.width(),rect.height())/2));
        double distance=length(center,point);
        double score=(max-min)*1.5+local.roughness*5+distance*.12;
        if (mode==Placement.HIGHLAND) {
            score-=Math.min(24,mid.y()-center.y())+2*relief(mid,24).prominence;
            score+=length(center,point)-length(center,exit);
        } else if (mode==Placement.LEGACY && r.role==Role.LANDMARK) {
            score-=4*Math.clamp(mid.y()-center.y(),-12,24)+2*relief(mid,24).prominence;
            score+=length(center,point)-length(center,exit);
        } else if (!square) {
            score+=Math.max(0,mid.y()-high)*2+relief(mid,16).roughness*3;
            if (r.role==Role.PUBLIC) score+=Math.abs(distance-38)+Math.max(0,24-nearest(point))*2;
        }
        result.add(new Choice(r,shape,rect,dx,dz,exit,point,score));
    }

    private CellSet publicExits(BuildingSite site) {
        var seam=PublicSpaces.walkable(site).ring4().difference(publicColumns(site));
        var approach=site.approach().union(site.landing());
        var direct=seam.intersection(approach);
        if (!direct.isEmpty()) return direct;
        // Some templates pave the porch itself. Its first exterior row is the road handoff.
        return seam.intersection(approach.ring4());
    }

    private double nearest(GridPos p) { return nodes.stream().mapToDouble(n -> length(n.point,p)).min().orElse(0); }
    private static boolean inside(RectInt r,GridPos p) { return r.contains(p.x(),p.z()); }

    private void junctions() {
        for (var d : SIDES) {
            var q=centerExit(d);
            if (q==null || nearest(q)<6 || !Double.isFinite(segment(centerService(),q,null))) continue;
            nodes.add(new Node(d.getName(),Role.JUNCTION,q));
        }
    }

    private GridPos centerExit(Direction direction) {
        var service=centerService();
        var p=move(service,direction,(int)SPACING);
        var box=plots.getFirst().bounds.expand(3);
        while (inside(box,p)) p=move(p,direction,1);
        return land(p.x(),p.z());
    }

    private static final double SPACING=6;

    static double angle(GridPos a,GridPos o,GridPos b) {
        double dot=(double)(a.x()-o.x())*(b.x()-o.x())+(double)(a.z()-o.z())*(b.z()-o.z());
        double scale=length(a,o)*length(b,o);
        return scale==0 ? 0 : Math.toDegrees(Math.acos(Math.clamp(dot/scale,-1,1)));
    }

    private static double penalty(double degrees) {
        if (degrees<45-1e-8) return Double.POSITIVE_INFINITY;
        double gap=Math.max(0,75-degrees);
        return gap*gap/80;
    }

    private static double attachments(GridPos p,GridPos toward,List<Edge> graph) {
        double cost=0;
        for (var e:graph) {
            var path=e.path;
            if (p.equals(path.getFirst())) cost+=penalty(angle(toward,p,path.get(1)));
            if (p.equals(path.getLast())) cost+=penalty(angle(toward,p,path.get(path.size()-2)));
        }
        return cost;
    }

    private static double geometry(Edge e,List<Edge> graph) {
        for (var old:graph) if (cuts(e,old)) return Double.POSITIVE_INFINITY;
        var p=e.path;
        double score=attachments(p.getFirst(),p.get(1),graph)+attachments(p.getLast(),p.get(p.size()-2),graph);
        for (int i=1;i+1<p.size();i++) score+=penalty(angle(p.get(i-1),p.get(i),p.get(i+1)));
        return score;
    }

    private static boolean crosses(RectInt r,GridPos a,GridPos b) {
        if (Math.max(a.x(),b.x())<r.x0() || Math.min(a.x(),b.x())>=r.x1()
                || Math.max(a.z(),b.z())<r.z0() || Math.min(a.z(),b.z())>=r.z1()) return false;
        return new java.awt.geom.Rectangle2D.Double(r.x0()-.5,r.z0()-.5,r.width(),r.height()).intersectsLine(a.x(),a.z(),b.x(),b.z());
    }

    private double segment(GridPos a,GridPos b,RectInt extra) {
        double len=length(a,b);
        int run=Math.max(Math.abs(a.x()-b.x()),Math.abs(a.z()-b.z()));
        int landing=experiment.relaxedSlope?2:RoadRaster.STANDARD.street();
        if (run<3 || Math.abs(a.y()-b.y())>run-landing || extra!=null && crosses(extra.expand(1),a,b)) return Double.POSITIVE_INFINITY;
        if (growing && !strokeFits(a,b)) return Double.POSITIVE_INFINITY;
        for (var r : growing?excludedRoad:excluded) if (crosses(r,a,b)) return Double.POSITIVE_INFINITY;
        for (var p : plots) {
            if (RoadRaster.publicPlot(p.request.role)) {
                var service=p.request.role==Role.CENTER?p.access:null;
                if (!RoadRaster.publicCrossing(publicColumns(p.site),a,b,RoadRaster.STANDARD.street(),service).isEmpty())
                    return Double.POSITIVE_INFINITY;
            } else if (crosses(p.bounds.expand(1),a,b)) return Double.POSITIVE_INFINITY;
            // 增量允许在公共路面共享接点，路幅仍由 Growth 检查，不能占用私有入户格。
            if (!extending && p.request.role==Role.HOUSE && java.awt.geom.Line2D.linesIntersect(a.x(),a.z(),b.x(),b.z(),
                     p.exit.x(),p.exit.z(),p.access.x(),p.access.z())) return Double.POSITIVE_INFINITY;
        }
        double cost=len;
        int samples=(int)Math.ceil(len/8);
        for (int i=1;i<samples;i++) {
            var ref=interpolate(a,b,(double)i/samples);
            var h=land(ref.x(),ref.z());
            if (h==null) return Double.POSITIVE_INFINITY;
            cost+=Math.abs(h.y()-ref.y())*1.5;
        }
        return cost;
    }

    private static GridPos interpolate(GridPos a,GridPos b,double t) {
        return a.offset((int)Math.round((b.x()-a.x())*t),(int)Math.round((b.y()-a.y())*t),(int)Math.round((b.z()-a.z())*t));
    }

    private Edge route(GridPos a,GridPos b,RectInt extra) {
        return route(a,b,extra,List.of());
    }

    private boolean strokeFits(GridPos a,GridPos b) {
        return inside(area,a.offset(-1,0,-1)) && inside(area,a.offset(1,0,1))
                && inside(area,b.offset(-1,0,-1)) && inside(area,b.offset(1,0,1));
    }

    private Edge route(GridPos a,GridPos b,RectInt extra,List<Edge> graph) {
        return route(a,b,extra,graph,(edge,score) -> edge);
    }

    @FunctionalInterface
    private interface RouteFit<T> { T fit(Edge edge,double score); }

    private <T> T route(GridPos a,GridPos b,RectInt extra,List<Edge> graph,RouteFit<T> fit) {
        double cost=segment(a,b,extra);
        double directLength=length(a,b);
        var direct=Double.isFinite(cost) ? new Edge(-1,-1,List.of(a,b),directLength,cost) : null;
        double bestScore=direct==null ? Double.POSITIVE_INFINITY : cost+geometry(direct,graph);
        T best=Double.isFinite(bestScore)?fit.fit(direct,bestScore):null;
        if (best==null) bestScore=Double.POSITIVE_INFINITY;
        if (best!=null && bestScore<=directLength*1.2) return best;
        var mid=interpolate(a,b,.5);
        var bends=new ArrayList<GridPos>();
        for (var d : SIDES) for (int off : new int[]{16,32}) bends.add(move(mid,d,off));
        if (!graph.isEmpty()) for (var d : SIDES) for (int off : new int[]{6,10}) bends.add(move(mid,d,off));
        // 可沿建筑一侧先走直段，再向相邻节点转向；只偏移中点可能绕不开窄边。
        if (!graph.isEmpty()) for (double t : new double[]{.25,.75}) {
            var q=interpolate(a,b,t);
            bends.add(new GridPos(a.x(),0,q.z())); bends.add(new GridPos(q.x(),0,a.z()));
            bends.add(new GridPos(b.x(),0,q.z())); bends.add(new GridPos(q.x(),0,b.z()));
            for (int inset : new int[]{1,-1}) {
                bends.add(new GridPos(a.x()+inset*Integer.signum(b.x()-a.x()),0,q.z()));
                bends.add(new GridPos(b.x()+inset*Integer.signum(a.x()-b.x()),0,q.z()));
                bends.add(new GridPos(q.x(),0,a.z()+inset*Integer.signum(b.z()-a.z())));
                bends.add(new GridPos(q.x(),0,b.z()+inset*Integer.signum(a.z()-b.z())));
            }
        }
        for (var bend : bends) {
            var p=land(bend.x(),bend.z());
            if (p==null) continue;
            double l=length(a,p)+length(p,b);
            if (l>directLength*2.5+8) continue;
            double degrees=angle(a,p,b);
            if (degrees<(graph.isEmpty()?45:90)) continue;
            double value=segment(a,p,extra)+segment(p,b,extra)+4+penalty(degrees);
            if (value>=bestScore) continue;
            var trial=new Edge(-1,-1,List.of(a,p,b),l,value);
            double score=value+geometry(trial,graph);
            if (score<bestScore) {
                T candidate=fit.fit(trial,score);
                if (candidate!=null) { best=candidate; bestScore=score; }
            }
        }
        return best;
    }

    private record Join(Edge add,Edge split,Edge left,Edge right,double score) {}

    private Edge piece(int a,int b,List<GridPos> path) {
        double cost=0,len=0;
        for (int i=1;i<path.size();i++) {
            var u=path.get(i-1); var v=path.get(i);
            cost+=segment(u,v,null); len+=length(u,v);
        }
        return new Edge(a,b,path,len,cost);
    }

    private Join candidate(int from,int to,GridPos point,Edge split,int index,boolean loop) {
        var start=nodes.get(from).point;
        var graph=new ArrayList<>(streets);
        Edge left=null,right=null;
        double old=0,overhead=0;
        if (split!=null) {
            if (nearest(point)<SPACING || land(point.x(),point.z())==null) return null;
            var prefix=new ArrayList<>(split.path.subList(0,index)); prefix.add(point);
            var suffix=new ArrayList<>(split.path.subList(index,split.path.size())); suffix.addFirst(point);
            left=piece(split.a,to,prefix); right=piece(to,split.b,suffix);
            graph.remove(split);
            if (!Double.isFinite(left.cost+right.cost+geometry(left,graph))) return null;
            graph.add(left);
            if (!Double.isFinite(geometry(right,graph))) return null;
            graph.add(right);
            overhead=3+Math.max(0,left.cost+right.cost-split.cost);
            if (loop) old=Math.min(shortest(from,split.a,null)+left.length,shortest(from,split.b,null)+right.length);
        } else if (loop) old=shortest(from,to,null);
        var route=route(start,point,null,graph);
        if (route==null) return null;
        var add=new Edge(from,to,route.path,route.length,route.cost);
        double price=route.cost+geometry(add,graph)+overhead;
        // 两条路线近似等价时，优先让实体前庭直接相邻，不为借用广场出口反复折返。
        if (!loop && split==null && nodes.get(to).role==Role.JUNCTION) price+=SPACING;
        if (!loop && split==null && nodes.get(to).role!=Role.JUNCTION) {
            // 已接入的前庭可省下沿支线原路返回的距离，收益不超过一次路口间距。
            price-=Math.min(SPACING,shortest(0,to,null)*.25);
        }
        if (!Double.isFinite(price)) return null;
        if (loop) {
            if (!Double.isFinite(old) || old<route.length*1.4 || old-route.length<SPACING || old+route.length<6*SPACING) return null;
            double saved=0;
            for (int i=0;i<nodes.size();i++) if (nodes.get(i).role!=Role.JUNCTION) {
                for (int j=i+1;j<nodes.size();j++) if (nodes.get(j).role!=Role.JUNCTION) {
                    double prior=shortest(i,j,null);
                    if (!Double.isFinite(prior)) continue;
                    double toI=split==null ? shortest(to,i,null) : Math.min(left.length+shortest(split.a,i,null),right.length+shortest(split.b,i,null));
                    double toJ=split==null ? shortest(to,j,null) : Math.min(left.length+shortest(split.a,j,null),right.length+shortest(split.b,j,null));
                    double via=route.length+Math.min(shortest(i,from,null)+toJ,shortest(j,from,null)+toI);
                    saved+=Math.max(0,prior-via);
                }
            }
            if (saved<route.length*.5) return null;
            price=-saved/price;
        }
        return new Join(add,split,left,right,price);
    }

    private static Join better(Join a,Join b) { return b!=null && (a==null || b.score<a.score) ? b : a; }

    private Join nearestJoin(int from,Set<Integer> reached,boolean loop) {
        var p=nodes.get(from).point;
        Join best=null;
        for (int i:reached) if (i!=0 && i!=from) {
            if (loop && streets.stream().anyMatch(e -> e.a==i && e.b==from || e.b==i && e.a==from)) continue;
            best=better(best,candidate(from,i,nodes.get(i).point,null,0,loop));
        }
        for (var edge:streets) {
            if (edge.a==0 || edge.b==0 || edge.a==from || edge.b==from) continue;
            for (int i=1;i<edge.path.size();i++) {
                var a=edge.path.get(i-1); var b=edge.path.get(i);
                double len=length(a,b);
                if (len<2*SPACING) continue;
                double projection=((p.x()-a.x())*(b.x()-a.x())+(p.z()-a.z())*(b.z()-a.z()))/len;
                for (double shift:new double[]{0,-SPACING,SPACING}) {
                    double t=Math.clamp(projection+shift,SPACING,len-SPACING)/len;
                    var foot=interpolate(a,b,t);
                    if (length(a,foot)<SPACING || length(b,foot)<SPACING) continue;
                    best=better(best,candidate(from,nodes.size(),foot,edge,i,loop));
                }
            }
        }
        return best;
    }

    private void commit(Join j,Set<Integer> reached) {
        if (j.split!=null) {
            reached.add(nodes.size());
            nodes.add(new Node("tee-"+nodes.size(),Role.JUNCTION,j.add.path.getLast()));
            streets.remove(j.split); streets.add(j.left); streets.add(j.right);
        }
        reached.add(j.add.a); streets.add(j.add);
    }

    private void connect() {
        var reached=new LinkedHashSet<Integer>(); reached.add(0);
        for (int i=1;i<nodes.size();i++) if (nodes.get(i).role==Role.JUNCTION) {
            var e=piece(0,i,List.of(centerService(),nodes.get(i).point));
            if (Double.isFinite(e.cost)) { streets.add(e); reached.add(i); }
        }
        while (reached.size()<nodes.size()) {
            Join best=null;
            for (int i=1;i<nodes.size();i++) if (!reached.contains(i)) best=better(best,nearestJoin(i,reached,false));
            if (best==null) break;
            commit(best,reached);
        }
        for (int i=1;i<nodes.size();i++) if (!reached.contains(i)) missing.add("unreachable:"+nodes.get(i).id);
        Join shortcut=null;
        for (int i:reached) if (i!=0) shortcut=better(shortcut,nearestJoin(i,reached,true));
        if (shortcut!=null) commit(shortcut,reached);
    }

    private void prune() {
        // 落户后再剪枝：只删不承载入口的虚拟末端，重建下标避免留下幽灵路口。
        boolean changed;
        do {
            changed=false;
            for (int i=nodes.size()-1;i>0;i--) {
                if (nodes.get(i).role!=Role.JUNCTION) continue;
                int id=i;
                var incident=streets.stream().filter(e -> e.a==id || e.b==id).toList();
                if (incident.size()>1) continue;
                if (!incident.isEmpty()) {
                    var e=incident.getFirst();
                    if (plots.stream().anyMatch(p -> p.request.role!=Role.CENTER && onEdge(e,p.access))) continue;
                    streets.remove(e);
                }
                removeNode(i);
                changed=true;
            }
        } while (changed);
    }

    private void keepCenterExit() {
        if (!streets.isEmpty() && compileRoads().issues().isEmpty()) return;
        for (int i=0;i<streets.size();i++) {
            var edge=streets.get(i);
            if (edge.a!=0) continue;
            var first=new Edge(0,1,edge.path,edge.length,edge.cost);
            var trial=new Plan(List.of(nodes.getFirst(),nodes.get(edge.b)),List.of(first),plots,List.of(),0,0);
            if (!RoadNetwork.compile(trial,RoadRaster.STANDARD,(x,z)->grid.at(x,z).groundY()).issues().isEmpty()) {
                var exit=nodes.get(edge.b);
                nodes.subList(1,nodes.size()).clear(); nodes.add(exit);
                streets.clear(); streets.add(first);
                return;
            }
        }
    }

    private static boolean cuts(Edge e,Edge other) {
        for (int i=1;i<e.path.size();i++) for (int j=1;j<other.path.size();j++) {
            var a=e.path.get(i-1); var b=e.path.get(i);
            var c=other.path.get(j-1); var d=other.path.get(j);
            if (!a.equals(c) && !a.equals(d) && !b.equals(c) && !b.equals(d)
                    && java.awt.geom.Line2D.linesIntersect(a.x(),a.z(),b.x(),b.z(),c.x(),c.z(),d.x(),d.z())) return true;
        }
        return false;
    }

    private double shortest(int a,int b,Edge skip) {
        double[] dist=new double[nodes.size()]; Arrays.fill(dist,Double.POSITIVE_INFINITY); dist[a]=0;
        for (int i=1;i<nodes.size();i++) for (var edge : streets) if (edge!=skip) {
            dist[edge.b]=Math.min(dist[edge.b],dist[edge.a]+edge.length);
            dist[edge.a]=Math.min(dist[edge.a],dist[edge.b]+edge.length);
        }
        return dist[b];
    }

    private record Frontage(Choice choice,GridPos foot,double score) {}
    private record GrowthPort(int node,Edge split,int segment,GridPos point,Edge centerExit) {
        GrowthPort(int node,Edge split,int segment,GridPos point) { this(node,split,segment,point,null); }
    }
    private record Branch(GrowthPort port,GridPos end,Edge edge,CellSet surface,double score) {}

    private RoadNetwork.Result compileRoads() {
        return RoadNetwork.compile(snapshot(),RoadRaster.STANDARD,(x,z)->grid.at(x,z).groundY());
    }

    private static CellSet stroke(GridPos a,GridPos b,int width) {
        var mask=CellSet.builder();
        RoadRaster.stroke(mask,a,b,width,null);
        return mask.build();
    }

    private boolean ownsPin(int x,int z) {
        if (ownsChunk==null) return true;
        int radius=VillageGradePlan.DEFAULT_RADIUS;
        if (ownershipCache==null) ownershipCache=new byte[area.area()];
        int index=(z-area.z0())*area.width()+x-area.x0();
        if (ownershipCache[index]!=0) return ownershipCache[index]>0;
        for (int cz=(z-radius)>>4;cz<=(z+radius)>>4;cz++) for (int cx=(x-radius)>>4;cx<=(x+radius)>>4;cx++) {
            int dx=x-Math.clamp(x,cx<<4,(cx<<4)+15),dz=z-Math.clamp(z,cz<<4,(cz<<4)+15);
            // GradeField publishes exactly the chunk columns inside the pin's Euclidean radius.
            if (dx*dx+dz*dz<=radius*radius && !ownsChunk.test(new ChunkPos(cx,cz))) {
                ownershipCache[index]=-1;
                return false;
            }
        }
        ownershipCache[index]=1;
        return true;
    }

    private boolean ownsBuilding(Request request,BuildingSite shape,int dx,int dz) {
        if (ownsChunk==null || request.role==Role.CENTER || request.role==Role.PUBLIC) return true;
        for (var cells:List.of(shape.foundation(),shape.landing(),shape.approach()))
            for (var cell:cells) if (!ownsPin(cell.x()+dx,cell.z()+dz)) return false;
        if(shape.blocks().isEmpty()){
            var box=TrialPiece.horizontalBounds(shape).translate(dx,dz);
            for(int z=box.z0()>>4;z<=(box.z1()-1)>>4;z++)for(int x=box.x0()>>4;x<=(box.x1()-1)>>4;x++)
                if(!ownsChunk.test(new ChunkPos(x,z)))return false;
        }
        for (var block:shape.blocks()) if (!block.state().equals(com.buildgen.plan.BlockSpec.AIR)
                && !ownsChunk.test(new ChunkPos((block.pos().x()+dx)>>4,(block.pos().z()+dz)>>4))) return false;
        return true;
    }

    private final class Districts {
        private record Lot(Frontage fit,Direction direction) {}
        private RoadNetwork.Result roads;
        private CellSet publicRoad,entries,uncutRoads;
        private StreetLots.Index frontages;
        private final List<PublicSpaces.Court> courts=new ArrayList<>();
        private final Map<BuildingSite,PublicSpaces.CourtAccess> courtAccess=new IdentityHashMap<>();
        private CellSet protectedColumns;
        private RectInt protectedBounds;

        Districts(RoadNetwork.Result roads) {
            for (var plot:plots) if (RoadRaster.publicPlot(plot.request.role))
                courts.add(PublicSpaces.court(plot,protectedColumns()));
            refresh(roads);
        }

        private CellSet protectedColumns() {
            if (protectedColumns==null) {
                protectedColumns=PublicSpaces.protectedColumns(plots);
                protectedBounds=protectedColumns.bounds().orElse(null);
            }
            return protectedColumns;
        }

        private void refresh(RoadNetwork.Result result) {
            roads=result;
            uncutRoads=null;
            var raster=RoadRaster.compile(snapshot(),RoadRaster.STANDARD);
            publicRoad=raster.publicSurface();
            var privatePaths=CellSet.builder();
            for (var mask:raster.entries().values()) for (var rect:mask.rectangles()) privatePaths.add(rect);
            entries=privatePaths.build();
        }

        private boolean couldReachCourt(Choice choice,CellSet newEntry) {
            if (uncutRoads==null) uncutRoads=RoadRaster.uncutRoads(snapshot(),RoadRaster.STANDARD);
            var access=courtAccess.computeIfAbsent(choice.shape,PublicSpaces::courtAccess);
            var protectedCells=protectedColumns();
            return access.couldReach(choice.dx,choice.dz,protectedCells,protectedBounds,uncutRoads,newEntry);
        }

        void addStreets(int demand) {
            for (var link:TerrainStreets.propose(grid,area,snapshot(),demand)) {
                int a=nodeAt(link.a()),b=nodeAt(link.b());
                if (a<0 || a==b) continue;
                var from=link.a();
                var to=link.b();
                var route=route(from,to,null,streets,(edge,score) -> streetFits(edge,streets)?edge:null);
                if (route==null) continue;
                boolean added=b<0;
                if (added) {
                    b=nodes.size();
                    nodes.add(new Node("street-"+b,Role.JUNCTION,to));
                }
                streets.add(new Edge(a,b,route.path,route.length,route.cost));
                var trial=compileRoads();
                if (trial.issues().isEmpty() && publicFeaturesFit(trial)) {
                    refresh(trial);
                    frontages=null;
                }
                else {
                    streets.removeLast();
                    if (added) nodes.removeLast();
                }
            }
        }

        private int nodeAt(GridPos point) {
            for (int i=0;i<nodes.size();i++) {
                var node=nodes.get(i).role==Role.CENTER?centerService():nodes.get(i).point;
                if (node.x()==point.x() && node.z()==point.z()) return i;
            }
            return -1;
        }

        private boolean streetFits(Edge edge,List<Edge> graph) {
            if (!Double.isFinite(geometry(edge,graph))) return false;
            for (int i=1;i<edge.path.size();i++) {
                var mask=stroke(edge.path.get(i-1),edge.path.get(i),RoadRaster.STANDARD.street());
                if (!mask.intersection(entries).isEmpty()) return false;
                for (var cell:mask) if (!publicColumns(plots.getFirst().site).contains(cell.x(),cell.z())
                        && (land(cell.x(),cell.z())==null || !ownsPin(cell.x(),cell.z()))) return false;
            }
            return true;
        }

        void place(List<Request> requests,boolean required,Placement mode,BiFunction<Request,Direction,BuildingSite> actual) {
            var ordered=largestFirst(requests);
            var rejected=new HashSet<Request>();
            for (var request:ordered) {
                beginPlacement(request);
                if (!streets.isEmpty() && !rejected.contains(request) && place(request,mode,actual)) rejected.clear();
                else {
                    if (required) missing.add(request.id);
                    rejected.add(request);
                }
            }
        }

        private boolean place(Request request,Placement mode,BiFunction<Request,Direction,BuildingSite> actual) {
            if (frontages==null) frontages=StreetLots.index(streets,area);
            var clear=new ArrayList<Lot>();
            var soft=new ArrayList<Lot>();
            for (var direction:SIDES) {
                var shape=factory.apply(request,direction);
                if (shape==null || !shape.obstructions().isEmpty()) continue;
                var footprint=footprint(shape);
                var bounds=footprint.bounds().orElseThrow();
                for (var lot:frontages.sites(shape,courtFront(request)?publicExits(shape):null)) {
                    var f=frontage(request,mode,shape,footprint,bounds,lot);
                    if (f!=null) (overlaps(publicRoad,f.choice.box)?soft:clear).add(new Lot(f,direction));
                }
            }
            clear.sort(Comparator.comparingDouble(lot -> lot.fit.score));
            for (var lot:clear) {
                var fit=materialize(lot,mode,actual);
                if (fit!=null && (overlaps(publicRoad,fit.choice.box)?makeRoom(fit):commit(fit,null,null))) return true;
            }
            soft.sort(Comparator.comparingDouble(lot -> lot.fit.score));
            for (var lot:soft) {
                var fit=materialize(lot,mode,actual);
                if (fit!=null && (overlaps(publicRoad,fit.choice.box)?makeRoom(fit):commit(fit,null,null))) return true;
            }
            return false;
        }

        private CellSet footprint(BuildingSite shape) {
            return shape.projection().union(shape.foundation()).union(shape.opening()).union(shape.approach()).union(shape.landing());
        }

        private Frontage frontage(Request request,Placement mode,BuildingSite shape,CellSet footprint,RectInt bounds,
                                  StreetLots.Site lot) {
                    int dx=lot.dx(),dz=lot.dz();
                    var box=bounds.translate(dx,dz);
                    var rim=box.expand(2);
                    if (box.intersection(area).filter(box::equals).isEmpty()
                            || excluded.stream().anyMatch(box::intersects)
                            || plots.stream().anyMatch(p -> p.bounds.intersects(rim)) || overlaps(entries,rim)) return null;
                    var foot=landing(lot.foot());
                    if (foot==null) return null;
                    int x=box.x0()+box.width()/2,z=box.z0()+box.height()/2;
                    var middle=land(x,z);
                    if (middle==null) return null;
                    int low=middle.y(),high=low;
                    boolean dry=true;
                    for (int bx : new int[]{box.x0(),box.x1()-1}) for (int bz : new int[]{box.z0(),box.z1()-1}) {
                        var h=land(bx,bz);
                        if (h==null) dry=false;
                        else { low=Math.min(low,h.y()); high=Math.max(high,h.y()); }
                    }
                    if (!dry) return null;
                    int grade=foot.y();
                    if (mode==Placement.FLAT) {
                        if (!matchesElevation(middle,mode)) return null;
                        var platform=platform(shape,footprint,dx,dz,mode);
                        if (platform==null) return null;
                        grade=platform.grade;
                    }
                    var exit=new GridPos(lot.exit().x(),grade,lot.exit().z());
                    if (!strokeFits(exit,foot) || !Double.isFinite(segment(exit,foot,null))) return null;
                    double relief=high-low;
                    double score=relief*1.5+Math.abs(middle.y()-grade)*2+length(center,exit)*.12
                            +length(exit,foot)+lot.interference();
                    return new Frontage(new Choice(request,shape,box,dx,dz,exit,exit,score),foot,score);
        }

        private Frontage materialize(Lot lot,Placement mode,BiFunction<Request,Direction,BuildingSite> actual) {
            var planned=lot.fit;
            var c=planned.choice;
            var shape=actual.apply(c.request,lot.direction);
            if (shape==null || !shape.obstructions().isEmpty()) return null;
            if (shape==c.shape || shape.outward()==c.shape.outward() && shape.projection().equals(c.shape.projection())
                    && shape.foundation().equals(c.shape.foundation()) && shape.opening().equals(c.shape.opening())
                    && shape.landing().equals(c.shape.landing()) && shape.approach().equals(c.shape.approach())) {
                return new Frontage(new Choice(c.request,shape,c.box,c.dx,c.dz,c.exit,c.point,c.score),planned.foot,planned.score);
            }
            // Recheck this same access against the real footprint rather than publishing a projected entrance.
            for (var site:frontages.sites(shape,courtFront(c.request)?publicExits(shape):null)) {
                if (site.exit().x()!=c.exit.x() || site.exit().z()!=c.exit.z()
                        || site.foot().x()!=planned.foot.x() || site.foot().z()!=planned.foot.z()) continue;
                var footprint=footprint(shape);
                var fit=frontage(c.request,mode,shape,footprint,footprint.bounds().orElseThrow(),site);
                if (fit!=null) return fit;
            }
            return null;
        }

        private boolean makeRoom(Frontage fit) {
            Edge hit=null;
            for (var e:streets) if (intersects(e,fit.choice.box.expand(1))) {
                if (hit!=null || e.a==0 || e.b==0 || servesEntry(e)) return false;
                hit=e;
            }
            if (hit==null || onEdge(hit,fit.foot)) return false;
            int a=hit.a,b=hit.b;
            if (leaf(a) || leaf(b) || shortest(a,b,hit)<=hit.length*2.5) return commit(fit,hit,null);
            var graph=new ArrayList<>(streets);
            graph.remove(hit);
            var reroute=route(nodes.get(a).point,nodes.get(b).point,fit.choice.box,graph,
                    (edge,score) -> streetFits(edge,graph)?edge:null);
            return reroute!=null && reroute.length<=hit.length*2
                    && commit(fit,hit,new Edge(a,b,reroute.path,reroute.length,reroute.cost));
        }

        private boolean leaf(int node) {
            return nodes.get(node).role==Role.JUNCTION && streets.stream().filter(e -> e.a==node || e.b==node).count()==1;
        }

        private boolean servesEntry(Edge edge) {
            return plots.stream().anyMatch(p -> p.request.role!=Role.CENTER && onEdge(edge,p.access));
        }

        private boolean commit(Frontage fit,Edge remove,Edge replacement) {
            var c=fit.choice;
            if (!ownsBuilding(c.request,c.shape,c.dx,c.dz) || !ownsPin(c.exit.x(),c.exit.z())) return false;
            var line=stroke(c.exit,fit.foot,RoadRaster.STANDARD.entry());
            var cells=CellSet.builder();
            for (var cell:line) {
                int x=cell.x(),z=cell.z();
                if ((x-c.exit.x())*c.shape.outward().getStepX()+(z-c.exit.z())*c.shape.outward().getStepZ()<0) continue;
                if (land(x,z)==null || !ownsPin(x,z) || entries.contains(x,z)) return false;
                if (courtFront(c.request) ? publicColumns(c.shape).contains(x-c.dx,z-c.dz)
                        : c.shape.projection().contains(x-c.dx,z-c.dz)) return false;
                if (!publicRoad.contains(x,z)) cells.add(new RectInt(x,x+1,z,z+1));
            }
            var path=cells.build();
            var mouth=path.ring4().intersection(publicRoad);
            if (!path.contains(c.exit.x(),c.exit.z()) || mouth.isEmpty()
                    || !path.ring4().intersection(entries).isEmpty()) return false;
            var pathRects=path.rectangles();
            if (plots.stream().anyMatch(p -> pathRects.stream().anyMatch(p.bounds::intersects))) return false;
            boolean publicPlot=RoadRaster.publicPlot(c.request.role);
            // path 已去掉门后端帽和当前公共路面，后者仍包含在未裁路网内。
            if (remove==null && replacement==null && publicPlot && !couldReachCourt(c,path)) return false;

            var priorNodes=remove==null?null:List.copyOf(nodes);
            var priorStreets=remove==null?null:List.copyOf(streets);
            if (remove!=null) {
                streets.remove(remove);
                if (replacement!=null) streets.add(replacement);
                removeOrphanNodes();
            }
            accept(c,fit.foot);
            var added=plots.getLast();
            // 平接所有街口格已经固定同高时，私路不改变原纵断面；发布前仍用同一编译器验整网。
            boolean level=remove==null && !publicPlot && c.exit.y()==fit.foot.y() && path.isConnected();
            if (level) for (var cell:mouth) {
                var p=landing(new GridPos(cell.x(),0,cell.z()));
                if (p==null || p.y()!=fit.foot.y()) { level=false; break; }
            }
            if (level) {
                entries=entries.union(path);
                uncutRoads=null;
                remember(added,null);
                return true;
            }
            var trial=compileRoads();
            var court=trial.issues().isEmpty() && publicPlot?PublicSpaces.court(added,protectedColumns()):null;
            if (trial.issues().isEmpty() && publicFeaturesFit(trial,publicPlot?null:added,court)) {
                remember(added,court);
                if (remove!=null) {
                    if (replacement==null) removed++;
                    else rerouted++;
                    frontages=null;
                }
                refresh(trial);
                return true;
            }
            plots.removeLast();
            if (remove!=null) {
                nodes.clear(); nodes.addAll(priorNodes);
                streets.clear(); streets.addAll(priorStreets);
            }
            return false;
        }

        private void remember(Plot added,PublicSpaces.Court court) {
            if (court!=null) courts.add(court);
            else {
                courts.replaceAll(existing -> existing.protecting(added));
                protectedColumns=null;
            }
        }

        private boolean publicFeaturesFit(RoadNetwork.Result result) { return publicFeaturesFit(result,null,null); }

        private boolean publicFeaturesFit(RoadNetwork.Result result,Plot addedBuilding,PublicSpaces.Court addedCourt) {
            try {
                for (var court:courts) (addedBuilding==null?court:court.protecting(addedBuilding)).validate(result);
                if (addedCourt!=null) addedCourt.validate(result);
                return true;
            }
            catch (PublicSpaces.NoFit failure) { return false; }
        }

        private GridPos landing(GridPos point) {
            var tile=roads.tiles().get(new CellSet.Cell(point.x(),point.z()));
            return tile==null || tile.surface()!=RoadProfile.Surface.FULL?null
                    :new GridPos(point.x(),tile.blockY()+1,point.z());
        }

        void finish() {
            if (plots.size()<=1) return;
            var priorNodes=List.copyOf(nodes);
            var priorStreets=List.copyOf(streets);
            prune();
            var trial=compileRoads();
            if (trial.issues().isEmpty() && publicFeaturesFit(trial)) return;
            nodes.clear(); nodes.addAll(priorNodes);
            streets.clear(); streets.addAll(priorStreets);
            if (!compileRoads().issues().isEmpty()) missing.add(UNBUILDABLE_STREETS);
        }
    }

    private static boolean overlaps(CellSet cells,RectInt box) {
        var bounds=cells.bounds().orElse(null);
        if (bounds==null || !bounds.intersects(box)) return false;
        for (int z=Math.max(box.z0(),bounds.z0());z<Math.min(box.z1(),bounds.z1());z++)
            for (int x=Math.max(box.x0(),bounds.x0());x<Math.min(box.x1(),bounds.x1());x++)
                if (cells.contains(x,z)) return true;
        return false;
    }

    private void removeOrphanNodes() {
        for (int i=nodes.size()-1;i>0;i--) {
            int node=i;
            if (nodes.get(i).role!=Role.JUNCTION || streets.stream().anyMatch(e -> e.a==node || e.b==node)) continue;
            removeNode(i);
        }
    }

    private void removeNode(int id) {
        nodes.remove(id);
        streets.replaceAll(e -> new Edge(e.a>id?e.a-1:e.a,e.b>id?e.b-1:e.b,e.path,e.length,e.cost));
    }

    private final class Growth {
        private final boolean extended = grid.columns().size() > PlainsPlanner.COMPACT_SIDE * PlainsPlanner.COMPACT_SIDE;
        private CellSet publicRoad,nearRoad,entries,usedEntries;
        private RoadNetwork.Result compiled;

        void place(List<Request> houses) {
            if (!streets.isEmpty()) refresh(compileRoads());
            var rejected = new HashSet<Request>();
            for (var request:houses) {
                beginPlacement(request);
                if (streets.isEmpty() || rejected.contains(request) || !place(request)) {
                    missing.add(request.id);
                    rejected.add(request);
                } else rejected.clear();
            }
        }

        void placeHighland(List<Request> requests) {
            var mode=Placement.HIGHLAND;
            var ordered=largestFirst(requests);
            var rejected=new HashSet<Request>();
            for (var request:ordered) {
                if (rejected.contains(request)) continue;
                beginPlacement(request);
                var choices=choices(request,mode).stream().filter(c -> !overlaps(nearRoad,c.box)
                        && !overlaps(usedEntries,c.box) && ownsBuilding(c.request,c.shape,c.dx,c.dz)).toList();
                boolean placed=frontages(choices,streets,publicRoad,nearRoad,usedEntries,
                        fit -> tryFrontage(fit,null,mode),mode);
                if (!placed) placed=connectFrontage(choices,mode);
                if (placed) rejected.clear();
                else rejected.add(request);
            }
        }

        private boolean connectFrontage(List<Choice> choices,Placement mode) {
            if (choices.isEmpty()) return false;
            var ports=ports(mode);
            var graphs=new ArrayList<List<Edge>>(ports.size());
            for (var port:ports) graphs.add(graphAt(port));
            for (var choice:choices) {
                var access=choice.point;
                var fits=new ArrayList<Branch>();
                for (int i=0;i<ports.size();i++) {
                    var port=ports.get(i);
                    var start=port.point;
                    if (length(start,access)<SPACING) continue;
                    var branch=route(start,access,choice.box,graphs.get(i),
                            (edge,score) -> branch(port,edge,score,true));
                    if (branch!=null) fits.add(branch);
                }
                fits.sort(Comparator.comparingDouble(Branch::score));
                for (var branch:fits) {
                    var road=publicRoad.union(branch.surface);
                    var rim=nearRoad.union(branch.surface.dilate4());
                    if (frontages(List.of(choice),List.of(branch.edge),road,rim,usedEntries,
                            fit -> tryFrontage(fit,branch,mode),mode)) return true;
                }
            }
            return false;
        }

        private void refresh(RoadNetwork.Result result) {
            var raster=RoadRaster.compile(snapshot(),RoadRaster.STANDARD);
            publicRoad=raster.publicSurface();
            nearRoad=publicRoad.dilate4();
            entries=CellSet.of();
            for (var entry:raster.entries().values()) entries=entries.union(entry);
            usedEntries=entries.dilate4();
            compiled=result;
        }

        private boolean place(Request request) {
            var choices=choices(request);
            if (frontages(choices,streets,publicRoad,nearRoad,usedEntries,
                    fit -> tryFrontage(fit,null,Placement.LEGACY),Placement.LEGACY)) return true;
            for (var branch:branches()) {
                if (extended && choices.stream().noneMatch(c -> crosses(c.box.expand(16),branch.port.point,branch.end))) continue;
                var road=publicRoad.union(branch.surface);
                var rim=nearRoad.union(branch.surface.dilate4());
                if (frontages(choices,List.of(branch.edge),road,rim,usedEntries,
                        fit -> tryFrontage(fit,branch,Placement.LEGACY),Placement.LEGACY)) return true;
            }
            return false;
        }

        private boolean frontages(List<Choice> choices,List<Edge> graph,CellSet road,CellSet rim,CellSet paths,
                                    Predicate<Frontage> use,Placement mode) {
            var fronts=new ArrayList<Frontage>();
            for (var c:choices) {
                if (plots.stream().anyMatch(p -> p.bounds.intersects(c.box.expand(2)))) continue;
                var d=c.shape.outward();
                for (var edge:graph) for (int i=1;i<edge.path.size();i++) {
                    var a=edge.path.get(i-1); var b=edge.path.get(i);
                    if (!crosses(c.box.expand(16),a,b)) continue;
                    double dx=b.x()-a.x(),dz=b.z()-a.z();
                    double t=((c.point.x()-a.x())*dx+(c.point.z()-a.z())*dz)/(dx*dx+dz*dz);
                    var foot=interpolate(a,b,Math.clamp(t,0,1));
                    if (mode!=Placement.LEGACY && publicRoad.contains(foot.x(),foot.z())) {
                        foot=existingLanding(foot);
                        if (foot==null) continue;
                    }
                    double len=length(c.exit,foot);
                    int depth=(foot.x()-c.exit.x())*d.getStepX()+(foot.z()-c.exit.z())*d.getStepZ();
                    if (len>16 || len<3 || depth<len*.7 || !strokeFits(c.exit,foot)
                            || Math.abs(foot.y()-c.exit.y())>depth) continue;
                    double score=c.score+len;
                    if (c.request.id.equals("large_farm") || c.request.id.equals("small_farm"))
                        score-=Math.min(24,Math.min(length(a,foot),length(b,foot)));
                    fronts.add(new Frontage(c,foot,score));
                }
            }
            fronts.sort(Comparator.comparingDouble(Frontage::score));
            for (var f:fronts) {
                var c=f.choice; var foot=f.foot; var d=c.shape.outward(); var exit=c.exit;
                if (overlaps(rim,c.box)) continue;
                int adjustment=mode==Placement.HIGHLAND || mode==Placement.FLAT?0:2;
                var trial=adjustment==0?c:adaptGrade(c,foot,Math.max(0,(int)length(exit,foot)-3));
                if (!Double.isFinite(segment(trial.exit,foot,null))) continue;
                var mask=stroke(exit,foot,RoadRaster.STANDARD.entry());
                var entry=CellSet.builder();
                int riseLimit=Math.max(Math.abs(foot.x()-exit.x()),Math.abs(foot.z()-exit.z()))-RoadRaster.STANDARD.street();
                boolean blocked=false;
                for (var cell:mask) {
                    int depth=(cell.x()-exit.x())*d.getStepX()+(cell.z()-exit.z())*d.getStepZ();
                    if (depth<0) continue;
                    if (road.contains(cell.x(),cell.z())) riseLimit=Math.min(riseLimit,depth-1);
                    else {
                        if (paths.contains(cell.x(),cell.z()) || c.shape.projection().contains(cell.x()-c.dx,cell.z()-c.dz)
                                || land(cell.x(),cell.z())==null) { blocked=true; break; }
                        entry.add(new RectInt(cell.x(),cell.x()+1,cell.z(),cell.z()+1));
                    }
                }
                if (blocked || riseLimit<0 || Math.abs(foot.y()-exit.y())>riseLimit+adjustment) continue;
                var cells=entry.build();
                var mouth=cells.ring4().intersection(road);
                var cellRects=cells.rectangles();
                if (!cells.contains(exit.x(),exit.z()) || mouth.isEmpty() || !cells.isConnected()
                        || plots.stream().anyMatch(p -> cellRects.stream().anyMatch(p.bounds::intersects))) continue;
                var fit=adaptGrade(c,foot,riseLimit);
                if (use.test(new Frontage(fit,foot,f.score))) return true;
            }
            return false;
        }

        private boolean tryFrontage(Frontage fit,Branch branch,Placement mode) {
            int oldNodeCount=nodes.size(),oldStreetCount=streets.size();
            int splitIndex=-1;
            if (branch!=null) {
                var port=branch.port;
                int from=port.node;
                if (port.centerExit!=null) {
                    nodes.add(new Node("plaza-exit-"+from,Role.JUNCTION,port.point));
                    streets.add(port.centerExit);
                } else if (port.split!=null) {
                    from=nodes.size();
                    nodes.add(new Node("tee-"+from,Role.JUNCTION,port.point));
                    splitIndex=streets.indexOf(port.split);
                    var split=split(port,mode);
                    streets.set(splitIndex,split.getFirst());
                    streets.add(split.getLast());
                }
                nodes.add(new Node("extension-"+nodes.size(),Role.JUNCTION,branch.end));
                streets.add(new Edge(from,nodes.size()-1,branch.edge.path,branch.edge.length,branch.edge.cost));
            }
            accept(fit.choice,fit.foot);
            // 增量须比较新旧覆盖；只有基础骨架的平接可沿用缓存纵断面。
            boolean level=mode==Placement.LEGACY && branch==null && fit.choice.exit.y()==fit.foot.y() && levelMouth(fit);
            var result=level?compiled:compileRoads();
            if (result.issues().isEmpty() && (mode==Placement.LEGACY || preservesRoads(result,oldNodeCount))) {
                if (branch!=null || mode!=Placement.LEGACY) refresh(result);
                else {
                    var added=stroke(fit.choice.exit,fit.foot,RoadRaster.STANDARD.entry()).difference(publicRoad);
                    entries=entries.union(added);
                    usedEntries=entries.dilate4();
                    compiled=result;
                }
                return true;
            }
            plots.removeLast();
            if (branch!=null) {
                nodes.subList(oldNodeCount,nodes.size()).clear();
                streets.subList(oldStreetCount,streets.size()).clear();
                if (splitIndex>=0) streets.set(splitIndex,branch.port.split);
            }
            return false;
        }

        private boolean preservesRoads(RoadNetwork.Result next,int oldNodeCount) {
            if (!next.tiles().keySet().containsAll(compiled.tiles().keySet())) return false;
            for (int i=0;i<oldNodeCount;i++) {
                var point=nodes.get(i).role==Role.CENTER?centerService():nodes.get(i).point;
                var cell=new CellSet.Cell(point.x(),point.z());
                if (!Objects.equals(compiled.tiles().get(cell),next.tiles().get(cell))) return false;
            }
            return true;
        }

        private GridPos existingLanding(GridPos point) {
            var tile=compiled.tiles().get(new CellSet.Cell(point.x(),point.z()));
            return tile==null || tile.surface()!=RoadProfile.Surface.FULL?null
                    :new GridPos(point.x(),tile.blockY()+1,point.z());
        }

        private boolean overlaps(CellSet cells,RectInt box) {
            return VillageSkeleton.overlaps(cells,box);
        }

        private boolean levelMouth(Frontage fit) {
            var line=stroke(fit.choice.exit,fit.foot,RoadRaster.STANDARD.entry());
            var mouth=line.difference(publicRoad).ring4().intersection(publicRoad);
            for (var c:mouth) {
                var tile=compiled.tiles().get(c);
                if (tile==null || tile.surface()!=RoadProfile.Surface.FULL || tile.blockY()+1!=fit.foot.y()) return false;
            }
            return true;
        }

        private List<Edge> split(GrowthPort port,Placement mode) {
            var e=port.split; int i=port.segment; int node=nodes.size()-1;
            var prefix=new ArrayList<>(e.path.subList(0,i)); prefix.add(port.point);
            var suffix=new ArrayList<>(e.path.subList(i,e.path.size())); suffix.addFirst(port.point);
            if (mode==Placement.LEGACY) return List.of(piece(e.a,node,prefix),piece(node,e.b,suffix));
            double length=0;
            for (int j=1;j<prefix.size();j++) length+=length(prefix.get(j-1),prefix.get(j));
            double cost=e.cost*length/e.length;
            return List.of(new Edge(e.a,node,prefix,length,cost),new Edge(node,e.b,suffix,e.length-length,e.cost-cost));
        }

        private List<GrowthPort> ports(Placement mode) {
            var ports=new ArrayList<GrowthPort>();
            for (int i=1;i<nodes.size();i++) {
                int n=i;
                if (streets.stream().anyMatch(e -> e.a==n || e.b==n)) ports.add(new GrowthPort(i,null,0,nodes.get(i).point));
            }
            for (var edge:streets) for (int i=1;i<edge.path.size();i++) {
                var a=edge.path.get(i-1); var b=edge.path.get(i);
                double len=length(a,b);
                for (double distance=SPACING;distance<=len-SPACING;distance+=(mode==Placement.LEGACY?2:1)*SPACING) {
                    var point=interpolate(a,b,distance/len);
                    if (nearest(point)<SPACING || java.awt.geom.Line2D.ptSegDist(a.x(),a.z(),b.x(),b.z(),point.x(),point.z())>1e-8
                            || plots.stream().anyMatch(p -> length(point,p.access)<SPACING)) continue;
                    var landing=point;
                    if (mode!=Placement.LEGACY) {
                        landing=existingLanding(point);
                        if (landing==null || land(landing.x(),landing.z())==null) continue;
                    }
                    ports.add(new GrowthPort(nodes.size(),edge,i,landing));
                }
            }
            if (mode!=Placement.LEGACY) for (var direction:SIDES) {
                var point=centerExit(direction);
                if (point==null || nearest(point)<SPACING) continue;
                var stem=piece(0,nodes.size(),List.of(centerService(),point));
                if (!Double.isFinite(stem.cost+geometry(stem,streets))) continue;
                var surface=stroke(centerService(),point,RoadRaster.STANDARD.main()).difference(publicColumns(plots.getFirst().site));
                if (!surface.intersection(entries).isEmpty()) continue;
                boolean dry=true;
                for (var cell:surface) if (land(cell.x(),cell.z())==null) { dry=false; break; }
                if (dry) ports.add(new GrowthPort(nodes.size(),null,0,point,stem));
            }
            return ports;
        }

        private List<Edge> graphAt(GrowthPort port) {
            if (port.split!=null) return streets.stream().filter(e -> e!=port.split).toList();
            if (port.centerExit==null) return streets;
            var graph=new ArrayList<>(streets);
            graph.add(port.centerExit);
            return graph;
        }

        private List<Branch> branches() {
            var result=new ArrayList<Branch>();
            for (var port:ports(Placement.LEGACY)) {
                var start=port.point;
                var graph=graphAt(port);
                for (var d:SIDES) {
                    var runs=branchRuns(start,d,extended);
                    for (int run:runs) {
                        var tip=move(start,d,run); var end=land(tip.x(),tip.z());
                        if (end==null) continue;
                        double cost=segment(start,end,null);
                        if (!Double.isFinite(cost)) continue;
                        var edge=new Edge(port.node,nodes.size(),List.of(start,end),run,cost);
                        if (!Double.isFinite(geometry(edge,graph))) continue;
                        double score=cost-run+length(center,end)*.05-run*.45;
                        var branch=branch(port,edge,score,false);
                        if (branch!=null) result.add(branch);
                    }
                }
            }
            result.sort(Comparator.comparingDouble(Branch::score));
            return result;
        }

        private Branch branch(GrowthPort port,Edge edge,double score,boolean verifyLand) {
            var start=port.point;
            var toward=edge.path.get(1);
            if (port.split!=null) {
                var path=port.split.path;
                if (angle(toward,start,path.get(port.segment-1))<60 || angle(toward,start,path.get(port.segment))<60)
                    return null;
            }
            var builder=CellSet.builder();
            for (int i=1;i<edge.path.size();i++)
                RoadRaster.stroke(builder,edge.path.get(i-1),edge.path.get(i),RoadRaster.STANDARD.street(),null);
            var surface=builder.build();
            var joint=new RectInt(start.x()-4,start.x()+5,start.z()-4,start.z()+5);
            for (var cell:surface) {
                int x=cell.x(),z=cell.z();
                if (!joint.contains(x,z) && (nearRoad.contains(x,z) || usedEntries.contains(x,z))) return null;
                if (verifyLand && entries.contains(x,z)) return null;
            }
            if (verifyLand) {
                for (var cell:surface) if (land(cell.x(),cell.z())==null || !ownsPin(cell.x(),cell.z())) return null;
            }
            if (port.centerExit!=null) {
                surface=surface.union(stroke(centerService(),start,RoadRaster.STANDARD.main())
                        .difference(publicColumns(plots.getFirst().site)));
                score+=port.centerExit.cost;
            }
            return new Branch(port,edge.path.getLast(),edge,surface,score);
        }

        private int[] branchRuns(GridPos start,Direction direction,boolean variable) {
            if (!variable) return new int[]{48,32,20};
            int run=clearCorridor(start,direction);
            int minimum=(int)SPACING;
            if (run<minimum) return new int[0];
            int shortRun=run/2;
            return shortRun>=minimum?new int[]{run,shortRun}:new int[]{run};
        }

        private int clearCorridor(GridPos start,Direction direction) {
            int run = switch (direction) {
                case NORTH -> start.z()-area.z0()-1;
                case EAST -> area.x1()-start.x()-2;
                case SOUTH -> area.z1()-start.z()-2;
                case WEST -> start.x()-area.x0()-1;
                default -> throw new IllegalArgumentException("Street must be horizontal");
            };
            for (var plot:plots) run=Math.min(run,clearRun(start,direction,plot.bounds.expand(2)));
            for (var blocked:excluded) run=Math.min(run,clearRun(start,direction,blocked.expand(2)));
            var cross=direction.getClockWise();
            for (int distance=5;distance<=run+1;distance++) {
                var p=move(start,direction,distance);
                boolean blocked=false;
                for (int offset=-1;offset<=1;offset++) {
                    var q=move(p,cross,offset);
                    if (nearRoad.contains(q.x(),q.z()) || usedEntries.contains(q.x(),q.z())) { blocked=true; break; }
                }
                if (blocked) { run=distance-2; break; }
            }
            return run;
        }

        private int clearRun(GridPos start,Direction direction,RectInt blocked) {
            if (inside(blocked,start)) return 0;
            return switch (direction) {
                case NORTH -> start.x()>=blocked.x0() && start.x()<blocked.x1() && blocked.z1()<=start.z()
                        ? start.z()-blocked.z1() : Integer.MAX_VALUE;
                case EAST -> start.z()>=blocked.z0() && start.z()<blocked.z1() && blocked.x0()>start.x()
                        ? blocked.x0()-start.x()-1 : Integer.MAX_VALUE;
                case SOUTH -> start.x()>=blocked.x0() && start.x()<blocked.x1() && blocked.z0()>start.z()
                        ? blocked.z0()-start.z()-1 : Integer.MAX_VALUE;
                case WEST -> start.z()>=blocked.z0() && start.z()<blocked.z1() && blocked.x1()<=start.x()
                        ? start.x()-blocked.x1() : Integer.MAX_VALUE;
                default -> throw new IllegalArgumentException("Street must be horizontal");
            };
        }
    }

    private boolean house(Request r) {
        var farmFronts=new ArrayList<RectInt>();
        for (var p:plots) if (p.request.id.equals("large_farm") || p.request.id.equals("small_farm")) {
            var box=p.bounds;
            boolean alongX=p.site.outward().getStepX()==0;
            int side=alongX ? box.width()/2 : box.height()/2;
            farmFronts.add(new RectInt(box.x0()-(alongX?side:0),box.x1()+(alongX?side:0),
                    box.z0()-(alongX?0:side),box.z1()+(alongX?0:side)));
        }
        Choice best=null; GridPos access=null; Edge remove=null, replacement=null;
        double cost=Double.POSITIVE_INFINITY;
        for (var c : choices(r)) {
            var hits=streets.stream().filter(e -> intersects(e,c.box.expand(1))).toList();
            if (hits.size()>1) continue;
            var hit=hits.isEmpty()?null:hits.getFirst();
            Edge detour=null;
            if (hit!=null) {
                if (hit.a==0 || plots.stream().anyMatch(p -> p.request.role==Role.HOUSE && onEdge(hit,p.access))) continue;
                if (shortest(hit.a,hit.b,hit)>hit.length*2.5) {
                    var alt=route(nodes.get(hit.a).point,nodes.get(hit.b).point,c.box,streets.stream().filter(old -> old!=hit).toList());
                    if (alt==null || alt.length>hit.length*2) continue;
                    detour=new Edge(hit.a,hit.b,alt.path,alt.length,alt.cost);
                    var alternate=detour;
                    if (!Double.isFinite(geometry(alternate,streets.stream().filter(old -> old!=hit).toList()))) continue;
                }
            }
            for (var edge : streets) {
                var e=edge==hit?detour:edge;
                if (e==null) continue;
                for (int i=1;i<e.path.size();i++) {
                var a=e.path.get(i-1); var b=e.path.get(i);
                double t=((c.point.x()-a.x())*(b.x()-a.x())+(c.point.z()-a.z())*(b.z()-a.z()))/Math.pow(length(a,b),2);
                var foot=interpolate(a,b,Math.clamp(t,0,1));
                double len=length(c.exit,foot);
                int run=Math.max(Math.abs(foot.x()-c.exit.x()),Math.abs(foot.z()-c.exit.z()));
                int range=r.id.equals("small_house")?experiment.houseGradeRange:0;
                int coarseLimit=run-(range==0 || experiment.relaxedSlope?2:RoadRaster.STANDARD.street());
                if (len>16 || len<3 || coarseLimit<0 || Math.abs(c.exit.y()-foot.y())>coarseLimit+range
                        || land(foot.x(),foot.z())==null || !Double.isFinite(segment(adaptGrade(c,foot,coarseLimit).exit,foot,null))) continue;
                var d=c.shape.outward();
                if ((foot.x()-c.exit.x())*d.getStepX()+(foot.z()-c.exit.z())*d.getStepZ()<len*.7) continue;
                var start=move(c.exit,d,1);
                if (c.shape.projection().rectangles().stream().anyMatch(rect -> crosses(rect.translate(c.dx,c.dz),start,foot))) continue;
                if (plots.stream().anyMatch(p -> crosses(p.bounds,c.exit,foot) || p.request.role==Role.HOUSE &&
                        java.awt.geom.Line2D.linesIntersect(p.exit.x(),p.exit.z(),p.access.x(),p.access.z(),c.exit.x(),c.exit.z(),foot.x(),foot.z()))) continue;
                double score=c.score+len+(hit==null?0:5)+(detour==null?0:Math.max(0,detour.cost-hit.cost));
                // 农庄优先临长街中段，门前两侧与对街才有连续耕地。
                if (r.id.equals("large_farm") || r.id.equals("small_farm"))
                    score-=Math.min(24,Math.min(length(a,foot),length(b,foot)));
                // 只影响排序，局促地形仍允许住宅利用农庄两翼。
                if (farmFronts.stream().anyMatch(c.box::intersects)) score+=18;
                if (score<cost) {
                    var fit=fitEntry(c,foot,hit,detour,range);
                    if (fit!=null) { best=fit; access=foot; remove=hit; replacement=detour; cost=score; }
                }
                }
            }
        }
        if (best==null) return false;
        if (replacement!=null) { streets.set(streets.indexOf(remove),replacement); rerouted++; }
        else if (remove!=null) { streets.remove(remove); removed++; }
        accept(best,access);
        return true;
    }

    private static Choice adaptGrade(Choice choice,GridPos foot,int riseLimit) {
        int rise=foot.y()-choice.exit.y();
        int shift=rise-Math.clamp(rise,-riseLimit,riseLimit);
        if (shift==0) return choice;
        return new Choice(choice.request,choice.shape,choice.box,choice.dx,choice.dz,
                choice.exit.offset(0,shift,0),choice.point.offset(0,shift,0),choice.score);
    }

    // 三格接缝可能比中心线提前接街；每个候选只取一次最小必要偏移，再核算纵断面。
    private Choice fitEntry(Choice choice,GridPos foot,Edge removedEdge,Edge replacement,int range) {
        var exit=choice.exit;
        var d=choice.shape.outward();
        var line=CellSet.builder();
        RoadRaster.stroke(line,exit,foot,RoadRaster.STANDARD.entry(),null);
        var entry=line.build();
        var clip=entry.bounds().orElseThrow().expand(1);
        var local=CellSet.builder();
        for (var edge:streets) {
            var e=edge==removedEdge?replacement:edge;
            if (e==null) continue;
            for (int i=1;i<e.path.size();i++) RoadRaster.stroke(local,e.path.get(i-1),e.path.get(i),RoadRaster.STANDARD.street(),clip);
        }
        var street=local.build();
        var prior=CellSet.builder();
        for (var p:plots) if (p.request.role!=Role.CENTER)
            RoadRaster.stroke(prior,p.exit,p.access,RoadRaster.STANDARD.entry(),clip);
        var other=prior.build().difference(street).dilate4();
        int riseLimit=Math.max(Math.abs(foot.x()-exit.x()),Math.abs(foot.z()-exit.z()))
                -(experiment.relaxedSlope?2:RoadRaster.STANDARD.street());
        for (var c:entry) {
            int depth=(c.x()-exit.x())*d.getStepX()+(c.z()-exit.z())*d.getStepZ();
            if (depth<0) continue;
            if (choice.shape.projection().contains(c.x()-choice.dx,c.z()-choice.dz)) return null;
            if (!street.contains(c.x(),c.z()) && other.contains(c.x(),c.z())) return null;
            if (street.contains(c.x(),c.z())) riseLimit=Math.min(riseLimit,depth-1);
        }
        if (riseLimit<0 || Math.abs(foot.y()-exit.y())>riseLimit+range) return null;
        choice=adaptGrade(choice,foot,riseLimit);
        exit=choice.exit;
        if (foot.y()==exit.y()) return choice;
        var graph=new ArrayList<>(streets);
        if (removedEdge!=null) graph.remove(removedEdge);
        if (replacement!=null) graph.add(replacement);
        var proposed=new ArrayList<>(plots);
        proposed.add(new Plot(choice.request,choice.shape.translate(choice.dx,exit.y()-choice.shape.groundY(),choice.dz),choice.box,exit,foot));
        var preview=new Plan(nodes,graph,proposed,List.of(),0,0);
        return RoadNetwork.compile(preview,RoadRaster.STANDARD,(x,z)->grid.at(x,z).groundY()).issues().isEmpty()?choice:null;
    }

    private static boolean intersects(Edge e,RectInt r) {
        for (int i=1;i<e.path.size();i++) if (crosses(r,e.path.get(i-1),e.path.get(i))) return true;
        return false;
    }
    private static boolean onEdge(Edge e,GridPos p) { return intersects(e,new RectInt(p.x()-1,p.x()+2,p.z()-1,p.z()+2)); }
}
