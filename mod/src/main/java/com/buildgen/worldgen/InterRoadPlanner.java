package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import java.util.*;
import java.util.function.BiFunction;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

/** Search and final grading share one frozen terrain view, including locally refined steep cells. */
public final class InterRoadPlanner {
    public static final int MAX_BRIDGE=64, MAX_SEARCH_COLUMNS=1100, MAX_ATTEMPTS=8;
    private static final int STEP=PredictionGrid.STEP, OFFSET=STEP/2, MAX_GRADE=10;
    public record Port(GridPos point,Direction outward) {
        public Port { if(!outward.getAxis().isHorizontal()) throw new IllegalArgumentException("horizontal port"); }
    }
    public record Published(List<GridPos> waypoints,Map<CellSet.Cell,RoadProfile.Tile> tiles,Set<CellSet.Cell> bridge,
                            Map<ChunkPos,TerrainGrade> grade) {
        public Published {
            waypoints=List.copyOf(waypoints);tiles=Map.copyOf(tiles);bridge=Set.copyOf(bridge);grade=Map.copyOf(grade);
        }
        public Map<CellSet.Cell,RoadProfile.Tile> slice(ChunkPos pos) {
            var local=new LinkedHashMap<CellSet.Cell,RoadProfile.Tile>();
            for(int z=pos.getMinBlockZ();z<=pos.getMaxBlockZ();z++) for(int x=pos.getMinBlockX();x<=pos.getMaxBlockX();x++) {
                var cell=new CellSet.Cell(x,z); var tile=tiles.get(cell);if(tile!=null)local.put(cell,tile);
            }
            return Collections.unmodifiableMap(local);
        }
    }
    public record Result(Optional<Published> road,String reason,int expanded,long searchNs,long profileNs,long densityNs) {}

    public static final class Session {
        private final PredictionGrid grid;
        private final int coarse;
        private Session(PredictionGrid grid,int coarse) {this.grid=grid;this.coarse=coarse;}
        public int refinedColumns(){return grid.columns().size()-coarse;}
        public static Optional<Session> sample(RectInt area,BiFunction<Integer,Integer,TerrainSurvey.Sample> predict) {
            return sample(area,predict,null,null);
        }
        static Optional<Session> sample(RectInt area,BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,GridPos a,GridPos b) {
            return sampleLines(area,predict,a==null||b==null?List.<GridPos[]>of():List.<GridPos[]>of(new GridPos[]{a,b}));
        }
        static Optional<Session> sampleLines(RectInt area,BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,List<GridPos[]> lines) {
            return PredictionGrid.sample(area,MAX_SEARCH_COLUMNS,(x,z)-> {
                if(!onGrid(x,z)) throw new AssertionError("Off-grid prediction: "+x+","+z);
                return predict.apply(x,z);
            }).map(base->{
                int coarse=base.columns().size();var refine=new ArrayList<CellSet.Cell>();
                for(var s:base.columns().values()){
                    int x=s.x(),z=s.z();if(!base.supports(x+STEP,z+STEP))continue;
                    if(distanceToLines(new CellSet.Cell(x,z),lines)>STEP*2)continue;
                    var east=base.nearest(x+STEP,z);var south=base.nearest(x,z+STEP);var corner=base.nearest(x+STEP,z+STEP);
                    if(bank(s,east)||bank(s,south)||bank(east,corner)||bank(south,corner)
                            || steepLand(s,east)||steepLand(s,south)||steepLand(east,corner)||steepLand(south,corner)
                            || steepLand(s,corner)||steepLand(east,south))refine.add(new CellSet.Cell(x,z));
                }
                refine.sort(Comparator.comparingDouble((CellSet.Cell c)->distanceToLines(c,lines))
                        .thenComparingInt(CellSet.Cell::x).thenComparingInt(CellSet.Cell::z));
                // Bank and slope cells share a single frozen set of chunk centres across all port pairs.
                return new Session(base.refineRoad(refine,Math.min(MAX_SEARCH_COLUMNS,coarse+96),predict),coarse);
            });
        }
        private static boolean bank(TerrainSurvey.Sample a,TerrainSurvey.Sample b){
            return a.valid() && b.valid() && a.dryCandidate()!=b.dryCandidate() && !ocean(a) && !ocean(b);
        }
        private static boolean steepLand(TerrainSurvey.Sample a,TerrainSurvey.Sample b){
            return a.dryCandidate() && b.dryCandidate() && !ocean(a) && !ocean(b)
                    && HighlandRoute.steep(new GridPos(a.x(),a.floorY(),a.z()),new GridPos(b.x(),b.floorY(),b.z()));
        }
        private static double distanceToLine(CellSet.Cell c,GridPos a,GridPos b){
            if(a==null||b==null)return 0;
            double dx=b.x()-a.x(),dz=b.z()-a.z(),x=c.x()+OFFSET-a.x(),z=c.z()+OFFSET-a.z();
            double t=Math.clamp((x*dx+z*dz)/Math.max(1,dx*dx+dz*dz),0,1);
            return Math.hypot(x-t*dx,z-t*dz);
        }
        private static double distanceToLines(CellSet.Cell c,List<GridPos[]> lines){
            if(lines.isEmpty())return 0;
            double best=Double.POSITIVE_INFINITY;
            for(var line:lines)best=Math.min(best,distanceToLine(c,line[0],line[1]));
            return best;
        }
        public Collection<TerrainSurvey.Sample> columns(){return grid.columns().values();}
        PredictionGrid grid(){return grid;}
        public OptionalInt portY(int x,int z) {
            if(!grid.supports(x,z)) return OptionalInt.empty();
            var est=grid.at(x,z);
            return est.missing() || !est.dry()?OptionalInt.empty():OptionalInt.of(est.groundY());
        }
    }

    private record Node(int x,int z) {}
    private record Path(List<Node> points,double cost) {}
    private record Open(Node p,double score,double cost) {}
    private static final int[][] MOVES={{1,0},{0,-1},{0,1},{-1,0},{1,1},{1,-1},{-1,1},{-1,-1}};
    private record Crossing(int lo,int hi,int y) {}
    private record Fit(List<GridPos> points,Set<CellSet.Cell> bridge) {}
    private record Search(List<Node> points,int expanded) {}
    private static final class Reject extends RuntimeException {Reject(String reason){super(reason);}}

    public static boolean onGrid(int x,int z){return Math.floorMod(x,STEP)==OFFSET && Math.floorMod(z,STEP)==OFFSET;}
    private static Node node(GridPos p){return new Node(p.x(),p.z());}
    private static int distance(Node a,Node b){return Math.abs(a.x-b.x)+Math.abs(a.z-b.z);}
    private static int low(int n){return (int)(Math.floorDiv((long)n-OFFSET,STEP)*STEP+OFFSET);}

    public static Result solve(Port from,Port to,List<RectInt> obstacles,Session session) {
        return solve(from,to,obstacles,session,true);
    }

    static Result solve(Port from,Port to,List<RectInt> obstacles,Session session,boolean smooth) {
        long start=System.nanoTime(),searchNs=0,profileNs=0,densityNs=0;int expanded=0;
        String reason="no_grid_route";
        try {
            var search=search(from,to,obstacles,session.grid,smooth);
            searchNs=System.nanoTime()-start;expanded=search.expanded;
            if(search.points.isEmpty()) return new Result(Optional.empty(),reason,expanded,searchNs,0,0);
            start=System.nanoTime();
            var fit=fit(search.points,from,to,session.grid);
            var line=fit.points;
            RoadNetwork.Result network=null;
            if(smooth){
                var direct=simplify(line,fit.bridge,obstacles,session.grid);
                for(var candidate:new LinkedHashSet<>(List.of(round(direct,fit.bridge,obstacles,session.grid),direct))){
                    var curved=RoadNetwork.compile(skeleton(candidate),RoadRaster.STANDARD,(x,z)->ground(session.grid,x,z));
                    if(curved.issues().isEmpty() && curved.tiles().keySet().containsAll(fit.bridge)
                            && RuntimeRoads.preservesJoin(curved.tiles(),from) && RuntimeRoads.preservesJoin(curved.tiles(),to)){
                        network=curved;line=candidate;break;
                    }
                }
            }
            if(network==null)network=RoadNetwork.compile(skeleton(line),RoadRaster.STANDARD,(x,z)->ground(session.grid,x,z));
            if(!network.issues().isEmpty()) throw new Reject("profile: "+network.issues().getFirst());
            if(!network.tiles().keySet().containsAll(fit.bridge)) throw new Reject("missing three-wide bridge footprint");
            for(var e:network.tiles().entrySet()) {
                var c=e.getKey();var tile=e.getValue();var p=new Node(c.x(),c.z());
                if(blocked(p,obstacles,0)) throw new Reject("plot conflict "+p);
                var s=sample(session.grid,p);
                if(ocean(s)) throw new Reject("ocean model at "+p);
                var estimate=session.grid.at(p.x,p.z);
                if(estimate.missing() || !s.valid()) throw new Reject("missing grid support "+p);
                if(fit.bridge.contains(c)) {
                    int top=estimate.dry()?estimate.groundY():s.surfaceY();
                    if(tile.surface()!=RoadProfile.Surface.FULL || tile.blockY()<top)
                        throw new Reject("bridge model clearance at "+p);
                } else {
                    if(!estimate.dry()) throw new Reject("predicted wet road outside bridge at "+p);
                    if(Math.abs(tile.blockY()+1-estimate.groundY())>MAX_GRADE) throw new Reject("model cut/fill at "+p);
                }
            }
            profileNs=System.nanoTime()-start;start=System.nanoTime();
            var grade=grades(network.tiles(),fit.bridge,obstacles);
            densityNs=System.nanoTime()-start;
            return new Result(Optional.of(new Published(line,network.tiles(),fit.bridge,grade)),"grid_model_only",expanded,searchNs,profileNs,densityNs);
        } catch(Reject e) {
            reason=e.getMessage();
            if(searchNs==0)searchNs=System.nanoTime()-start;
            else if(profileNs==0)profileNs=System.nanoTime()-start;
        }
        return new Result(Optional.empty(),reason,expanded,searchNs,profileNs,densityNs);
    }

    /** Test the swept road, not its axis-aligned bounding box. The grid cannot request extra noise columns. */
    private static boolean visible(GridPos a,GridPos b,Set<CellSet.Cell> bridge,List<RectInt> obstacles,PredictionGrid grid){
        int dx=b.x()-a.x(),dz=b.z()-a.z();double norm=(double)dx*dx+(double)dz*dz;
        if(norm==0 || Math.abs(b.y()-a.y())*2+4>Math.max(Math.abs(dx),Math.abs(dz)))return false;
        var mask=CellSet.builder();RoadRaster.stroke(mask,a,b,RoadRaster.STANDARD.street(),null);
        for(var p:mask.build()){
            if(bridge.contains(p)||!grid.supports(p.x(),p.z())||blocked(new Node(p.x(),p.z()),obstacles,0))return false;
            var sample=grid.nearest(p.x(),p.z());var h=grid.at(p.x(),p.z());
            if(!sample.valid()||ocean(sample)||!h.dry()||h.missing())return false;
            double t=Math.clamp(((p.x()-a.x())*dx+(p.z()-a.z())*dz)/norm,0,1);
            if(Math.abs(h.groundY()-(a.y()+t*(b.y()-a.y())))>MAX_GRADE)return false;
        }
        return true;
    }

    static List<GridPos> simplify(List<GridPos> line,Set<CellSet.Cell> bridge,List<RectInt> obstacles,PredictionGrid grid){
        if(line.size()<5)return line;
        var out=new ArrayList<GridPos>();out.add(line.getFirst());
        for(int i=1;i<line.size()-1;){
            var a=line.get(i);out.add(a);int end=i+1;
            // Keep both port leads and the sections immediately adjoining a bridge intact.
            while(end<line.size()-2 && !bridge.contains(new CellSet.Cell(line.get(end).x(),line.get(end).z()))
                    && distance(node(a),node(line.get(end+1)))<=STEP*4)end++;
            while(end>i+1 && !visible(a,line.get(end),bridge,obstacles,grid))end--;
            i=end;
        }
        out.add(line.getLast());return List.copyOf(out);
    }

    /** Quadratic fillets; the flat landing at each bend is shared by its short chords. */
    static List<GridPos> round(List<GridPos> line,Set<CellSet.Cell> bridge,List<RectInt> obstacles,PredictionGrid grid){
        var result=new ArrayList<GridPos>();result.add(line.getFirst());
        for(int i=1;i+1<line.size();i++){
            var a=line.get(i-1);var b=line.get(i);var c=line.get(i+1);
            double left=Math.hypot(a.x()-b.x(),a.z()-b.z()),right=Math.hypot(c.x()-b.x(),c.z()-b.z());
            double ux=(a.x()-b.x())/left,uz=(a.z()-b.z())/left,vx=(c.x()-b.x())/right,vz=(c.z()-b.z())/right;
            int radius=(int)Math.min(STEP/2,Math.min(left*.4,right*.4));
            radius=(int)Math.min(radius,Math.min(left-2*Math.abs(a.y()-b.y())-5,right-2*Math.abs(c.y()-b.y())-5));
            if(Math.abs(ux*vz-uz*vx)<.08 || radius<4 || bridge.contains(new CellSet.Cell(b.x(),b.z()))){result.add(b);continue;}
            var arc=new ArrayList<GridPos>();int steps=Math.max(2,(radius+2)/3);
            for(int j=0;j<=steps;j++){
                double t=(double)j/steps;
                double in=radius*(1-t)*(1-t),out=radius*t*t;
                var p=b.offset((int)Math.round(ux*in+vx*out),0,(int)Math.round(uz*in+vz*out));
                if(arc.isEmpty() || !p.equals(arc.getLast()))arc.add(p);
            }
            var footprint=CellSet.builder();
            for(int j=1;j<arc.size();j++)RoadRaster.stroke(footprint,arc.get(j-1),arc.get(j),RoadRaster.STANDARD.street(),null);
            boolean safe=true;
            for(var p:footprint.build()){
                if(bridge.contains(p) || blocked(new Node(p.x(),p.z()),obstacles,0) || !grid.supports(p.x(),p.z())){safe=false;break;}
                var h=grid.at(p.x(),p.z());var s=grid.nearest(p.x(),p.z());
                if(!s.valid() || ocean(s) || h.missing() || !h.dry() || Math.abs(h.groundY()-b.y())>MAX_GRADE){safe=false;break;}
            }
            if(safe)result.addAll(arc);else result.add(b);
        }
        result.add(line.getLast());return List.copyOf(result);
    }

    public static Map<ChunkPos,TerrainGrade> grades(Map<CellSet.Cell,RoadProfile.Tile> tiles,Set<CellSet.Cell> bridge,List<RectInt> obstacles) {
        var land=new HashMap<>(tiles);bridge.forEach(land::remove);
        var grade=VillageGradePlan.roads(new RoadNetwork.Result(land,List.of())).compile();
        for(var e:grade.entrySet()) for(int z=e.getKey().getMinBlockZ();z<=e.getKey().getMaxBlockZ();z++)
            for(int x=e.getKey().getMinBlockX();x<=e.getKey().getMaxBlockX();x++)
                if(bridge.contains(new CellSet.Cell(x,z)) || blocked(new Node(x,z),obstacles,0)) e.getValue().set(x,z,0,0);
        return grade;
    }

    private static double heuristic(Node p,Node end,boolean diagonal){return diagonal?Math.hypot(p.x-end.x,p.z-end.z):distance(p,end);}
    private static Search search(Port from,Port to,List<RectInt> obstacles,PredictionGrid grid,boolean diagonal) {
        var entrances=connections(from,grid,obstacles);var exits=connections(to,grid,obstacles);
        if(entrances.isEmpty() || exits.isEmpty()) throw new Reject("no geometric port connection to dry model node");
        var pq=new PriorityQueue<>(Comparator.comparingDouble(Open::score).thenComparingInt(o->o.p.x).thenComparingInt(o->o.p.z));
        var prev=new HashMap<Node,Node>();var scores=new HashMap<Node,Double>();
        for(var e:entrances.entrySet()) {
            double length=e.getValue().cost;scores.put(e.getKey(),length);
            pq.add(new Open(e.getKey(),length+heuristic(e.getKey(),node(to.point),diagonal),length));
        }
        int expanded=0;Node best=null;double bestCost=Double.POSITIVE_INFINITY;
        while(!pq.isEmpty()) {
            var current=pq.remove();var p=current.p;
            if(current.cost!=scores.getOrDefault(p,Double.POSITIVE_INFINITY))continue;
            if(current.score>=bestCost)break;
            expanded++;
            if(exits.containsKey(p)) {
                double cost=current.cost+exits.get(p).cost;
                if(cost<bestCost){best=p;bestCost=cost;}
            }
            for(int k=0;k<(diagonal?8:4);k++) {
                int ux=MOVES[k][0],uz=MOVES[k][1];
                boolean fine=grid.roadNode(p.x+ux*16,p.z+uz*16);
                if(!fine && !onGrid(p.x,p.z))continue;
                int step=fine?16:STEP;
                int dx=ux*step,dz=uz*step;
                var mid=new Node(p.x+dx,p.z+dz);if(!grid.supports(mid.x,mid.z))continue;
                var col=sample(grid,mid);if(!col.valid() || ocean(col))continue;
                boolean crossing=!col.dryCandidate();
                if(k>=4 && crossing)continue;
                var q=mid;
                // One wet coarse node can become several consecutive wet chunk centres. Cross only
                // along the same axis; fit() still measures the full three-wide bank-to-bank span.
                while(!col.dryCandidate() && col.valid() && !ocean(col) && distance(p,q)<=MAX_BRIDGE){
                    // The opposite bank may still use the coarse grid when refinement is exhausted.
                    int stride=grid.roadNode(q.x+ux*16,q.z+uz*16)?16:STEP;
                    if(stride==STEP && !onGrid(q.x,q.z))break;
                    q=new Node(q.x+ux*stride,q.z+uz*stride);
                    if(!grid.supports(q.x,q.z)||!(onGrid(q.x,q.z)||grid.roadNode(q.x,q.z)))break;
                    col=sample(grid,q);
                }
                if(!dryNode(grid,q))continue;
                int y=ground(grid,p.x,p.z),y2=ground(grid,q.x,q.z),rise=Math.abs(y-y2);
                double length=Math.hypot(q.x-p.x,q.z-p.z);
                if(rise>length/2)continue;
                double score=current.cost+length+rise*2+(crossing?STEP*3:0);
                if(score>=scores.getOrDefault(q,Double.POSITIVE_INFINITY))continue;
                if(k<4?!clear(p,q,obstacles):!visible(new GridPos(p.x,y,p.z),new GridPos(q.x,y2,q.z),Set.of(),obstacles,grid))continue;
                scores.put(q,score);prev.put(q,p);
                pq.add(new Open(q,score+heuristic(q,node(to.point),diagonal),score));
            }
        }
        if(best==null)return new Search(List.of(),expanded);
        var nodes=new ArrayList<Node>();for(var q=best;q!=null;q=prev.get(q))nodes.add(q);
        Collections.reverse(nodes);
        var result=new ArrayList<>(entrances.get(nodes.getFirst()).points);
        for(int i=1;i<nodes.size();i++)result.add(nodes.get(i));
        var tail=exits.get(best).points;
        for(int i=tail.size()-2;i>=0;i--)result.add(tail.get(i));
        return new Search(List.copyOf(result),expanded);
    }

    // Both ends must pay for climbing and crossing water; otherwise a long elbow bypasses the refined graph.
    private static double connectionCost(List<Node> path,Port port,PredictionGrid grid){
        double cost=0;int y=port.point.y();boolean wet=false;
        for(int i=1;i<path.size();i++){
            var a=path.get(i-1);var b=path.get(i);
            int dx=Integer.signum(b.x-a.x),dz=Integer.signum(b.z-a.z),run=distance(a,b);
            for(int j=0;j<run;){
                int step=Math.min(16,run-j);j+=step;
                int x=a.x+dx*j,z=a.z+dz*j;var h=grid.at(x,z);
                if(h.missing())return Double.POSITIVE_INFINITY;
                if(!h.dry() && !wet)cost+=3*STEP;
                wet=!h.dry();int next=ground(grid,x,z);int rise=Math.abs(next-y);
                cost+=step+2*rise+Math.max(0,rise*2-step)*4;y=next;
            }
        }
        return cost;
    }

    private static Map<Node,Path> connections(Port port,PredictionGrid grid,List<RectInt> obstacles) {
        var result=new TreeMap<Node,Path>(Comparator.comparingInt(Node::x).thenComparingInt(Node::z));
        var p=node(port.point);
        for(int x=low(p.x)-STEP;x<=low(p.x)+2*STEP;x+=16) for(int z=low(p.z)-STEP;z<=low(p.z)+2*STEP;z+=16) {
            var q=new Node(x,z);if(!dryNode(grid,q))continue;
            if(!onGrid(x,z) && distance(p,q)>STEP)continue;
            if(grid.roadNode(x,z) && Math.abs(ground(grid,x,z)-port.point.y())>distance(p,q)/2+MAX_GRADE)continue;
            for(int lead:new int[]{4,12,24}) {
                var start=move(p,port.outward,lead);
                if((q.x-start.x)*port.outward.getStepX()+(q.z-start.z)*port.outward.getStepZ()<0)continue;
                for(var elbow:List.of(new Node(start.x,q.z),new Node(q.x,start.z))) {
                    var path=new ArrayList<Node>();for(var n:List.of(p,start,elbow,q))if(path.isEmpty()||!path.getLast().equals(n))path.add(n);
                    if(path.size()>1 && path.stream().allMatch(n->grid.supports(n.x,n.z)) && clear(path,obstacles)) {
                        var old=result.get(q);double cost=connectionCost(path,port,grid);
                        if(Double.isFinite(cost) && (old==null || cost<old.cost))result.put(q,new Path(List.copyOf(path),cost));
                    }
                }
            }
        }
        return result;
    }

    private static Fit fit(List<Node> path,Port from,Port to,PredictionGrid grid) {
        var points=new ArrayList<Node>();points.add(path.getFirst());
        for(int k=1;k<path.size();k++) {
            var a=path.get(k-1);var b=path.get(k);int dx=Integer.signum(b.x-a.x),dz=Integer.signum(b.z-a.z);
            int count=Math.max(Math.abs(b.x-a.x),Math.abs(b.z-a.z));
            for(int i=1;i<=count;i++)points.add(new Node(a.x+i*dx,a.z+i*dz));
        }
        int n=points.size();boolean[] wet=new boolean[n];int[] heights=new int[n];
        for(int i=0;i<n;i++) {
            var p=points.get(i);var est=grid.at(p.x,p.z);
            heights[i]=est.dry()?est.groundY():sample(grid,p).surfaceY();
            for(int j:new int[]{i-1,i+1}) if(j>=0&&j<n) {
                var q=points.get(j);int sx=q.z-p.z,sz=q.x-p.x;
                for(int side=-1;side<=1;side++) {
                    var c=new Node(p.x+side*sx,p.z+side*sz);var col=sample(grid,c);var h=grid.at(c.x,c.z);
                    if(h.missing() || !col.valid() || ocean(col))throw new Reject("model unavailable/ocean at "+c);
                    wet[i]|=!h.dry();heights[i]=Math.max(heights[i],h.dry()?h.groundY():col.surfaceY());
                }
            }
        }
        var fixed=new TreeMap<Integer,Integer>();fixed.put(0,from.point.y());fixed.put(n-1,to.point.y());
        var spans=new ArrayList<Crossing>();var deck=new HashSet<CellSet.Cell>();
        for(int i=0;i<n;i++) if(wet[i]) {
            int end=i;while(end+1<n&&wet[end+1])end++;
            int a=i-1,b=end+1;
            if(a<=0 || b>=n-1 || end-i>MAX_BRIDGE)throw new Reject("model crossing too long/no bank at "+points.get(i));
            var p=points.get(a);var q=points.get(b);
            if((p.x!=q.x&&p.z!=q.z)||distance(p,q)!=b-a)throw new Reject("model crossing not straight at "+points.get(i));
            // Grade the dry landings, not the river. Only a short crossing needs bank rows
            // in the deck rectangle to keep its longitudinal axis unambiguous.
            int lo=i,hi=end;
            if(hi-lo+1<=RoadRaster.STANDARD.street()){lo=a;hi=b;}
            int minimum=Arrays.stream(heights,lo,hi+1).max().orElseThrow()+1;
            int y=Math.max(minimum,(heights[a]+heights[b]+1)/2);
            if(Math.abs(y-heights[a])>MAX_GRADE||Math.abs(y-heights[b])>MAX_GRADE)throw new Reject("model bridge approach fill");
            int dx=Integer.signum(q.x-p.x),dz=Integer.signum(q.z-p.z);
            for(int j=lo;j<=hi;j++)for(int side=-1;side<=1;side++) {
                var c=points.get(j);deck.add(new CellSet.Cell(c.x+side*dz,c.z+side*dx));
            }
            spans.add(new Crossing(a,b,y));fixed.put(a,y);fixed.put(b,y);i=end;
        }
        var stops=new TreeSet<>(fixed.keySet());
        for(int i=1,last=0;i<n-1;i++) {
            int index=i;
            if(spans.stream().anyMatch(s->index>=s.lo&&index<=s.hi))continue;
            var u=points.get(i-1);var v=points.get(i+1);
            var p=points.get(i);
            if(p.x-u.x!=v.x-p.x || p.z-u.z!=v.z-p.z || i-last>=24) {stops.add(i);last=i;}
        }
        var alignment=new ArrayList<GridPos>();
        for(int i:stops) {
            var p=points.get(i);int y=fixed.getOrDefault(i,ground(grid,p.x,p.z));
            if(!fixed.containsKey(i)) {
                int lo=Integer.MIN_VALUE/2,hi=Integer.MAX_VALUE/2;
                for(var e:fixed.entrySet()) {int reach=Math.max(0,(Math.abs(i-e.getKey())-3)/2);lo=Math.max(lo,e.getValue()-reach);hi=Math.min(hi,e.getValue()+reach);}
                if(lo<=hi)y=Math.clamp(y,lo,hi);
            }
            alignment.add(new GridPos(p.x,y,p.z));
        }
        return new Fit(List.copyOf(alignment),Set.copyOf(deck));
    }

    private static boolean clear(List<Node> points,List<RectInt> obstacles){for(int i=1;i<points.size();i++)if(!clear(points.get(i-1),points.get(i),obstacles))return false;return true;}
    private static boolean clear(Node a,Node b,List<RectInt> obstacles) {
        if(a.x!=b.x&&a.z!=b.z)return false;
        var box=new RectInt(Math.min(a.x,b.x)-1,Math.max(a.x,b.x)+2,Math.min(a.z,b.z)-1,Math.max(a.z,b.z)+2);
        return obstacles.stream().noneMatch(box::intersects);
    }
    private static boolean blocked(Node p,List<RectInt> obstacles,int pad){return obstacles.stream().anyMatch(r->p.x>=r.x0()-pad&&p.x<r.x1()+pad&&p.z>=r.z0()-pad&&p.z<r.z1()+pad);}
    private static Node move(Node p,Direction d,int n){return new Node(p.x+d.getStepX()*n,p.z+d.getStepZ()*n);}
    private static TerrainSurvey.Sample sample(PredictionGrid grid,Node p){if(!grid.supports(p.x,p.z))throw new Reject("outside frozen grid at "+p);return grid.nearest(p.x,p.z);}
    private static boolean dryNode(PredictionGrid grid,Node p){
        int half=RoadRaster.STANDARD.street()/2;
        if(!(onGrid(p.x,p.z)||grid.roadNode(p.x,p.z)) || !grid.supports(p.x-half,p.z-half)
                || !grid.supports(p.x+half,p.z+half))return false;
        var col=sample(grid,p);
        return col.dryCandidate()&&!ocean(col);
    }
    private static boolean ocean(TerrainSurvey.Sample col){return col.biome().map(h->h.is(net.minecraft.tags.BiomeTags.IS_OCEAN)||h.unwrapKey().map(k->Set.of("ocean","deep_ocean","cold_ocean","deep_cold_ocean","frozen_ocean","deep_frozen_ocean","lukewarm_ocean","deep_lukewarm_ocean","warm_ocean").contains(k.location().getPath())).orElse(false)).orElse(false);}
    private static int ground(PredictionGrid grid,int x,int z){var s=sample(grid,new Node(x,z));var e=grid.at(x,z);return e.dry()&&!e.missing()?e.groundY():s.surfaceY();}
    private static VillageSkeleton.Plan skeleton(List<GridPos> path) {
        var nodes=new ArrayList<VillageSkeleton.Node>();var edges=new ArrayList<VillageSkeleton.Edge>();
        for(int i=0;i<path.size();i++) {
            var p=path.get(i);nodes.add(new VillageSkeleton.Node("waypoint-"+i,VillageSkeleton.Role.JUNCTION,p));
            if(i>0){var q=path.get(i-1);double d=distance(node(p),node(q));edges.add(new VillageSkeleton.Edge(i-1,i,List.of(q,p),d,d));}
        }
        return new VillageSkeleton.Plan(nodes,edges,List.of(),List.of(),0,0);
    }
}
