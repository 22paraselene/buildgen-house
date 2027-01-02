package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import java.util.*;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class InterRoadTest {
    @Test void bridgeClearanceSurvivesVillageMergeWithoutFillingTheRiver(){
        var chunk=new net.minecraft.world.level.ChunkPos(-1,0);
        var cell=new com.buildgen.geom.CellSet.Cell(-1,4);
        var village=new TerrainGrade(chunk,12,TerrainGrade.OPEN_SKY,.2,true);
        village.set(-1,4,85,1);
        var road=new TerrainGrade(chunk,12,TerrainGrade.OPEN_SKY,.2,true);
        var slice=new RoadSurfaceSlice(chunk,road,Map.of(cell,new RoadProfile.Tile(63,RoadProfile.Surface.FULL,null)),Set.of(cell),null);
        for(var field:List.of(road,TerrainGrade.join(chunk,village,road,slice.openColumns()),TerrainGrade.join(chunk,road,village,slice.openColumns()))){
            for(int y=-64;y<=63;y++)for(double natural:new double[]{-.4,.4})assertEquals(natural,field.blend(-1,y,4,natural));
            assertTrue(field.blend(-1,64,4,.4)<0);assertTrue(field.blend(-1,65,4,.4)<0);
            assertEquals(.4,field.blend(-2,64,4,.4));
        }
    }
    @Test void flatBanksUseOneSamplePerChunkAndKeepTheActualChannelOpen(){
        var seen=new HashSet<String>();
        var session=InterRoadPlanner.Session.sample(new RectInt(-200,300,-200,250),(x,z)->{
            assertEquals(8,Math.floorMod(x,16));assertEquals(8,Math.floorMod(z,16));
            assertTrue(seen.add(x+","+z));
            boolean wet=x>=56 && x<=88;
            return new TerrainSurvey.Sample(x,z,64,wet?61:64,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true);
        },new GridPos(-40,64,24),new GridPos(180,64,24)).orElseThrow();
        assertTrue(session.refinedColumns()>0 && session.refinedColumns()<=96);
        for(int x=24;x<=120;x+=16){
            assertTrue(seen.contains(x+",24"));
            assertEquals(x<56 || x>88,session.portY(x,24).isPresent());
        }
        int before=seen.size();var route=solve(session,List.of());
        assertTrue(route.road().isPresent(),route.reason());
        var road=route.road().orElseThrow();assertFalse(road.bridge().isEmpty());
        assertTrue(road.bridge().stream().allMatch(c->c.x()>=47 && c.x()<=97));
        RoadPublication.validate(List.of(road),List.of());assertEquals(before,seen.size());
    }
    @Test void uniformWaterOrLandDoesNotTriggerBankSampling(){
        for(int floor:List.of(60,64)){
            var session=InterRoadPlanner.Session.sample(new RectInt(-96,96,-96,96),(x,z)->
                    new TerrainSurvey.Sample(x,z,64,floor,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true)).orElseThrow();
            assertEquals(0,session.refinedColumns());
        }
    }
    @Test void dryApproachesUseLandGradingAndWideChannelsStayLimited(){
        for(int last:List.of(88,104,136)){
            var session=InterRoadPlanner.Session.sample(new RectInt(-200,300,-200,250),(x,z)->{
                boolean wet=x>=56 && x<=last;
                return new TerrainSurvey.Sample(x,z,64,wet?50:64,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true);
            },new GridPos(-40,64,24),new GridPos(180,64,24)).orElseThrow();
            var result=solve(session,List.of());
            if(last==136){assertTrue(result.road().isEmpty(),"wide crossing must not bypass the span limit");continue;}
            var road=result.road().orElseThrow(()->new AssertionError(result.reason()));
            var extent=road.bridge().stream().mapToInt(c->c.x()).summaryStatistics();
            assertTrue(extent.getMax()-extent.getMin()<=InterRoadPlanner.MAX_BRIDGE);
            assertTrue(road.bridge().stream().allMatch(c->session.portY(c.x(),c.z()).isEmpty()));
            for(var c:road.bridge())for(int step:List.of(-1,1)){
                var next=new com.buildgen.geom.CellSet.Cell(c.x()+step,c.z());
                if(road.bridge().contains(next))continue;
                var tile=road.tiles().get(next);assertNotNull(tile);
                assertTrue(session.portY(next.x(),next.z()).isPresent());
                var grade=road.grade().get(new net.minecraft.world.level.ChunkPos(next.x()>>4,next.z()>>4));
                assertTrue(grade.blend(next.x(),tile.blockY(),next.z(),-.5)>0);
                assertTrue(grade.blend(next.x(),tile.blockY()+1,next.z(),.5)<0);
            }
        }
    }
    @Test void steepCellsUseChunkCentresWithinOneSharedBudget(){
        var seen=new HashSet<String>();
        var session=InterRoadPlanner.Session.sample(new RectInt(-200,300,-200,250),(x,z)->{
            assertEquals(8,Math.floorMod(x,16));assertEquals(8,Math.floorMod(z,16));
            assertTrue(seen.add(x+","+z));
            int y=x==72 && z==24?94:x==56 && z==24?86:64;
            return new TerrainSurvey.Sample(x,z,y,y,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true);
        }).orElseThrow();
        assertTrue(session.refinedColumns()>0);assertTrue(session.refinedColumns()<=96);
        assertEquals(86,session.portY(56,24).orElseThrow());
        assertFalse(seen.contains("-184,-184"));int count=seen.size();
        var route=solve(session,List.of());assertTrue(route.road().isPresent(),route.reason());
        assertTrue(route.road().get().waypoints().stream().anyMatch(p->p.z()!=24));
        assertEquals(count,seen.size());assertEquals(count,session.columns().size());
    }
    @Test void fineEdgeInterpolatesBackToCoarseWithoutNewPredictions(){
        var g=PredictionGrid.sample(new RectInt(-72,73,-72,73),16,(x,z)->
                new TerrainSurvey.Sample(x,z,64,64,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true)).orElseThrow();
        var refined=g.refineRoad(List.of(new com.buildgen.geom.CellSet.Cell(-24,-24)),28,(x,z)->
                new TerrainSurvey.Sample(x,z,80,80,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true));
        assertEquals(28,refined.columns().size());
        assertEquals(80,refined.at(24,8).groundY());assertEquals(72,refined.at(32,8).groundY());
        assertEquals(64,refined.at(40,8).groundY());assertFalse(refined.roadNode(40,8));
    }

    @Test void fullCoarseBudgetCannotBeExceededByRefinement(){
        var seen=new HashSet<String>();
        var area=new RectInt(24,24+43*48+1,24,24+24*48+1);
        var session=InterRoadPlanner.Session.sample(area,(x,z)->{
            assertTrue(seen.add(x+","+z));int y=64+Math.floorMod(x,96);
            return new TerrainSurvey.Sample(x,z,y,y,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true);
        }).orElseThrow();
        assertEquals(InterRoadPlanner.MAX_SEARCH_COLUMNS,seen.size());assertEquals(0,session.refinedColumns());
    }
    @Test void roadInfluenceNarrowsWithoutCappingVerticalCut(){
        var tile=new RoadProfile.Tile(79,RoadProfile.Surface.FULL,null);
        for(int x:new int[]{-65,-1,63}){
            var grade=InterRoadPlanner.grades(Map.of(new com.buildgen.geom.CellSet.Cell(x,0),tile),Set.of(),List.of());
            for(int dx:new int[]{-17,-16,0,16,17}){
                var g=grade.get(new net.minecraft.world.level.ChunkPos((x+dx)>>4,0));
                double value=g==null?.6:g.blend(x+dx,319,0,.6);
                if(Math.abs(dx)>16)assertEquals(.6,value);else assertTrue(value<.6);
                if(dx==0){assertTrue(value<0);assertTrue(g.blend(x,76,0,-.5)>0);}
            }
        }
    }
    @Test void obliqueLandUsesFrozenGridAndKeepsThreeWideJoins(){
        var seen=new HashSet<String>();var session=grid(seen,false);int before=seen.size();
        var a=new InterRoadPlanner.Port(new GridPos(-80,64,-96),Direction.EAST);
        var b=new InterRoadPlanner.Port(new GridPos(240,64,106),Direction.WEST);
        var r=InterRoadPlanner.solve(a,b,List.of(),session);
        assertTrue(r.road().isPresent(),r.reason());var road=r.road().orElseThrow();
        assertTrue(RuntimeRoads.preservesJoin(road.tiles(),a));assertTrue(RuntimeRoads.preservesJoin(road.tiles(),b));
        assertEquals(before,seen.size());assertTrue(road.bridge().isEmpty());
        assertDoesNotThrow(()->RoadPublication.validate(List.of(road),List.of()));
        var path=road.waypoints();boolean oblique=false;
        for(int i=1;i<path.size();i++){
            int x=Math.abs(path.get(i).x()-path.get(i-1).x()),z=Math.abs(path.get(i).z()-path.get(i-1).z());
            if(x>5&&z>5&&x!=z)oblique=true;
        }
        assertTrue(oblique,path.toString());
    }
    @Test void smoothsLandCornersButKeepsProtectedAndBridgeBends(){
        var g=PredictionGrid.sample(new RectInt(-100,100,-100,100),100,(x,z)->
                new TerrainSurvey.Sample(x,z,64,64,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true)).orElseThrow();
        var points=List.of(new GridPos(-48,64,0),new GridPos(0,64,0),new GridPos(0,64,48));
        var curve=InterRoadPlanner.round(points,Set.of(),List.of(),g);
        assertEquals(points.getFirst(),curve.getFirst());assertEquals(points.getLast(),curve.getLast());
        assertFalse(curve.contains(points.get(1)));assertTrue(curve.size()>4);
        assertTrue(curve.stream().anyMatch(p->p.x()<0 && p.z()>0));
        assertEquals(points,InterRoadPlanner.round(points,Set.of(),List.of(new RectInt(-8,-4,4,8)),g));
        assertEquals(points,InterRoadPlanner.round(points,Set.of(new com.buildgen.geom.CellSet.Cell(0,0)),List.of(),g));
    }
    @Test void sharesOneFrozenGridAndNeverSamplesOffGrid() {
        var seen=new HashSet<String>();
        var frozen=grid(seen,false);
        int count=seen.size();
        var a=solve(frozen,List.of()); var b=solve(frozen,List.of());
        assertTrue(a.road().isPresent(),a.reason());
        assertEquals(a.road().orElseThrow().tiles(),b.road().orElseThrow().tiles());
        assertEquals(count,seen.size());
        assertEquals(count,frozen.columns().size());
        assertEquals(64,frozen.portY(-9,24).orElseThrow());
    }

    @Test void modeledBridgePreservesDensityAndSplitRoad() {
        var r=solve(grid(new HashSet<>(),true),List.of());
        assertTrue(r.road().isPresent(),r.reason());
        var road=r.road().orElseThrow();
        assertFalse(road.bridge().isEmpty());
        var combined=new HashMap<>();
        var chunks=road.tiles().keySet().stream().map(c->new net.minecraft.world.level.ChunkPos(c.x()>>4,c.z()>>4)).distinct().toList();
        for(var c:chunks) road.slice(c).forEach((k,v)->assertNull(combined.put(k,v)));
        assertEquals(road.tiles(),combined);
        for(var c:road.bridge()) {
            var grade=road.grade().get(new net.minecraft.world.level.ChunkPos(c.x()>>4,c.z()>>4));
            if(grade!=null) for(int y=55;y<=72;y++) for(double d:new double[]{-.45,.45})
                assertEquals(d,grade.blend(c.x(),y,c.z(),d));
        }
    }

    @Test void rejectsHardObstacleBarrier() {
        var hit=solve(grid(new HashSet<>(),false),List.of(new RectInt(95,98,-220,250)));
        assertTrue(hit.road().isEmpty());
    }

    private static InterRoadPlanner.Session grid(Set<String> seen,boolean water) {
        return InterRoadPlanner.Session.sample(new RectInt(-200,300,-200,250),(x,z)->{
            int step=water?16:48;
            assertEquals(step/2,Math.floorMod(x,step));assertEquals(step/2,Math.floorMod(z,step));
            assertTrue(seen.add(x+","+z));
            boolean wet=water&&x==72;
            return new TerrainSurvey.Sample(x,z,64,wet?58:64,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true);
        }).orElseThrow();
    }

    private static InterRoadPlanner.Result solve(InterRoadPlanner.Session frozen,List<RectInt> obstacles) {
        return InterRoadPlanner.solve(new InterRoadPlanner.Port(new GridPos(-40,64,24),Direction.EAST),
                new InterRoadPlanner.Port(new GridPos(180,64,24),Direction.WEST),obstacles,frozen);
    }
}
