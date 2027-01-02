package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeRoadsTest {
    @Test void preflightUsesHorizontalStraightDistanceOnly(){
        var a=new net.minecraft.world.level.ChunkPos(-48,0);
        assertTrue(RuntimeRoads.withinRange(a,new net.minecraft.world.level.ChunkPos(48,0)));
        assertFalse(RuntimeRoads.withinRange(a,new net.minecraft.world.level.ChunkPos(48,1)));
        assertTrue(RuntimeRoads.withinRange(a,new net.minecraft.world.level.ChunkPos(12,70)));
        assertFalse(RuntimeRoads.withinRange(a,a));
        var far=new RuntimeRoads.Endpoint(new net.minecraft.world.level.ChunkPos(49,0),"far",null,null);
        assertTrue(LegacyRoadPairs.tagged("w","v",new RuntimeRoads.Endpoint(a,"a",null,null),far,null,null,0,
                p->fail("no publication"),(x,z)->fail("no sampling"),List.of()).isEmpty());
    }
    @Test void requiresAllThreeCompiledLanesAtTheOuterPublicEdge() {
        var street=CellSet.of(new RectInt(0,5,-1,2));
        var tile=new RoadProfile.Tile(62,RoadProfile.Surface.FULL,null);
        var tiles=new HashMap<Cell,RoadProfile.Tile>();
        street.forEach(c->tiles.put(c,tile));
        var wanted=new GridPos(40,63,0);
        var port=new InterRoadPlanner.Port(new GridPos(6,63,0),Direction.EAST);
        assertEquals(List.of(port),RuntimeRoads.ports(street,tiles,wanted));
        tiles.put(new Cell(5,0),tile);
        assertTrue(RuntimeRoads.ports(street,tiles,wanted).isEmpty());
        tiles.remove(new Cell(5,0));
        tiles.remove(new Cell(4,1));
        assertTrue(RuntimeRoads.ports(street,tiles,wanted).isEmpty());
        assertFalse(RuntimeRoads.preservesJoin(Map.of(new Cell(5,0),tile),port));
        assertTrue(RuntimeRoads.preservesJoin(Map.of(new Cell(5,-1),tile,new Cell(5,0),tile,new Cell(5,1),tile),port));
    }

    @Test void bridgeFactoryRebuildsTheTwoLayerTechnicalProfileAndSparseFeet() {
        var mask=CellSet.of(new RectInt(0,7,0,3));
        var tiles=new HashMap<Cell,RoadProfile.Tile>();
        mask.forEach(c->tiles.put(c,new RoadProfile.Tile(63,RoadProfile.Surface.FULL,null)));
        var design=RuntimeRoads.bridgeDesign(MaterialResolver.resolve(new PlainsStyleProfile(),3),3);
        var bridge=BridgeWorks.compile(tiles,tiles.keySet(),design);
        assertEquals(42,bridge.worldIntents().size());
        assertEquals(6,bridge.postFeet().size());
        assertTrue(bridge.postFeet().stream().allMatch(p->p.y()==62));
    }
}
