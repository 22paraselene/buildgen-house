package com.buildgen.plan;

import java.util.List;
import java.util.Objects;

/**
 * SplitMix64-based deterministic random source. Same seed always produces the
 * same sequence across JVMs. This is intentionally not a general-purpose RNG.
 */
public final class StableRandom {
    private static final long GAMMA = 0x9E3779B97F4A7C15L;
    private static final long MIX1 = 0xBF58476D1CE4E5B9L;
    private static final long MIX2 = 0x94D049BB133111EBL;

    private long state;

    public StableRandom(long seed) {
        this.state = seed;
    }

    public long nextLong() {
        state += GAMMA;
        long z = state;
        z = (z ^ (z >>> 30)) * MIX1;
        z = (z ^ (z >>> 27)) * MIX2;
        return z ^ (z >>> 31);
    }

    public int nextInt(int bound) {
        if (bound <= 0) {
            throw new IllegalArgumentException("bound must be > 0: " + bound);
        }
        return (int) Long.remainderUnsigned(nextLong(), bound);
    }

    public double nextDouble() {
        return (nextLong() >>> 11) * 0x1.0p-53;
    }

    public <T> void shuffle(List<T> list) {
        Objects.requireNonNull(list, "list");
        for (int i = list.size(); i > 1; i--) {
            int j = nextInt(i);
            T tmp = list.get(i - 1);
            list.set(i - 1, list.get(j));
            list.set(j, tmp);
        }
    }

    public <T> T pick(List<T> list) {
        Objects.requireNonNull(list, "list");
        if (list.isEmpty()) {
            throw new IllegalArgumentException("list must not be empty");
        }
        return list.get(nextInt(list.size()));
    }
}