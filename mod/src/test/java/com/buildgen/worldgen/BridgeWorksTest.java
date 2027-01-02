package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import java.util.*;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

class BridgeWorksTest {
    @Test void compilesTwoAxesAndReassemblesNegativeBoundarySlices() {
        var tiles=new HashMap<Cell,RoadProfile.Tile>();
        fill(tiles,new RectInt(-18,-11,-3,0),63);
        fill(tiles,new RectInt(18,21,13,21),70);
        var plan=BridgeWorks.compile(tiles,tiles.keySet(),span->design(twoLayers(),CellSet.of()));
        assertEquals(List.of(new BridgeWorks.Span(new GridPos(-18,64,-2),new GridPos(-12,64,-2),Direction.EAST,3,7),
                new BridgeWorks.Span(new GridPos(19,71,13),new GridPos(19,71,20),Direction.SOUTH,3,8)),plan.spans());
        assertEquals(2*tiles.size(),plan.worldIntents().size());
        assertTrue(plan.postFeet().isEmpty());
        var rebuilt=new HashSet<WorldIntent>();
        plan.slices().forEach((chunk,slice)->slice.worldIntents().forEach(w->{
            assertEquals(chunk,new ChunkPos(w.pos().x()>>4,w.pos().z()>>4));
            assertTrue(rebuilt.add(w));
            var t=tiles.get(new Cell(w.pos().x(),w.pos().z()));
            assertTrue(t!=null && (w.pos().y()==t.blockY() || w.pos().y()==t.blockY()-1));
        }));
        assertEquals(Set.copyOf(plan.worldIntents()),rebuilt);
    }

    @Test void returnsAuthoredPostFeetByChunkWithoutExtension() {
        var tiles=new HashMap<Cell,RoadProfile.Tile>();
        fill(tiles,new RectInt(-18,-11,-3,0),63);
        var post=CellSet.of(new RectInt(1,2,2,3));
        var profile=profile(List.of(layer(ComponentProfile.OffsetFrom.TOP,RoomStructureProfile.Region.FLOOR),
                layer(ComponentProfile.OffsetFrom.FLOOR,RoomStructureProfile.Region.POSTS)));
        var plan=BridgeWorks.compile(tiles,tiles.keySet(),span->design(profile,post));
        var foot=new GridPos(-16,62,-1);
        assertEquals(List.of(foot),plan.postFeet());
        assertEquals(List.of(foot),plan.slice(new ChunkPos(-1,-1)).postFeet());
        assertTrue(plan.worldIntents().stream().anyMatch(w->w.pos().equals(foot) && w.owner().equals("bridge.post")));
        assertTrue(plan.worldIntents().stream().noneMatch(w->w.pos().y()<62));
    }

    @Test void evenWidthsKeepTheFullFootprintInBothAxes() {
        var tiles=new HashMap<Cell,RoadProfile.Tile>();
        fill(tiles,new RectInt(-4,2,-4,0),63);fill(tiles,new RectInt(4,8,-4,2),63);
        var plan=BridgeWorks.compile(tiles,tiles.keySet(),span->design(twoLayers(),CellSet.of()));
        assertEquals(new GridPos(-4,64,-2),plan.spans().getFirst().start());
        assertEquals(new GridPos(5,64,-4),plan.spans().getLast().start());
        assertEquals(Set.copyOf(tiles.keySet()),plan.worldIntents().stream().filter(w->w.pos().y()==63)
                .map(w->new Cell(w.pos().x(),w.pos().z())).collect(java.util.stream.Collectors.toSet()));
    }

    @Test void rejectsIncompleteRaggedUnevenOrUncoveredDecks() {
        var tiles=new HashMap<Cell,RoadProfile.Tile>();
        fill(tiles,new RectInt(0,7,0,3),63);
        var sharedDeck=Set.copyOf(tiles.keySet());
        var bad=new Cell(3,0);
        tiles.put(bad,new RoadProfile.Tile(64,RoadProfile.Surface.FULL,null));
        assertThrows(IllegalArgumentException.class,()->BridgeWorks.compile(tiles,sharedDeck,s->design(twoLayers(),CellSet.of())));
        tiles.remove(bad);
        assertThrows(IllegalArgumentException.class,()->BridgeWorks.compile(tiles,sharedDeck,s->design(twoLayers(),CellSet.of())));
        assertThrows(IllegalArgumentException.class,()->BridgeWorks.compile(tiles,tiles.keySet(),s->design(twoLayers(),CellSet.of())));
        tiles.put(bad,new RoadProfile.Tile(63,RoadProfile.Surface.FULL,null));
        var underlayer=profile(List.of(layer(ComponentProfile.OffsetFrom.FLOOR,RoomStructureProfile.Region.FLOOR)));
        assertThrows(IllegalArgumentException.class,()->BridgeWorks.compile(tiles,sharedDeck,s->design(underlayer,CellSet.of())));
        var tooLong=new HashMap<Cell,RoadProfile.Tile>();
        fill(tooLong,new RectInt(0,InterRoadPlanner.MAX_BRIDGE+2,0,1),63);
        assertThrows(IllegalArgumentException.class,()->BridgeWorks.compile(tooLong,tooLong.keySet(),s->design(twoLayers(),CellSet.of())));
    }

    private static BridgeWorks.Design design(RoomStructureProfile p,CellSet columns) {
        return new BridgeWorks.Design(p,MaterialResolver.resolve(new PlainsStyleProfile(),3),3,2,columns);
    }

    private static void fill(Map<Cell,RoadProfile.Tile> tiles,RectInt rect,int y) {
        for(var c:CellSet.of(rect)) tiles.put(c,new RoadProfile.Tile(y,RoadProfile.Surface.FULL,null));
    }

    private static RoomStructureProfile twoLayers() {
        return profile(List.of(layer(ComponentProfile.OffsetFrom.FLOOR,RoomStructureProfile.Region.FLOOR),
                layer(ComponentProfile.OffsetFrom.TOP,RoomStructureProfile.Region.FLOOR)));
    }

    private static RoomStructureProfile profile(List<RoomStructureProfile.Slice> layers) {
        return new RoomStructureProfile("bridge_fixture",MaterialSlot.FLOOR,
                Map.of('X',ComponentProfile.TokenAction.material(MaterialSlot.FLOOR)),Map.of(),layers);
    }

    private static RoomStructureProfile.Slice layer(ComponentProfile.OffsetFrom from,RoomStructureProfile.Region region) {
        var t=new RoomStructureProfile.Tile(List.of("X"));
        return new RoomStructureProfile.Slice(List.of(ComponentProfile.Anchor.STOREY_1),0,from,t,t,t,region);
    }
}
