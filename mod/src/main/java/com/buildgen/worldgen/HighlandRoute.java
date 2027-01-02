package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import java.util.*;
import java.util.function.BiFunction;
import net.minecraft.world.level.ChunkPos;

/** A bounded final-plan correction for steep village approaches to highland plots. */
final class HighlandRoute {
    private static final int STEP=16, MIN_RISE=8, MIN_RUN=24, CORRIDOR=48, MAX_CUT=6;
    private static final double STEEP=.24, PREFERRED_GRADE=.20;
    private static final RoadRaster.Widths WIDTHS=RoadRaster.STANDARD;
    private HighlandRoute() {}

    static VillageSkeleton.Plan improve(VillageSkeleton.Plan plan,PredictionGrid grid,
            BiFunction<Integer,Integer,TerrainSurvey.Sample> predict) {
        return improve(plan,grid,predict,Math.max(0,PlainsPlanner.MAX_COLUMNS-grid.columns().size()));
    }

    /** Callers that sampled additional unused columns pass their actual remaining allowance. */
    static VillageSkeleton.Plan improve(VillageSkeleton.Plan plan,PredictionGrid grid,
            BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,int remaining) {
        if(!plan.complete() || remaining<=0 || plan.plots().stream().noneMatch(p->p.request().highland()))return plan;
        var local=new Local(grid,predict,Math.min(remaining,Math.max(0,PlainsPlanner.MAX_COLUMNS-grid.columns().size())));
        var revised=plan;
        for(int i=0;i<plan.streets().size() && local.remaining>0;i++) {
            var edge=revised.streets().get(i);
            int width=WIDTHS.trunk(revised,edge)?WIDTHS.main():WIDTHS.street();
            if(!servesHighland(revised,edge,width))continue;
            for(int j=1;j<edge.path().size();j++) {
                var a=edge.path().get(j-1);var b=edge.path().get(j);
                if(!steep(a,b))continue;
                var candidate=replace(revised,i,j,width,local);
                if(candidate!=revised) {revised=candidate;break;}
            }
        }
        return revised;
    }

    static boolean steep(GridPos a,GridPos b) {
        double run=distance(a,b);long rise=Math.abs((long)a.y()-b.y());
        return run>=MIN_RUN && rise>=MIN_RISE && rise/run>=STEEP;
    }

    private static boolean servesHighland(VillageSkeleton.Plan plan,VillageSkeleton.Edge edge,int width) {
        var mask=CellSet.builder();var path=edge.path();
        for(int j=1;j<path.size();j++)RoadRaster.stroke(mask,path.get(j-1),path.get(j),width,null);
        var cells=mask.build();
        return plan.plots().stream().anyMatch(p->p.request().highland() && cells.contains(p.access().x(),p.access().z()));
    }

    private static VillageSkeleton.Plan replace(VillageSkeleton.Plan plan,int edgeIndex,int segment,int width,Local local) {
        var old=plan.streets().get(edgeIndex);var line=old.path();var a=line.get(segment-1);var b=line.get(segment);
        if(!local.grid.supports(a.x(),a.z()) || !local.grid.supports(b.x(),b.z()))return plan;
        var keep=protectedMask(plan,edgeIndex,segment);
        var oldMask=stroke(a,b,width);
        var caps=stroke(a,a,width).union(stroke(b,b,width));
        // A fixed junction or driveway in the middle of the segment must not lose its original approach.
        if(!oldMask.difference(caps).intersection(keep).isEmpty())return plan;
        var plots=CellSet.builder();for(var plot:plan.plots())plots.add(plot.bounds());
        var detour=find(a,b,width,keep.difference(caps).union(plots.build()),local);
        if(detour.isEmpty()){trace("no route",a,b,List.of());return plan;}
        var path=new ArrayList<>(line.subList(0,segment));
        path.addAll(detour.subList(1,detour.size()-1));path.addAll(line.subList(segment,line.size()));
        var streets=new ArrayList<>(plan.streets());
        streets.set(edgeIndex,new VillageSkeleton.Edge(old.a(),old.b(),path,length(path),old.cost()));
        var next=new VillageSkeleton.Plan(plan.nodes(),streets,plan.plots(),plan.missing(),plan.removed(),plan.rerouted());
        // The caller's final compiler uses the old PredictionGrid. The new intermediate pins must also work there.
        var roads=RoadNetwork.compile(next,WIDTHS,(x,z)->local.grid.at(x,z).groundY());
        if(!roads.issues().isEmpty()){trace(roads.issues().getFirst(),a,b,detour);return plan;}
        var previous=RoadNetwork.compile(plan,WIDTHS,(x,z)->local.grid.at(x,z).groundY());
        if(!previous.issues().isEmpty())return plan;
        for(var c:keep) if(!Objects.equals(previous.tiles().get(c),roads.tiles().get(c))){trace("protected "+c,a,b,detour);return plan;}
        try { PublicSpaces.plan(next,roads); }
        catch(PublicSpaces.NoFit failure) { return plan; }
        trace("accepted",a,b,detour);return next;
    }

    private static void trace(String result,GridPos a,GridPos b,List<GridPos> path){
        org.slf4j.LoggerFactory.getLogger(HighlandRoute.class).debug("Highland approach {} -> {}: {} {}",a,b,result,path);
    }

    private static CellSet protectedMask(VillageSkeleton.Plan plan,int edgeIndex,int segment) {
        var mask=CellSet.builder();
        for(int i=0;i<plan.streets().size();i++) {
            var edge=plan.streets().get(i);var points=edge.path();int width=WIDTHS.trunk(plan,edge)?WIDTHS.main():WIDTHS.street();
            for(int j=1;j<points.size();j++) if(i!=edgeIndex || j!=segment) RoadRaster.stroke(mask,points.get(j-1),points.get(j),width,null);
        }
        for(var plot:plan.plots()) {
            mask.add(plot.bounds());
            if(plot.request().role()!=VillageSkeleton.Role.CENTER)RoadRaster.stroke(mask,plot.exit(),plot.access(),WIDTHS.entry(),null);
        }
        return mask.build();
    }

    private record Node(int x,int z,int y) { GridPos pos(){return new GridPos(x,y,z);} }
    private record EdgeKey(int ax,int az,int bx,int bz) {}
    private record QueueEntry(Node at,double score,double cost,double run) {}

    private static List<GridPos> find(GridPos a,GridPos b,int width,CellSet blocked,Local local) {
        var from=new Node(a.x(),a.z(),a.y());var to=new Node(b.x(),b.z(),b.y());
        double direct=distance(a,b), slope=Math.max(PREFERRED_GRADE,Math.min(.5,Math.abs((long)a.y()-b.y())/(2*direct)));
        double minRun=Math.abs((long)a.y()-b.y())/slope;
        if(minRun>2.5*direct)return List.of();
        var linksA=connectors(a,local.grid);var linksB=connectors(b,local.grid);
        if(linksA.isEmpty() || linksB.isEmpty())return List.of();
        var open=new PriorityQueue<>(Comparator.comparingDouble(QueueEntry::score).thenComparingDouble(QueueEntry::cost)
                .thenComparingInt(e->e.at.x).thenComparingInt(e->e.at.z).thenComparingInt(e->e.at.y));
        var best=new HashMap<Node,Double>();var previous=new HashMap<Node,Node>();
        var geomCache=new HashMap<EdgeKey,Boolean>();
        open.add(new QueueEntry(from,direct,0,0));best.put(from,0.0);
        while(!open.isEmpty()) {
            var current=open.remove();var p=current.at;
            if(current.cost!=best.getOrDefault(p,Double.POSITIVE_INFINITY))continue;
            if(p.equals(to)) {
                if(current.run<minRun)return List.of();
                var result=new ArrayList<GridPos>();
                for(var point=p;point!=null;point=previous.get(point))result.add(point.pos());
                Collections.reverse(result);
                return List.copyOf(result);
            }
            var horizontal=new ArrayList<CellSet.Cell>();
            if(p.equals(from))horizontal.addAll(linksA);
            else {
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)if(dx!=0||dz!=0)
                    horizontal.add(new CellSet.Cell(p.x+dx*STEP,p.z+dz*STEP));
                if(linksB.contains(new CellSet.Cell(p.x,p.z)))horizontal.add(new CellSet.Cell(to.x,to.z));
            }
            for(var c:horizontal) {
                if(c.x()==p.x && c.z()==p.z || c.x()==from.x && c.z()==from.z)continue;
                double run=Math.hypot((double)c.x()-p.x,(double)c.z()-p.z);
                double left=Math.hypot((double)c.x()-b.x(),(double)c.z()-b.z());
                if(current.run+run+left>2.5*direct || corridor(c.x(),c.z(),a,b)>CORRIDOR || !local.grid.supports(c.x(),c.z()))continue;
                if(!geomCache.computeIfAbsent(new EdgeKey(p.x,p.z,c.x(),c.z()),ignored->geometry(p,c,width,blocked,local.grid)))continue;
                if(usedColumn(current.at,c,previous))continue;
                boolean target=c.x()==to.x && c.z()==to.z;
                var terrain=target?OptionalInt.of(to.y):local.height(c);
                if(terrain.isEmpty())continue;
                int base=terrain.getAsInt();
                int reach=(int)Math.floor(run*slope);
                int low=target?base:Math.max(p.y-reach,base-2*MAX_CUT);
                int high=target?base:Math.min(p.y+reach,base+MAX_CUT);
                for(int y=low;y<=high;y++) {
                    var q=new Node(c.x(),c.z(),y);
                    double rise=Math.abs((long)q.y-p.y);
                    if(rise/run>slope || Math.abs((long)q.y-to.y)>slope*Math.max(0,2.5*direct-current.run-run))continue;
                    double value=current.cost+run+rise*2+Math.abs(y-base)*1.5;
                    if(value>=best.getOrDefault(q,Double.POSITIVE_INFINITY))continue;
                    best.put(q,value);previous.put(q,p);open.add(new QueueEntry(q,value+left,value,current.run+run));
                }
            }
        }
        return List.of();
    }

    private static boolean usedColumn(Node from,CellSet.Cell next,Map<Node,Node> previous) {
        for(var p=from;p!=null;p=previous.get(p))if(p.x==next.x() && p.z==next.z())return true;
        return false;
    }

    private static Set<CellSet.Cell> connectors(GridPos p,PredictionGrid grid) {
        var out=new LinkedHashSet<CellSet.Cell>();
        int x=Math.floorDiv(p.x()-STEP/2,STEP)*STEP+STEP/2,z=Math.floorDiv(p.z()-STEP/2,STEP)*STEP+STEP/2;
        for(int bx=x-STEP;bx<=x+2*STEP;bx+=STEP)for(int bz=z-STEP;bz<=z+2*STEP;bz+=STEP)
            if(grid.supports(bx,bz) && Math.hypot((double)bx-p.x(),(double)bz-p.z())<=STEP*1.6
                    && (bx!=p.x() || bz!=p.z()))out.add(new CellSet.Cell(bx,bz));
        return out;
    }

    private static boolean geometry(Node a,CellSet.Cell b,int width,CellSet blocked,PredictionGrid grid) {
        for(var c:stroke(a.pos(),new GridPos(b.x(),a.y,b.z()),width)) {
            if(blocked.contains(c.x(),c.z()) || !grid.supports(c.x(),c.z()) || !grid.land(c.x(),c.z(),grid.at(c.x(),c.z())))return false;
        }
        return true;
    }

    private static CellSet stroke(GridPos a,GridPos b,int width) {
        var cells=CellSet.builder();RoadRaster.stroke(cells,a,b,width,null);return cells.build();
    }
    private static double corridor(int x,int z,GridPos a,GridPos b) {
        double dx=(double)b.x()-a.x(),dz=(double)b.z()-a.z();
        double t=Math.clamp(((x-a.x())*dx+(z-a.z())*dz)/(dx*dx+dz*dz),0,1);
        return Math.hypot(x-a.x()-t*dx,z-a.z()-t*dz);
    }
    private static double distance(GridPos a,GridPos b){return Math.hypot((double)b.x()-a.x(),(double)b.z()-a.z());}
    private static double length(List<GridPos> points){double sum=0;for(int i=1;i<points.size();i++)sum+=distance(points.get(i-1),points.get(i));return sum;}

    private static final class Local {
        final PredictionGrid grid;
        final BiFunction<Integer,Integer,TerrainSurvey.Sample> predict;
        final Map<Long,TerrainSurvey.Sample> samples=new HashMap<>();
        int remaining;
        Local(PredictionGrid grid,BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,int remaining) {
            this.grid=grid;this.predict=predict;this.remaining=remaining;samples.putAll(grid.columns());
        }
        OptionalInt height(CellSet.Cell c) {
            var known=samples.get(ChunkPos.asLong(c.x(),c.z()));
            if(known==null && remaining>0) {
                if(Math.floorMod(c.x(),STEP)!=8 || Math.floorMod(c.z(),STEP)!=8)throw new AssertionError("Off-grid highland sample");
                remaining--;
                known=Objects.requireNonNull(predict.apply(c.x(),c.z()));
                if(known.x()!=c.x() || known.z()!=c.z())throw new IllegalArgumentException("Highland sample returned another column");
                samples.put(ChunkPos.asLong(c.x(),c.z()),known);
            }
            if(known!=null)return known.dryCandidate() && !known.biome().map(VillagePredictor::waterBiome).orElse(false)
                    ?OptionalInt.of(known.floorY()):OptionalInt.empty();
            var est=grid.at(c.x(),c.z());return grid.land(c.x(),c.z(),est)?OptionalInt.of(est.groundY()):OptionalInt.empty();
        }
    }
}
