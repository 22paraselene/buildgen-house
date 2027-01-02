package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.plan.GridPos;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.level.ChunkPos;

/** One late local edit pass, with the accepted roads as the fallback. */
final class VillageBends {
    private static final int REACH = 6;
    private static final int MIN_RUN = 3;

    private VillageBends() {}

    static VillageSkeleton.Plan smooth(VillageSkeleton.Plan plan, PredictionGrid grid) {
        return smooth(plan,grid,chunk->true);
    }

    static VillageSkeleton.Plan smooth(VillageSkeleton.Plan plan, PredictionGrid grid, Predicate<ChunkPos> ownsChunk) {
        var current=plan;
        for (int node=0;node<plan.nodes().size();node++) {
            var at=current.roadPoint(current.nodes().get(node));
            var arms=arms(current,node,at);
            if (arms.size()==2 && current.nodes().get(node).role()==VillageSkeleton.Role.JUNCTION
                    && !servesPlot(current,at)) {
                var a=arms.get(0);var b=arms.get(1);
                if (cosine(a,b,at)<-.85 || cosine(a,b,at)>.3) continue;
                var inA=along(at,a.next());var inB=along(at,b.next());
                var mid=height(grid,(inA.x()+inB.x())>>1,(inA.z()+inB.z())>>1);
                if (mid==null || sameColumn(at,mid) || sameColumn(inA,mid) || sameColumn(inB,mid)) continue;
                var first=height(grid,inA.x(),inA.z());var second=height(grid,inB.x(),inB.z());
                if (first==null || second==null) continue;
                var nodes=new ArrayList<>(current.nodes());
                var old=nodes.get(node);
                nodes.set(node,new VillageSkeleton.Node(old.id(),old.role(),mid));
                var edited=new ArrayList<>(current.streets());
                replace(edited,a,mid,first);
                replace(edited,b,mid,second);
                current=tryEdit(current,nodes,edited,arms,grid,ownsChunk);
            } else if (arms.size()==4) {
                current=smoothCrossing(current,at,arms,grid,ownsChunk);
            }
        }
        return current;
    }

    private record Arm(int edge,boolean reverse,GridPos next) {}

    private static List<Arm> arms(VillageSkeleton.Plan plan,int node,GridPos at) {
        var arms=new ArrayList<Arm>();
        for (int i=0;i<plan.streets().size();i++) {
            var edge=plan.streets().get(i);
            if (edge.a()!=node && edge.b()!=node) continue;
            var path=edge.path();
            boolean reverse=edge.b()==node;
            if (edge.a()==edge.b() || path.size()<2 || !at.equals(reverse?path.getLast():path.getFirst())) return List.of();
            var next=path.get(reverse?path.size()-2:1);
            if (distance(at,next)<2*MIN_RUN) return List.of();
            arms.add(new Arm(i,reverse,next));
        }
        return arms;
    }

    private static VillageSkeleton.Plan smoothCrossing(VillageSkeleton.Plan plan,GridPos at,List<Arm> arms,PredictionGrid grid,
            Predicate<ChunkPos> ownsChunk) {
        int partner=1;double best=Double.POSITIVE_INFINITY;
        for (int i=1;i<4;i++) {
            var rest=unpaired(i);
            double score=cosine(arms.getFirst(),arms.get(i),at)+cosine(arms.get(rest[0]),arms.get(rest[1]),at);
            if(score<best){best=score;partner=i;}
        }
        var rest=unpaired(partner);
        var edited=new ArrayList<>(plan.streets());
        boolean changed=straighten(edited,at,arms.getFirst(),arms.get(partner),grid);
        changed|=straighten(edited,at,arms.get(rest[0]),arms.get(rest[1]),grid);
        return changed?tryEdit(plan,plan.nodes(),edited,arms,grid,ownsChunk):plan;
    }

    private static int[] unpaired(int partner) {
        return switch(partner){case 1->new int[]{2,3};case 2->new int[]{1,3};default->new int[]{1,2};};
    }

    private static boolean straighten(List<VillageSkeleton.Edge> edited,GridPos at,Arm a,Arm b,PredictionGrid grid) {
        double current=cosine(a,b,at);
        if(current>-.65 || current<-.999) return false;
        double da=distance(at,a.next()),db=distance(at,b.next());
        double x=(a.next().x()-at.x())/da-(b.next().x()-at.x())/db;
        double z=(a.next().z()-at.z())/da-(b.next().z()-at.z())/db;
        double length=Math.min(REACH,Math.min(da,db)*.45)/Math.hypot(x,z);
        int dx=(int)Math.round(x*length),dz=(int)Math.round(z*length);
        if(Math.max(Math.abs(dx),Math.abs(dz))<MIN_RUN) return false;
        var first=height(grid,at.x()+dx,at.z()+dz);var second=height(grid,at.x()-dx,at.z()-dz);
        if(first==null || second==null) return false;
        replace(edited,a,at,first);
        replace(edited,b,at,second);
        return true;
    }

    private static VillageSkeleton.Plan tryEdit(VillageSkeleton.Plan old,List<VillageSkeleton.Node> nodes,
            List<VillageSkeleton.Edge> edited,List<Arm> arms,PredictionGrid grid,Predicate<ChunkPos> ownsChunk) {
        var candidate=new VillageSkeleton.Plan(nodes,edited,old.plots(),old.missing(),old.removed(),old.rerouted());
        var previous=RoadRaster.compile(old,RoadRaster.STANDARD);
        var next=RoadRaster.compile(candidate,RoadRaster.STANDARD);
        if(!next.trimmed().isEmpty() || !next.conflicts().isEmpty()) return old;
        // Existing remote/highland cells may be outside the ordinary window; only new paving is checked.
        for(var cell:next.publicSurface().difference(previous.publicSurface())) {
            if(!grid.growArea().contains(cell.x(),cell.z()) || height(grid,cell.x(),cell.z())==null
                    || !ownsChunk.test(new ChunkPos(cell.x()>>4,cell.z()>>4))) return old;
        }
        var originalArms=CellSet.builder();var changedArms=CellSet.builder();var untouched=CellSet.builder();
        for(int i=0;i<edited.size();i++) {
            final int edgeIndex=i;
            if(arms.stream().anyMatch(a->a.edge()==edgeIndex)) {
                stroke(originalArms,old,old.streets().get(i));stroke(changedArms,candidate,edited.get(i));
            } else stroke(untouched,old,old.streets().get(i));
        }
        if(!changedArms.build().difference(originalArms.build()).intersection(untouched.build()).isEmpty()) return old;
        var network=RoadNetwork.compile(candidate,RoadRaster.STANDARD,(x,z)->grid.at(x,z).groundY());
        if(!network.issues().isEmpty()) return old;
        try {PublicSpaces.plan(candidate,network);} catch(PublicSpaces.NoFit noFit){return old;}
        return candidate;
    }

    private static void stroke(CellSet.Builder out,VillageSkeleton.Plan plan,VillageSkeleton.Edge edge) {
        var widths=RoadRaster.STANDARD;
        int width=widths.trunk(plan,edge)?widths.main():widths.street();
        for(int i=1;i<edge.path().size();i++)RoadRaster.stroke(out,edge.path().get(i-1),edge.path().get(i),width,null);
    }

    private static void replace(List<VillageSkeleton.Edge> edited,Arm arm,GridPos node,GridPos bend) {
        var old=edited.get(arm.edge());var path=new ArrayList<>(arm.reverse()?old.path().reversed():old.path());
        path.set(0,node);
        if(!sameColumn(bend,node) && !sameColumn(bend,path.get(1)))path.add(1,bend);
        double length=0;
        for(int i=1;i<path.size();i++)length+=distance(path.get(i-1),path.get(i));
        edited.set(arm.edge(),new VillageSkeleton.Edge(old.a(),old.b(),arm.reverse()?path.reversed():path,
                length,old.cost()-old.length()+length));
    }

    private static boolean servesPlot(VillageSkeleton.Plan plan,GridPos at) {
        return plan.plots().stream().anyMatch(p->sameColumn(p.access(),at) || sameColumn(p.exit(),at));
    }

    private static GridPos along(GridPos at,GridPos to) {
        double fraction=Math.min(REACH,distance(at,to)*.45)/distance(at,to);
        return at.offset((int)Math.round((to.x()-at.x())*fraction),0,(int)Math.round((to.z()-at.z())*fraction));
    }

    private static GridPos height(PredictionGrid grid,int x,int z) {
        if(!grid.supports(x,z)) return null;
        var estimate=grid.at(x,z);
        return grid.land(x,z,estimate)?new GridPos(x,estimate.groundY(),z):null;
    }

    private static boolean sameColumn(GridPos a,GridPos b){return a.x()==b.x() && a.z()==b.z();}
    private static double distance(GridPos a,GridPos b){return Math.hypot((double)a.x()-b.x(),(double)a.z()-b.z());}
    private static double cosine(Arm a,Arm b,GridPos at){
        return ((double)(a.next().x()-at.x())*(b.next().x()-at.x())+(double)(a.next().z()-at.z())*(b.next().z()-at.z()))
                /(distance(at,a.next())*distance(at,b.next()));
    }
}
