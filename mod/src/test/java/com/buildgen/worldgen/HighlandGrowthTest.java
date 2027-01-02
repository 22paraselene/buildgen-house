package com.buildgen.worldgen;

import static com.buildgen.worldgen.VillageSkeleton.Role.CENTER;
import static com.buildgen.worldgen.VillageSkeleton.Role.HOUSE;
import static com.buildgen.worldgen.VillageSkeleton.Role.LANDMARK;
import static com.buildgen.worldgen.VillageSkeleton.Role.PUBLIC;
import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.world.MinecraftBlockCatalog;
import com.buildgen.worldgen.VillageSkeleton.Plan;
import com.buildgen.worldgen.VillageSkeleton.Plot;
import com.buildgen.worldgen.VillageSkeleton.Request;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.IntBinaryOperator;
import java.util.function.Predicate;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.Test;

class HighlandGrowthTest {
    private static final long SEED = 3;
    private static final int FLAT_Y = 64;
    private static final int STEP = 48;
    private static final ChunkPos ANCHOR = new ChunkPos(1, 1);
    private static final IntBinaryOperator FLAT = (x, z) -> FLAT_Y;
    private static final Request CHURCH = new Request("church", LANDMARK, false, true, 20);
    private static final Request EARLY_ELIGIBLE_CHURCH = new Request("church", LANDMARK, false, true, 1);
    private static final Request RIDGE_HOUSE = new Request("small_house", HOUSE, false, true, 20);
    private static final Request SMALL_HOUSE = new Request("small_house", HOUSE);
    private static final Request OPTIONAL_HOUSE = new Request("small_house", HOUSE, false, false, -1);
    private static final List<Request> BASE = List.of(new Request("meeting_point", CENTER),
            new Request("large_farm", HOUSE), SMALL_HOUSE, SMALL_HOUSE, SMALL_HOUSE,
            new Request("garden", PUBLIC, false, false, -1), new Request("fountain", PUBLIC, false, false, -1),
            new Request("armorer", HOUSE, false, false, -1), new Request("mason", HOUSE, false, false, -1));

    @Test void flatFallbackUsesOnlyActualHomesAndLandmarksAndPreservesTheBase() {
        var runtime = runtime();
        var smallRecipe = new ArrayList<>(BASE);
        smallRecipe.add(CHURCH);
        var small = run("small-flat", runtime, smallRecipe, FLAT);
        assertTrue(buildings(small.plan()) <= 20);
        assertTrue(small.plan().plots().stream().anyMatch(p -> p.request().role() == HOUSE && !p.request().required()),
                "A candidate must grow beyond its minimum even when the highland item is unavailable");
        assertFalse(has(small.plan(), CHURCH));
        var smallBase = run("small-flat-base", runtime, BASE, FLAT);
        assertEquals(smallBase.plan().plots(), small.plan().plots(), "A failed highland request moved the base plots");

        var atTwenty = run("flat-at-20", runtime, boundaryRecipe(20), FLAT);
        assertTrue(has(atTwenty.plan(), OPTIONAL_HOUSE), "Optional homes must contribute to the measured boundary");
        assertEquals(20, buildings(atTwenty.plan()), "Fixture must actually build 20 homes and landmarks");
        assertTrue(atTwenty.plan().plots().size() > 20, "Fixture must also place non-counting public plots");
        assertFalse(has(atTwenty.plan(), CHURCH), "20 actual buildings do not permit a flat fallback");

        var aboveTwenty = run("flat-at-21", runtime, boundaryRecipe(21), FLAT);
        assertTrue(has(aboveTwenty.plan(), OPTIONAL_HOUSE), "Optional homes must contribute to the measured boundary");
        assertEquals(21, buildings(aboveTwenty.plan()) - (has(aboveTwenty.plan(), CHURCH) ? 1 : 0),
                "Fixture must actually build 21 homes and landmarks before the fallback");
        var church = only(aboveTwenty.plan(), CHURCH);
        assertEquals(FLAT_Y, church.site().groundY());
        assertEntranceConnected(aboveTwenty, church);
    }

    @Test void preservesAPublishableVillageWhenItsRequestedTargetExceedsTheFallbackThreshold() {
        var recipe = new ArrayList<>(BASE);
        recipe.addAll(Collections.nCopies(22, OPTIONAL_HOUSE));
        recipe.add(CHURCH);
        assertTrue(recipe.stream().filter(r -> r.role() == HOUSE).count() > CHURCH.flatFallbackAfter());

        var bounded = run("flat-bounded-target", runtime(), recipe, FLAT,
                p -> planOf(p).plots().stream().filter(plot -> plot.request().equals(OPTIONAL_HOUSE)).count() <= 1);
        assertTrue(buildings(bounded.plan()) < CHURCH.flatFallbackAfter());
        assertTrue(bounded.plan().plots().size() < recipe.size(), "The test must leave some desired plots unbuilt");
        assertFalse(has(bounded.plan(), CHURCH), "The requested size is not the number that was actually built");
    }

    @Test void discoversAHighRidgeOutsideTheFirstWindowAndConnectsBothKindsOfHighlandRequest() {
        var runtime = runtime();
        int westEdge = ANCHOR.getMiddleBlockX() - 2 * STEP;
        int ridgeY = FLAT_Y + 24;
        IntBinaryOperator ridge = (x, z) -> x <= westEdge ? ridgeY : FLAT_Y;
        var recipe = new ArrayList<>(BASE);
        recipe.add(EARLY_ELIGIBLE_CHURCH);
        recipe.add(RIDGE_HOUSE);
        var first = run("west-ridge", runtime, recipe, ridge);
        var church = only(first.plan(), EARLY_ELIGIBLE_CHURCH);
        var ridgeHouse = only(first.plan(), RIDGE_HOUSE);
        long minimumBuildings = BASE.stream().filter(r -> r.required() && r.role() == HOUSE).count();
        assertTrue(minimumBuildings > EARLY_ELIGIBLE_CHURCH.flatFallbackAfter(),
                "The church qualifies for flat fallback as soon as the minimum stands");
        assertTrue(buildings(first.plan()) < RIDGE_HOUSE.flatFallbackAfter(),
                "The generic highland request must not qualify for flat fallback");
        var outward = first.samples().subList(first.initial().size(), first.samples().size());
        assertFalse(outward.isEmpty(), "The first window must be supplemented");
        assertEquals(westEdge - STEP, outward.getFirst().x(), "The first probe must follow the westward slope cue");
        var grid = first.village().survey().grid().orElseThrow();
        assertTrue(grid.columns().values().stream().anyMatch(s -> s.x() == westEdge - STEP && s.floorY() == ridgeY),
                "The measured outer ridge support must be used in the published survey");
        assertTrue(church.site().foundation().bounds().orElseThrow().x0() < westEdge,
                "The church must use land the initial 4x4 survey could not support");
        for (var plot : List.of(church, ridgeHouse)) {
            assertTrue(plot.site().groundY() >= FLAT_Y + 4, () -> "Not on high ground: " + plot.request());
            assertFalse(plot.site().foundation().isEmpty());
            for (var base : plot.site().foundation()) {
                var estimate = grid.at(base.x(), base.z());
                assertTrue(estimate.dry() && !estimate.missing() && estimate.groundY() >= FLAT_Y + 4,
                        () -> "Foundation is not naturally elevated at " + base);
            }
            assertEntranceConnected(first, plot);
        }

        var replay = run("west-ridge-replay", runtime, recipe, ridge);
        assertEquals(first.samples(), replay.samples(), "Prediction coordinates or order changed on replay");
        assertEquals(grid.columns(), replay.village().survey().grid().orElseThrow().columns());
        assertEquals(first.plan(), replay.plan());
        assertEquals(first.roads(), replay.roads());
        assertEquals(first.village().workChunks(), replay.village().workChunks());
        assertEquals(first.village().grades().keySet(), replay.village().grades().keySet());
        for (var chunk : first.village().workChunks())
            assertEquals(first.village().blocks().slice(chunk), replay.village().blocks().slice(chunk), chunk::toString);
    }

    private static List<Request> boundaryRecipe(int buildings) {
        var recipe = new ArrayList<>(List.of(new Request("meeting_point", CENTER), new Request("garden", PUBLIC),
                new Request("small_house", LANDMARK), CHURCH));
        recipe.addAll(Collections.nCopies(3, SMALL_HOUSE));
        recipe.addAll(Collections.nCopies(buildings - 4, OPTIONAL_HOUSE));
        return List.copyOf(recipe);
    }

    private static GenerationRuntime runtime() {
        return new GenerationRuntime(MinecraftBlockCatalog.INSTANCE,
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
    }

    private record Run(VillageTrial.Published village, List<Cell> initial, List<Cell> samples) {
        Plan plan() { return planOf(village); }
        RoadNetwork.Result roads() { return village.outdoors().works().farmSite().roads(); }
    }

    private static Run run(String label, GenerationRuntime runtime, List<Request> recipe, IntBinaryOperator terrain) {
        return run(label, runtime, recipe, terrain, p -> true);
    }

    private static Plan planOf(VillageTrial.Published village) { return village.outdoors().works().plan(); }

    private static Run run(String label, GenerationRuntime runtime, List<Request> recipe, IntBinaryOperator terrain,
                           Predicate<VillageTrial.Published> ownsInfluence) {
        var plains = OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS);
        var samples = new ArrayList<Cell>();
        var unique = new HashSet<Cell>();
        BiFunction<Integer, Integer, TerrainSurvey.Sample> predict = (x, z) -> {
            var cell = new Cell(x, z);
            assertTrue(unique.add(cell), () -> "Repeated prediction: " + cell);
            assertTrue(unique.size() <= 64, "More than 64 height predictions");
            assertEquals(24, Math.floorMod(x, STEP), "Refined/off-grid X prediction");
            assertEquals(24, Math.floorMod(z, STEP), "Refined/off-grid Z prediction");
            samples.add(cell);
            int y = terrain.applyAsInt(x, z);
            return new TerrainSurvey.Sample(x, z, y, y, Optional.of(plains), TerrainSurvey.Source.NOISE_COLUMN, true);
        };
        var survey = PlainsPlanner.survey(ANCHOR, plains::equals, (x, y, z) -> plains, predict).orElseThrow();
        var initial = List.copyOf(samples);
        assertEquals(16, initial.size());
        var failures = new ArrayList<String>();
        var village = PlainsPlanner.expand(survey, SEED, runtime, recipe, predict, ownsInfluence, failures::add)
                .orElseThrow(() -> new AssertionError(label + " rejected after " + samples.size() + " samples: " + failures));
        assertEquals(survey.site(), village.survey().site());
        assertEquals(ANCHOR, village.centerChunk());
        assertTrue(village.survey().grid().orElseThrow().columns().entrySet()
                .containsAll(survey.grid().orElseThrow().columns().entrySet()));

        var result = new Run(village, initial, List.copyOf(samples));
        var placed = new ArrayList<>(result.plan().plots().stream().map(Plot::request).toList());
        for (var request : recipe) if (request.required())
            assertTrue(placed.remove(request), () -> "Published without required plot: " + request);
        var landmarks = result.plan().plots().stream().filter(p -> p.request().highland())
                .map(p -> p.request().id() + "@" + p.exit()).toList();
        System.out.printf("HIGHLAND %s seed=%d actualBuildings=%d totalPlots=%d samples=%d firstExtra=%s roads=%d highland=%s rejected=%s%n",
                label, SEED, buildings(result.plan()), result.plan().plots().size(), samples.size(),
                samples.size() > initial.size() ? samples.get(initial.size()) : "none", result.roads().tiles().size(),
                landmarks, failures);
        return result;
    }

    private static long buildings(Plan plan) {
        var built = plan.plots().stream().filter(p -> p.request().role() == HOUSE || p.request().role() == LANDMARK).toList();
        built.forEach(p -> assertFalse(p.site().blocks().isEmpty(), p.request()::toString));
        return built.size();
    }

    private static boolean has(Plan plan, Request request) {
        return plan.plots().stream().anyMatch(p -> p.request().equals(request));
    }

    private static Plot only(Plan plan, Request request) {
        var plots = plan.plots().stream().filter(p -> p.request().equals(request)).toList();
        assertEquals(1, plots.size(), () -> "Expected one placed " + request);
        return plots.getFirst();
    }

    private static void assertEntranceConnected(Run run, Plot plot) {
        var roads = run.roads();
        assertTrue(roads.issues().isEmpty(), roads.issues()::toString);
        var paving = CellSet.builder();
        roads.tiles().keySet().forEach(c -> paving.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1)));
        var root = run.plan().nodes().stream().filter(n -> n.role() == CENTER).findFirst().orElseThrow().point();
        var connected = paving.build().floodFill4(root.x(), root.z());
        assertTrue(connected.contains(plot.exit().x(), plot.exit().z()), () -> "Unreachable exit: " + plot.exit());
        assertTrue(connected.contains(plot.access().x(), plot.access().z()), () -> "Unreachable access: " + plot.access());
    }
}
