package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.LightEmissionResolver;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.world.MinecraftBlockCatalog;
import com.mojang.serialization.Lifecycle;
import java.util.*;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class WildernessRoadEndTest {
    private static GenerationRuntime runtime;
    private static PlainsStyleProfile style;
    private static com.buildgen.style.MaterialPalette palette;
    private static RoadProfile.Materials roadMaterials;
    private static net.minecraft.core.Registry<Biome> biomeRegistry;

    @BeforeAll
    static void setup() {
        assertNotNull(OverworldFixture.VANILLA);
        runtime = new GenerationRuntime(MinecraftBlockCatalog.INSTANCE,
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
        style = new PlainsStyleProfile();
        palette = MaterialResolver.resolve(style, MinecraftBlockCatalog.INSTANCE, 42L);
        roadMaterials = RoadPalette.resolve(style, MinecraftBlockCatalog.INSTANCE, 42L, palette);
        var reg = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).listElements()
                .forEach(b -> reg.register(b.key(), b.value(), RegistrationInfo.BUILT_IN));
        biomeRegistry = reg.freeze();
    }

    private static Holder<Biome> biome(net.minecraft.resources.ResourceKey<Biome> key) {
        return OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).getOrThrow(key);
    }

    @Test
    void allSixWildernessBuildingsGenerateCleanlyAcrossSeedsAndOrientations() {
        for (RoadEndPlanner.Kind kind : RoadEndPlanner.Kind.values()) {
            String id = kind.buildingId();
            assertTrue(BuildingBlueprintRegistry.blueprintIds().contains(id), "registered: " + id);
            for (long seed = 0; seed < 4; seed++) {
                Direction facing = Direction.from2DDataValue((int) (seed & 3));
                var ctx = new GenerationContext(id, "wilderness", style.id(), seed,
                        new GridPos(0, 63, 0), facing, style);
                var site = BuildingSite.generate(ctx, LightEmissionResolver.NONE, runtime);
                var plan = site.plan();
                assertTrue(plan.notes().isEmpty(), id + " seed=" + seed + " notes=" + plan.notes());
                assertTrue(site.obstructions().isEmpty(), id + " seed=" + seed + " obstructions=" + site.obstructions());
                assertFalse(site.roadApproaches().isEmpty(), id + " seed=" + seed + " missing road approach");
                assertTrue(site.blocks().stream().anyMatch(b -> b.owner().startsWith("component.shack.furniture.")),
                        id + " seed=" + seed + " missing annex furniture");
                assertTrue(site.blocks().stream().anyMatch(b -> b.extendDown()),
                        id + " seed=" + seed + " missing extendDown pilings/posts");
            }
        }
    }

    @Test
    void waterSurveyAndEnvironmentClassificationSelectEveryExpectedOutpostKind() {
        var terminal = new GridPos(24, 64, 24);
        var area = new RectInt(-96, 160, -96, 160);
        var plains = biome(Biomes.PLAINS);
        var ocean = biome(Biomes.OCEAN);
        var river = biome(Biomes.RIVER);
        var forest = biome(Biomes.FOREST);
        var stony = biome(Biomes.STONY_PEAKS);
        var savanna = biome(Biomes.SAVANNA);

        // 1. Wide ocean shore east of terminal -> HARBOR with waterDirection == EAST
        var harborSession = InterRoadPlanner.Session.sample(area, (x, z) -> {
            boolean wet = x >= 48;
            return new TerrainSurvey.Sample(x, z, wet ? 63 : 64, wet ? 55 : 64,
                    Optional.of(wet ? ocean : plains), TerrainSurvey.Source.NOISE_COLUMN, true);
        }).orElseThrow();
        var harborEnv = RoadEndPlanner.classify(terminal, harborSession, Direction.EAST);
        assertEquals(RoadEndPlanner.Kind.HARBOR, harborEnv.kind());
        assertTrue(harborEnv.water().hasWater());
        assertTrue(harborEnv.water().openWater());
        assertEquals(Direction.EAST, harborEnv.water().waterDirection());
        assertEquals(63, harborEnv.water().waterY());

        // 2. Narrow east-west river band (single grid step deep south, dry beyond) -> FISHING_CAMP
        var fishSession = InterRoadPlanner.Session.sample(area, (x, z) -> {
            boolean wet = z == 72;
            return new TerrainSurvey.Sample(x, z, wet ? 63 : 64, wet ? 59 : 64,
                    Optional.of(wet ? river : plains), TerrainSurvey.Source.NOISE_COLUMN, true);
        }).orElseThrow();
        var fishEnv = RoadEndPlanner.classify(terminal, fishSession, Direction.EAST);
        assertEquals(RoadEndPlanner.Kind.FISHING_CAMP, fishEnv.kind());
        assertTrue(fishEnv.water().hasWater());
        assertFalse(fishEnv.water().openWater());

        // 2b. Wide non-ocean lake (2+ steps deep & wide) -> HARBOR
        var lakeSession = InterRoadPlanner.Session.sample(area, (x, z) -> {
            boolean wet = z >= 72 && x >= -24 && x <= 72;
            return new TerrainSurvey.Sample(x, z, wet ? 63 : 64, wet ? 57 : 64,
                    Optional.of(wet ? river : plains), TerrainSurvey.Source.NOISE_COLUMN, true);
        }).orElseThrow();
        var lakeEnv = RoadEndPlanner.classify(terminal, lakeSession, Direction.EAST);
        assertEquals(RoadEndPlanner.Kind.HARBOR, lakeEnv.kind());
        assertTrue(lakeEnv.water().openWater());
        assertEquals(Direction.SOUTH, lakeEnv.water().waterDirection());

        // 3. Dense forest -> LUMBER_CAMP
        var lumberSession = InterRoadPlanner.Session.sample(area, (x, z) ->
                new TerrainSurvey.Sample(x, z, 65, 65, Optional.of(forest),
                        TerrainSurvey.Source.NOISE_COLUMN, true)).orElseThrow();
        assertEquals(RoadEndPlanner.Kind.LUMBER_CAMP,
                RoadEndPlanner.classify(terminal, lumberSession, Direction.EAST).kind());

        // 4. Rocky/mountainous terrain -> MINING_CAMP
        var mineSession = InterRoadPlanner.Session.sample(area, (x, z) ->
                new TerrainSurvey.Sample(x, z, 78, 78, Optional.of(stony),
                        TerrainSurvey.Source.NOISE_COLUMN, true)).orElseThrow();
        assertEquals(RoadEndPlanner.Kind.MINING_CAMP,
                RoadEndPlanner.classify(terminal, mineSession, Direction.EAST).kind());

        // 5. Savanna / forest margin -> HUNTING_CAMP
        var huntSession = InterRoadPlanner.Session.sample(area, (x, z) ->
                new TerrainSurvey.Sample(x, z, 65, 65, Optional.of(savanna),
                        TerrainSurvey.Source.NOISE_COLUMN, true)).orElseThrow();
        assertEquals(RoadEndPlanner.Kind.HUNTING_CAMP,
                RoadEndPlanner.classify(terminal, huntSession, Direction.EAST).kind());

        // 6. Gentle open plains -> OUTPOST_FARM
        var farmSession = InterRoadPlanner.Session.sample(area, (x, z) ->
                new TerrainSurvey.Sample(x, z, 64, 64, Optional.of(plains),
                        TerrainSurvey.Source.NOISE_COLUMN, true)).orElseThrow();
        assertEquals(RoadEndPlanner.Kind.OUTPOST_FARM,
                RoadEndPlanner.classify(terminal, farmSession, Direction.EAST).kind());
    }

    @Test
    void harborMaterializationBuildsWatersidePierWithUnderwaterPilingsAndRoundTripsSpec() {
        var spec = new RoadEndPlanner.OutpostSpec("harbor", RoadEndPlanner.Kind.HARBOR, 12345L,
                new GridPos(16, 63, 16), Direction.WEST, Direction.EAST, 63, true, new GridPos(0, 64, 16));
        var decoded = RoadEndPlanner.OutpostSpec.decode(spec.encode());
        assertEquals(spec, decoded);

        var outpost = RoadEndPlanner.materialize(spec, runtime, style, palette, roadMaterials);
        var replay = RoadEndPlanner.materialize(decoded, runtime, style, palette, roadMaterials);
        assertEquals(outpost.blocks(), replay.blocks(), "Spec round-trip must reproduce identical blocks");
        assertTrue(outpost.blocks().stream().anyMatch(w -> w.owner().equals("harbor.pier.deck")));
        assertTrue(outpost.blocks().stream().anyMatch(w -> w.owner().equals("harbor.pier.beacon")));
        assertTrue(outpost.blocks().stream().anyMatch(w -> w.owner().equals("harbor.pier.deck") && w.extendDown()),
                "Harbor pier pilings must carry extendDown=true");
        assertFalse(outpost.openColumns().isEmpty(), "Harbor pier must keep water columns open in TerrainGrade");

        // Verify underwater pilings drive straight through water to the stone seabed on a ProtoChunk
        var piling = outpost.blocks().stream()
                .filter(w -> w.owner().equals("harbor.pier.deck") && w.extendDown())
                .findFirst().orElseThrow();
        var cp = new ChunkPos(piling.pos().x() >> 4, piling.pos().z() >> 4);
        var chunk = new ProtoChunk(cp, UpgradeData.EMPTY, LevelHeightAccessor.create(-64, 384), biomeRegistry, null);
        chunk.setPersistedStatus(ChunkStatus.SURFACE);
        int seabedY = piling.pos().y() - 5;
        for (int z = cp.getMinBlockZ(); z <= cp.getMaxBlockZ(); z++) {
            for (int x = cp.getMinBlockX(); x <= cp.getMaxBlockX(); x++) {
                chunk.setBlockState(new BlockPos(x, seabedY, z), Blocks.STONE.defaultBlockState(), false);
                for (int y = seabedY + 1; y <= piling.pos().y() - 1; y++) {
                    chunk.setBlockState(new BlockPos(x, y, z), Blocks.WATER.defaultBlockState(), false);
                }
            }
        }
        var chunkBlocks = outpost.blocks().stream()
                .filter(w -> (w.pos().x() >> 4) == cp.x && (w.pos().z() >> 4) == cp.z).toList();
        var slice = new RoadPublication.Slice(
                new RoadSurfaceSlice(cp, new TerrainGrade(cp, 12, TerrainGrade.OPEN_SKY, .2, true),
                        Map.of(), Set.of(), roadMaterials),
                new BridgeWorks.Slice(List.of(), List.of()),
                false,
                new RoadPublication.OutpostSlice(chunkBlocks, outpost.guards().get(cp)));
        RuntimeRoads.build(chunk, slice);
        for (int y = seabedY + 1; y <= piling.pos().y(); y++) {
            var st = chunk.getBlockState(new BlockPos(piling.pos().x(), y, piling.pos().z()));
            assertFalse(st.isAir() || st.is(Blocks.WATER),
                    "Harbor piling must extend solidly through water down to seabed at y=" + y);
        }
    }

    @Test
    void outpostFarmMaterializationIncludesIrrigatedFencedFarmland() {
        var spec = new RoadEndPlanner.OutpostSpec("outpost_farm", RoadEndPlanner.Kind.OUTPOST_FARM, 77L,
                new GridPos(16, 63, 16), Direction.NORTH, null, 63, false, new GridPos(16, 64, 0));
        var outpost = RoadEndPlanner.materialize(spec, runtime, style, palette, roadMaterials);
        assertTrue(outpost.blocks().stream().anyMatch(w -> w.owner().equals("outpost.farm.soil")
                && w.state().id().equals("minecraft:farmland")));
        assertTrue(outpost.blocks().stream().anyMatch(w -> w.owner().equals("outpost.farm.water")
                && w.state().id().equals("minecraft:water")));
        assertTrue(outpost.blocks().stream().anyMatch(w -> w.owner().equals("outpost.farm.crop")));
        assertTrue(outpost.blocks().stream().anyMatch(w -> w.state().id().equals("minecraft:composter")));
    }

    @Test
    void planForVillageGrowsRuralBranchesWithMatchedOutpostsAndPublishesCleanly() {
        var anchor = new ChunkPos(0, 0);
        // Create a synthetic village street cross centered at (8, 64, 8)
        var streets = CellSet.builder();
        streets.add(new RectInt(-12, 29, 7, 10));
        streets.add(new RectInt(7, 10, -12, 29));
        var buildings = List.of(
                new RectInt(-8, 4, -8, 4),
                new RectInt(13, 24, -8, 4),
                new RectInt(-8, 4, 13, 24),
                new RectInt(13, 24, 13, 24));
        var village = new RuntimeRoads.Endpoint(anchor, "test-village", null,
                new TaggedVillage(anchor, streets.build(), buildings));

        var plains = biome(Biomes.PLAINS);
        var forest = biome(Biomes.FOREST);
        var ocean = biome(Biomes.OCEAN);
        BiFunction<Integer, Integer, TerrainSurvey.Sample> predict = (x, z) -> {
            // Forest to the east (x >= 160), ocean coast far south (z >= 288)
            if (z >= 288) {
                return new TerrainSurvey.Sample(x, z, 63, 55, Optional.of(ocean),
                        TerrainSurvey.Source.NOISE_COLUMN, true);
            }
            var b = x >= 160 ? forest : plains;
            return new TerrainSurvey.Sample(x, z, 64, 64, Optional.of(b),
                    TerrainSurvey.Source.NOISE_COLUMN, true);
        };

        var planned = RoadEndPlanner.planForVillage(village, List.of(), predict, List.of(),
                99L, runtime, style, palette, roadMaterials);
        assertFalse(planned.isEmpty(), "Should grow at least one rural branch with an outpost");
        assertTrue(planned.size() <= RoadEndPlanner.MAX_BRANCHES_PER_VILLAGE);

        var bridges = RuntimeRoads.bridgeDesign(palette, 99L);
        RoadPublication merged = null;
        for (var item : planned) {
            var pub = new RoadPublication("test:99", "v1");
            assertTrue(pub.publishOutpost(item.road(), item.outpost(), List.of(), roadMaterials, bridges));
            merged = merged == null ? pub : merged.append(pub);
        }
        assertNotNull(merged);
        assertFalse(merged.chunks().isEmpty());
        // Verify at least one published chunk carries outpost blocks and a vegetation ProjectionGuard
        boolean hasOutpostChunk = false;
        for (var cp : merged.chunks()) {
            var slice = merged.slice(cp).orElseThrow();
            if (!slice.outpost().blocks().isEmpty() && slice.outpost().guard() != null) {
                hasOutpostChunk = true;
                break;
            }
        }
        assertTrue(hasOutpostChunk, "Published RoadPublication must contain outpost blocks and ProjectionGuard");

        // Verify a coastal village (surrounded by ocean at distance >= 260 in all directions) plans a HARBOR with pier
        BiFunction<Integer, Integer, TerrainSurvey.Sample> coastalPredict = (x, z) -> {
            boolean sea = Math.abs(x) >= 260 || Math.abs(z) >= 260;
            return new TerrainSurvey.Sample(x, z, sea ? 63 : 64, sea ? 54 : 64,
                    Optional.of(sea ? ocean : plains), TerrainSurvey.Source.NOISE_COLUMN, true);
        };
        var coastalPlanned = RoadEndPlanner.planForVillage(village, List.of(), coastalPredict, List.of(),
                101L, runtime, style, palette, roadMaterials);
        assertTrue(coastalPlanned.stream().anyMatch(p ->
                        p.outpost().spec().kind() == RoadEndPlanner.Kind.HARBOR && p.outpost().spec().hasPier()),
                "Coastal village road-end must detect open ocean and place a HARBOR with a pier");
    }

    @Test
    void publicationRejectsOutpostRoadAndOutpostColumnOverlapsWithoutExposingSnapshots() {
        var spec = new RoadEndPlanner.OutpostSpec("harbor", RoadEndPlanner.Kind.HARBOR, 12345L,
                new GridPos(16, 63, 16), Direction.WEST, Direction.EAST, 63, true, new GridPos(0, 64, 16));
        var outpost = RoadEndPlanner.materialize(spec, runtime, style, palette, roadMaterials);
        var bridges = RuntimeRoads.bridgeDesign(palette, 42L);
        var cleanRoute = roadLine(63, -8, 24, -20);
        var clean = new RoadPublication("world-overlap", "r1");
        assertTrue(clean.publishOutpost(cleanRoute, outpost, List.of(), roadMaterials, bridges));
        var cleanChunks = clean.chunks();
        assertFalse(cleanChunks.isEmpty());

        var fixed = outpost.blocks().stream()
                .filter(w -> !w.onlyIfReplaceable() && !w.state().equals(com.buildgen.plan.BlockSpec.AIR)
                        && !w.owner().equals("road.outpost_entry"))
                .findFirst().orElseThrow();
        var crossingRoute = roadLine(fixed.pos().y(), fixed.pos().x() - 8, fixed.pos().x() + 8, fixed.pos().z());

        var rejected = new RoadPublication("world-overlap", "r1");
        assertThrows(IllegalArgumentException.class,
                () -> rejected.publishOutpost(crossingRoute, outpost, List.of(), roadMaterials, bridges));
        assertFalse(rejected.published());
        assertTrue(rejected.chunks().isEmpty());

        var crossing = new RoadPublication("world-overlap", "r1");
        assertTrue(crossing.publish(List.of(crossingRoute), List.of(), roadMaterials, bridges));
        assertThrows(IllegalArgumentException.class, () -> clean.append(crossing));
        assertEquals(cleanChunks, clean.chunks(), "Failed append must leave the accepted snapshot intact");

        var duplicate = new RoadPublication("world-overlap", "r1");
        assertTrue(duplicate.publishOutpost(cleanRoute, outpost, List.of(), roadMaterials, bridges));
        assertThrows(IllegalArgumentException.class, () -> clean.append(duplicate));
        assertEquals(cleanChunks, clean.chunks(), "Rejected overlapping outpost must not mutate the snapshot");
    }

    private static InterRoadPlanner.Published roadLine(int tileY, int x0, int x1, int z) {
        var from = new GridPos(x0, tileY + 1, z);
        var to = new GridPos(x1, tileY + 1, z);
        var mask = CellSet.builder();
        RoadRaster.stroke(mask, from, to, RoadRaster.STANDARD.street(), null);
        var tiles = new HashMap<CellSet.Cell, RoadProfile.Tile>();
        for (var c : mask.build()) tiles.put(c, new RoadProfile.Tile(tileY, RoadProfile.Surface.FULL, null));
        return new InterRoadPlanner.Published(List.of(from, to), tiles, Set.of(), Map.of());
    }
}
