package com.buildgen.worldgen;

import com.buildgen.geom.RectInt;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.seed.SeedResolver;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

final class PlainsPlanner {
    private static final int MAX_COLUMNS = 16;
    private static final int REFERENCE_RADIUS = 8;

    private PlainsPlanner() {}

    static Optional<VillageTrial.Published> prepare(NoiseBasedChunkGenerator generator, RandomState state,
            LevelHeightAccessor height, long worldSeed, ChunkPos anchor, Predicate<Holder<Biome>> allowed,
            GenerationRuntime runtime) {
        var source = generator.getBiomeSource();
        long seed = SeedResolver.derive(worldSeed, "village/plains/" + anchor.x + "/" + anchor.z);
        return survey(anchor, allowed, (x, y, z) -> source.getNoiseBiome(QuartPos.fromBlock(x),
                        QuartPos.fromBlock(y), QuartPos.fromBlock(z), state.sampler()),
                (x, z) -> TerrainSurvey.predict(generator, state, height, x, z))
                .flatMap(survey -> VillageTrial.assemble(survey, seed, runtime))
                .filter(plan -> plan.grades().keySet().stream().noneMatch(p -> outside(anchor, p))
                        && plan.outdoors().chunks().stream().noneMatch(p -> outside(anchor, p)));
    }

    static Optional<VillagePredictor.Result> survey(ChunkPos anchor, Predicate<Holder<Biome>> allowed,
            VillagePredictor.Biomes biomes, BiFunction<Integer, Integer, TerrainSurvey.Sample> predict) {
        int x = anchor.getMiddleBlockX(), z = anchor.getMiddleBlockZ(), step = PredictionGrid.STEP;
        // The extra negative block selects the lower-coordinate tie when the center is a support.
        var grid = PredictionGrid.sample(new RectInt(x - step - 1, x + step + 1,
                z - step - 1, z + step + 1), MAX_COLUMNS, predict).orElseThrow();
        var estimate = grid.at(x, z);
        if (!grid.land(x, z, estimate)) return Optional.empty();
        int firstFree = estimate.groundY();
        var biome = biomes.at(x, firstFree, z);
        if (!allowed.test(biome)) return Optional.empty();

        var center = new TerrainSurvey.Sample(x, z, firstFree, firstFree, Optional.of(biome),
                TerrainSurvey.Source.INTERPOLATED, true);
        // The vanilla start is the only candidate; this step does not rank alternate sites.
        var site = new VillageSurveyRegion.Site(center, 1, 0);
        return Optional.of(new VillagePredictor.Result(VillagePredictor.Status.SELECTED, Optional.of(site),
                Optional.of(grid), 1, estimate.mixed() ? 1 : 0, 0));
    }

    private static boolean outside(ChunkPos anchor, ChunkPos chunk) {
        return chunk.getChessboardDistance(anchor) > REFERENCE_RADIUS;
    }
}
