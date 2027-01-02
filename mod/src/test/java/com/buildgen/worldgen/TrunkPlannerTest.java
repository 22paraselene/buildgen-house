package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;

class TrunkPlannerTest {
    @Test void splitsTheParentInsideOneFrozenNegativeCoordinateBudget(){
        var edge=new TrunkGraph.Edge(new TrunkGraph.Point(-960,-900),new TrunkGraph.Point(-240,-900));
        var seen=new HashSet<String>();
        var roads=TrunkPlanner.solve(edge,flat(seen),List.of());
        assertEquals(3,roads.size());
        for(var road:roads){
            assertFalse(road.waypoints().isEmpty());
            assertFalse(road.tiles().isEmpty());
            assertTrue(TrunkPlanner.pad(road,road.waypoints().getFirst()));
            assertTrue(TrunkPlanner.pad(road,road.waypoints().getLast()));
        }
        assertEquals(new GridPos(-960,64,-900),roads.getFirst().waypoints().getFirst());
        assertEquals(new GridPos(-240,64,-900),roads.getLast().waypoints().getLast());
        for(int i=1;i<roads.size();i++)
            assertEquals(roads.get(i-1).waypoints().getLast(),roads.get(i).waypoints().getFirst());
        assertTrue(seen.size()<InterRoadPlanner.MAX_SEARCH_COLUMNS);
        for(var column:seen){
            var parts=column.split(",");int x=Integer.parseInt(parts[0]),z=Integer.parseInt(parts[1]);
            assertTrue(x<0&&z<0,column);
            // Coarse 48n+24 columns and refined 16n+8 columns both use this phase.
            assertEquals(8,Math.floorMod(x,16),column);
            assertEquals(8,Math.floorMod(z,16),column);
        }
    }

    @Test void anIncidentEdgeReusesTheJunctionChosenFromTheCoarseWorldOnly(){
        var shared=new TrunkGraph.Point(-600,-600);
        var straight=TrunkPlanner.solve(new TrunkGraph.Edge(shared,new TrunkGraph.Point(-312,-600)),
                flat(new HashSet<>()),List.of());
        var bent=TrunkPlanner.solve(new TrunkGraph.Edge(new TrunkGraph.Point(-200,-600),shared),
                flat(new HashSet<>()),List.of());
        assertEquals(1,straight.size());
        assertEquals(2,bent.size());
        var junction=new GridPos(-600,64,-600);
        assertEquals(junction,straight.getFirst().waypoints().getFirst());
        assertEquals(junction,bent.getFirst().waypoints().getFirst());
    }

    @Test void padRequiresNineLevelLandTilesAndRejectsBridges(){
        var tiles=new HashMap<Cell,RoadProfile.Tile>();
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
            tiles.put(new Cell(x,z),new RoadProfile.Tile(64,RoadProfile.Surface.FULL,null));
        var point=new GridPos(0,65,0);
        assertTrue(TrunkPlanner.pad(published(tiles,Set.of()),point));
        assertFalse(TrunkPlanner.pad(published(tiles,Set.of()),new GridPos(0,64,0)));
        assertFalse(TrunkPlanner.pad(published(tiles,Set.of()),new GridPos(0,66,0)));
        assertFalse(TrunkPlanner.pad(published(tiles,Set.of(new Cell(0,0))),point));
        var hole=new HashMap<>(tiles);hole.remove(new Cell(1,-1));
        assertFalse(TrunkPlanner.pad(published(hole,Set.of()),point));
        var unlevel=new HashMap<>(tiles);
        unlevel.put(new Cell(0,1),new RoadProfile.Tile(63,RoadProfile.Surface.FULL,null));
        assertFalse(TrunkPlanner.pad(published(unlevel,Set.of()),point));
        var stairs=new HashMap<>(tiles);
        stairs.put(new Cell(-1,0),new RoadProfile.Tile(64,RoadProfile.Surface.STAIR,null));
        assertFalse(TrunkPlanner.pad(published(stairs,Set.of()),point));
        assertFalse(TrunkPlanner.pad(published(tiles,Set.of()),null));
        assertFalse(TrunkPlanner.pad(null,point));
    }

    @Test void aLaterChildFailureDiscardsEarlierSolvedChildren(){
        var edge=new TrunkGraph.Edge(new TrunkGraph.Point(-960,-900),new TrunkGraph.Point(-240,-900));
        var barrier=new RectInt(-660,-620,-2000,1000);
        assertTrue(TrunkPlanner.solve(edge,flat(new HashSet<>()),List.of(barrier)).isEmpty());
    }

    @Test void noDryCoarseEndpointOrWaterOnlyReturnsAnEmptyList(){
        var edge=new TrunkGraph.Edge(new TrunkGraph.Point(-600,-600),new TrunkGraph.Point(-312,-600));
        var wet=new HashSet<String>();
        BiFunction<Integer,Integer,TerrainSurvey.Sample> water=(x,z)->{
            assertTrue(wet.add(x+","+z));
            return new TerrainSurvey.Sample(x,z,64,60,Optional.empty(),
                    TerrainSurvey.Source.NOISE_COLUMN,true);
        };
        assertTrue(TrunkPlanner.solve(edge,water,List.of()).isEmpty());
        assertTrue(wet.size()<InterRoadPlanner.MAX_SEARCH_COLUMNS);
    }

    @Test void anOversizedParentFailsBeforeSpendingAnyPrediction(){
        var edge=new TrunkGraph.Edge(new TrunkGraph.Point(-24000,-24000),new TrunkGraph.Point(24000,24000));
        int[] calls={0};
        var roads=TrunkPlanner.solve(edge,(x,z)->{
            calls[0]++;
            return new TerrainSurvey.Sample(x,z,64,64,Optional.empty(),
                    TerrainSurvey.Source.NOISE_COLUMN,true);
        },List.of());
        assertTrue(roads.isEmpty());
        assertEquals(0,calls[0]);
    }

    private static InterRoadPlanner.Published published(Map<Cell,RoadProfile.Tile> tiles,Set<Cell> bridge){
        return new InterRoadPlanner.Published(List.of(new GridPos(0,65,0)),Map.copyOf(tiles),Set.copyOf(bridge),Map.of());
    }

    /**
     * Flat world prediction sampled lazily. A duplicate request within one solve
     * is a failure: the endpoints and parent Session must share their columns.
     */
    private static BiFunction<Integer,Integer,TerrainSurvey.Sample> flat(Set<String> seen){
        return (x,z)->{
            assertTrue(seen.add(x+","+z),"duplicate prediction "+x+","+z);
            return new TerrainSurvey.Sample(x,z,64,64,Optional.empty(),
                    TerrainSurvey.Source.NOISE_COLUMN,true);
        };
    }
}
