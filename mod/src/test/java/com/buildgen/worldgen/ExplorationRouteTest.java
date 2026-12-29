package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.worldgen.TerrainSurvey.Sample;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class ExplorationRouteTest {
    private static Sample sample(int x, int z, int y) {
        return new Sample(x * 16 + 8, z * 16 + 8, y, y, Optional.empty(),
                TerrainSurvey.Source.AFTER_CARVERS, true);
    }

    private static List<Sample> route(int min, int max) {
        var result = new ArrayList<Sample>();
        for (int x = min; x <= max; x++) {
            for (int z = min; z <= max; z++) {
                if (SparseSurveyCache.samples(x, z)) result.add(sample(x, z, 70 + x - min));
            }
        }
        return result;
    }

    private static SparseSurveyCache.Comparison feed(SparseSurveyCache cache, List<Sample> route, long seed) {
        SparseSurveyCache.Comparison result = null;
        for (Sample sample : route) {
            var current = cache.offer(sample, seed, p -> true);
            if (current.isPresent()) result = current.get();
        }
        return result;
    }

    @Test
    void eastwardAndReverseExplorationProduceTheSameWindowResult() {
        var forward = route(0, 8);
        var reverse = new ArrayList<>(forward);
        Collections.reverse(reverse);
        var a = feed(new SparseSurveyCache(8), forward, 42);
        var b = feed(new SparseSurveyCache(8), reverse, 42);
        assertNotNull(a);
        assertEquals(a, b);
        assertTrue(a.site().orElseThrow().reachable() > 0);
    }

    @Test
    void partialExplorationWaitsThenCompletesAfterTheMissingFrontierArrives() {
        var route = route(-9, -1);
        var cache = new SparseSurveyCache(8);
        var first = route.subList(0, 12);
        first.forEach(sample -> assertTrue(cache.offer(sample, 11, p -> true).isEmpty()));
        assertEquals(0, cache.stats().completed());
        var result = feed(cache, route.subList(12, route.size()), 11);
        assertNotNull(result);
        assertEquals(1, cache.stats().completed());
    }

    @Test
    void reloadingSnapshotsIntoFreshCacheDoesNotDependOnOldCacheState() {
        var route = route(27, 35);
        var original = new SparseSurveyCache(8);
        var decision = feed(original, route, 99);
        assertNotNull(decision);

        var restored = new ArrayList<>(route);
        Collections.rotate(restored, 7);
        var replayed = feed(new SparseSurveyCache(8), restored, 99);
        assertEquals(decision, replayed);
    }
}
