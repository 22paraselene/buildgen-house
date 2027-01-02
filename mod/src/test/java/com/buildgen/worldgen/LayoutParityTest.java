package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.command.BuildTarget;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.LayoutGeometryChecks;
import com.buildgen.plan.BlockIntent;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.HousePlan;
import com.buildgen.plan.WorldIntent;
import com.buildgen.world.MinecraftLightEmission;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

class LayoutParityTest {
    private static final List<Direction> FACINGS = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);
    private static final Set<String> EXTRA_SEEDS = Set.of("library", "blacksmith", "manor");
    private static final GridPos ORIGIN = new GridPos(0, 64, 0);
    private static final Comparator<Cell> CELLS = Comparator.comparingInt(Cell::x).thenComparingInt(Cell::z);
    private static final Comparator<ChunkPos> CHUNKS = Comparator.comparingInt((ChunkPos c) -> c.x).thenComparingInt(c -> c.z);
    private static final Comparator<BlockIntent> LOCAL_POSITION = Comparator.comparingInt((BlockIntent b) -> b.pos().right())
            .thenComparingInt(b -> b.pos().y()).thenComparingInt(b -> b.pos().forward());
    private static final Comparator<VillageBlocks.Write> WRITES = Comparator.comparingInt((VillageBlocks.Write w) -> w.pos().getX())
            .thenComparingInt(w -> w.pos().getY()).thenComparingInt(w -> w.pos().getZ());

    @Test
    void stableGeometryOperations() {
        LayoutGeometryChecks.verify();
    }

    @Test
    void publicCourtPrefilterOnlyRejectsWhenNoRoadCanTouchItsWalkableFloor() {
        var empty=CellSet.of();
        var floor=geometryCell(0,0);
        var fountainWall=geometryCell(1,0);
        var site=new BuildingSite(null,List.of(
                new WorldIntent(new GridPos(0,63,0),BlockSpec.of("minecraft:stone"),"fixture",1),
                new WorldIntent(new GridPos(0,66,0),BlockSpec.of("minecraft:stone"),"fixture",1),
                new WorldIntent(new GridPos(1,63,0),BlockSpec.of("minecraft:stone"),"fixture",1),
                new WorldIntent(new GridPos(1,64,0),BlockSpec.of("minecraft:stone"),"fixture",1)),
                floor.union(fountainWall),floor.union(fountainWall),64,Direction.NORTH,floor,floor,empty,List.of());
        var access=PublicSpaces.courtAccess(site);
        assertEquals(floor,access.floor(),"Overhead cover does not block the two standing rows");
        assertFalse(access.couldReach(10,20,empty,null,geometryCell(11,21),geometryCell(11,20)),
                "A diagonal touch or a road removed by the authored footprint cannot reach the floor");
        assertTrue(access.couldReach(10,20,empty,null,empty,geometryCell(10,21)),"New road footprint can touch the floor");
        assertTrue(access.couldReach(10,20,empty,null,geometryCell(9,20),empty),"An existing road can touch the floor");
        var protectedCell=geometryCell(10,20);
        assertTrue(access.couldReach(10,20,protectedCell,protectedCell.bounds().orElseThrow(),empty,empty),
                "If protection clips the walkable floor, leave the decision to full validation");
    }

    @Test
    void publicCourtPrefilterIncludesUnclippedEntryCaps() {
        var empty=CellSet.of();
        var center=new GridPos(0,64,0);
        var end=new GridPos(12,64,0);
        var exit=new GridPos(6,64,6);
        var access=new GridPos(6,64,0);
        var marker=geometryCell(6,7);
        var site=new BuildingSite(null,List.of(),marker,marker,64,Direction.NORTH,marker,empty,empty,List.of());
        var plot=new VillageSkeleton.Plot(new VillageSkeleton.Request("fixture",VillageSkeleton.Role.HOUSE),site,
                marker.bounds().orElseThrow(),exit,access);
        var street=new VillageSkeleton.Edge(0,1,List.of(center,end),12,12);
        var plan=new VillageSkeleton.Plan(List.of(new VillageSkeleton.Node("start",VillageSkeleton.Role.JUNCTION,center),
                new VillageSkeleton.Node("end",VillageSkeleton.Role.JUNCTION,end)),List.of(street),List.of(plot),List.of(),0,0);
        var uncut=RoadRaster.uncutRoads(plan,RoadRaster.STANDARD);
        var raster=RoadRaster.compile(plan,RoadRaster.STANDARD);
        var cropped=raster.paving();
        assertTrue(cropped.difference(uncut).isEmpty());
        assertTrue(uncut.contains(6,7) && !cropped.contains(6,7),"Retain the original branch cap in the upper bound");
        var court=new PublicSpaces.CourtAccess(geometryCell(6,8),geometryCell(6,8).ring4());
        assertFalse(court.couldReach(0,0,empty,null,cropped,empty));
        assertTrue(court.couldReach(0,0,empty,null,uncut,empty));

        var backCap=CellSet.builder();
        RoadRaster.stroke(backCap,exit,access,RoadRaster.STANDARD.entry(),null);
        var frontOnly=raster.entries().get(0);
        assertTrue(court.couldReach(0,0,empty,null,empty,backCap.build()));
        assertFalse(court.couldReach(0,0,empty,null,empty,frontOnly),
                "A cap behind a new entry cannot serve the public floor");
        var streetFloor=geometryCell(10,2);
        var streetCourt=new PublicSpaces.CourtAccess(streetFloor,streetFloor.ring4());
        assertTrue(raster.publicSurface().contains(10,1));
        assertTrue(streetCourt.couldReach(0,0,empty,null,uncut,empty),
                "Existing public road is available even if it is excluded from the new branch mask");
    }

    private static CellSet geometryCell(int x,int z) {
        return CellSet.of(new com.buildgen.geom.RectInt(x,x+1,z,z+1));
    }

    @Test
    void extendedEntryRetainsClearanceAndThreeWideRoadStart() throws Exception {
        var fixture=PlainsMixTest.MixFixture.create();
        var anchor=fixture.anchor(17,-1,2);
        var target=BuildTarget.resolve("large_farm");
        var prepared=BuildingSite.prepare(context(target,VillageOrders.villageSeed(17,anchor),Direction.NORTH),
                MinecraftLightEmission.RESOLVER,fixture.runtime());
        for (var direction:FACINGS) {
            var actual=prepared.actual(direction);
            var shape=prepared.projection(direction);
            assertEquals(actual.approach(),shape.approach(),"Expected the same approach for this rotated farm");
            assertEquals(actual.roadApproaches(),shape.roadApproaches());
            var shift=shape.translate(-19,7,27);
            assertEquals(shape.roadApproaches().size(),shift.roadApproaches().size());
            for (var c:shape.roadApproaches()) assertTrue(shift.roadApproaches().contains(c.x()-19,c.z()+27));
            var walking=actual.approach().difference(actual.landing());
            var starts=actual.roadApproaches();
            assertFalse(starts.isEmpty(),"Farm needs a road start: "+direction);
            assertTrue(walking.size()>starts.size(),"The door-side walk should extend to the road start: "+direction);
            assertTrue(walking.intersection(actual.foundation()).isEmpty(),"Walk must not cut the foundation");
            for (var b:actual.blocks()) {
                var p=b.pos();
                assertFalse(!b.state().id().equals("minecraft:air") && walking.contains(p.x(),p.z())
                        && p.y()>=actual.groundY() && p.y()<=actual.groundY()+1,"Obstruction on the walk: "+b);
            }
            var side=actual.outward().getClockWise();
            for (var c:starts) for (int offset=-RoadRaster.STANDARD.entry()/2;offset<=RoadRaster.STANDARD.entry()/2;offset++) {
                assertFalse(actual.projection().contains(c.x()+offset*side.getStepX(),c.z()+offset*side.getStepZ()),
                        "Three-wide road start must be outside the full building projection: "+c);
            }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "BUILDGEN_LAYOUT_PARITY", matches = "true")
    void registeredBuildingsAndProjections() throws Exception {
        var runtime = PlainsMixTest.MixFixture.create().runtime(); // Bootstraps vanilla before the real catalog is used.
        var ids = BuildingBlueprintRegistry.blueprintIds().stream().sorted().toList();
        assertTrue(ids.containsAll(EXTRA_SEEDS), "Missing extra-seed fixture blueprint");
        long actualNanos = 0, projectionNanos = 0, translationNanos = 0;
        int cases = 0;
        for (String id : ids) {
            var target = BuildTarget.resolve(id);
            for (long seed : EXTRA_SEEDS.contains(id) ? new long[]{3, 0, 17} : new long[]{3}) {
                String label = "id=" + id + " seed=" + seed;
                long start = System.nanoTime();
                var project = BuildingSite.projections(context(target, seed, Direction.NORTH), MinecraftLightEmission.RESOLVER, runtime);
                projectionNanos += System.nanoTime() - start;
                for (Direction facing : FACINGS) {
                    String key = label + " facing=" + facing.name();
                    try {
                        start = System.nanoTime();
                        var actual = BuildingSite.generate(context(target, seed, facing), MinecraftLightEmission.RESOLVER, runtime);
                        actualNanos += System.nanoTime() - start;
                        siteLine("house " + key, actual);
                        start = System.nanoTime();
                        var shape = project.apply(facing);
                        projectionNanos += System.nanoTime() - start;
                        siteLine("projection " + key, shape);
                        start = System.nanoTime();
                        var moved = shape.translate(-19, 7, 27);
                        translationNanos += System.nanoTime() - start;
                        siteLine("projection-moved " + key, moved);
                        cases++;
                    } catch (RuntimeException e) {
                        throw new AssertionError(key, e);
                    }
                }
            }
        }
        System.out.printf("LAYOUT_FP houses blueprints=%d cases=%d%n", ids.size(), cases);
        time("houses operation=generate", actualNanos, cases);
        time("houses operation=projections+apply", projectionNanos, cases);
        time("houses operation=projection-translate", translationNanos, cases);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "BUILDGEN_LAYOUT_PARITY", matches = "true")
    void flatVillageAndFixedSlowOverworldVillage() throws Exception {
        var fixture = PlainsMixTest.MixFixture.create();
        var plains = fixture.biomes().getHolderOrThrow(Biomes.PLAINS);
        var flat = village("flat", new ChunkPos(1, 1), 3, fixture.runtime(),
                (x, y, z) -> plains, (x, z) -> new TerrainSurvey.Sample(x, z, 64, 64,
                        Optional.of(plains), TerrainSurvey.Source.NOISE_COLUMN, true), p -> true, c -> true);
        assertEquals(new GridPos(24, 64, 24), new GridPos(flat.centerPos().getX(), flat.centerPos().getY(), flat.centerPos().getZ()));
        assertEquals(VillageTrial.INPUT.size(), flat.outdoors().works().plan().plots().size(), "Flat control did not reach target");

        long worldSeed = 17;
        var world = fixture.world(worldSeed);
        var anchor = fixture.anchor(worldSeed, -1, 2);
        assertTrue(fixture.conflicts(worldSeed, anchor).isEmpty(), "Fixed slow anchor conflicts with vanilla spread");
        village("overworld-17-cell--1,2", anchor, PlainsMixTest.planSeed(worldSeed, anchor), fixture.runtime(),
                world.biomeAt(), world.noise(), p -> PlainsVillages.ownsInfluence(fixture.spread(), worldSeed, p),
                c -> anchor.equals(DistrictIndex.owner(fixture.spread(), worldSeed, c)));
    }

    private static GenerationContext context(BuildTarget target, long seed, Direction facing) {
        return new GenerationContext(target.blueprintId(), target.categoryId(), target.styleId(), seed, ORIGIN, facing, target.style());
    }

    private static VillageTrial.Published village(String label, ChunkPos anchor, long seed, GenerationRuntime runtime,
            VillagePredictor.Biomes biomes, BiFunction<Integer, Integer, TerrainSurvey.Sample> noise,
            Predicate<VillageTrial.Published> owns, Predicate<ChunkPos> ownsChunk) {
        var columns = new TreeMap<Cell, TerrainSurvey.Sample>(CELLS);
        BiFunction<Integer, Integer, TerrainSurvey.Sample> predict = (x, z) -> {
            var sample = noise.apply(x, z);
            if (columns.put(new Cell(x, z), sample) != null) throw new AssertionError(label + " repeated noise column " + x + "," + z);
            return sample;
        };
        long start = System.nanoTime();
        var initial = PlainsPlanner.survey(anchor, PlainsMixTest::allowedBiome, biomes, predict)
                .orElseThrow(() -> new AssertionError(label + " did not pass initial survey"));
        time(label + " operation=survey", System.nanoTime() - start, columns.size());
        var diagnostics = new ArrayList<String>();
        start = System.nanoTime();
        var plan = PlainsPlanner.expand(initial, seed, runtime, VillageTrial.INPUT, predict,
                        p -> owns.test(p) && PlainsMixTest.hasNearNonAir(anchor, p), ownsChunk, diagnostics::add)
                .orElseThrow(() -> new AssertionError(label + " did not publish: " + diagnostics));
        time(label + " operation=expand", System.nanoTime() - start, 1);
        assertEquals(anchor, plan.centerChunk());
        var works = plan.outdoors().works();
        var layout = works.plan();
        var roads = works.farmSite().roads().tiles();
        var roadDigest = new Digest();
        roads.entrySet().stream().sorted(Map.Entry.comparingByKey(CELLS)).forEach(e -> {
            var tile = e.getValue();
            roadDigest.cell(e.getKey())
                    .i(tile.blockY()).s(tile.surface().name()).s(tile.rise() == null ? "" : tile.rise().name());
        });
        var columnDigest = new Digest();
        columns.forEach((cell, sample) -> columnDigest.cell(cell).i(sample.x()).i(sample.z()).i(sample.surfaceY()).i(sample.floorY())
                .s(sample.biome().map(b -> b.unwrapKey().orElseThrow().location().toString()).orElse(""))
                .s(sample.source().name()).b(sample.valid()));
        var center = plan.centerPos();
        System.out.printf("LAYOUT_FP village %s seed=%d anchor=%d,%d center=%d,%d,%d target=%d plots=%d streets=%d removed=%d rerouted=%d"
                        + " roadCells=%d roads=%s noiseColumns=%d noise=%s gradeChunks=%d writeChunks=%d outdoorChunks=%d%n",
                label, seed, anchor.x, anchor.z, center.getX(), center.getY(), center.getZ(), VillageTrial.INPUT.size(), layout.plots().size(),
                layout.streets().size(), layout.removed(), layout.rerouted(), roads.size(), roadDigest.hex(), columns.size(), columnDigest.hex(),
                plan.grades().size(), plan.blocks().chunks().size(), plan.outdoors().chunks().size());
        assertFalse(layout.plots().isEmpty(), label);
        for (int i = 0; i < layout.plots().size(); i++) {
            var plot = layout.plots().get(i);
            var box = plot.bounds();
            var request = plot.request();
            siteLine("plot " + label + " index=" + i + " id=" + request.id() + " role=" + request.role().name()
                    + " bounds=" + box.x0() + "," + box.x1() + "," + box.z0() + "," + box.z1()
                    + " exit=" + coords(plot.exit()) + " access=" + coords(plot.access()), plot.site());
        }
        var chunks = new TreeSet<ChunkPos>(CHUNKS);
        chunks.addAll(plan.grades().keySet());
        chunks.addAll(plan.workChunks());
        for (var chunk : chunks) {
            var writes = plan.blocks().slice(chunk).stream().sorted(WRITES).toList();
            var blocks = new Digest();
            writes.forEach(w -> blocks.i(w.pos().getX()).i(w.pos().getY()).i(w.pos().getZ()).state(w.state()).b(w.onlyIfReplaceable()));
            var grade = plan.grades().get(chunk);
            System.out.printf("LAYOUT_FP slice %s chunk=%d,%d writes=%d blocks=%s density=%s outdoors=%s%n",
                    label, chunk.x, chunk.z, writes.size(), blocks.hex(),
                    grade == null ? "-" : density(grade, chunk, center.getY()), plan.outdoors().chunks().contains(chunk));
        }
        return plan;
    }

    private static String density(TerrainGrade grade, ChunkPos chunk, int centerY) {
        var digest = new Digest();
        for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
            for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
                for (int dy = -48; dy <= 128; dy += 4) {
                    digest.l(Double.doubleToLongBits(grade.blend(x, centerY + dy, z, -0.25)));
                    digest.l(Double.doubleToLongBits(grade.blend(x, centerY + dy, z, 0.25)));
                }
            }
        }
        return digest.hex();
    }

    private static String coords(GridPos p) {
        return p == null ? "-" : p.x() + "," + p.y() + "," + p.z();
    }

    private static void siteLine(String key, BuildingSite site) {
        var plan = site.plan();
        var geometry = new Digest().i(site.groundY()).s(site.outward().name()).cells(site.foundation())
                .cells(site.projection()).cells(site.opening()).cells(site.landing()).cells(site.approach());
        System.out.printf("LAYOUT_FP %s floors=%d notes=%d localIntents=%d house=%s worldIntents=%d compiled=%s"
                        + " groundY=%d outward=%s cells=%d,%d,%d,%d,%d geometry=%s obstructions=%d conflicts=%s%n",
                key, plan.floors(), plan.notes().size(), plan.localIntents().size(), localIntents(plan, plan.localIntents()), site.blocks().size(),
                worldIntents(site.blocks()), site.groundY(), site.outward().name(), site.foundation().size(), site.projection().size(),
                site.opening().size(), site.landing().size(), site.approach().size(), geometry.hex(), site.obstructions().size(),
                worldIntents(site.obstructions()));
        // The ordered list stream's stable sort leaves same-position conflict ordering visible.
        var byPosition = plan.localIntents().stream().sorted(LOCAL_POSITION).toList();
        System.out.printf("LAYOUT_LOCAL_BY_POS %s house=%s%n", key, localIntents(plan, byPosition));
    }

    private static String localIntents(HousePlan plan, List<BlockIntent> intents) {
        var digest = new Digest().s(plan.categoryId()).s(plan.styleId()).l(plan.resolvedSeed()).i(plan.generatorVersion())
                .s(plan.entranceFacing().name()).i(plan.floors()).i(plan.notes().size());
        plan.notes().forEach(digest::s);
        digest.i(intents.size());
        for (var intent : intents) {
            var p = intent.pos();
            digest.i(p.right()).i(p.y()).i(p.forward()).state(intent.state()).s(intent.owner())
                    .i(intent.priority()).b(intent.onlyIfReplaceable());
        }
        return digest.hex();
    }

    private static String worldIntents(List<WorldIntent> intents) {
        var digest = new Digest().i(intents.size());
        for (var intent : intents) {
            var p = intent.pos();
            digest.i(p.x()).i(p.y()).i(p.z()).state(intent.state()).s(intent.owner()).i(intent.priority()).b(intent.onlyIfReplaceable());
        }
        return digest.hex();
    }

    private static void time(String key, long nanos, int cases) {
        System.out.printf(Locale.ROOT, "LAYOUT_TIME %s cases=%d ms=%.3f%n", key, cases, nanos / 1e6);
    }

    private static final class Digest {
        private final MessageDigest hash;

        Digest() {
            try {
                hash = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new AssertionError(e);
            }
        }

        Digest i(int v) {
            for (int shift = 24; shift >= 0; shift -= 8) hash.update((byte) (v >>> shift));
            return this;
        }

        Digest l(long v) { return i((int) (v >>> 32)).i((int) v); }
        Digest b(boolean value) { i(value ? 1 : 0); return this; }

        Digest s(String value) {
            var utf8 = value.getBytes(StandardCharsets.UTF_8);
            i(utf8.length);
            hash.update(utf8);
            return this;
        }

        Digest cell(Cell c) { return i(c.x()).i(c.z()); }

        Digest cells(CellSet cells) {
            i(cells.size());
            for (var c : cells) cell(c); // CellSet guarantees sorted iteration.
            return this;
        }

        Digest state(BlockSpec spec) {
            return s(spec.id()).properties(spec.properties());
        }

        Digest state(BlockState state) {
            var properties = new TreeMap<String, String>();
            for (var p : state.getProperties()) properties.put(p.getName(), valueName(state, p));
            return s(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString()).properties(properties);
        }

        private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> p) {
            return p.getName(state.getValue(p));
        }

        private Digest properties(Map<String, String> props) {
            i(props.size());
            new TreeMap<>(props).forEach((name, value) -> s(name).s(value));
            return this;
        }

        String hex() { return HexFormat.of().formatHex(hash.digest()); }
    }
}
