package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.*;
import com.buildgen.style.PlainsStyleProfile;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class BuildingSiteTest {
    static GenerationContext context(String id, long seed, Direction facing, GridPos origin) {
        var config = BuildingBlueprintRegistry.configFor(id);
        return new GenerationContext(id,config.category(),config.styleId(),seed,origin,facing,new PlainsStyleProfile());
    }

    static BuildingSite generate(GenerationContext context) {
        return BuildingSite.generate(context,LightEmissionResolver.NONE,runtime());
    }

    private static GenerationRuntime runtime() {
        var runtime = new GenerationRuntime(GenerationRuntime.defaults().blocks(),
                ConfigLoader.loadBundledStateMappings(),ConfigLoader.loadBundledColors());
        return runtime;
    }

    @Test
    void realEntrancesAndFinalFootprints() {
        for (var id : List.of("small_house","armorer","church","meeting_point")) {
            var context = context(id,3,Direction.NORTH,new GridPos(0,64,0));
            var site = generate(context);
            System.out.printf("SITE %s foundation=%d bounds=%s projection=%s entry=%s porch=%s approach=%s conflicts=%s%n",
                    id,site.foundation().size(),site.foundation().bounds(),site.projection().bounds(),site.opening(),
                    site.landing(),site.approach(),site.obstructions());
            assertEquals(Direction.SOUTH,site.outward());
            assertTrue(site.foundation().difference(site.projection()).isEmpty());
            assertTrue(site.opening().isConnected());
            assertFalse(site.approach().isEmpty());
            assertTrue(site.obstructions().isEmpty(),site.obstructions()::toString);
            assertEquals(BlockIntentCompiler.compile(site.plan(),context),site.blocks());
        }
    }

    @Test
    void rotateEntranceWithHouseAndKeepBothLeaves() {
        var widths = new HashSet<Integer>();
        for (long seed : List.of(0L,3L)) {
            for (var facing : Direction.Plane.HORIZONTAL) {
                var site = generate(context("small_house",seed,facing,new GridPos(-24,75,31)));
                widths.add(site.opening().size());
                assertEquals(facing.getOpposite(),site.outward());
                assertTrue(site.obstructions().isEmpty());
                for (var c : site.opening()) {
                    assertTrue(site.approach().contains(c.x()+site.outward().getStepX(),c.z()+site.outward().getStepZ()));
                    var door = site.blocks().stream().filter(b -> b.pos().equals(new GridPos(c.x(),76,c.z()))).findFirst().orElseThrow();
                    assertEquals("lower",door.state().properties().get("half"));
                    assertEquals(site.outward().getName(),door.state().properties().get("facing"));
                }
            }
        }
        assertTrue(widths.stream().anyMatch(w -> w > 1),"Exercise a multi-leaf door");
    }

    @Test
    void preparedSitesMatchLegacyProjectionAndDirectAssemblyAcrossDirections() {
        var runtime=runtime();
        var lights=LightEmissionResolver.NONE;
        var origin=new GridPos(-24,75,31);
        for (var id : List.of("small_house","church","meeting_point")) {
            var source=context(id,3,Direction.NORTH,origin);
            var prepared=BuildingSite.prepare(source,lights,runtime);
            var legacy=BuildingSite.projections(source,lights,runtime);
            for (var direction : List.of(Direction.WEST,Direction.NORTH,Direction.SOUTH,Direction.EAST,Direction.WEST)) {
                var target=context(id,3,direction,origin);
                var actual=prepared.actual(direction);
                var direct=BuildingSite.generate(target,lights,runtime);
                assertEquals(direct,actual,id+" "+direction+" actual");
                assertEquals(direct.plan().notes(),actual.plan().notes());
                assertEquals(HouseGenerator.GENERATOR_VERSION,actual.plan().generatorVersion());
                var expected=legacy.apply(direction);
                var projected=prepared.projection(direction);
                assertEquals(expected.translate(-5,3,12),projected.translate(-2,2,7).translate(-3,1,5));
                assertEquals(expected,projected,id+" "+direction+" projection");
                assertEquals(BlockIntentCompiler.compile(prepared.north().site().plan(),target),projected.blocks());
            }
            var warmed=BuildingSite.prepare(source,lights,runtime,prepared.north());
            assertSame(prepared.north().site(),warmed.actual(Direction.NORTH));
            assertEquals(legacy.apply(Direction.SOUTH),warmed.projection(Direction.SOUTH));
            assertEquals(prepared.actual(Direction.SOUTH),warmed.actual(Direction.SOUTH));
        }
    }

    @Test
    void projectedHallConflictsFollowTargetWorldExitOrderAndStandingHeight() {
        var source=context("meeting_point",3,Direction.NORTH,new GridPos(0,64,0));
        var plan=generate(source).plan();
        var opening=CellSet.of(new RectInt(-1,2,0,1));
        var approach=CellSet.of(new RectInt(-1,2,1,2));
        var conflicts=List.of(conflict(-1,65,0),conflict(-1,66,0),conflict(-1,66,1),conflict(1,65,0),conflict(1,66,1));
        var north=new BuildingSite(plan,conflicts,opening,opening.union(approach),65,Direction.SOUTH,
                opening,CellSet.of(),approach,conflicts);
        var prepared=BuildingSite.prepare(source,LightEmissionResolver.NONE,runtime(),new BuildingSite.North(north,true));
        var south=prepared.projection(Direction.SOUTH);
        assertEquals(Direction.NORTH,south.outward());
        assertEquals(List.of(conflict(-1,65,0),conflict(-1,66,-1),conflict(1,65,0),conflict(1,66,0),conflict(1,66,-1)),
                south.obstructions());
        assertEquals(CellSet.of(new RectInt(-1,2,-1,0)),south.approach());
    }

    private static WorldIntent conflict(int x,int y,int z) {
        return new WorldIntent(new GridPos(x,y,z),BlockSpec.of("minecraft:stone"),"obstruction",1);
    }

    @Test
    void mergedGradesHonorPinsAndAreIndependentOfOrder() {
        var a = List.of(new GridPos(-2,66,0),new GridPos(-2,67,1));
        var b = List.of(new GridPos(2,70,0),new GridPos(2,71,1));
        var ab = new VillageGradePlan.Builder().road(a).road(b).build();
        var ba = new VillageGradePlan.Builder().road(b).road(a).build();
        assertThrows(IllegalArgumentException.class, () -> new VillageGradePlan.Builder().road(a).road(List.of(new GridPos(-2,70,0))));
        assertThrows(IllegalArgumentException.class, () -> new VillageGradePlan.Builder().road(List.of(a.getFirst(),b.getFirst())));
        assertThrows(IllegalArgumentException.class, () -> new VillageGradePlan.Builder().road(List.of(a.getFirst(),new GridPos(-1,70,0))));
        assertThrows(IllegalArgumentException.class, () -> new VillageGradePlan.Builder().road(a).road(List.of(new GridPos(-1,70,0))));
        var left = ab.compile(4,16,true,false);
        var right = ba.compile(4,16,true,false);
        assertFalse(left.containsKey(new net.minecraft.world.level.ChunkPos(5,5)));
        for (int cx : new int[]{0,-1}) {
            var chunk = new net.minecraft.world.level.ChunkPos(cx,0);
            var first = left.get(chunk);
            var second = right.get(chunk);
            for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) for (int y = 54; y < 90; y++) {
                assertEquals(first.blend(x,y,0,.3),second.blend(x,y,0,.3));
                if ((x == -2 || x == 2) && Math.abs(y - ab.target(x,0)) <= 1)
                    assertEquals(y < ab.target(x,0),first.blend(x,y,0,.3)>0,"core pin");
            }
        }
    }

    @Test
    void distanceAcrossTilesMatchesEuclideanRadiusAndPreservesDeepDensity() {
        var p = new VillageGradePlan.Builder().road(List.of(new GridPos(-1,64,-1))).build();
        assertEquals(1,p.compile(0,16,true,false).size());
        for (boolean merge : List.of(false,true)) {
            var field = p.compile(24,16,merge,false);
            for (int x=-27; x<=26; x++) for (int z=-27; z<=26; z++) {
                var slice = field.get(new net.minecraft.world.level.ChunkPos(x>>4,z>>4));
                double d = Math.hypot(x+1,z+1);
                double w = d > 24 ? 0 : TerrainGrade.fade(d/25);
                assertEquals(.3-.4*w,slice == null ? .3 : slice.blend(x,64,z,.3),1e-12);
                if (slice != null) {
                    assertEquals(-.3,slice.blend(x,51,z,-.3));
                    assertEquals(.3,slice.blend(x,80,z,.3));
                }
            }
        }
    }

    @Test
    void fillRecedesFasterWithoutMovingPinsOrCreatingTileSeams() {
        var origin = new net.minecraft.world.level.ChunkPos(0,0);
        for (int shift : new int[]{0,27,64,-64}) {
            var plan = new VillageGradePlan.Builder().road(List.of(new GridPos(shift-4,64,0)))
                    .road(List.of(new GridPos(shift+4,68,0))).build();
            var field = plan.compile();
            var normal = plan.compile(24,16,false,false);
            for (int x=shift-4; x<=shift+4; x++) {
                var pos = new net.minecraft.world.level.ChunkPos(x>>4,0);
                var grade = field.get(pos);
                if (x==shift-4 || x==shift+4) {
                    int y = plan.target(x,0);
                    assertTrue(grade.blend(x,y-1,0,-1)>0 && grade.blend(x,y,0,1)<0);
                } else assertTrue(grade.blend(x,62,0,-.3)<normal.get(pos).blend(x,62,0,-.3));
            }
            var reference = new VillageGradePlan.Builder().road(List.of(new GridPos(4,64,8)))
                    .road(List.of(new GridPos(12,68,8))).build().compile().get(origin);
            for (int dx=-6; dx<=6; dx++) for (int y=59; y<=72; y++) {
                int x = shift+dx;
                assertEquals(reference.blend(8+dx,y,8,.3),field.get(new net.minecraft.world.level.ChunkPos(x>>4,0)).blend(x,y,0,.3));
            }
        }
    }

    @Test
    void rejectsBlockedOrUnconnectedEntriesAndKeepsEavesOutOfStreet() {
        var site = generate(context("small_house",0,Direction.NORTH,new GridPos(0,64,0)));
        var builder = new VillageGradePlan.Builder().building(site);
        assertThrows(IllegalStateException.class,builder::build);
        var eave = site.projection().difference(site.foundation()).iterator().next();
        assertThrows(IllegalArgumentException.class, () -> builder.road(List.of(new GridPos(eave.x(),65,eave.z()))));
        var c = site.approach().iterator().next();
        var post = new WorldIntent(new GridPos(c.x(),site.groundY(),c.z()),BlockSpec.of("minecraft:oak_log"),"support",1);
        var blocked = new BuildingSite(site.plan(),site.blocks(),site.foundation(),site.projection(),site.groundY(),
                site.outward(),site.opening(),site.landing(),site.approach(),List.of(post));
        assertThrows(IllegalArgumentException.class, () -> new VillageGradePlan.Builder().building(blocked));
    }
}
