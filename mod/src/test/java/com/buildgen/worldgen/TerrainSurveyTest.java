package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.Executors;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.Test;

class TerrainSurveyTest {
    @Test
    void vanillaHeightAndBiomeMatchThePredictedSurface() {
        var world = OverworldFixture.create(42L);
        int dry = 0;
        for (int i = 0; i < 64; i++) {
            int x = (i % 8 - 4) * 496 + 8, z = (i / 8 - 4) * 688 + 8;
            var sample = TerrainSurvey.predict(world.generator(), world.state(), world.height(), x, z);
            assertTrue(sample.valid());
            assertEquals(world.generator().getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG,
                    world.height(), world.state()), sample.surfaceY());
            assertEquals(world.generator().getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG,
                    world.height(), world.state()), sample.floorY());
            assertEquals(sample.surfaceY() == sample.floorY(), sample.dryCandidate());
            assertEquals(world.generator().getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x),
                    QuartPos.fromBlock(sample.surfaceY() - 1), QuartPos.fromBlock(z), world.state().sampler()),
                    sample.biome().orElseThrow());
            if (sample.dryCandidate()) dry++;
        }
        assertTrue(dry > 0 && dry < 64, "Fixture must exercise both bare and covered columns");
    }

    @Test
    void invalidHeightsCannotMasqueradeAsDryGround() {
        var bounds = LevelHeightAccessor.create(-32, 128);
        assertFalse(TerrainSurvey.validColumn(bounds, -32, -32));
        assertFalse(TerrainSurvey.validColumn(bounds, 80, -32));
        assertFalse(TerrainSurvey.validColumn(bounds, 97, 97));
        assertFalse(TerrainSurvey.validColumn(bounds, 50, 51));
        assertTrue(TerrainSurvey.validColumn(bounds, 96, 96));
        assertTrue(TerrainSurvey.validColumn(bounds, -30, -31));
    }

    @Test
    void overlappingWindowsShareSamplesAndDoNotWrap() {
        var world = OverworldFixture.create(42L);
        var grid = new TerrainSurvey(world.generator(), world.state(), world.height(), -2, -1, 3, 2);
        for (int x = -2; x <= 0; x++) {
            for (int z = -1; z <= 0; z++) {
                var s = grid.atChunk(x, z);
                assertEquals(x * 16 + 8, s.x());
                assertEquals(z * 16 + 8, s.z());
                assertSame(s, grid.atChunk(x, z));
            }
        }
        assertThrows(IndexOutOfBoundsException.class, () -> grid.atChunk(1, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> grid.atChunk(-1, Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> new TerrainSurvey(world.generator(), world.state(), world.height(), 0, 0, 0, 1));
        assertThrows(ArithmeticException.class, () -> new TerrainSurvey(world.generator(), world.state(), world.height(), Integer.MAX_VALUE, 0, 2, 2));
    }

    @Test
    void concurrentSurveysMatchIndependentSerialResults() throws Exception {
        var a = OverworldFixture.create(42L);
        var b = OverworldFixture.create(-701L);
        var first = survey(a);
        var second = survey(b);
        try (var pool = Executors.newFixedThreadPool(3)) {
            var left = pool.submit(() -> survey(a));
            var middle = pool.submit(() -> survey(b));
            var right = pool.submit(() -> survey(a));
            for (int z = -2; z < 2; z++) {
                for (int x = -2; x < 2; x++) {
                    assertEquals(first.atChunk(x, z), left.get().atChunk(x, z));
                    assertEquals(second.atChunk(x, z), middle.get().atChunk(x, z));
                    assertEquals(first.atChunk(x, z), right.get().atChunk(x, z));
                }
            }
        }
    }

    private static TerrainSurvey survey(OverworldFixture world) {
        return new TerrainSurvey(world.generator(), world.state(), world.height(), -2, -2, 4, 4);
    }
}
