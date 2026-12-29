package com.buildgen.worldgen;

import com.buildgen.worldgen.TerrainSurvey.Sample;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.function.Predicate;
import net.minecraft.world.level.ChunkPos;

/** 每个主世界独立的诊断缓存。只存固定格上的快照引用，不持有区块或请求加载。 */
final class SparseSurveyCache {
    static final int STRIDE = 2;
    static final int POINTS = 5;
    static final int SPAN = (POINTS - 1) * STRIDE + 1;
    private final int limit;
    private final LinkedHashMap<Long, VillageSurveyRegion> regions = new LinkedHashMap<>(16, 0.75f, true);
    private long completed, selected, evictedIncomplete;

    record Comparison(int minX, int minZ, Optional<VillageSurveyRegion.Site> site) {}
    record Stats(int retained, long completed, long selected, long evictedIncomplete) {}

    SparseSurveyCache(int limit) {
        if (limit <= 0) throw new IllegalArgumentException("Empty cache");
        this.limit = limit;
    }

    static boolean samples(int x, int z) {
        return Math.floorMod(x, SPAN) % STRIDE == 0 && Math.floorMod(z, SPAN) % STRIDE == 0;
    }

    // 只由服务端 ChunkEvent.Load 汇入。完成的窗口留在同一有界表中，重复加载不重复计数。
    Optional<Comparison> offer(Sample sample, long seed, Predicate<Sample> eligible) {
        int x = sample.x() >> 4, z = sample.z() >> 4;
        if (!samples(x, z)) return Optional.empty();
        int minX = x - Math.floorMod(x, SPAN), minZ = z - Math.floorMod(z, SPAN);
        long key = ChunkPos.asLong(minX, minZ);
        var region = regions.get(key);
        if (region == null) {
            if (regions.size() == limit) {
                var removed = regions.pollFirstEntry();
                if (removed.getValue().missing() != 0) evictedIncomplete++;
            }
            region = new VillageSurveyRegion(minX, minZ, POINTS, POINTS, STRIDE);
            regions.put(key, region);
        }
        int before = region.missing();
        region.accept(sample);
        if (before != 1 || region.missing() != 0) return Optional.empty();
        var site = region.select(seed, 1, 1, eligible);
        completed++;
        if (site.isPresent()) selected++;
        return Optional.of(new Comparison(minX, minZ, site));
    }

    Stats stats() {
        return new Stats(regions.size(), completed, selected, evictedIncomplete);
    }
}
