package com.buildgen.worldgen;

import static com.buildgen.worldgen.VillageSkeleton.Role.CENTER;
import static com.buildgen.worldgen.VillageSkeleton.Role.HOUSE;
import static com.buildgen.worldgen.VillageSkeleton.Role.LANDMARK;
import static com.buildgen.worldgen.VillageSkeleton.Role.PUBLIC;
import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.world.MinecraftBlockCatalog;
import com.buildgen.world.MinecraftLightEmission;
import com.buildgen.worldgen.VillageSkeleton.Request;
import com.mojang.serialization.Lifecycle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.QuartPos;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.opentest4j.MultipleFailuresError;

class PlainsMixTest {
    private static final int MINIMUM = 5;
    private static final int COLUMN_LIMIT = 64;
    private static final List<Request> OLD = List.of(new Request("church", LANDMARK, false, true, 20),
            new Request("garden", PUBLIC, false, false, -1), new Request("meeting_point", CENTER),
            new Request("fountain", PUBLIC, false, false, -1), new Request("armorer", HOUSE, false, false, -1),
            new Request("large_farm", HOUSE), new Request("mason", HOUSE, false, false, -1),
            new Request("small_house", HOUSE), new Request("small_house", HOUSE), new Request("small_house", HOUSE));

    @Test
    @EnabledIfEnvironmentVariable(named = "BUILDGEN_MIX", matches = "true")
    void comparesProgramsAtEveryFixedSpreadAnchor() throws Exception {
        var fixture = MixFixture.create();
        var current = List.copyOf(VillageTrial.INPUT);
        assertEquals(10, OLD.size());
        assertTrue(current.size() > OLD.size(), "The comparison requires a larger current target");
        var oldMinimum = minimum(OLD);
        assertEquals(MINIMUM, oldMinimum.values().stream().mapToInt(Integer::intValue).sum());
        assertEquals(oldMinimum, minimum(current), "Change only the target, not the minimum required recipe");

        var spread = fixture.spread();
        var oldStats = new Totals(OLD);
        var newStats = new Totals(current);
        var exclusions = new TreeMap<String, Integer>();
        var surveyTimes = new ArrayList<Long>();
        var failures = new ArrayList<Throwable>();
        int candidates = 0, qualified = 0, retained = 0, lost = 0, gained = 0;
        System.out.println("MIX scope=vanillaOverworld seeds=[3,17,42] cells=[-2,2]^2; full default border; "
                + "vanilla spread conflicts use radius=8 before survey; survey is shared; "
                + "expand timing includes extra noise, real compile and gates, excludes initial survey and result checks; "
                + "AB/BA alternates by qualified point; no explicit warm-up (cold/JIT samples included); "
                + "p50=median p95=nearest-rank; buildings=HOUSE+LANDMARK plots=all placed requests");
        for (long worldSeed : new long[]{3, 17, 42}) {
            var world = fixture.world(worldSeed);
            var anchors = new HashSet<ChunkPos>();
            for (int z = -2; z <= 2; z++) for (int x = -2; x <= 2; x++) {
                candidates++;
                var anchor = fixture.anchor(worldSeed, x, z);
                String point = "seed=" + worldSeed + " cell=" + x + "," + z + " anchor=" + anchor;
                String picture = picture(worldSeed, x, z);
                StreetPreview.clear(picture);
                assertTrue(anchors.add(anchor), point + " repeated anchor");
                assertEquals(anchor, spread.getPotentialStructureChunk(worldSeed, anchor.x, anchor.z), point);
                var conflicts = fixture.conflicts(worldSeed, anchor);
                if (!conflicts.isEmpty()) {
                    exclusions.merge("vanillaSpread", 1, Integer::sum);
                    System.out.printf("MIX_POINT %s reject=vanillaSpread conflicts=%s surveyColumns=0%n", point, conflicts);
                    continue;
                }
                var initial = world.screen(anchor, point);
                surveyTimes.add(initial.nanos());
                if (initial.survey().isEmpty()) {
                    String reason = initial.biome().equals("-") ? "terrain" : "biome";
                    exclusions.merge(reason, 1, Integer::sum);
                    System.out.printf(Locale.ROOT, "MIX_POINT %s reject=%s biome=%s surveyColumns=%d surveyMs=%.3f%n",
                            point, reason, initial.biome(), initial.sampled().size(), ms(initial.nanos()));
                    continue;
                }
                qualified++;
                assertEquals(16, initial.sampled().size(), point);
                long planSeed = planSeed(worldSeed, anchor);
                var owns = new Ownership(spread, worldSeed, anchor, true);
                boolean oldFirst = (qualified & 1) == 1;
                var first = expand(oldFirst ? "old" : "new", point, anchor, planSeed, fixture.runtime(),
                        oldFirst ? OLD : current, initial, world.noise(), owns, failures, oldFirst ? null : picture);
                var second = expand(oldFirst ? "new" : "old", point, anchor, planSeed, fixture.runtime(),
                        oldFirst ? current : OLD, initial, world.noise(), owns, failures, oldFirst ? picture : null);
                var a = oldFirst ? first : second;
                var b = oldFirst ? second : first;
                oldStats.add(a);
                newStats.add(b);
                System.out.printf(Locale.ROOT,
                        "MIX_POINT %s biome=%s planSeed=%d order=%s surveyColumns=%d surveyMs=%.3f old={%s} new={%s}%n",
                        point, initial.biome(), planSeed, oldFirst ? "AB" : "BA", initial.sampled().size(),
                        ms(initial.nanos()), a, b);
                if (a.built() && b.built()) retained++;
                if (!a.built() && b.built() && !a.error()) gained++;
                if (a.built() && !b.built() && !b.error()) {
                    lost++;
                    failures.add(new AssertionError(point + " lost a published old village: " + b.diagnostics()));
                }
            }
            assertEquals(25, anchors.size(), "seed=" + worldSeed);
        }
        System.out.printf("MIX_SCREEN candidates=%d excluded=%s qualified=%d surveyed=%s retained=%d lost=%d gained=%d%n",
                candidates, exclusions, qualified, timings(surveyTimes), retained, lost, gained);
        oldStats.report("old", qualified);
        newStats.report("new", qualified);
        assertEquals(75, candidates);
        assertEquals(candidates, qualified + exclusions.values().stream().mapToInt(Integer::intValue).sum());
        assertTrue(qualified > 0, "No real anchors exercised expansion");
        assertTrue(oldStats.published > 0 || !failures.isEmpty(), "No old village exercised paired retention");

        var flatResult = flatControl(fixture, current, failures);
        if (!flatResult.error()) {
            assertTrue(flatResult.built(), "Flat control did not publish: " + flatResult);
            assertEquals(0, flatResult.naturalChurch(), "Flat control cannot contain natural high ground");
        }
        if (!failures.isEmpty()) throw new MultipleFailuresError("Plains mix: exceptions and paired regressions", failures);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "BUILDGEN_STREET_QUICK", matches = "true")
    void streetNetworkQuickCheck() throws Exception {
        var fixture = MixFixture.create();
        var current = List.copyOf(VillageTrial.INPUT);
        var failures = new ArrayList<Throwable>();
        var controls = new ArrayList<Attempt>();
        for(var recipe:List.of(current,VillageProgram.previousPlains(current))) {
            try { controls.add(flatControl(fixture,recipe,failures)); }
            catch(AssertionError failure){ failures.add(failure); controls.add(null); }
        }
        if(controls.contains(null))throw new MultipleFailuresError("Flat recipe controls", failures);
        var flat = controls.getFirst();
        var slow = probe(fixture, -1, 2, false, picture(17, -1, 2), failures);
        if (flat.built()) {
            assertEquals(current.size(), flat.plots(), "Flat control did not reach the current recipe target");
            assertTrue(flat.plots() >= 27, "Flat road-network acceptance requires the non-demo plots");
            assertEquals(0, flat.naturalChurch(), "Flat control cannot contain natural high ground");
        } else if (!flat.error()) failures.add(new AssertionError("Flat control did not publish: " + flat));
        if (!slow.built() && !slow.error()) failures.add(new AssertionError("Fixed slow anchor did not publish: " + slow));
        var previous = controls.getLast();
        assertTrue(previous.built() && previous.plots() >= 28, "Previous flat road-network control: " + previous);
        if (!failures.isEmpty()) throw new MultipleFailuresError("Plains street quick check", failures);
    }

    private static Attempt flatControl(MixFixture fixture, List<Request> current, List<Throwable> failures) {
        var anchor = new ChunkPos(1, 1);
        String point = "flat planSeed=3 center=(24,64,24)";
        String picture = "flat-seed-3-" + current.size();
        StreetPreview.clear(picture);
        var plains = fixture.biomes().getHolderOrThrow(Biomes.PLAINS);
        BiFunction<Integer, Integer, TerrainSurvey.Sample> flat = (x, z) -> new TerrainSurvey.Sample(x, z, 64, 64,
                Optional.of(plains), TerrainSurvey.Source.NOISE_COLUMN, true);
        var control = screen(anchor, PlainsMixTest::allowedBiome, (x, y, z) -> plains, flat, point);
        var flatResult = expand("new", point, anchor, 3, fixture.runtime(), current, control, flat,
                new Ownership(null, 0, anchor, false), failures, picture,
                village -> {
                    System.out.println("Flat target="+current.size()+" built="+village.outdoors().works().plan().plots().stream().map(p->p.request().id()).toList());
                    verifyPublicContract(fixture, village, 3);
                });
        System.out.printf("MIX_CONTROL %s new={%s}%n", point, flatResult);
        return flatResult;
    }

    private static void verifyPublicContract(MixFixture fixture, VillageTrial.Published village, long seed) {
        var rules = VillageTrial.INPUT.singleRoomPublic();
        assertTrue(rules.containsKey("meeting_point"), "Bundled independent center must select its single-room form");
        assertTrue(rules.containsKey("garden"), "Bundled independent garden must select its single-room form");
        verifyPublicRecipeParsing();

        var works = village.outdoors().works();
        var plots = works.plan().plots();
        var publicPlots = plots.stream().filter(p -> RoadRaster.publicPlot(p.request().role())).toList();
        assertTrue(publicPlots.stream().anyMatch(p -> p.request().role() == CENTER), "Flat village has no public center");
        assertTrue(publicPlots.stream().anyMatch(p -> p.request().id().equals("garden")), "Flat control did not exercise the single-room garden");
        var chunks = new HashMap<ChunkPos, ProtoChunk>();
        var before = new HashMap<BlockPos, BlockState>();
        var height = OverworldFixture.create(seed).height();
        for (var pos : works.blocks().chunks()) {
            var chunk = new ProtoChunk(pos, UpgradeData.EMPTY, height, fixture.biomes(), null);
            var block = new BlockPos.MutableBlockPos();
            for (int z = pos.getMinBlockZ(); z <= pos.getMaxBlockZ(); z++) {
                for (int x = pos.getMinBlockX(); x <= pos.getMaxBlockX(); x++) {
                    var grade = works.grade().target(x, z);
                    int top = grade == null ? village.centerPos().getY() : grade;
                    chunk.setBlockState(block.set(x, top - 2, z), Blocks.STONE.defaultBlockState(), false);
                    chunk.setBlockState(block.set(x, top - 1, z), Blocks.GRASS_BLOCK.defaultBlockState(), false);
                }
            }
            chunk.setPersistedStatus(ChunkStatus.SURFACE);
            RoadTerrainTest.capturePublicInputs(works, chunk, before);
            works.blocks().afterCarvers(chunk);
            chunks.put(pos, chunk);
        }
        var reachable = RoadTerrainTest.verifyPublic("independent-flat", works, chunks, before);

        var audited = new ArrayList<>(publicPlots);
        audited.add(plots.stream().filter(p -> p.request().role() == HOUSE).findFirst().orElseThrow());
        var style = new PlainsStyleProfile();
        for (var plot : audited) {
            var request = plot.request();
            var actual = plot.site();
            var derived = rules.get(request.id());
            // Actual placement uses a fresh directional build, not the rotated north candidate's block states.
            var context = VillageOrders.context(seed, request, actual.outward().getOpposite(), style);
            var expected = derived == null ? BuildingSite.generate(context, MinecraftLightEmission.RESOLVER, fixture.runtime())
                    : BuildingSite.prepare(context, MinecraftLightEmission.RESOLVER, fixture.runtime(), null, derived)
                            .actual(context.facing());
            var from = expected.opening().iterator().next();
            var to = actual.opening().iterator().next();
            expected = expected.translate(to.x() - from.x(), actual.groundY() - expected.groundY(), to.z() - from.z());
            var id = request.id();
            assertEquals(expected.outward(), actual.outward(), id);
            assertEquals(expected.foundation(), actual.foundation(), id + " foundation");
            assertEquals(expected.projection(), actual.projection(), id + " projection");
            assertEquals(expected.opening(), actual.opening(), id + " opening");
            assertEquals(expected.landing(), actual.landing(), id + " landing");
            assertEquals(expected.approach(), actual.approach(), id + " approach");
            assertEquals(expected.blocks(), actual.blocks(), id + " compiled world intents");
            if (derived != null) {
                assertEquals(1, derived.requiredRooms().size(), id);
                var registered = BuildingBlueprintRegistry.configFor(id);
                assertTrue(registered.requiredRooms().size() > derived.requiredRooms().size(), id + " registered blueprint was reduced");
                var standalone = BuildingSite.generate(context, MinecraftLightEmission.RESOLVER, fixture.runtime());
                assertNotEquals(expected.plan().localIntents(), standalone.plan().localIntents(), id + " standalone lost its annexes");
                assertTrue(standalone.projection().size() > actual.projection().size(), id + " standalone lost its full projection");
            }
            System.out.printf("MIX_PUBLIC_CONTRACT id=%s form=%s projection=%d foundation=%d compiled=%d openings=%d reachablePaving=%d%n",
                    id, derived == null ? "registered" : "singleRoom", actual.projection().size(),
                    actual.foundation().size(), actual.blocks().size(), actual.opening().size(),
                    reachable.containsKey(plot) ? reachable.get(plot).size() : 0);
        }
    }

    private static void verifyPublicRecipeParsing() {
        String recipe = """
                {"buildings":[{"id":"meeting_point","role":"CENTER","count":1},
                    {"id":"garden","role":"%s","count":1}],
                  "singleRoomPublic":{"%s":"%s"}}
                """;
        var gardenRoom = VillageTrial.INPUT.singleRoomPublic().get("garden").requiredRooms().getFirst().id();
        assertDoesNotThrow(() -> VillageProgram.parse(recipe.formatted("PUBLIC", "garden", gardenRoom)));
        for (String invalid : List.of(recipe.formatted("PUBLIC", "not_a_registered_building", gardenRoom),
                recipe.formatted("PUBLIC", "garden", "not_an_authored_room"),
                recipe.formatted("HOUSE", "garden", gardenRoom))) {
            assertThrows(ConfigException.class, () -> VillageProgram.parse(invalid), invalid);
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "BUILDGEN_MIX_PROBE", matches = "true")
    void probeMeadowAnchor() throws Exception {
        probe(-1, -1, true);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "BUILDGEN_MIX_PROBE", matches = "true")
    void probeSlowAnchor() throws Exception {
        probe(-1, 2, false);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "BUILDGEN_MIX_PROBE", matches = "true")
    void probeForeignInfluence() throws Exception {
        var fixture = MixFixture.create();
        var failures = new ArrayList<Throwable>();
        boolean prefilter = !"true".equals(System.getenv("BUILDGEN_MIX_TRACE_UNFILTERED"));
        probe(fixture, 1, -2, false, null, failures, prefilter);
        probe(fixture, 2, 0, false, null, failures, prefilter);
        if (!failures.isEmpty()) throw new MultipleFailuresError("Plains mix ownership probe", failures);
    }

    private static void probe(int x, int z, boolean paired) throws Exception {
        var failures = new ArrayList<Throwable>();
        probe(MixFixture.create(), x, z, paired, null, failures);
        if (!failures.isEmpty()) throw new MultipleFailuresError("Plains mix diagnostic probe", failures);
    }

    private static Attempt probe(MixFixture fixture, int x, int z, boolean paired, String picture, List<Throwable> failures) {
        return probe(fixture, x, z, paired, picture, failures, true);
    }

    private static Attempt probe(MixFixture fixture, int x, int z, boolean paired, String picture, List<Throwable> failures,
                                 boolean prefilter) {
        long worldSeed = 17;
        StreetPreview.clear(picture);
        var world = fixture.world(worldSeed);
        var anchor = fixture.anchor(worldSeed, x, z);
        String point = "seed=" + worldSeed + " cell=" + x + "," + z + " anchor=" + anchor;
        var conflicts = fixture.conflicts(worldSeed, anchor);
        assertTrue(conflicts.isEmpty(), () -> "MIX_PROBE diagnostic-only " + point + " vanillaSpread=" + conflicts);
        var initial = world.screen(anchor, point);
        assertTrue(initial.survey().isPresent(), () -> "MIX_PROBE diagnostic-only lost initial survey: " + point);
        assertEquals(16, initial.sampled().size(), point);
        long seed = planSeed(worldSeed, anchor);
        var owns = new Ownership(fixture.spread(), worldSeed, anchor, prefilter);
        System.out.printf(Locale.ROOT, "MIX_PROBE diagnostic-only %s biome=%s planSeed=%d surveyColumns=%d surveyMs=%.3f order=%s ownerPrefilter=%s%n",
                point, initial.biome(), seed, initial.sampled().size(), ms(initial.nanos()), paired ? "AB" : "B", prefilter);
        Attempt old = paired ? probeArm("old", point, anchor, seed, fixture, world, OLD, initial, owns, failures, null) : null;
        var current = probeArm("new", point, anchor, seed, fixture, world, List.copyOf(VillageTrial.INPUT), initial, owns, failures, picture);
        if (old != null && old.built() && !current.built() && !current.error())
            failures.add(new AssertionError(point + " lost a published old village: " + current.diagnostics()));
        return current;
    }

    private static Attempt probeArm(String arm, String point, ChunkPos anchor, long seed, MixFixture fixture,
                                    RealWorld world, List<Request> recipe, Initial initial,
                                    Ownership owns, List<Throwable> failures, String picture) {
        System.out.printf("MIX_PROBE diagnostic-only %s arm=%s target=%d phase=start%n", point, arm, recipe.size());
        var attempt = expand(arm, point, anchor, seed, fixture.runtime(), recipe, initial, world.noise(), owns, failures, picture);
        System.out.printf("MIX_PROBE diagnostic-only %s arm=%s target=%d %s%n", point, arm, recipe.size(), attempt);
        return attempt;
    }

    private static String picture(long seed, int x, int z) {
        return "overworld-seed-" + seed + "-cell-" + x + "_" + z;
    }

    private record Ownership(RandomSpreadStructurePlacement spread, long worldSeed, ChunkPos anchor, boolean prefilter) {
        boolean permits(VillageTrial.Published p) {
            return spread == null || PlainsVillages.ownsInfluence(spread, worldSeed, p);
        }

        boolean ownsChunk(ChunkPos chunk) {
            return anchor.equals(DistrictIndex.owner(spread, worldSeed, chunk));
        }

        void report(String label, List<VillageTrial.Published> rejected) {
            for (int i = 0; i < rejected.size(); i++) {
                var p = rejected.get(i);
                var plan = p.outdoors().works().plan();
                var roads = p.outdoors().works().farmSite().roads().tiles();
                var raster = RoadRaster.compile(plan, RoadRaster.STANDARD);
                var keys = new HashSet<>(p.grades().keySet());
                keys.addAll(p.workChunks());
                var foreign = keys.stream().sorted(Comparator.comparingInt((ChunkPos c) -> c.x).thenComparingInt(c -> c.z))
                        .filter(c -> !p.centerChunk().equals(DistrictIndex.owner(spread, worldSeed, c))).toList();
                assertFalse(foreign.isEmpty(), label + " failed ownership without an affected foreign chunk");
                System.out.printf("MIX_FOREIGN %s candidate=%d plots=%d removed=%d rerouted=%d chunks=%d%n",
                        label, i + 1, plan.plots().size(), plan.removed(), plan.rerouted(), foreign.size());
                for (var c : foreign) {
                    int x = c.getMinBlockX(), z = c.getMinBlockZ();
                    var chunk = new RectInt(x, x + 16, z, z + 16);
                    var plots = plan.plots().stream().filter(plot -> plot.bounds().intersects(chunk))
                            .map(plot -> plot.request().id() + "@" + plot.bounds()).toList();
                    long roadCells = roads.keySet().stream().filter(q -> chunk.contains(q.x(), q.z())).count();
                    long entryCells = raster.entries().values().stream().flatMap(entry -> entry.rectangles().stream())
                            .flatMap(r -> r.intersection(chunk).stream()).mapToLong(r -> (long) r.width() * r.height()).sum();
                    System.out.printf("MIX_FOREIGN_CHUNK %s candidate=%d chunk=%s owner=%s grades=%s blocks=%s outdoor=%s "
                                    + "roadCells=%d entryCells=%d plotBounds=%s%n", label, i + 1, c,
                            DistrictIndex.owner(spread, worldSeed, c), p.grades().containsKey(c), p.blocks().chunks().contains(c),
                            p.outdoors().chunks().contains(c), roadCells, entryCells, plots);
                }
            }
        }
    }

    record MixFixture(GenerationRuntime runtime, TrialPlacement spread, RandomSpreadStructurePlacement vanilla,
                              MappedRegistry<Biome> biomes) {
        static MixFixture create() throws java.io.IOException {
            var vanillaRegistries = OverworldFixture.VANILLA;
            var spread = TrialStructureTest.placement();
            var vanilla = assertInstanceOf(RandomSpreadStructurePlacement.class,
                    vanillaRegistries.lookupOrThrow(Registries.STRUCTURE_SET)
                            .getOrThrow(BuiltinStructureSets.VILLAGES).value().placement());
            assertEquals(8, PlainsPlanner.REFERENCE_RADIUS);
            var runtime = new GenerationRuntime(MinecraftBlockCatalog.INSTANCE,
                    ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
            return new MixFixture(runtime, spread, vanilla, taggedBiomes());
        }

        ChunkPos anchor(long seed, int x, int z) {
            return spread.getPotentialStructureChunk(seed, x * spread.spacing(), z * spread.spacing());
        }

        List<ChunkPos> conflicts(long seed, ChunkPos anchor) {
            return DistrictIndex.candidates(vanilla, seed, anchor, PlainsPlanner.REFERENCE_RADIUS);
        }

        RealWorld world(long seed) {
            var world = OverworldFixture.create(seed);
            var biomeSource = world.generator().getBiomeSource();
            VillagePredictor.Biomes biomeAt = (x, y, z) -> tagged(biomes, biomeSource.getNoiseBiome(
                    QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z), world.state().sampler()));
            return new RealWorld(biomeAt, (x, z) -> {
                var s = TerrainSurvey.predict(world.generator(), world.state(), world.height(), x, z);
                assertEquals(TerrainSurvey.Source.NOISE_COLUMN, s.source());
                return new TerrainSurvey.Sample(s.x(), s.z(), s.surfaceY(), s.floorY(),
                        s.biome().map(b -> tagged(biomes, b)), s.source(), s.valid());
            });
        }
    }

    record RealWorld(VillagePredictor.Biomes biomeAt, BiFunction<Integer, Integer, TerrainSurvey.Sample> noise) {
        Initial screen(ChunkPos anchor, String point) {
            return PlainsMixTest.screen(anchor, PlainsMixTest::allowedBiome, biomeAt, noise, point);
        }
    }

    static boolean allowedBiome(Holder<Biome> biome) { return biome.is(BiomeTags.HAS_VILLAGE_PLAINS); }

    static long planSeed(long worldSeed, ChunkPos anchor) {
        return SeedResolver.derive(worldSeed, "village/plains/" + anchor.x + "/" + anchor.z);
    }

    private static MappedRegistry<Biome> taggedBiomes() {
        // VanillaRegistries provides biome values, not the loaded datapack tags. These are the exact
        // 1.21.1 client-extra data/minecraft/tags/worldgen/biome members, with is_deep_ocean flattened.
        // Recheck on game upgrade or if the bundled structure starts using another tag.
        var registry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).listElements()
                .forEach(b -> registry.register(b.key(), b.value(), RegistrationInfo.BUILT_IN));
        registry.freeze();
        registry.bindTags(Map.<TagKey<Biome>, List<Holder<Biome>>>of(
                BiomeTags.HAS_VILLAGE_PLAINS, List.of(registry.getHolderOrThrow(Biomes.PLAINS), registry.getHolderOrThrow(Biomes.MEADOW)),
                BiomeTags.IS_RIVER, List.of(registry.getHolderOrThrow(Biomes.RIVER), registry.getHolderOrThrow(Biomes.FROZEN_RIVER)),
                BiomeTags.IS_OCEAN, List.of(Biomes.DEEP_FROZEN_OCEAN, Biomes.DEEP_COLD_OCEAN, Biomes.DEEP_OCEAN,
                                Biomes.DEEP_LUKEWARM_OCEAN, Biomes.FROZEN_OCEAN, Biomes.OCEAN, Biomes.COLD_OCEAN,
                                Biomes.LUKEWARM_OCEAN, Biomes.WARM_OCEAN).stream()
                        .<Holder<Biome>>map(registry::getHolderOrThrow).toList()));
        return registry;
    }

    private static Holder<Biome> tagged(MappedRegistry<Biome> registry, Holder<Biome> original) {
        return registry.getHolderOrThrow(original.unwrapKey().orElseThrow());
    }

    private static Map<Request, Integer> minimum(List<Request> recipe) {
        var counts = new HashMap<Request, Integer>();
        recipe.stream().filter(Request::required).forEach(r -> counts.merge(r, 1, Integer::sum));
        return counts;
    }

    private record Initial(Optional<VillagePredictor.Result> survey, Set<Cell> sampled, String biome, long nanos) {}

    private static Initial screen(ChunkPos anchor, Predicate<Holder<Biome>> allowed, VillagePredictor.Biomes biomeAt,
                                  BiFunction<Integer, Integer, TerrainSurvey.Sample> noise, String point) {
        var sampled = new HashSet<Cell>();
        var biome = new String[]{"-"};
        long start = System.nanoTime();
        var survey = PlainsPlanner.survey(anchor, allowed, (x, y, z) -> {
            var b = biomeAt.at(x, y, z);
            biome[0] = b.unwrapKey().orElseThrow().location().toString();
            return b;
        }, counted(noise, sampled, point));
        return new Initial(survey, Set.copyOf(sampled), biome[0], System.nanoTime() - start);
    }

    private static BiFunction<Integer, Integer, TerrainSurvey.Sample> counted(
            BiFunction<Integer, Integer, TerrainSurvey.Sample> noise, Set<Cell> sampled, String label) {
        return (x, z) -> {
            assertTrue(sampled.add(new Cell(x, z)), () -> label + " repeated prediction at " + x + "," + z);
            assertTrue(sampled.size() <= COLUMN_LIMIT, label + " exceeded prediction budget including initial columns");
            return noise.apply(x, z);
        };
    }

    private static Attempt expand(String arm, String point, ChunkPos anchor, long seed, GenerationRuntime runtime,
                                  List<Request> recipe, Initial initial,
                                  BiFunction<Integer, Integer, TerrainSurvey.Sample> noise,
                                  Ownership owns, List<Throwable> failures, String picture) {
        return expand(arm, point, anchor, seed, runtime, recipe, initial, noise, owns, failures, picture, village -> {});
    }

    private static Attempt expand(String arm, String point, ChunkPos anchor, long seed, GenerationRuntime runtime,
                                  List<Request> recipe, Initial initial,
                                  BiFunction<Integer, Integer, TerrainSurvey.Sample> noise,
                                  Ownership owns, List<Throwable> failures, String picture,
                                  Consumer<VillageTrial.Published> audit) {
        String label = point + " " + arm;
        var sampled = new HashSet<>(initial.sampled());
        var diagnostics = new ArrayList<String>();
        var foreign = new ArrayList<VillageTrial.Published>();
        long start = System.nanoTime();
        Optional<VillageTrial.Published> result;
        try {
            Predicate<VillageTrial.Published> gate = p -> {
                if (!owns.permits(p)) {
                    diagnostics.add("gate=foreignInfluence");
                    foreign.add(p);
                    return false;
                }
                boolean near = hasNearNonAir(anchor, p);
                if (!near) diagnostics.add("gate=noNearNonAir");
                return near;
            };
            var survey = initial.survey().orElseThrow();
            var predict = counted(noise, sampled, label);
            result = owns.prefilter() ? PlainsPlanner.expand(survey, seed, runtime, recipe, predict, gate, owns::ownsChunk, diagnostics::add)
                    : PlainsPlanner.expand(survey, seed, runtime, recipe, predict, gate, diagnostics::add);
        } catch (RuntimeException e) {
            long elapsed = System.nanoTime() - start;
            owns.report(label, foreign);
            diagnostics.add("exception=" + e.getClass().getName() + ": " + e.getMessage());
            failures.add(new AssertionError(label + " unexpectedly threw after " + sampled.size() + " columns", e));
            return new Attempt("ERROR", 0, 0, Map.of(), 0, 0, List.of(), sampled.size(),
                    elapsed, List.copyOf(diagnostics), Optional.empty());
        }
        long elapsed = System.nanoTime() - start;
        owns.report(label, foreign);
        if (result.isEmpty()) {
            if (diagnostics.isEmpty()) diagnostics.add("noPublishedPlan");
            return new Attempt("REJECTED", 0, 0, Map.of(), 0, 0, List.of(), sampled.size(), elapsed, List.copyOf(diagnostics), Optional.empty());
        }
        var village = result.orElseThrow();
        audit.accept(village);
        assertEquals(anchor, village.centerChunk(), label);
        assertTrue(owns.permits(village) && hasNearNonAir(anchor, village), label);
        var plots = village.outdoors().works().plan().plots();
        assertTrue(plots.size() >= MINIMUM && plots.size() <= recipe.size(), label + " plots=" + plots.size());
        var requested = new ArrayList<>(recipe);
        int buildings = 0, natural = 0, fallback = 0;
        var ids = new TreeMap<String, Integer>();
        var rises = new ArrayList<Integer>();
        for (var p : plots) {
            var r = p.request();
            assertTrue(requested.remove(r), () -> label + " unrequested/excess plot " + r);
            ids.merge(r.id(), 1, Integer::sum);
            if (r.role() == HOUSE || r.role() == LANDMARK) buildings++;
            if (r.id().equals("church") && r.highland()) {
                // Growth checks every foundation column and uses its rounded mean as site grade;
                // the highland and flat acceptance bands never overlap at that grade.
                int rise = p.site().groundY() - village.centerPos().getY();
                rises.add(rise);
                if (rise >= PredictionGrid.HIGHLAND_RISE) natural++;
                else {
                    assertTrue(Math.abs(rise) < PredictionGrid.HIGHLAND_RISE, label + " invalid flat church elevation");
                    fallback++;
                }
            }
        }
        assertTrue(requested.stream().noneMatch(Request::required), () -> label + " missing required plots: " + requested);
        int beforeFallback = buildings - fallback;
        for (var p : plots) if (p.request().id().equals("church") && p.request().highland()
                && p.site().groundY() - village.centerPos().getY() < PredictionGrid.HIGHLAND_RISE) {
            int threshold = p.request().flatFallbackAfter();
            assertTrue(threshold >= 0 && beforeFallback > threshold, label + " premature flat fallback");
        }
        var roads = StreetPreview.inspect(village);
        var streets = roads.stats();
        if (streets.roadComponents() != 1 || streets.graphComponents() != 1 || streets.reachableEntrances() != buildings)
            failures.add(new AssertionError(label + " disconnected streets or main entrances: " + streets));
        StreetPreview.write(picture, point, seed, recipe.size(), sampled.size(), village, roads);
        return new Attempt("PUBLISHED", buildings, plots.size(), ids, natural, fallback, List.copyOf(rises),
                sampled.size(), elapsed, List.copyOf(diagnostics), Optional.of(streets));
    }

    static boolean hasNearNonAir(ChunkPos anchor, VillageTrial.Published p) {
        return p.blocks().chunks().stream().filter(c -> c.getChessboardDistance(anchor) <= PlainsPlanner.REFERENCE_RADIUS)
                .anyMatch(c -> p.blocks().slice(c).stream().anyMatch(w -> !w.state().isAir()));
    }

    private record Attempt(String status, int buildings, int plots, Map<String, Integer> ids, int naturalChurch,
                           int flatChurch, List<Integer> churchRise, int columns, long nanos, List<String> diagnostics,
                           Optional<StreetPreview.Stats> streets) {
        boolean built() { return status.equals("PUBLISHED"); }
        boolean error() { return status.equals("ERROR"); }
        @Override public String toString() {
            return String.format(Locale.ROOT,
                    "%s buildings=%d plots=%d ids=%s churchHigh=%d churchFlat=%d churchRise=%s columns=%d expandMs=%.3f diagnostics=%s%s",
                    status, buildings, plots, ids, naturalChurch, flatChurch, churchRise, columns, ms(nanos), diagnostics,
                    streets.map(s -> " streets={" + s + "}").orElse(""));
        }
    }

    private static final class Totals {
        private final int target;
        private int published, fullTarget, errors, naturalChurch, flatChurch;
        private final Map<Integer, Integer> buildings = new TreeMap<>(), plots = new TreeMap<>(), columns = new TreeMap<>();
        private final Map<Integer, Integer> roadCells = new TreeMap<>(), junctions = new TreeMap<>(), cycles = new TreeMap<>(),
                diagonals = new TreeMap<>(), graphComponents = new TreeMap<>(), roadComponents = new TreeMap<>(),
                reachableEntrances = new TreeMap<>(), removed = new TreeMap<>(), rerouted = new TreeMap<>();
        private final Map<String, Integer> placed = new TreeMap<>(), villagesWithId = new TreeMap<>(),
                diagnostics = new TreeMap<>(), rejected = new TreeMap<>();
        private final List<Long> nanos = new ArrayList<>();

        Totals(List<Request> recipe) {
            target = recipe.size();
            recipe.forEach(r -> { placed.put(r.id(), 0); villagesWithId.put(r.id(), 0); });
        }

        void add(Attempt a) {
            columns.merge(a.columns(), 1, Integer::sum);
            if (a.error()) { errors++; return; }
            nanos.add(a.nanos());
            a.diagnostics().forEach(reason -> diagnostics.merge(reason, 1, Integer::sum));
            if (!a.built()) {
                new HashSet<>(a.diagnostics()).forEach(reason -> rejected.merge(reason, 1, Integer::sum));
                return;
            }
            published++;
            if (a.plots() == target) fullTarget++;
            buildings.merge(a.buildings(), 1, Integer::sum);
            plots.merge(a.plots(), 1, Integer::sum);
            a.ids().forEach((id, count) -> { placed.merge(id, count, Integer::sum); villagesWithId.merge(id, 1, Integer::sum); });
            naturalChurch += a.naturalChurch();
            flatChurch += a.flatChurch();
            var s = a.streets().orElseThrow();
            roadCells.merge(s.roadCells(), 1, Integer::sum);
            junctions.merge(s.junctions(), 1, Integer::sum);
            cycles.merge(s.cycles(), 1, Integer::sum);
            diagonals.merge(s.diagonalSegments(), 1, Integer::sum);
            graphComponents.merge(s.graphComponents(), 1, Integer::sum);
            roadComponents.merge(s.roadComponents(), 1, Integer::sum);
            reachableEntrances.merge(s.reachableEntrances(), 1, Integer::sum);
            removed.merge(s.removed(), 1, Integer::sum);
            rerouted.merge(s.rerouted(), 1, Integer::sum);
        }

        void report(String arm, int qualified) {
            System.out.printf("MIX_SUMMARY arm=%s target=%d qualified=%d published=%d fullTarget=%d rejected=%d errors=%d "
                            + "buildings=%s plots=%s placed=%s villagesWithId=%s churchHigh=%d churchFlat=%d columns=%s "
                            + "expand=%s rejectedPointsByReason=%s diagnosticEvents=%s%n",
                    arm, target, qualified, published, fullTarget, qualified - published - errors, errors,
                    buildings, plots, placed, villagesWithId, naturalChurch, flatChurch, columns, timings(nanos), rejected, diagnostics);
            System.out.printf("MIX_STREETS arm=%s roadCells=%s junctions=%s cycles=%s diagonalSegments=%s "
                            + "graphComponents=%s roadComponents=%s reachableMainEntrances=%s removed=%s rerouted=%s%n",
                    arm, roadCells, junctions, cycles, diagonals, graphComponents, roadComponents, reachableEntrances, removed, rerouted);
        }
    }

    private static double ms(long nanos) { return nanos / 1e6; }

    private static String timings(List<Long> nanos) {
        if (nanos.isEmpty()) return "n=0";
        var sorted = nanos.stream().sorted().toList();
        int n = sorted.size();
        double midMs = (ms(sorted.get((n - 1) / 2)) + ms(sorted.get(n / 2))) / 2;
        return String.format(Locale.ROOT, "n=%d p50Ms=%.3f p95Ms=%.3f", n, midMs, ms(sorted.get((95 * n + 99) / 100 - 1)));
    }
}
