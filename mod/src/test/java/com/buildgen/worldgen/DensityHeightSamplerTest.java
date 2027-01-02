package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DensityHeightSamplerTest {
    @Test void oldNetworksRetainTheirOriginalSampler(){
        var saved=new net.minecraft.nbt.CompoundTag();
        assertEquals(2,RegionRoads.roadSamplerVersion(null));
        assertEquals(0,RegionRoads.roadSamplerVersion(saved));
        saved.putInt("trunkVersion",1);
        assertEquals(0,RegionRoads.roadSamplerVersion(saved));
        saved.putInt("roadSampler",1);
        assertEquals(1,RegionRoads.roadSamplerVersion(saved));
        saved.putInt("roadSampler",2);
        assertEquals(2,RegionRoads.roadSamplerVersion(saved));
        saved.putInt("roadSampler",3);
        assertThrows(IllegalArgumentException.class,()->RegionRoads.roadSamplerVersion(saved));
        saved.putInt("roadSampler",2);saved.remove("trunkVersion");
        assertThrows(IllegalArgumentException.class,()->RegionRoads.roadSamplerVersion(saved));
    }

    @Test void roadProjectionFindsUpperBandAndPreservesWater(){
        var world=OverworldFixture.create(12345L);
        var sampler=new DensityHeightSampler(world.generator(),world.state(),world.height());
        var dry=TerrainSurvey.roadPrediction(world.generator(),world.state(),world.height(),sampler,-1240,1144);
        assertEquals(TerrainSurvey.Source.ROAD_ESTIMATE,dry.source());
        assertEquals(TerrainSurvey.predict(world.generator(),world.state(),world.height(),-1240,1144).floorY(),dry.floorY());
        var wet=TerrainSurvey.predict(world.generator(),world.state(),world.height(),1480,-1016);
        assertFalse(wet.dryCandidate());
        assertEquals(wet,TerrainSurvey.roadPrediction(world.generator(),world.state(),world.height(),sampler,1480,-1016));
    }
    @Test
    void experimentalEntryOnlyAcceptsAlignedDryColumnsWithinTolerance() {
        var world = OverworldFixture.create(42L);
        int accepted = 0, fallback = 0;
        for (int i = 0; i < 96; i++) {
            int x = (i % 12 - 6) * 256 + 8, z = (i / 12 - 4) * 368 + 8;
            var exact = TerrainSurvey.predict(world.generator(), world.state(), world.height(), x, z);
            var result = TerrainSurvey.experimental(world.generator(), world.state(), world.height(), x, z);
            var sample = result.sample();
            assertEquals(TerrainSurvey.Source.NOISE_COLUMN, exact.source(), "default entry must stay exact");
            assertTrue(sample.valid());
            assertEquals(exact.biome(), sample.biome());
            if (result.estimated()) {
                accepted++;
                assertEquals(TerrainSurvey.Source.NOISE_COLUMN_ESTIMATE, sample.source());
                assertEquals(sample.floorY(), sample.surfaceY());
                assertTrue(sample.dryCandidate());
                assertTrue(exact.dryCandidate(), "covered or watery columns must fall back: " + exact);
                assertTrue(Math.abs(sample.floorY() - exact.floorY()) <= TerrainSurvey.ESTIMATE_TOLERANCE,
                        () -> "estimated floor " + sample.floorY() + " vs exact " + exact.floorY());
            } else {
                fallback++;
                assertEquals(exact, sample, "fallback must reproduce the exact entry");
            }
        }
        assertTrue(accepted > 0 && fallback > 0, "fixture must exercise both accepted estimates and fallbacks");
    }

    @Test
    void bracketPrecisionIsSeparateFromAbsoluteHeightError() {
        var world = OverworldFixture.create(2027L);
        int x = 1224, z = 264; // 48n+24 与 16n+8 的生产格点坐标
        var exact = TerrainSurvey.predict(world.generator(), world.state(), world.height(), x, z);
        var sampler = new DensityHeightSampler(world.generator(), world.state(), world.height());
        var estimate = sampler.estimate(x, z);
        int cellHeight = world.generator().generatorSettings().value().noiseSettings().getCellHeight();
        assertTrue(estimate.estimated(), "open slope must produce an estimate");
        assertEquals(cellHeight, estimate.bracketWidth(), "bracket is the vanilla noise cell height");
        int maxBinarySteps = 32 - Integer.numberOfLeadingZeros(Math.max(1, cellHeight)) + 1;
        assertTrue(estimate.binarySteps() > 0 && estimate.binarySteps() <= maxBinarySteps, "integer binary search inside one cell");
        assertTrue(Math.abs(estimate.floorY() - exact.floorY()) <= TerrainSurvey.ESTIMATE_TOLERANCE);
        assertNotEquals(exact.floorY(), estimate.floorY(), "integer binary search does not make the proxy exact");
    }

    @Test
    void signedMidpointSafelyBisectsNegativeHeightsAndNonAlignedColumnsFallBack() {
        assertEquals(-61, DensityHeightSampler.midpoint(-64, -57));
        assertEquals(-57, DensityHeightSampler.midpoint(-57, -57));
        assertEquals(-536870909, DensityHeightSampler.midpoint(Integer.MIN_VALUE / 4, Integer.MIN_VALUE / 4 + 7));
        int lo = -100, hi = -50, iterations = 0;
        while (lo < hi) {
            int mid = DensityHeightSampler.midpoint(lo, hi);
            assertTrue(mid >= lo && mid < hi, "midpoint must shrink a signed interval: " + lo + ".." + hi);
            hi = mid;
            iterations++;
        }
        assertTrue(iterations <= 8 && hi == -100);

        var world = OverworldFixture.create(3L);
        var sampler = new DensityHeightSampler(world.generator(), world.state(), world.height());
        // 深水/洞穴负高度列不允许死循环，走守卫回退或低地回退。
        var deep = sampler.estimate(1784, -3496);
        assertFalse(deep.estimated());
        var deepExact = TerrainSurvey.predict(world.generator(), world.state(), world.height(), 1784, -3496);
        assertTrue(deepExact.valid() && deepExact.floorY() < 0);
        // 非噪声水平格点的坐标不读邻列，直接回退原坐标精确入口。
        var nonAligned = TerrainSurvey.experimental(world.generator(), world.state(), world.height(), 722, -792);
        assertFalse(nonAligned.estimated());
        assertEquals(DensityHeightSampler.Fallback.NON_ALIGNED, nonAligned.fallback());
        assertEquals(TerrainSurvey.predict(world.generator(), world.state(), world.height(), 722, -792), nonAligned.sample());
    }

    @Test
    void highAltitudeWaterColumnsOnProductionLatticeAlwaysFallBackToExact() {
        // 真实原版独立样本：水面>63 且有水深，坐标均满足 48n+24 或 16n+8。
        assertFallback(314159L, 1192, -712, true); // 水面88 水底80 水深8
        assertFallback(12345L, 1480, -1016, true); // 水面94 水底80 水深14
        assertFallback(271828L, 408, -24, true); // 水面88 水底75 水深13
        assertFallback(2026L, -520, -552, true); // 水面96 水底81 水深15
        assertFallback(424242L, 296, -936, true); // 水面96 水底85 水深11
        assertFallback(777777L, 632, -936, true); // 水面104 水底103 水深1
    }

    @Test
    void difficultDryColumnsNearHighWaterFallBackInStrictMode() {
        assertFallback(11L, -572, -116, false);
        assertFallback(314159L, 1038, -668, false);
        assertFallback(12345L, -1240, 1144, false);
        assertFallback(424242L, -120, 264, false);
    }

    private static void assertFallback(long seed, int x, int z, boolean expectedWet) {
        var world = OverworldFixture.create(seed);
        var exact = TerrainSurvey.predict(world.generator(), world.state(), world.height(), x, z);
        var result = TerrainSurvey.experimental(world.generator(), world.state(), world.height(), x, z);
        assertFalse(result.estimated(), () -> "must fall back at " + x + "," + z);
        assertEquals(exact, result.sample());
        assertTrue(exact.valid());
        if (expectedWet) assertTrue(exact.surfaceY() > exact.floorY(), "fixture must be covered water");
    }
}
