package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class VillageSurveyRegionTest {
    private static TerrainSurvey.Sample sample(int x, int z, int y, boolean water) {
        return new TerrainSurvey.Sample(x * 16 + 8, z * 16 + 8, water ? y + 1 : y, y,
                Optional.empty(), TerrainSurvey.Source.AFTER_CARVERS, true);
    }

    @Test
    void missingIsNotUnsuitableAndConflictsAreNotLastWriterWins() {
        var region = new VillageSurveyRegion(0, 0, 3, 3);
        var first = sample(0, 0, 67, true);
        region.accept(first);
        region.accept(first);
        assertEquals(8, region.missing());
        assertThrows(IllegalStateException.class, () -> region.select(0, 1, 1, s -> true));
        assertThrows(IllegalStateException.class, () -> region.accept(sample(0, 0, 68, false)));
        assertThrows(IllegalArgumentException.class, () -> region.accept(sample(-1, 0, 60, false)));
        assertThrows(IllegalArgumentException.class, () -> region.accept(new TerrainSurvey.Sample(8, 8, 67, 67,
                Optional.empty(), TerrainSurvey.Source.NOISE_COLUMN, true)));
        IntStream.range(1, 9).parallel().forEach(i -> region.accept(sample(i % 3, i / 3, 67, true)));
        assertEquals(0, region.missing());
        assertTrue(region.select(0, 1, 1, s -> true).isEmpty());
    }

    @Test
    void steepDirectEdgeCanBeBypassedButAnIsolatedBankDoesNotCount() {
        var region = new VillageSurveyRegion(0, 0, 3, 3);
        int[] heights = {60, 70, 80, 60, 60, 80, 60, 60, 120};
        for (int i = 0; i < heights.length; i++) region.accept(sample(i % 3, i / 3, heights[i], false));
        var result = region.select(1, 1, 8, s -> true).orElseThrow();
        assertEquals(8, result.reachable());
        assertEquals(12, result.totalSteps());
        assertTrue(region.select(1, 1, 9, s -> true).isEmpty());
        assertTrue(region.select(1, 1, 1, s -> false).isEmpty());
    }

    @Test
    void tiesIgnoreArrivalOrderAndRetainNaturalGradient() {
        var a = new VillageSurveyRegion(0, 0, 5, 5);
        var b = new VillageSurveyRegion(0, 0, 5, 5);
        for (int i = 0; i < 25; i++) a.accept(sample(i % 5, i / 5, 16 * (i % 5), false));
        IntStream.range(0, 25).parallel().forEach(i -> b.accept(sample(i % 5, i / 5, 16 * (i % 5), false)));
        var best = a.select(101, 1, 9, s -> true).orElseThrow();
        assertEquals(9, best.reachable());
        assertEquals(best, b.select(101, 1, 9, s -> true).orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> a.select(0, 3, 1, s -> true));
    }
}
