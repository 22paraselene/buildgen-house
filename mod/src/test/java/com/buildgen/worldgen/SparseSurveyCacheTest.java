package com.buildgen.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.worldgen.TerrainSurvey.Sample;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.function.Predicate;
import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;

class SparseSurveyCacheTest {
    private static Sample sample(int x, int z, int y, boolean water) {
        return new Sample(x * 16 + 8, z * 16 + 8, y + (water ? 1 : 0), y,
                Optional.empty(), TerrainSurvey.Source.AFTER_CARVERS, true);
    }

    private static SparseSurveyCache.Comparison replay(SparseSurveyCache cache, List<Sample> samples, long seed) {
        var results = samples.stream().flatMap(s -> cache.offer(s, seed, ignored -> true).stream()).toList();
        assertEquals(1, results.size());
        return results.getFirst();
    }

    @Test
    void fixedSamplesHandleNegativeCoordinatesSlopeDuplicatesAndGaps() {
        var samples = new ArrayList<Sample>();
        for (int z = -9; z < 0; z++) for (int x = -9; x < 0; x++) {
            if (SparseSurveyCache.samples(x, z)) samples.add(sample(x, z, x * 16, false));
        }
        assertEquals(25, samples.size());
        var reference = replay(new SparseSurveyCache(1), samples, 101);
        assertEquals(-9, reference.minX());
        assertEquals(-9, reference.minZ());
        assertEquals(9, reference.site().orElseThrow().reachable());
        Collections.shuffle(samples, new Random(7));
        var cache = new SparseSurveyCache(1);
        for (var s : samples.subList(0, 24)) {
            assertTrue(cache.offer(s, 101, p -> fail("Premature selection")).isEmpty());
            assertTrue(cache.offer(s, 101, p -> fail("Duplicate")).isEmpty());
        }
        assertEquals(reference, cache.offer(samples.getLast(), 101, p -> true).orElseThrow());
        for (var s : samples) assertTrue(cache.offer(s, 101, p -> fail("Repeated selection")).isEmpty());
        assertEquals(1, cache.stats().completed());
    }

    @Test
    void evictionCannotCreateAPartialDecisionOrLeakIntoAnotherWorld() {
        var a = new SparseSurveyCache(2);
        var b = new SparseSurveyCache(2);
        var samples = new ArrayList<Sample>();
        for (int x = 0; x <= 8; x += 2) for (int z = 0; z <= 8; z += 2) samples.add(sample(x,z,70,false));
        var last = samples.removeLast();
        samples.forEach(s -> a.offer(s, 1, p -> true));
        b.offer(last, 1, p -> true);
        assertEquals(0, b.stats().completed());
        a.offer(sample(9,0,70,false), 1, p -> true);
        a.offer(sample(18,0,70,false), 1, p -> true);
        assertEquals(1, a.stats().evictedIncomplete());
        assertTrue(a.offer(last, 1, p -> true).isEmpty());
        assertEquals(2, a.stats().retained());
        assertEquals(replay(b, samples, 1), replay(a, samples, 1));
    }

    @Test
    void unsampledRiverRequiresDenseVerification() {
        var sparse = new SparseSurveyCache(1);
        var dense = new VillageSurveyRegion(0, 0, 9, 9);
        var all = new ArrayList<Sample>();
        for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) {
            var s = sample(x, z, 70, (x & 1) != 0);
            dense.accept(s);
            all.add(s);
        }
        var coarse = replay(sparse, all, 42).site().orElseThrow();
        assertEquals(9, coarse.reachable());
        var verified = dense.select(42, 2, 1, coarse.center()::equals).orElseThrow();
        assertEquals(5, verified.reachable());
    }

    @Test
    void compareSparseAndDenseOnCarvedRegionsAndReplaySerializedSnapshots() {
        var fixture = new CarvedTerrainFixture(42);
        var ops = OverworldFixture.VANILLA.createSerializationContext(NbtOps.INSTANCE);
        for (int origin : new int[]{-9, 0, 27, 81}) {
            var all = new ArrayList<Sample>();
            var restored = new ArrayList<Sample>();
            var dense = new VillageSurveyRegion(origin, origin, 9, 9);
            var local = new VillageSurveyRegion(origin + 2, origin + 2, 5, 5);
            for (int z = origin; z < origin + 9; z++) for (int x = origin; x < origin + 9; x++) {
                var s = TerrainSurvey.captureAfterCarvers(fixture.generate(x, z));
                dense.accept(s);
                if (Math.abs(x - origin - 4) <= 2 && Math.abs(z - origin - 4) <= 2) local.accept(s);
                all.add(s);
                if (SparseSurveyCache.samples(x, z)) {
                    var tag = TerrainSurvey.SNAPSHOT_CODEC.encodeStart(ops, s).getOrThrow();
                    restored.add(TerrainSurvey.SNAPSHOT_CODEC.parse(ops, tag).getOrThrow());
                }
            }
            var sparse = replay(new SparseSurveyCache(1), all, 42);
            Collections.reverse(restored);
            assertEquals(sparse, replay(new SparseSurveyCache(1), restored, 42));
            Predicate<Sample> sameCenters = s -> SparseSurveyCache.samples(s.x() >> 4, s.z() >> 4);
            var best = dense.select(42, 2, 1, sameCenters);
            var unrestricted = dense.select(42, 2, 1, s -> true);
            var verified = sparse.site().flatMap(c -> dense.select(42, 2, 1, c.center()::equals));
            var localVerified = local.select(42, 1, 1, s -> true)
                    .flatMap(c -> dense.select(42, 2, 1, c.center()::equals));
            assertEquals(best.isPresent(), sparse.site().isPresent());
            assertEquals(best.isPresent(), verified.isPresent());
            assertTrue(reach(verified) <= reach(best) && reach(best) <= reach(unrestricted));
            assertTrue(reach(localVerified) <= reach(unrestricted));
            System.out.printf("WIDE origin=%d sparse=%d/9 localVerified=%d/25 verified=%d/25 sameCenters=%d/25 allCenters=%d/25%n",
                    origin, reach(sparse.site()), reach(localVerified), reach(verified), reach(best), reach(unrestricted));
        }
    }

    private static int reach(Optional<VillageSurveyRegion.Site> site) {
        return site.map(VillageSurveyRegion.Site::reachable).orElse(0);
    }
}
