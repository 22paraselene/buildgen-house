package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import net.minecraft.core.Direction;

/**
 * One branch from a village's real public-street outlets to a flat, non-bridge
 * landing pad on an already published main road. It never targets a village.
 */
final class VillageBranch {
    private static final int MAX_DISTANCE=500, MAX_LEAD=24;
    private static final List<Direction> SIDES=List.of(Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST);

    private record Landing(int main,InterRoadPlanner.Port port,RectInt pad,RectInt corridor){}
    private record Candidate(InterRoadPlanner.Port outlet,Landing landing,double distance){}

    private VillageBranch(){}

    static Optional<InterRoadPlanner.Published> solve(RuntimeRoads.Endpoint village,List<InterRoadPlanner.Published> mains,
            BiFunction<Integer,Integer,TerrainSurvey.Sample> predict,List<RectInt> obstacles){
        Objects.requireNonNull(village,"village");
        var roads=List.copyOf(Objects.requireNonNull(mains,"mains"));
        Objects.requireNonNull(predict,"predict");
        Objects.requireNonNull(obstacles,"obstacles");
        var protect=new ArrayList<>(obstacles);
        village.reserve(protect);
        var reserved=List.copyOf(protect);

        var occupied=CellSet.builder();
        for(var road:roads)for(var c:road.tiles().keySet())add(occupied,c.x(),c.z());
        var landings=landings(roads,occupied.build(),reserved);
        if(landings.isEmpty())return Optional.empty();

        // Ports face the direction they will leave toward: aim at the nearest usable main-road pad,
        // never at the village centre (which lies behind the village's outward street edges).
        var outletTarget=nearestPad(village.target(),landings);
        // Own villages use compiled public-edge ports; vanilla uses only its inspected usable street columns.
        var outlets=village.outlets(outletTarget,reserved);
        var ranked=rank(outlets,landings);
        if(ranked.isEmpty())return Optional.empty();
        var initial=ranked.subList(0,Math.min(InterRoadPlanner.MAX_ATTEMPTS,ranked.size()));
        var session=InterRoadPlanner.Session.sample(sampleArea(initial),predict,
                initial.getFirst().outlet().point(),initial.getFirst().landing().port().point()).orElse(null);
        if(session==null)return Optional.empty();

        for(var candidate:initial){
            var from=village.atGrade(candidate.outlet(),session);
            if(from==null)continue;
            var to=candidate.landing().port();
            var result=InterRoadPlanner.solve(from,to,blockers(reserved,roads,candidate.landing()),session);
            if(result.road().isEmpty())continue;
            var road=result.road().orElseThrow();
            if(valid(road,from,to,candidate.landing(),reserved,roads))return Optional.of(road);
        }
        return Optional.empty();
    }

    private static GridPos nearestPad(GridPos village,List<Landing> landings){
        GridPos best=null;double nearest=Double.POSITIVE_INFINITY;
        for(var landing:landings){
            var point=landing.port().point();
            double distance=Math.hypot(point.x()-village.x(),point.z()-village.z());
            if(distance<nearest){nearest=distance;best=point;}
        }
        return best;
    }

    /** A pad centre is usable only where the main road leaves an open three-wide approach. */
    private static List<Landing> landings(List<InterRoadPlanner.Published> roads,CellSet occupied,List<RectInt> reserved){
        var result=new ArrayList<Landing>();
        for(int i=0;i<roads.size();i++){
            var road=roads.get(i);
            for(var entry:road.tiles().entrySet()){
                var cell=entry.getKey();var tile=entry.getValue();
                if(road.bridge().contains(cell)||tile.surface()!=RoadProfile.Surface.FULL)continue;
                var point=new GridPos(cell.x(),tile.blockY()+1,cell.z());
                if(!TrunkPlanner.pad(road,point))continue;
                var pad=new RectInt(cell.x()-1,cell.x()+2,cell.z()-1,cell.z()+2);
                if(reserved.stream().anyMatch(pad::intersects))continue;
                for(var side:SIDES){
                    int dx=side.getStepX(),dz=side.getStepZ();
                    if(occupied.contains(cell.x()+2*dx,cell.z()+2*dz))continue;
                    result.add(new Landing(i,new InterRoadPlanner.Port(point,side),pad,corridor(point,side)));
                }
            }
        }
        result.sort(Comparator.comparingInt(Landing::main)
                .thenComparingInt(l->l.port().point().x()).thenComparingInt(l->l.port().point().z())
                .thenComparingInt(l->l.port().outward().ordinal()));
        return List.copyOf(result);
    }

    /**
     * The village-to-main direction is the target port's outward direction. Its
     * three-wide strip covers the solver's terminal clear checks without hiding
     * any other part of the published road from protection.
     */
    private static RectInt corridor(GridPos pad,Direction outward){
        int dx=outward.getStepX(),dz=outward.getStepZ();
        if(dx!=0){
            int behind=pad.x()-dx,forward=pad.x()+(MAX_LEAD+1)*dx;
            return new RectInt(Math.min(behind,forward),Math.max(behind,forward)+1,pad.z()-1,pad.z()+2);
        }
        int behind=pad.z()-dz,forward=pad.z()+(MAX_LEAD+1)*dz;
        return new RectInt(pad.x()-1,pad.x()+2,Math.min(behind,forward),Math.max(behind,forward)+1);
    }

    private static List<Candidate> rank(List<InterRoadPlanner.Port> outlets,List<Landing> landings){
        Set<Candidate> unique=new LinkedHashSet<>();
        for(var outlet:outlets)for(var landing:landings){
            var from=outlet.point();var to=landing.port().point();
            int dx=to.x()-from.x(),dz=to.z()-from.z();
            double distance=Math.hypot(dx,dz);
            if(distance<=0 || distance>MAX_DISTANCE)continue;
            if(dx*outlet.outward().getStepX()+dz*outlet.outward().getStepZ()<0)continue;
            if(dx*landing.port().outward().getStepX()+dz*landing.port().outward().getStepZ()>0)continue;
            unique.add(new Candidate(outlet,landing,distance));
        }
        var result=new ArrayList<>(unique);
        result.sort(Comparator.comparingDouble(Candidate::distance)
                .thenComparingInt(c->c.outlet().point().x()).thenComparingInt(c->c.outlet().point().z())
                .thenComparingInt(c->c.outlet().point().y()).thenComparingInt(c->c.outlet().outward().ordinal())
                .thenComparingInt(c->c.landing().main()).thenComparingInt(c->c.landing().port().point().x())
                .thenComparingInt(c->c.landing().port().point().z()).thenComparingInt(c->c.landing().port().outward().ordinal()));
        return List.copyOf(result);
    }

    private static RectInt sampleArea(List<Candidate> candidates){
        int minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
        for(var candidate:candidates)for(var p:List.of(candidate.outlet().point(),candidate.landing().port().point())){
            minX=Math.min(minX,p.x());minZ=Math.min(minZ,p.z());
            maxX=Math.max(maxX,p.x());maxZ=Math.max(maxZ,p.z());
        }
        int margin=3*PredictionGrid.STEP;
        return new RectInt(minX-margin,maxX+margin+1,minZ-margin,maxZ+margin+1);
    }

    /**
     * Other mains remain obstacles everywhere. The target main is open only on
     * its landing pad and the outward clear-check corridor; valid() still
     * permits branch tiles to overlap that main only on the nine pad cells.
     */
    private static List<RectInt> blockers(List<RectInt> reserved,List<InterRoadPlanner.Published> roads,Landing landing){
        var result=new ArrayList<>(reserved);
        for(int i=0;i<roads.size();i++){
            boolean target=i==landing.main();
            var cells=CellSet.builder();
            for(var c:roads.get(i).tiles().keySet()){
                if(target && landing.corridor().contains(c.x(),c.z()))continue;
                add(cells,c.x(),c.z());
            }
            result.addAll(cells.build().rectangles());
        }
        return result;
    }

    private static boolean valid(InterRoadPlanner.Published branch,InterRoadPlanner.Port from,InterRoadPlanner.Port to,
            Landing landing,List<RectInt> reserved,List<InterRoadPlanner.Published> roads){
        var main=roads.get(landing.main());
        if(!RuntimeRoads.preservesJoin(branch.tiles(),from) || !RuntimeRoads.preservesJoin(branch.tiles(),to))return false;
        if(!TrunkPlanner.pad(main,to.point()) || !TrunkPlanner.pad(branch,to.point()))return false;
        double length=0;var path=branch.waypoints();
        for(int i=1;i<path.size();i++)
            length+=Math.hypot(path.get(i).x()-path.get(i-1).x(),path.get(i).z()-path.get(i-1).z());
        if(length>MAX_DISTANCE)return false;
        for(var c:branch.tiles().keySet())
            if(reserved.stream().anyMatch(r->r.contains(c.x(),c.z())))return false;
        // The whole 3x3 landing, not merely its centre, must agree with main road tiles.
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var c=new Cell(to.point().x()+dx,to.point().z()+dz);
            var tile=branch.tiles().get(c);var existing=main.tiles().get(c);
            if(tile==null || existing==null || !tile.equals(existing)
                    || branch.bridge().contains(c) || main.bridge().contains(c))return false;
        }
        for(int i=0;i<roads.size();i++)for(var entry:roads.get(i).tiles().entrySet()){
            var c=entry.getKey();var tile=branch.tiles().get(c);
            if(tile==null)continue;
            if(i!=landing.main() || !landing.pad().contains(c.x(),c.z()) || !tile.equals(entry.getValue())
                    || branch.bridge().contains(c))return false;
        }
        return true;
    }

    private static void add(CellSet.Builder cells,int x,int z){cells.add(new RectInt(x,x+1,z,z+1));}
}
