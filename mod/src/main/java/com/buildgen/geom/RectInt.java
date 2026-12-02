package com.buildgen.geom;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable axis-aligned rectangle on the integer block grid, half-open in
 * both axes: {@code x in [x0, x1)}, {@code z in [z0, z1)}.
 *
 * <p>Half-open bounds make edge-adjacent rectangles disjoint, so a subtract
 * result can be checked by area without special-casing shared borders.</p>
 */
public record RectInt(int x0, int x1, int z0, int z1) {
    private static final Comparator<RectInt> RECT_ORDER =
            Comparator.comparingInt(RectInt::z0).thenComparingInt(RectInt::x0);

    public RectInt {
        if (x0 >= x1) {
            throw new IllegalArgumentException("x0 must be < x1: " + x0 + " >= " + x1);
        }
        if (z0 >= z1) {
            throw new IllegalArgumentException("z0 must be < z1: " + z0 + " >= " + z1);
        }
    }

    public int width() {
        return x1 - x0;
    }

    public int height() {
        return z1 - z0;
    }

    public int area() {
        return Math.multiplyExact(width(), height());
    }

    public boolean contains(int x, int z) {
        return x >= x0 && x < x1 && z >= z0 && z < z1;
    }

    public boolean intersects(RectInt other) {
        Objects.requireNonNull(other, "other");
        return x0 < other.x1 && other.x0 < x1 && z0 < other.z1 && other.z0 < z1;
    }

    public Optional<RectInt> intersection(RectInt other) {
        Objects.requireNonNull(other, "other");
        int ix0 = Math.max(x0, other.x0);
        int ix1 = Math.min(x1, other.x1);
        int iz0 = Math.max(z0, other.z0);
        int iz1 = Math.min(z1, other.z1);
        if (ix0 >= ix1 || iz0 >= iz1) {
            return Optional.empty();
        }
        return Optional.of(new RectInt(ix0, ix1, iz0, iz1));
    }

    /**
     * Grows this rectangle by {@code amount} blocks on every side. A negative
     * amount shrinks it; a result with non-positive width or height is
     * rejected by the canonical constructor.
     */
    public RectInt expand(int amount) {
        return new RectInt(x0 - amount, x1 + amount, z0 - amount, z1 + amount);
    }

    public RectInt translate(int dx, int dz) {
        return new RectInt(x0 + dx, x1 + dx, z0 + dz, z1 + dz);
    }

    /**
     * Returns {@code this \ other} as at most four disjoint rectangles, sorted
     * by {@code z0} then {@code x0}. No returned rectangle has zero area.
     */
    public List<RectInt> subtract(RectInt other) {
        Objects.requireNonNull(other, "other");
        Optional<RectInt> overlap = intersection(other);
        if (overlap.isEmpty()) {
            return List.of(this);
        }
        RectInt cut = overlap.get();
        List<RectInt> parts = new ArrayList<>(4);
        if (z0 < cut.z0()) {
            parts.add(new RectInt(x0, x1, z0, cut.z0()));
        }
        if (cut.z1() < z1) {
            parts.add(new RectInt(x0, x1, cut.z1(), z1));
        }
        if (x0 < cut.x0()) {
            parts.add(new RectInt(x0, cut.x0(), cut.z0(), cut.z1()));
        }
        if (cut.x1() < x1) {
            parts.add(new RectInt(cut.x1(), x1, cut.z0(), cut.z1()));
        }
        parts.sort(RECT_ORDER);
        return List.copyOf(parts);
    }
}