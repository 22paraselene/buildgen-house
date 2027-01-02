package com.buildgen.worldgen;

import static com.buildgen.worldgen.VillageSkeleton.Role.CENTER;
import static com.buildgen.worldgen.VillageSkeleton.Role.HOUSE;
import static com.buildgen.worldgen.VillageSkeleton.Role.LANDMARK;
import static com.buildgen.worldgen.VillageSkeleton.Role.PUBLIC;
import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import com.buildgen.preview.PreviewPaths;
import com.buildgen.world.HousePlacer;
import com.buildgen.world.MinecraftBlockCatalog;
import com.buildgen.worldgen.VillageSkeleton.Request;
import com.mojang.serialization.Lifecycle;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.IntBinaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.Test;

class VillageScaleTest {
    private static final long SEED = 3;
    private static final int CENTER_BLOCK = 24;
    private static final int FLAT_Y = 64;
    private static final int SAMPLE_LIMIT = 36;
    private static final int REFERENCE_RADIUS = 8;
    private static final int WORK_RADIUS = 12;
    private static final int LARGE_SAMPLE_LIMIT = 64;
    private static final ChunkPos ANCHOR = new ChunkPos(1, 1);
    private static final ChunkPos REMOTE_ANCHOR = new ChunkPos(2, 2);
    private static final IntBinaryOperator FLAT = (x, z) -> FLAT_Y;
    private static final Request SMALL_HOUSE = new Request("small_house", HOUSE);
    private static final List<Request> CONTROL = List.of(new Request("church", LANDMARK), new Request("garden", PUBLIC),
            new Request("meeting_point", CENTER), new Request("fountain", PUBLIC), new Request("armorer", HOUSE),
            new Request("large_farm", HOUSE), new Request("mason", HOUSE), SMALL_HOUSE, SMALL_HOUSE, SMALL_HOUSE);
    private static final List<Request> REMOTE_RECIPE = requests(30);
    private static Run cachedRemote;

    @Test void flatControlAndExpandedVillageAreCompleteAndRepeatable() {
        var runtime = runtime();
        assertAll("Flat-scale comparison", () -> verifyReplay(runtime, 0), () -> verifyReplay(runtime, 10));
    }

    @Test void largerRecipesAndChangedTerrainReportPublicationOrRejection() throws IOException {
        boolean render = "true".equals(System.getenv("BUILDGEN_SCALE_PREVIEW"));
        if (render) for (String name : List.of("scale-flat-20", "scale-flat-30", "scale-flat-40", "scale-flat-40-remote"))
            Files.deleteIfExists(PreviewPaths.resolve("village", "square", name + ".png"));
        var runtime = runtime();
        assertEquals(WORK_RADIUS, PlainsPlanner.WORK_RADIUS);
        run("slope-diagnostic", runtime, ANCHOR, requests(10),
                (x, z) -> FLAT_Y + Math.floorDiv(x - CENTER_BLOCK, PredictionGrid.STEP), true);
        Optional<VillageTrial.Published> comparison = Optional.empty();
        for (int added : new int[]{20, 30}) {
            var result = run("flat-diagnostic", runtime, ANCHOR, requests(added), FLAT, true);
            if (result.published().isPresent()) comparison = result.published();
        }
        var selected = remoteFixture();
        var remote = selected.published().orElseThrow();
        var replay = planRemote("flat-remote-repeat", false);
        equivalent(remote, replay.published().orElseThrow());
        assertEquals(selected.columns(), replay.columns(), "Different remote survey samples or order on replay");
        if (render) {
            preview(verifyReplay(runtime, 10), "");
            if (comparison.isPresent()) preview(comparison.orElseThrow(), "");
            preview(remote, "-remote");
        }
    }

    static VillageTrial.Published flatRemoteVillage() {
        return remoteFixture().published().orElseThrow();
    }

    static VillageTrial.Published planFlatRemoteVillage() {
        return planRemote("flat-remote-rebuild", true).published().orElseThrow();
    }

    private static synchronized Run remoteFixture() {
        if (cachedRemote == null) cachedRemote = planRemote("flat-remote", true);
        return cachedRemote;
    }

    private static Run planRemote(String label, boolean diagnose) {
        // The original phase can finish 40 plots with only road work outside radius 8.
        var result = run(label, runtime(), REMOTE_ANCHOR, REMOTE_RECIPE, FLAT, diagnose);
        assertTrue(result.remoteConstruction(), () -> "No complete village wrote a real building beyond radius 8: " + result.report());
        return result;
    }

    private static GenerationRuntime runtime() {
        assertNotNull(OverworldFixture.VANILLA);
        return new GenerationRuntime(MinecraftBlockCatalog.INSTANCE,
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
    }

    private static VillageTrial.Published verifyReplay(GenerationRuntime runtime, int added) {
        var recipe = requests(added);
        var first = run("flat", runtime, ANCHOR, recipe, FLAT, true);
        assertTrue(first.published().isPresent(), first::report);
        var again = run("flat-repeat", runtime, ANCHOR, recipe, FLAT, false);
        assertTrue(again.published().isPresent(), again::report);
        var village = first.published().orElseThrow();
        equivalent(village, again.published().orElseThrow());
        assertEquals(first.columns(), again.columns(), "Different survey samples or order on replay");
        return village;
    }

    private static List<Request> requests(int added) {
        var recipe = new ArrayList<>(CONTROL);
        recipe.addAll(Collections.nCopies(added, SMALL_HOUSE));
        return List.copyOf(recipe);
    }

    private record Run(Optional<VillageTrial.Published> published, List<Long> columns, String report,
                       boolean remoteConstruction) {}

    private static Run run(String terrain, GenerationRuntime runtime, ChunkPos anchor, List<Request> recipe,
                           IntBinaryOperator height, boolean diagnose) {
        boolean large = recipe.size() > 20;
        int sampleLimit = large ? LARGE_SAMPLE_LIMIT : SAMPLE_LIMIT;
        var biome = OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS);
        var sampled = new ArrayList<Long>();
        var unique = new HashSet<Long>();
        BiFunction<Integer, Integer, TerrainSurvey.Sample> predict = (x, z) -> {
            assertTrue(sampled.size() < sampleLimit, () -> "Prediction budget exceeded for " + recipe.size() + " plots");
            long key = ChunkPos.asLong(x, z);
            assertTrue(unique.add(key), () -> "Resampled support column at " + x + "," + z);
            sampled.add(key);
            int y = height.applyAsInt(x, z);
            return new TerrainSurvey.Sample(x, z, y, y, Optional.of(biome), TerrainSurvey.Source.NOISE_COLUMN, true);
        };
        var initial = PlainsPlanner.survey(anchor, biome::equals, (x, y, z) -> biome, predict).orElseThrow();
        var original = initial.grid().orElseThrow().columns();
        assertEquals(16, original.size());
        assertEquals(original.keySet(), unique);
        var center = initial.site().orElseThrow().center();
        assertEquals(anchor.getMiddleBlockX(), center.x());
        assertEquals(anchor.getMiddleBlockZ(), center.z());

        var failures = new ArrayList<String>();
        var result = diagnose ? PlainsPlanner.expand(initial, SEED, runtime, recipe, predict, failures::add)
                : PlainsPlanner.expand(initial, SEED, runtime, recipe, predict);
        String outcome;
        boolean remote = false;
        if (result.isPresent()) {
            var village = result.orElseThrow();
            assertEquals(initial.site(), village.survey().site());
            var grid = village.survey().grid().orElseThrow().columns();
            assertEquals(unique, grid.keySet());
            original.forEach((key, sample) -> assertEquals(sample, grid.get(key)));
            outcome = verify(village, recipe, anchor, large ? WORK_RADIUS : REFERENCE_RADIUS);
            if (large) {
                int coverage = radius(village.survey().grid().orElseThrow().growArea(), anchor);
                var readback = verifyConstruction(village, anchor);
                assertTrue(readback.radius() <= WORK_RADIUS, () -> "Writes exceeded work range: " + readback);
                outcome += " coverageRadius=%d actualWorkRadius=%d actualWorkOutermost=%s remoteBuildingBlocks=%d remoteRoadTiles=%d farBuildingIntents=%s"
                        .formatted(coverage, readback.radius(), readback.outermost(), readback.remoteBuildingBlocks(),
                                readback.remoteRoadTiles(), readback.farBuildingIntents());
                remote = coverage > REFERENCE_RADIUS && readback.remoteBuildingBlocks() > 0
                        && readback.radius() > REFERENCE_RADIUS;
            }
        } else {
            outcome = "not-published";
            if (diagnose) assertFalse(failures.isEmpty(), "Rejected without an expansion-stage reason");
        }
        int supportRadius = sampled.stream().mapToInt(key -> new ChunkPos(ChunkPos.getX(key) >> 4,
                ChunkPos.getZ(key) >> 4).getChessboardDistance(anchor)).max().orElseThrow();
        var report = "SCALE %s seed=%d center=(%d,%d) requested=%d samples=%d (+%d) supportRadius=%d %s failures=%s".formatted(
                terrain, SEED, center.x(), center.z(), recipe.size(), sampled.size(), sampled.size() - original.size(),
                supportRadius, outcome, failures);
        System.out.println(report);
        return new Run(result, List.copyOf(sampled), report, remote);
    }

    private static String verify(VillageTrial.Published village, List<Request> recipe, ChunkPos anchor, int radiusLimit) {
        var works = village.outdoors().works();
        var plan = works.plan();
        assertTrue(plan.complete(), plan.missing()::toString);
        var expectedCounts = new HashMap<Request, Integer>();
        var placedCounts = new HashMap<Request, Integer>();
        recipe.forEach(r -> expectedCounts.merge(r, 1, Integer::sum));
        plan.plots().forEach(p -> placedCounts.merge(p.request(), 1, Integer::sum));
        assertEquals(expectedCounts, placedCounts, "A partial or substituted recipe must not be published");

        var roads = works.farmSite().roads();
        assertTrue(roads.issues().isEmpty(), roads.issues()::toString);
        var tiles = CellSet.builder();
        roads.tiles().keySet().forEach(c -> tiles.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1)));
        var root = plan.nodes().stream().filter(n -> n.role() == CENTER).findFirst().orElseThrow().point();
        var connected = tiles.build().floodFill4(root.x(), root.z());
        assertFalse(connected.isEmpty(), "No paved route from the village center");
        assertEquals(roads.tiles().size(), connected.size(), "Disconnected road surface");
        for (var plot : plan.plots()) {
            assertReached(connected, plot.access(), plot.request());
            if (plot.request().role() != CENTER) assertReached(connected, plot.exit(), plot.request());
            plot.site().blocks().forEach(b -> assertInRange(chunkOf(b.pos()), anchor, radiusLimit));
        }

        assertEquals(anchor, village.centerChunk());
        var affected = new HashSet<>(village.grades().keySet());
        affected.addAll(village.outdoors().chunks());
        affected.addAll(village.workChunks());
        affected.forEach(pos -> assertInRange(pos, anchor, radiusLimit));
        int outermost = affected.stream().mapToInt(p -> p.getChessboardDistance(anchor)).max().orElseThrow();
        int plannedWorkRadius = village.workChunks().stream().mapToInt(p -> p.getChessboardDistance(anchor)).max().orElseThrow();
        long extensions = plan.nodes().stream().filter(n -> n.id().startsWith("extension-")).count();
        return "published plots=%d streets=%d extensions=%d tiles=%d work=%d density=%d radius=%d plannedWorkRadius=%d".formatted(
                plan.plots().size(), plan.streets().size(), extensions, roads.tiles().size(), village.workChunks().size(),
                village.grades().size(), outermost, plannedWorkRadius);
    }

    private static void assertReached(CellSet roads, GridPos point, Request request) {
        assertTrue(roads.contains(point.x(), point.z()), () -> "Unreachable access for " + request + " at " + point);
    }

    private static void assertInRange(ChunkPos pos, ChunkPos anchor, int radiusLimit) {
        assertTrue(pos.getChessboardDistance(anchor) <= radiusLimit, () -> "Influence outside chunk radius: " + pos);
    }

    private static ChunkPos chunkOf(GridPos p) {
        return new ChunkPos(p.x() >> 4, p.z() >> 4);
    }

    private static int radius(RectInt area, ChunkPos anchor) {
        return Math.max(new ChunkPos(area.x0() >> 4, area.z0() >> 4).getChessboardDistance(anchor),
                new ChunkPos((area.x1() - 1) >> 4, (area.z1() - 1) >> 4).getChessboardDistance(anchor));
    }

    private static void equivalent(VillageTrial.Published first, VillageTrial.Published again) {
        var a = first.outdoors().works();
        var b = again.outdoors().works();
        assertEquals(first.survey().grid().orElseThrow().columns(), again.survey().grid().orElseThrow().columns());
        assertEquals(a.plan().nodes(), b.plan().nodes());
        assertEquals(a.plan().streets(), b.plan().streets());
        assertTrue(a.plan().plots().equals(b.plan().plots()), "Plot geometry or real building writes changed on replay");
        assertEquals(a.farmSite().roads().tiles(), b.farmSite().roads().tiles());
        assertEquals(first.outdoors().fields(), again.outdoors().fields());
        assertEquals(first.outdoors().chunks(), again.outdoors().chunks());
        assertEquals(first.grades().keySet(), again.grades().keySet());
        assertEquals(first.workChunks(), again.workChunks());
        for (var p : first.workChunks())
            assertEquals(new HashSet<>(first.blocks().slice(p)), new HashSet<>(again.blocks().slice(p)), p::toString);
        for (var p : first.grades().keySet()) {
            var firstGrade = first.grades().get(p);
            var replayGrade = again.grades().get(p);
            int[] heights = {FLAT_Y - 16, FLAT_Y - 1, FLAT_Y, FLAT_Y + 24};
            for (int z = p.getMinBlockZ(); z <= p.getMaxBlockZ(); z++) for (int x = p.getMinBlockX(); x <= p.getMaxBlockX(); x++)
                for (int y : heights) if (Double.compare(firstGrade.blend(x, y, z, .25), replayGrade.blend(x, y, z, .25)) != 0)
                    fail("Different density at " + x + "," + y + "," + z);
        }
    }

    private record Construction(int radius, ChunkPos outermost, int remoteBuildingBlocks, int remoteRoadTiles,
                                Map<String, Integer> farBuildingIntents) {}

    private static Construction verifyConstruction(VillageTrial.Published village, ChunkPos anchor) {
        var works = village.outdoors().works();
        var roads = new HashMap<ChunkPos, List<CellSet.Cell>>();
        var buildings = new HashMap<ChunkPos, Map<BlockPos, WorldIntent>>();
        var farBuildingIntents = new java.util.TreeMap<String, Integer>();
        for (var c : works.farmSite().roads().tiles().keySet())
            roads.computeIfAbsent(new ChunkPos(c.x() >> 4, c.z() >> 4), ignored -> new ArrayList<>()).add(c);
        for (var plot : works.plan().plots()) {
            if (plot.request().role() != HOUSE && plot.request().role() != LANDMARK) continue;
            assertFalse(plot.site().blocks().isEmpty(), () -> "Published a plot without real building blocks: " + plot.request());
            for (var b : plot.site().blocks()) {
                var chunk = chunkOf(b.pos());
                if (chunk.getChessboardDistance(anchor) <= REFERENCE_RADIUS) continue;
                if (!HousePlacer.toBlockState(b.state()).isAir()) farBuildingIntents.merge(b.owner(), 1, Integer::sum);
                if (b.onlyIfReplaceable() || b.pos().y() < plot.site().groundY()) continue;
                var pos = new BlockPos(b.pos().x(), b.pos().y(), b.pos().z());
                buildings.computeIfAbsent(chunk, ignored -> new HashMap<>()).put(pos, b);
            }
        }
        var workChunks = village.workChunks();
        assertTrue(workChunks.containsAll(roads.keySet()), "Published slices omit road work");
        assertTrue(workChunks.containsAll(buildings.keySet()), "Published slices omit far building work");
        var registry = previewBiomes();
        int actualRadius = 0, remoteBuildingBlocks = 0, remoteRoadTiles = 0;
        ChunkPos outermost = null;
        for (var pos : workChunks) {
            var chunk = flatChunk(pos, registry);
            var fitted = village.outdoors().fit(chunk);
            var candidates = buildings.getOrDefault(pos, Map.of());
            var buildingWrites = fitted.blocks().slice(pos).stream().filter(write -> {
                var building = candidates.get(write.pos());
                return building != null && !write.state().isAir() && !write.onlyIfReplaceable()
                        && write.state().equals(HousePlacer.toBlockState(building.state()))
                        && !write.state().equals(chunk.getBlockState(write.pos()));
            }).toList();
            int changes = fitted.blocks().afterCarvers(chunk);
            int distance = pos.getChessboardDistance(anchor);
            if (changes > 0 && (outermost == null || distance > actualRadius
                    || distance == actualRadius && pos.toLong() < outermost.toLong())) {
                actualRadius = distance;
                outermost = pos;
            }
            for (var cell : roads.getOrDefault(pos, List.of())) {
                assertRoadTile(chunk, cell, works);
                if (distance > REFERENCE_RADIUS) remoteRoadTiles++;
            }
            for (var write : buildingWrites)
                assertEquals(write.state(), chunk.getBlockState(write.pos()), write.pos()::toString);
            remoteBuildingBlocks += buildingWrites.size();
        }
        assertNotNull(outermost, "Published village did not change any chunk");
        return new Construction(actualRadius, outermost, remoteBuildingBlocks, remoteRoadTiles, farBuildingIntents);
    }

    private static MappedRegistry<Biome> previewBiomes() {
        var biomeRegistry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).listElements()
                .forEach(b -> biomeRegistry.register(b.key(), b.value(), RegistrationInfo.BUILT_IN));
        biomeRegistry.freeze();
        return biomeRegistry;
    }

    private static ProtoChunk flatChunk(ChunkPos pos, MappedRegistry<Biome> biomeRegistry) {
        var bounds = LevelHeightAccessor.create(-64, 384);
        var surface = new BlockPos.MutableBlockPos();
        var chunk = new ProtoChunk(pos, UpgradeData.EMPTY, bounds, biomeRegistry, null);
        for (int z = pos.getMinBlockZ(); z <= pos.getMaxBlockZ(); z++) for (int x = pos.getMinBlockX(); x <= pos.getMaxBlockX(); x++) {
            chunk.setBlockState(surface.set(x, FLAT_Y - 3, z), Blocks.STONE.defaultBlockState(), false);
            chunk.setBlockState(surface.set(x, FLAT_Y - 2, z), Blocks.DIRT.defaultBlockState(), false);
            chunk.setBlockState(surface.set(x, FLAT_Y - 1, z), Blocks.GRASS_BLOCK.defaultBlockState(), false);
        }
        chunk.setPersistedStatus(ChunkStatus.SURFACE);
        Heightmap.primeHeightmaps(chunk, EnumSet.of(Heightmap.Types.WORLD_SURFACE_WG));
        return chunk;
    }

    private static void assertRoadTile(ProtoChunk chunk, CellSet.Cell cell, VillageWorks works) {
        var tile = works.farmSite().roads().tiles().get(cell);
        var pos = new BlockPos(cell.x(), tile.blockY(), cell.z());
        assertEquals(HousePlacer.toBlockState(tile.spec(works.materials())), chunk.getBlockState(pos), pos::toString);
        assertTrue(chunk.getBlockState(pos.below()).blocksMotion(), pos::toString);
        assertTrue(chunk.getBlockState(pos.above()).isAir() && chunk.getBlockState(pos.above(2)).isAir(), pos::toString);
    }

    private static void preview(VillageTrial.Published village, String suffix) throws IOException {
        var works = village.outdoors().works();
        var roads = works.farmSite().roads();
        var occupied = CellSet.builder().add(village.influence());
        works.plan().plots().forEach(plot -> occupied.add(plot.bounds()));
        village.outdoors().fields().forEach(field -> occupied.add(RoadTerrainView.fieldBounds(field)));
        roads.tiles().keySet().forEach(c -> occupied.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1)));
        var region = occupied.build().bounds().orElseThrow().expand(8);
        var chunks = new HashMap<ChunkPos, ProtoChunk>();
        var fixtures = new ArrayList<WorldIntent>();
        var registry = previewBiomes();
        int lastZ = (region.z1() - 1) >> 4, lastX = (region.x1() - 1) >> 4;
        for (int z = region.z0() >> 4; z <= lastZ; z++) for (int x = region.x0() >> 4; x <= lastX; x++) {
            var pos = new ChunkPos(x, z);
            var chunk = flatChunk(pos, registry);
            var fitted = village.outdoors().fit(chunk);
            fitted.blocks().afterCarvers(chunk);
            fixtures.addAll(fitted.fixtures());
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            Heightmap.primeHeightmaps(chunk, ChunkStatus.FINAL_HEIGHTMAPS);
            chunks.put(pos, chunk);
        }
        assertTrue(chunks.keySet().containsAll(village.grades().keySet()), "Preview excludes density influence");
        assertTrue(chunks.keySet().containsAll(village.workChunks()), "Preview excludes published work");
        roads.tiles().keySet().forEach(cell -> assertRoadTile(chunks.get(new ChunkPos(cell.x() >> 4, cell.z() >> 4)), cell, works));
        int count = works.plan().plots().size();
        var center = village.centerPos();
        RoadTerrainView.village("scale-flat-" + count + suffix,
                "村庄扩张 / 合成平地 · 种子 %d · %d 处地块 · 中心 (%d, %d)".formatted(SEED, count, center.getX(), center.getZ()), chunks,
                roads, works.plan(), works, village.outdoors().fields(), fixtures);
    }
}
