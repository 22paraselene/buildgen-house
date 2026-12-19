package com.buildgen.style;

import com.buildgen.seed.SeedResolver;
import java.util.List;

/**
 * Single deterministic draw helper for every material choice: the house
 * preferred block, a component- or cell-scoped material slot, and weighted
 * RANDOM choices all reduce to an independent seeded pool pick.
 */
public final class MaterialSampler {
    private MaterialSampler() {
    }

    /** Picks one entry from a non-empty pool, or returns null for an empty pool. */
    public static <T> T pick(long seed, List<T> pool, String stream) {
        if (pool == null || pool.isEmpty()) {
            return null;
        }
        if (pool.size() == 1) {
            return pool.get(0);
        }
        long roll = Math.floorMod(SeedResolver.derive(seed, stream), (long) pool.size());
        return pool.get((int) roll);
    }

    /** Picks an index in {@code [0, totalWeight)} from the same seed stream form. */
    public static int weightedIndex(long seed, int totalWeight, String stream) {
        if (totalWeight <= 0) {
            throw new IllegalArgumentException("totalWeight must be positive");
        }
        return (int) Math.floorMod(SeedResolver.derive(seed, stream), (long) totalWeight);
    }
}
