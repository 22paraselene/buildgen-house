package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

final class VillageBranchTest {
    private static final RectInt STREETS_H=new RectInt(0,17,7,10);
    private static final RectInt STREETS_V=new RectInt(7,10,0,17);
    private static final GridPos EAST_OUTLET=new GridPos(11,64,15);
    private static final GridPos SOUTH_OUTLET=new GridPos(15,64,11);

    @Test
    void joinsPublishedMainOnItsFlatNonBridgePadWithinOneSamplingBudget(){
        var main=mainRoad(24,80,25,63);
        var tilesBefore=Map.copyOf(main.tiles());
        var endpoint=vanilla(List.of());
        var observed=new HashSet<Long>();
        BiFunction<Integer,Integer,TerrainSurvey.Sample> predict=(x,z)->{
            observed.add(ChunkPos.asLong(x,z));return flat(x,z);
        };
        var branch=VillageBranch.solve(endpoint,List.of(main),predict,List.of());

        assertTrue(branch.isPresent(),"a flat main road has usable pads");
        var road=branch.orElseThrow();
        assertTrue(observed.size()<=InterRoadPlanner.MAX_SEARCH_COLUMNS,"only the one frozen session samples");
        var start=road.waypoints().getFirst();
        assertTrue(start.equals(EAST_OUTLET)||start.equals(SOUTH_OUTLET),"starts at a known village outlet: "+start);
        var overlap=road.tiles().keySet().stream().filter(main.tiles()::containsKey).toList();
        assertEquals(9,overlap.size(),"only the terminal 3x3 landing overlaps the published main");
        int minX=overlap.stream().mapToInt(Cell::x).min().orElseThrow();
        int minZ=overlap.stream().mapToInt(Cell::z).min().orElseThrow();
        int maxX=overlap.stream().mapToInt(Cell::x).max().orElseThrow();
        int maxZ=overlap.stream().mapToInt(Cell::z).max().orElseThrow();
        assertEquals(3,maxX-minX+1);assertEquals(3,maxZ-minZ+1);
        var centre=new GridPos(minX+1,64,minZ+1);
        assertEquals(centre,road.waypoints().getLast());
        assertTrue(TrunkPlanner.pad(main,centre));assertTrue(TrunkPlanner.pad(road,centre));
        for(var c:overlap){
            assertEquals(main.tiles().get(c),road.tiles().get(c));
            assertFalse(road.bridge().contains(c),"the overlap is a land landing");
        }
        assertEquals(tilesBefore,main.tiles(),"a published main is never rewritten");

        var repeatObserved=new HashSet<Long>();
        var repeat=VillageBranch.solve(endpoint,List.of(main),(x,z)->{
            repeatObserved.add(ChunkPos.asLong(x,z));return flat(x,z);
        },List.of()).orElseThrow();
        assertEquals(road.waypoints(),repeat.waypoints());
        assertEquals(road.tiles(),repeat.tiles());
        assertEquals(road.bridge(),repeat.bridge());
        assertEquals(observed.size(),repeatObserved.size());
    }

    @Test
    void addsTheVillageReservationAndUsesOnlyInspectedVanillaOutlets(){
        // This building blocks the east outlet's approach lead but not the south one.
        var building=new RectInt(10,14,14,17);
        var endpoint=vanilla(List.of(building));
        var obstacles=new ArrayList<RectInt>();
        var branch=VillageBranch.solve(endpoint,List.of(mainRoad(24,80,25,63)),VillageBranchTest::flat,obstacles);

        assertTrue(branch.isPresent(),"the free known outlet still reaches a main pad");
        var road=branch.orElseThrow();
        assertEquals(SOUTH_OUTLET,road.waypoints().getFirst(),"reservation removes the blocked east outlet");
        for(var c:road.tiles().keySet()){
            assertFalse(building.contains(c.x(),c.z()),"must not cover the protected building: "+c);
            assertFalse(STREETS_H.contains(c.x(),c.z()),"must not overwrite a known vanilla street: "+c);
            assertFalse(STREETS_V.contains(c.x(),c.z()),"must not overwrite a known vanilla street: "+c);
        }
        assertTrue(obstacles.isEmpty(),"the caller's list is not modified");
    }

    @Test
    void leavesMainPadFartherThanFiveHundredBlocksUnconnectedWithoutSampling(){
        var observed=new HashSet<Long>();
        var branch=VillageBranch.solve(vanilla(List.of()),List.of(mainRoad(560,600,25,63)),(x,z)->{
            observed.add(ChunkPos.asLong(x,z));return flat(x,z);
        },List.of());
        assertTrue(branch.isEmpty(),"the sparse branch range is at most 500 blocks");
        assertTrue(observed.isEmpty(),"an out-of-range landing does not open a sampling session");
    }

    @Test
    void refusesMainWithoutACompleteNonBridgeSameHeightPadBeforeSampling(){
        var flat=mainRoad(24,80,25,63);
        var bridged=new InterRoadPlanner.Published(flat.waypoints(),flat.tiles(),
                new HashSet<>(flat.tiles().keySet()),Map.of());
        var observed=new HashSet<Long>();
        var branch=VillageBranch.solve(vanilla(List.of()),List.of(bridged),(x,z)->{
            observed.add(ChunkPos.asLong(x,z));return flat(x,z);
        },List.of());
        assertTrue(branch.isEmpty(),"bridge decks are not landings");
        assertTrue(observed.isEmpty(),"no route or endpoint sampling is spent when no pad exists");
        assertTrue(VillageBranch.solve(vanilla(List.of()),List.of(),VillageBranchTest::flat,List.of()).isEmpty());
    }

    private static RuntimeRoads.Endpoint vanilla(List<RectInt> protectedAreas){
        var anchor=new ChunkPos(0,0);
        var streets=CellSet.of(STREETS_H).union(CellSet.of(STREETS_V));
        return new RuntimeRoads.Endpoint(anchor,"vanilla",null,new TaggedVillage(anchor,streets,protectedAreas));
    }

    private static InterRoadPlanner.Published mainRoad(int x0,int x1,int z,int blockY){
        var tiles=new LinkedHashMap<Cell,RoadProfile.Tile>();
        var tile=new RoadProfile.Tile(blockY,RoadProfile.Surface.FULL,null);
        for(int x=x0;x<=x1;x++)for(int dz=-1;dz<=1;dz++)tiles.put(new Cell(x,z+dz),tile);
        return new InterRoadPlanner.Published(List.of(new GridPos(x0,blockY+1,z),new GridPos(x1,blockY+1,z)),
                tiles,Set.of(),Map.of());
    }

    private static TerrainSurvey.Sample flat(int x,int z){
        return new TerrainSurvey.Sample(x,z,64,64,Optional.empty(),TerrainSurvey.Source.NOISE_COLUMN,true);
    }
}
