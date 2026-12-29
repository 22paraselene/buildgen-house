package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import com.buildgen.geom.CellSet;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import java.util.*;
import java.util.function.BiFunction;
import net.minecraft.core.Direction;

/** 二维草案。标高为行走首格；连线是中心线，不是已验收的方块施工清单。 */
public final class VillageSkeleton {
    public enum Role { CENTER, LANDMARK, PUBLIC, JUNCTION, HOUSE }
    public record Request(String id, Role role) {
        public Request {
            if (id.isBlank() || role==null || role==Role.JUNCTION) throw new IllegalArgumentException("Invalid plot");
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
    }
    private record Choice(Request request,BuildingSite shape,RectInt box,int dx,int dz,GridPos exit,GridPos point,double score) {}
    private static final List<Direction> SIDES=List.of(Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST);
    private final PredictionGrid grid;
    private final RectInt area;
    private final BiFunction<String,Direction,BuildingSite> factory;
    private final List<Node> nodes=new ArrayList<>();
    private final List<Plot> plots=new ArrayList<>();
    private final List<Edge> streets=new ArrayList<>();
    private final List<String> missing=new ArrayList<>();
    private final List<RectInt> excluded=new ArrayList<>();
    private final GridPos center;
    private int high,removed,rerouted;

    private VillageSkeleton(VillagePredictor.Result survey,BiFunction<String,Direction,BuildingSite> factory) {
        grid=survey.grid().orElseThrow();
        this.factory=factory;
        var anchor=survey.site().orElseThrow().center();
        center=new GridPos(anchor.x(),anchor.floorY(),anchor.z());
        high=center.y();
        var xs=grid.columns().values().stream().mapToInt(TerrainSurvey.Sample::x).summaryStatistics();
        var zs=grid.columns().values().stream().mapToInt(TerrainSurvey.Sample::z).summaryStatistics();
        area=new RectInt(xs.getMin(),xs.getMax()+1,zs.getMin(),zs.getMax()+1);
        int half=PredictionGrid.STEP/2;
        for (var s : grid.columns().values()) if (!s.dryCandidate() || s.biome().map(VillagePredictor::waterBiome).orElse(false)) {
            // 最近支点在等距时取较小坐标。矩形相交能检出固定间距抽查漏掉的切角。
            excluded.add(new RectInt(s.x()-half+1,s.x()+half+1,s.z()-half+1,s.z()+half+1));
        }
    }

    public static Optional<Plan> plan(VillagePredictor.Result survey,List<Request> requests,
                                      BiFunction<String,Direction,BuildingSite> factory) {
        if (requests.stream().filter(r -> r.role==Role.CENTER).count()!=1) throw new IllegalArgumentException("One center required");
        if (survey.status()!=VillagePredictor.Status.SELECTED) return Optional.empty();
        var planner=new VillageSkeleton(survey,factory);
        return Optional.of(planner.build(requests));
    }

    private Plan build(List<Request> requests) {
        var ordered=requests.stream().sorted(Comparator.comparing(Request::role)).toList();
        for (var r : ordered) {
            if (r.role==Role.HOUSE) continue;
            if (nodes.isEmpty() && r.role!=Role.CENTER) { missing.add(r.id); continue; }
            var candidates=choices(r);
            boolean placed=false;
            for (var c : candidates) {
                if (r.role!=Role.CENTER && !reachableWith(c)) continue;
                accept(c,c.point);
                nodes.add(new Node(r.id,r.role,c.point));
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
        var houses=ordered.stream().filter(r -> r.role==Role.HOUSE).sorted(Comparator.comparingInt(
                (Request r) -> factory.apply(r.id,Direction.NORTH).projection().size()).reversed()).toList();
        for (var r : houses) if (streets.isEmpty() || !house(r)) missing.add(r.id);
        prune();
        return new Plan(nodes,streets,plots,missing,removed,rerouted);
    }

    // 新地块不能封住先选地标的唯一上山走廊。只检查节点，不展开道路方块。
    private boolean reachableWith(Choice c) {
        var reached=new HashSet<Integer>();
        for (int i=1;i<nodes.size();i++) if (nodes.get(i).role==Role.JUNCTION &&
                route(center,nodes.get(i).point,c.box)!=null) reached.add(i);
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

    private GridPos land(int x,int z) {
        if (!area.contains(x,z)) return null;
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
        var result=new ArrayList<Choice>();
        boolean square=r.role==Role.CENTER;
        for (var facing : SIDES) {
            var shape=factory.apply(r.id,facing);
            if (!shape.obstructions().isEmpty()) continue;
            var box=shape.projection().union(shape.landing()).union(shape.approach()).bounds().orElseThrow();
            var exits=shape.approach().difference(shape.landing());
            if (exits.isEmpty()) continue;
            var door=exits.iterator().next();
            int step=8;
            for (int z=square?center.z():area.z0()+box.height()/2;z<(square?center.z()+1:area.z1());z+=step)
                for (int x=square?center.x():area.x0()+box.width()/2;x<(square?center.x()+1:area.x1());x+=step) {
                    int dx=x-box.x0()-box.width()/2, dz=z-box.z0()-box.height()/2;
                    var rect=box.translate(dx,dz);
                    if (rect.intersection(area).filter(rect::equals).isEmpty()) continue;
                    var padded=rect.expand(2);
                    if (plots.stream().anyMatch(p -> p.bounds.intersects(padded) || crosses(padded,p.exit,p.access))
                            || nodes.stream().anyMatch(n -> inside(padded,n.point))) continue;
                    var mid=land(x,z);
                    if (mid==null) continue;
                    int min=mid.y(),max=min;
                    boolean dry=true;
                    for (int bx : new int[]{rect.x0(),x,rect.x1()-1}) for (int bz : new int[]{rect.z0(),z,rect.z1()-1}) {
                        var h=land(bx,bz);
                        if (h==null) dry=false;
                        else { min=Math.min(min,h.y()); max=Math.max(max,h.y()); }
                    }
                    if (!dry) continue;
                    var exit=new GridPos(door.x()+dx,mid.y(),door.z()+dz);
                    var point=exit;
                    while (inside(padded,point)) point=move(point,shape.outward(),1);
                    var access=point;
                    if (land(point.x(),point.z())==null || plots.stream().anyMatch(p -> crosses(p.bounds.expand(1),exit,access))) continue;
                    var local=relief(mid,Math.max(4,Math.min(rect.width(),rect.height())/2));
                    double distance=length(center,point);
                    double score=(max-min)*1.5+local.roughness*5+distance*.12;
                    if (r.role==Role.LANDMARK) {
                        score-=4*Math.clamp(mid.y()-center.y(),-12,24)+2*relief(mid,24).prominence;
                        score+=length(center,point)-length(center,exit);
                    } else if (!square) {
                        score+=Math.max(0,mid.y()-high)*2+relief(mid,16).roughness*3;
                        if (r.role==Role.PUBLIC) score+=Math.abs(distance-38)+Math.max(0,24-nearest(point))*2;
                    }
                    result.add(new Choice(r,shape,rect,dx,dz,exit,square?center:point,score));
                }
            if (square && !result.isEmpty()) break;
        }
        result.sort(Comparator.comparingDouble(Choice::score));
        return result;
    }

    private double nearest(GridPos p) { return nodes.stream().mapToDouble(n -> length(n.point,p)).min().orElse(0); }
    private static boolean inside(RectInt r,GridPos p) { return r.contains(p.x(),p.z()); }

    private void junctions() {
        var box=plots.getFirst().bounds;
        for (var d : SIDES) {
            var p=center;
            while (inside(box.expand(3),p)) p=move(p,d,1);
            var q=land(p.x(),p.z());
            if (q==null || nearest(q)<6 || !Double.isFinite(segment(center,q,null))) continue;
            nodes.add(new Node(d.getName(),Role.JUNCTION,q));
        }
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
        return new java.awt.geom.Rectangle2D.Double(r.x0()-.5,r.z0()-.5,r.width(),r.height()).intersectsLine(a.x(),a.z(),b.x(),b.z());
    }

    private double segment(GridPos a,GridPos b,RectInt extra) {
        double len=length(a,b);
        int run=Math.max(Math.abs(a.x()-b.x()),Math.abs(a.z()-b.z()));
        int landing=RoadRaster.STANDARD.street();
        if (run<3 || Math.abs(a.y()-b.y())>run-landing || extra!=null && crosses(extra.expand(1),a,b)) return Double.POSITIVE_INFINITY;
        for (var r : excluded) if (crosses(r,a,b)) return Double.POSITIVE_INFINITY;
        for (var p : plots) {
            if (p.request.role==Role.CENTER && (a.equals(center)||b.equals(center))) continue;
            if (crosses(p.bounds.expand(1),a,b)) return Double.POSITIVE_INFINITY;
            if (p.request.role==Role.HOUSE && java.awt.geom.Line2D.linesIntersect(a.x(),a.z(),b.x(),b.z(),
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

    private Edge route(GridPos a,GridPos b,RectInt extra,List<Edge> graph) {
        double cost=segment(a,b,extra);
        Edge best=Double.isFinite(cost) ? new Edge(-1,-1,List.of(a,b),length(a,b),cost) : null;
        double bestScore=best==null ? Double.POSITIVE_INFINITY : cost+geometry(best,graph);
        if (!Double.isFinite(bestScore)) best=null;
        if (best!=null && bestScore<=best.length*1.2) return best;
        var mid=interpolate(a,b,.5);
        var bends=new ArrayList<GridPos>();
        for (var d : SIDES) for (int off : new int[]{16,32}) bends.add(move(mid,d,off));
        if (!graph.isEmpty()) for (var d : SIDES) for (int off : new int[]{6,10}) bends.add(move(mid,d,off));
        // 可沿建筑一侧先走直段，再向相邻节点转向；中点偏移未必能绕开狭长教堂。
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
            if (l>length(a,b)*2.5+8 || angle(a,p,b)<(graph.isEmpty()?45:90)) continue;
            double value=segment(a,p,extra)+segment(p,b,extra)+4+penalty(angle(a,p,b));
            if (value>=bestScore) continue;
            var trial=new Edge(-1,-1,List.of(a,p,b),l,value);
            double score=value+geometry(trial,graph);
            if (score<bestScore) { best=trial; bestScore=score; }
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
            var e=piece(0,i,List.of(center,nodes.get(i).point));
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
                    if (plots.stream().anyMatch(p -> p.request.role==Role.HOUSE && onEdge(e,p.access))) continue;
                    streets.remove(e);
                }
                nodes.remove(i);
                streets.replaceAll(e -> new Edge(e.a>id?e.a-1:e.a,e.b>id?e.b-1:e.b,e.path,e.length,e.cost));
                changed=true;
            }
        } while (changed);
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
                if (len>16 || len<3 || Math.abs(c.exit.y()-foot.y())>Math.max(Math.abs(foot.x()-c.exit.x()),Math.abs(foot.z()-c.exit.z()))-2
                        || land(foot.x(),foot.z())==null || !Double.isFinite(segment(c.exit,foot,null))) continue;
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
                if (score<cost && fitsEntry(c,foot,hit,detour)) { best=c; access=foot; remove=hit; replacement=detour; cost=score; }
                }
            }
        }
        if (best==null) return false;
        if (replacement!=null) { streets.set(streets.indexOf(remove),replacement); rerouted++; }
        else if (remove!=null) { streets.remove(remove); removed++; }
        accept(best,access);
        return true;
    }

    // 三格路口的近侧可能比中心线提前两排接街，必须用实际接缝核算剩余坡长。
    private boolean fitsEntry(Choice choice,GridPos foot,Edge removedEdge,Edge replacement) {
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
        int rise=Math.abs(foot.y()-exit.y());
        for (var c:entry) {
            int depth=(c.x()-exit.x())*d.getStepX()+(c.z()-exit.z())*d.getStepZ();
            if (depth<0) continue;
            if (choice.shape.projection().contains(c.x()-choice.dx,c.z()-choice.dz)) return false;
            if (!street.contains(c.x(),c.z()) && other.contains(c.x(),c.z())) return false;
            if (street.contains(c.x(),c.z()) && depth<=rise) return false;
        }
        if (rise==0) return true;
        var graph=new ArrayList<>(streets);
        if (removedEdge!=null) graph.remove(removedEdge);
        if (replacement!=null) graph.add(replacement);
        var proposed=new ArrayList<>(plots);
        proposed.add(new Plot(choice.request,choice.shape.translate(choice.dx,exit.y()-choice.shape.groundY(),choice.dz),choice.box,exit,foot));
        var preview=new Plan(nodes,graph,proposed,List.of(),0,0);
        return RoadNetwork.compile(preview,RoadRaster.STANDARD,(x,z)->grid.at(x,z).groundY()).issues().isEmpty();
    }

    private static boolean intersects(Edge e,RectInt r) {
        for (int i=1;i<e.path.size();i++) if (crosses(r,e.path.get(i-1),e.path.get(i))) return true;
        return false;
    }
    private static boolean onEdge(Edge e,GridPos p) { return intersects(e,new RectInt(p.x()-1,p.x()+2,p.z()-1,p.z()+2)); }
}
