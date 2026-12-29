package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Locale;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import org.junit.jupiter.api.Test;

class PredictionComparisonTest {
    @Test
    void compareAgainstCarvedColumnsOnlyAfterSelection() {
        compare(42);
        compare(-701);
    }

    private void compare(long seed) {
        var world = OverworldFixture.create(seed);
        var fixture = new CarvedTerrainFixture(seed);
        // 隔离地形误差：离线注册表没有绑定数据包标签，实验集显式允许主世界全部群系。
        var all = HolderSet.direct(List.copyOf(world.generator().getBiomeSource().possibleBiomes()));
        var set = VillagePredictorTest.set(9, 2, all);
        var spread = (RandomSpreadStructurePlacement) set.placement();
        var predictor = VillagePredictorTest.real(world, seed, set, new VillagePredictor.Limits(1, 1, 16, 0));
        int total = 0, dryFalse = 0, dryMiss = 0, matchedDry = 0, max = 0;
        long error = 0;
        for (int cell : new int[]{-1, 0, 3, 9}) {
            var request = new VillagePredictor.Request(cell, cell, false, List.of());
            int origin = cell * spread.spacing();
            var vanilla = spread.getPotentialStructureChunk(seed, origin, origin);
            long start = System.nanoTime();
            var result = VillagePredictorTest.run(predictor, request);
            long elapsed = System.nanoTime() - start;
            var grid = result.grid().orElseThrow();
            var actual = new VillageSurveyRegion(origin-1, origin-1, 9, 9);
            for (int z = origin-1; z <= origin+7; z++) for (int x = origin-1; x <= origin+7; x++) {
                var real = TerrainSurvey.captureAfterCarvers(fixture.generate(x,z));
                actual.accept(real);
                var estimate = grid.at(real.x(),real.z());
                assertFalse(estimate.missing());
                total++;
                if (estimate.dry() && !real.dryCandidate()) dryFalse++;
                if (!estimate.dry() && real.dryCandidate()) dryMiss++;
                if (estimate.dry() && real.dryCandidate()) {
                    int delta = Math.abs(estimate.groundY() - real.floorY());
                    error += delta;
                    max = Math.max(max, delta);
                    matchedDry++;
                }
            }
            var chosen = result.site().map(s -> new ChunkPos(s.center().x() >> 4, s.center().z() >> 4));
            int verified = chosen.map(c -> reach(actual, c)).orElse(0);
            int best = actual.select(seed,1,1, s -> true).map(VillageSurveyRegion.Site::reachable).orElse(0);
            assertTrue(verified <= best);
            assertEquals(16, grid.columns().size());
            System.out.printf(Locale.ROOT,"CELL %d columns=%d border=%d elapsed_ms=%.2f predicted=%d verified=%d random=%d best=%d%n",
                    cell, grid.columns().size(),grid.borderCount(),elapsed/1e6,
                    result.site().map(VillageSurveyRegion.Site::reachable).orElse(0),verified,reach(actual,vanilla),best);
        }
        assertTrue(matchedDry > 0);
        System.out.printf(Locale.ROOT,"BLIND seed=%d n=%d falseDry=%d missedDry=%d pairedDry=%d mae=%.2f max=%d%n",
                seed,total,dryFalse,dryMiss,matchedDry,(double) error/matchedDry,max);
    }

    private static int reach(VillageSurveyRegion region, ChunkPos p) {
        return region.select(42,1,1,s -> s.x() == p.getMiddleBlockX() && s.z() == p.getMiddleBlockZ())
                .map(VillageSurveyRegion.Site::reachable).orElse(0);
    }

    @Test
    void measureVanillaSizedCellWithRealPlacementAndExplicitBiomeSet() {
        var world = OverworldFixture.create(42);
        var placement = OverworldFixture.VANILLA.lookupOrThrow(Registries.STRUCTURE_SET)
                .getOrThrow(BuiltinStructureSets.VILLAGES).value().placement();
        var spread = assertInstanceOf(RandomSpreadStructurePlacement.class, placement);
        var all = HolderSet.direct(List.copyOf(world.generator().getBiomeSource().possibleBiomes()));
        var set = new StructureSet(VillagePredictorTest.set(9, 2, all).structures(), spread);
        var p = VillagePredictorTest.real(world, 42, set, new VillagePredictor.Limits(5, 1, 256, 0));
        for (int cell : new int[]{-1, 0, 1}) {
            long start = System.nanoTime();
            var result = VillagePredictorTest.run(p, new VillagePredictor.Request(cell,cell,false,List.of()));
            long elapsed = System.nanoTime() - start;
            var grid = result.grid().orElseThrow();
            assertTrue(grid.columns().size() <= 256);
            System.out.printf(Locale.ROOT,"FULL cell=%d spacing=%d separation=%d columns=%d border=%d candidates=%d elapsed_ms=%.2f%n",
                    cell,spread.spacing(),spread.separation(),grid.columns().size(),grid.borderCount(),result.candidates(),elapsed/1e6);
        }
    }
}
