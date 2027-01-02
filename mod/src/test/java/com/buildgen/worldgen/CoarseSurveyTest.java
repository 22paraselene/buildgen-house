package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.worldgen.TerrainSurvey.Sample;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.Test;

class CoarseSurveyTest {
    private static final int STEP = PredictionGrid.STEP;

    @Test void rejectsFromOneTwoOrFourFineSupportsWithoutDuplicatePredictions() {
        var lookup = OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME);
        var plains = lookup.getOrThrow(Biomes.PLAINS);
        var forest = lookup.getOrThrow(Biomes.FOREST);
        var anchors = List.of(new ChunkPos(1, 1), new ChunkPos(1, 0), new ChunkPos(-3, -3));
        int[] supportCounts = {1, 2, 4};
        for (int i = 0; i < anchors.size(); i++) {
            var anchor = anchors.get(i);
            BiFunction<Integer, Integer, Sample> dry = (x, z) -> new Sample(x, z, 64, 64,
                    Optional.of(plains), TerrainSurvey.Source.NOISE_COLUMN, true);
            VillagePredictor.Biomes biome = (x, y, z) -> {
                assertEquals(anchor.getMiddleBlockX(), x);
                assertEquals(anchor.getMiddleBlockZ(), z);
                assertEquals(64, y);
                return forest;
            };
            assertEquals(16, run(CoarseSurveyTest::surveyBaseline, List.of(anchor), plains::equals, biome, dry).columns());
            var direct = run(PlainsPlanner::survey, List.of(anchor), plains::equals, biome, dry);
            var coarse = run(CoarseSurveyTest::surveyCoarse, List.of(anchor), plains::equals, biome, dry);
            assertEquals(List.of(Optional.empty()), direct.results());
            assertEquals(direct.results(), coarse.results());
            assertEquals(supportCounts[i], direct.columns());
            assertEquals(4 + supportCounts[i], coarse.columns());
        }
    }

    @Test void oppositeCornersCannotRejectAnEligibleAnchorButARequiredMissingSupportCan() {
        var plains = OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS);
        var anchor = new ChunkPos(-3, -3);
        var corners = coarseCorners(anchor);
        BiFunction<Integer, Integer, Sample> mixed = (x, z) -> {
            boolean wet = corners.contains(new Cell(x, z)) || (x == -72 && z == -72);
            int floor = x == -24 && z == -24 ? 68 : 64;
            return new Sample(x, z, wet ? 70 : floor, floor, Optional.of(plains),
                    TerrainSurvey.Source.NOISE_COLUMN, true);
        };
        VillagePredictor.Biomes atSite = (x, y, z) -> {
            assertEquals(66, y); // Only dry supports contribute; the exact nearest height is 68.
            return plains;
        };
        var baseline = run(CoarseSurveyTest::surveyBaseline, List.of(anchor), plains::equals, atSite, mixed);
        assertEquals(1, baseline.results().getFirst().orElseThrow().mixed());
        for (Survey approach : List.<Survey>of(PlainsPlanner::survey, CoarseSurveyTest::surveyCoarse)) {
            var result = run(approach, List.of(anchor), plains::equals, atSite, mixed);
            assertEquivalent(baseline, result);
            assertEquals(16, result.columns());
        }

        var missing = run(PlainsPlanner::survey, List.of(anchor), plains::equals,
                (x, y, z) -> fail("A required support was missing"), (x, z) -> x == -72 && z == -72
                        ? new Sample(x, z, 0, 0, Optional.empty(), TerrainSurvey.Source.UNSUPPORTED, false)
                        : mixed.apply(x, z));
        assertEquals(List.of(Optional.empty()), missing.results());
        assertTrue(missing.columns() <= 4);
    }

    @Test void comparesColdAndWarmRealTerrainAgainstSixteenColumnBaseline() throws java.io.IOException {
        long seed = 3;
        var lookup=OverworldFixture.VANILLA.lookupOrThrow(Registries.BIOME);
        var allowed=net.minecraft.core.HolderSet.direct(lookup.getOrThrow(Biomes.PLAINS),lookup.getOrThrow(Biomes.MEADOW));
        var placement = TrialStructureTest.placement();
        var anchors = new ArrayList<ChunkPos>();
        for (int rx = -3; rx <= 3; rx++) {
            for (int rz = -3; rz <= 3; rz++) {
                anchors.add(placement.getPotentialStructureChunk(seed, rx * placement.spacing(), rz * placement.spacing()));
            }
        }
        assertTrue(anchors.stream().anyMatch(p -> p.x < 0 && p.z < 0));
        assertTrue(anchors.stream().anyMatch(p -> p.x > 0 && p.z > 0));
        var approaches = List.<Survey>of(CoarseSurveyTest::surveyBaseline,
                CoarseSurveyTest::surveyCoarse, PlainsPlanner::survey);
        var names = List.of("baseline16", "coarse9+fine3", "directFine3");
        var worlds = approaches.stream().map(ignored -> OverworldFixture.create(seed)).toList();
        for (int round = 0; round <= 3; round++) {
            var runs = new Run[approaches.size()];
            for (int i = 0; i < approaches.size(); i++) {
                int index = (round + i) % approaches.size();
                var world = worlds.get(index);
                var source = world.generator().getBiomeSource();
                runs[index] = run(approaches.get(index), anchors, allowed::contains,
                        (x, y, z) -> source.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y),
                                QuartPos.fromBlock(z), world.state().sampler()),
                        (x, z) -> TerrainSurvey.predict(world.generator(), world.state(), world.height(), x, z));
            }
            long accepted = runs[0].results().stream().filter(Optional::isPresent).count();
            assertTrue(accepted > 0 && accepted < anchors.size(), "Comparison needs accepts and rejects");
            assertEquals(16 * anchors.size(), runs[0].columns());
            assertEquivalent(runs[0], runs[1]);
            assertEquivalent(runs[0], runs[2]);
            assertEquals(runs[2].columns() + 4 * (anchors.size() - accepted), runs[1].columns());
            for (int i = 0; i < runs.length; i++) {
                System.out.printf("SURVEY seed=%d pass=%s%d mode=%s anchors=%d accepted=%d uniqueColumns=%d ms=%.3f%n",
                        seed, round == 0 ? "cold" : "warm", round, names.get(i), anchors.size(), accepted,
                        runs[i].columns(), runs[i].nanos() / 1_000_000.0);
            }
        }
    }

    static Optional<VillagePredictor.Result> surveyBaseline(ChunkPos anchor, Predicate<Holder<Biome>> allowed,
            VillagePredictor.Biomes biomes, BiFunction<Integer, Integer, Sample> predict) {
        int x = anchor.getMiddleBlockX(), z = anchor.getMiddleBlockZ();
        var grid = PredictionGrid.sample(bounds(anchor), 16, predict).orElseThrow();
        var estimate = grid.at(x, z);
        if (!grid.land(x, z, estimate)) return Optional.empty();
        int firstFree = estimate.groundY();
        var biome = biomes.at(x, firstFree, z);
        if (!allowed.test(biome)) return Optional.empty();

        var center = new Sample(x, z, firstFree, firstFree, Optional.of(biome), TerrainSurvey.Source.INTERPOLATED, true);
        var site = new VillageSurveyRegion.Site(center, 1, 0);
        return Optional.of(new VillagePredictor.Result(VillagePredictor.Status.SELECTED, Optional.of(site),
                Optional.of(grid), 1, estimate.mixed() ? 1 : 0, 0));
    }

    private static Optional<VillagePredictor.Result> surveyCoarse(ChunkPos anchor, Predicate<Holder<Biome>> allowed,
            VillagePredictor.Biomes biomes, BiFunction<Integer, Integer, Sample> predict) {
        var samples = new HashMap<Long, Sample>();
        for (var p : coarseCorners(anchor)) samples.put(ChunkPos.asLong(p.x(), p.z()), predict.apply(p.x(), p.z()));
        // Four 9×9-cell corners are a subset of the original grid, but never justify rejection on their own.
        return PlainsPlanner.survey(anchor, allowed, biomes, (x, z) -> {
            var sample = samples.get(ChunkPos.asLong(x, z));
            return sample != null ? sample : predict.apply(x, z);
        });
    }

    private static List<Cell> coarseCorners(ChunkPos anchor) {
        var bounds = bounds(anchor);
        int x0 = bounds.x0() - Math.floorMod(bounds.x0() - STEP / 2, STEP);
        int z0 = bounds.z0() - Math.floorMod(bounds.z0() - STEP / 2, STEP);
        int coarseStep = 3 * STEP;
        return List.of(new Cell(x0, z0), new Cell(x0 + coarseStep, z0),
                new Cell(x0, z0 + coarseStep), new Cell(x0 + coarseStep, z0 + coarseStep));
    }

    private static RectInt bounds(ChunkPos anchor) {
        int x = anchor.getMiddleBlockX(), z = anchor.getMiddleBlockZ();
        return new RectInt(x - STEP - 1, x + STEP + 1, z - STEP - 1, z + STEP + 1);
    }

    @FunctionalInterface
    private interface Survey {
        Optional<VillagePredictor.Result> sample(ChunkPos anchor, Predicate<Holder<Biome>> allowed,
                VillagePredictor.Biomes biomes, BiFunction<Integer, Integer, Sample> predict);
    }

    private record Run(List<Optional<VillagePredictor.Result>> results, int columns, long nanos) {}

    private static Run run(Survey survey, List<ChunkPos> anchors, Predicate<Holder<Biome>> allowed,
            VillagePredictor.Biomes biomes, BiFunction<Integer, Integer, Sample> predict) {
        var results = new ArrayList<Optional<VillagePredictor.Result>>();
        int total = 0;
        long started = System.nanoTime();
        for (var anchor : anchors) {
            var calls = new HashSet<Long>();
            var result = survey.sample(anchor, allowed, biomes, (x, z) -> {
                assertTrue(calls.add(ChunkPos.asLong(x, z)), "A support was predicted twice");
                return predict.apply(x, z);
            });
            assertTrue(calls.size() <= 16);
            total += calls.size();
            results.add(result);
        }
        return new Run(results, total, System.nanoTime() - started);
    }

    private static void assertEquivalent(Run baseline, Run other) {
        assertEquals(baseline.results().size(), other.results().size());
        for (int i = 0; i < baseline.results().size(); i++) {
            var old = baseline.results().get(i);
            var updated = other.results().get(i);
            assertEquals(old.isPresent(), updated.isPresent(), "Candidate #" + i);
            if (old.isEmpty()) continue;
            var a = old.orElseThrow();
            var b = updated.orElseThrow();
            assertEquals(a.status(), b.status());
            assertEquals(a.site(), b.site());
            assertEquals(a.candidates(), b.candidates());
            assertEquals(a.mixed(), b.mixed());
            assertEquals(a.missing(), b.missing());
            assertEquals(a.grid().orElseThrow().borderCount(), b.grid().orElseThrow().borderCount());
            assertEquals(a.grid().orElseThrow().columns(), b.grid().orElseThrow().columns());
        }
    }
}
