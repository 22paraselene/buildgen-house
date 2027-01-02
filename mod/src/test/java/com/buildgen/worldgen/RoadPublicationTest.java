package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GridPos;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class RoadPublicationTest {
    private static final RoadProfile.Materials MATERIALS=new RoadProfile.Materials("minecraft:stone","minecraft:stone_slab","minecraft:stone_stairs");

    @BeforeAll static void bootstrap() {
        if(LoadingModList.get()==null)LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
    }

    @Test void pillarAvoidanceUsesOnlyActualRoadAndDeckColumns() {
        var chunk=new ChunkPos(-1,0);
        var road=new Cell(-16,0);var deck=new Cell(-1,15);
        var tile=new RoadProfile.Tile(63,RoadProfile.Surface.FULL,null);
        var grade=new TerrainGrade(chunk,12,TerrainGrade.OPEN_SKY,.2,true);
        grade.set(-15,0,64,.8);
        var slice=new RoadSurfaceSlice(chunk,grade,Map.of(road,tile,deck,tile),Set.of(deck),MATERIALS);
        assertTrue(slice.occupies(-16,0));assertTrue(slice.occupies(-1,15));
        assertFalse(slice.occupies(-15,0));assertFalse(slice.occupies(0,0));
        assertFalse(slice.occupies(-1,-1));assertNull(slice.at(-1,63,15));
    }

    @Test void reverseAndConcurrentReadIncludesWholeBridgeWithoutLandGrade() throws Exception {
        var route=line(63,true);
        var p=new RoadPublication("world-A","r1");
        var far=new ChunkPos(1,0);var near=new ChunkPos(-1,0);
        assertTrue(p.slice(far).isEmpty());
        var entered=new CountDownLatch(1);var proceed=new CountDownLatch(1);
        try(var workers=Executors.newFixedThreadPool(3)) {
            var publish=workers.submit(()->p.publish(List.of(route,route),List.of(),MATERIALS,s->{
                entered.countDown();
                try {if(!proceed.await(5,TimeUnit.SECONDS))throw new AssertionError("Timed out");}
                catch(InterruptedException e){throw new IllegalStateException(e);}
                return design(s);
            }));
            try {
                assertTrue(entered.await(5,TimeUnit.SECONDS));
                assertTrue(workers.submit(()->p.slice(far)).get(1,TimeUnit.SECONDS).isEmpty());
                assertFalse(workers.submit(()->p.publish(List.of(route),List.of(),MATERIALS,RoadPublicationTest::design)).get(1,TimeUnit.SECONDS));
            } finally {proceed.countDown();}
            assertTrue(publish.get(5,TimeUnit.SECONDS));
            var a=workers.submit(()->p.slice(far).orElseThrow());
            var b=workers.submit(()->p.slice(near).orElseThrow());
            var later=p.slice(far).orElseThrow();
            assertSame(later,a.get(1,TimeUnit.SECONDS));
            assertSame(p.slice(near).orElseThrow(),b.get(1,TimeUnit.SECONDS));
            assertFalse(later.hasLandGrade());
            assertTrue(later.surface().openColumns().contains(new Cell(16,0)));
            assertNull(later.surface().at(16,63,0));
            assertFalse(later.bridge().worldIntents().isEmpty());
        }
        assertEquals("world-A",p.worldKey());assertEquals("r1",p.revision());
        assertFalse(p.publish(List.of(route),List.of(),MATERIALS,s->{throw new AssertionError();}));
        assertFalse(new RoadPublication("world-B","r1").published());
    }

    @Test void rejectsProtectionConflictsAndMissingEndsBeforeExposingAnyChunk() {
        var p=new RoadPublication("world-A","r1");var route=line(63,false);
        assertThrows(IllegalArgumentException.class,()->p.publish(List.of(),List.of(),MATERIALS,RoadPublicationTest::design));
        assertThrows(IllegalArgumentException.class,()->p.publish(List.of(route),List.of(new RectInt(0,1,0,1)),MATERIALS,RoadPublicationTest::design));
        assertThrows(IllegalArgumentException.class,()->p.publish(List.of(route,line(64,false)),List.of(),MATERIALS,RoadPublicationTest::design));
        assertThrows(IllegalArgumentException.class,()->p.publish(List.of(route,line(63,true)),List.of(),MATERIALS,RoadPublicationTest::design));
        var broken=new HashMap<>(route.tiles());broken.remove(new Cell(-2,0));
        var missing=new InterRoadPlanner.Published(route.waypoints(),broken,Set.of(),Map.of());
        assertThrows(IllegalArgumentException.class,()->p.publish(List.of(missing),List.of(),MATERIALS,RoadPublicationTest::design));
        assertFalse(p.published());assertTrue(p.chunks().isEmpty());
        assertTrue(p.publish(List.of(route),List.of(),MATERIALS,RoadPublicationTest::design));
        assertTrue(p.slice(new ChunkPos(0,0)).orElseThrow().hasLandGrade());
    }

    @Test void validatesSeveralEdgesWithoutChangingTheAcceptedPublication() {
        var accepted=line(63,false);
        var p=new RoadPublication("world-A","r1");
        assertTrue(p.publish(List.of(accepted),List.of(),MATERIALS,RoadPublicationTest::design));
        var prior=p.slice(new ChunkPos(0,0)).orElseThrow();
        assertDoesNotThrow(()->RoadPublication.validate(List.of(accepted,line(63,false,8)),List.of()));
        assertThrows(IllegalArgumentException.class,()->RoadPublication.validate(List.of(accepted,line(64,false)),List.of()));
        assertThrows(IllegalArgumentException.class,()->RoadPublication.validate(List.of(accepted,line(64,false,3)),List.of()));
        assertSame(prior,p.slice(new ChunkPos(0,0)).orElseThrow());
    }

    @Test void appendPreservesBothBridgeMasksAndRejectsConflictingAuthoredBlocks() {
        var old=publication(line(63,true,0),RoadPublicationTest::design);
        var next=publication(line(63,true,8),RoadPublicationTest::design);
        var pos=new ChunkPos(0,0);
        var oldSlice=old.slice(pos).orElseThrow();var newSlice=next.slice(pos).orElseThrow();
        var joined=old.append(next);var both=joined.slice(pos).orElseThrow();
        assertSame(oldSlice,old.slice(pos).orElseThrow());assertSame(newSlice,next.slice(pos).orElseThrow());
        var deck=new HashSet<>(oldSlice.surface().openColumns());deck.addAll(newSlice.surface().openColumns());
        assertEquals(deck,both.surface().openColumns());
        assertEquals(oldSlice.bridge().worldIntents().size()+newSlice.bridge().worldIntents().size(),both.bridge().worldIntents().size());
        assertFalse(both.hasLandGrade());
        var conflicting=publication(line(63,true,0),span->{
            var t=new RoomStructureProfile.Tile(List.of("X"));
            var layer=new RoomStructureProfile.Slice(List.of(ComponentProfile.Anchor.STOREY_1),0,
                    ComponentProfile.OffsetFrom.TOP,t,t,t,RoomStructureProfile.Region.FLOOR);
            var profile=new RoomStructureProfile("other_bridge",MaterialSlot.FLOOR,
                    Map.of('X',ComponentProfile.TokenAction.material(MaterialSlot.WALL)),Map.of(),List.of(layer));
            var slots=new HashMap<MaterialSlot,com.buildgen.plan.BlockSpec>();
            for(var slot:MaterialSlot.values())slots.put(slot,com.buildgen.plan.BlockSpec.of("minecraft:gold_block"));
            return new BridgeWorks.Design(profile,com.buildgen.style.MaterialPalette.ofPlans(slots,Map.of(),Map.of()),3,1,CellSet.of());
        });
        var tilesDiffer=!oldSlice.bridge().worldIntents().equals(conflicting.slice(pos).orElseThrow().bridge().worldIntents());
        assertTrue(tilesDiffer,"Fixture must use different authored bridge blocks");
        assertThrows(IllegalArgumentException.class,()->old.append(conflicting));
        assertSame(oldSlice,old.slice(pos).orElseThrow());
    }

    private static RoadPublication publication(InterRoadPlanner.Published route,
            java.util.function.Function<BridgeWorks.Span,BridgeWorks.Design> design) {
        var result=new RoadPublication("world-A","r1");assertTrue(result.publish(List.of(route),List.of(),MATERIALS,design));return result;
    }

    private static InterRoadPlanner.Published line(int y,boolean bridge) {
        return line(y,bridge,0);
    }

    private static InterRoadPlanner.Published line(int y,boolean bridge,int z) {
        var from=new GridPos(-2,y+1,z);var to=new GridPos(18,y+1,z);
        var mask=CellSet.builder();RoadRaster.stroke(mask,from,to,RoadRaster.STANDARD.street(),null);
        var tiles=new HashMap<Cell,RoadProfile.Tile>();
        for(var c:mask.build())tiles.put(c,new RoadProfile.Tile(y,RoadProfile.Surface.FULL,null));
        return new InterRoadPlanner.Published(List.of(from,to),tiles,bridge?tiles.keySet():Set.of(),Map.of());
    }

    private static BridgeWorks.Design design(BridgeWorks.Span ignored) {
        var t=new RoomStructureProfile.Tile(List.of("X"));
        var layer=new RoomStructureProfile.Slice(List.of(ComponentProfile.Anchor.STOREY_1),0,
                ComponentProfile.OffsetFrom.TOP,t,t,t,RoomStructureProfile.Region.FLOOR);
        var p=new RoomStructureProfile("bridge_fixture",MaterialSlot.FLOOR,
                Map.of('X',ComponentProfile.TokenAction.material(MaterialSlot.FLOOR)),Map.of(),List.of(layer));
        return new BridgeWorks.Design(p,MaterialResolver.resolve(new PlainsStyleProfile(),3),3,1,CellSet.of());
    }
}
