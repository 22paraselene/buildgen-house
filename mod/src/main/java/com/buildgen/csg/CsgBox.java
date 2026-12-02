package com.buildgen.csg;

/**
 * Immutable axis-aligned box on the integer block grid, half-open in all three
 * axes: {@code x in [x0, x1)}, {@code y in [y0, y1)}, {@code z in [z0, z1)}.
 *
 * <p>Half-open bounds keep edge-adjacent boxes disjoint, which is what makes
 * "one wall column between two rooms" countable without special cases: two
 * rooms dilated by one cell overlap on exactly the shared column.</p>
 */
public record CsgBox(int x0, int x1, int y0, int y1, int z0, int z1) {
    public CsgBox {
        if (x0 >= x1) {
            throw new IllegalArgumentException("x0 must be < x1: " + x0 + " >= " + x1);
        }
        if (y0 >= y1) {
            throw new IllegalArgumentException("y0 must be < y1: " + y0 + " >= " + y1);
        }
        if (z0 >= z1) {
            throw new IllegalArgumentException("z0 must be < z1: " + z0 + " >= " + z1);
        }
    }

    public int volume() {
        return Math.multiplyExact(Math.multiplyExact(x1 - x0, y1 - y0), z1 - z0);
    }

    public boolean contains(int x, int y, int z) {
        return x >= x0 && x < x1 && y >= y0 && y < y1 && z >= z0 && z < z1;
    }

    public boolean intersects(CsgBox other) {
        return x0 < other.x1 && other.x0 < x1
                && y0 < other.y1 && other.y0 < y1
                && z0 < other.z1 && other.z0 < z1;
    }

    public CsgBox translate(int dx, int dy, int dz) {
        return new CsgBox(x0 + dx, x1 + dx, y0 + dy, y1 + dy, z0 + dz, z1 + dz);
    }

    /** Grows the box by {@code amount} on every side; negative values shrink it. */
    public CsgBox expand(int amount) {
        return new CsgBox(x0 - amount, x1 + amount, y0 - amount, y1 + amount,
                z0 - amount, z1 + amount);
    }

    public CsgVolume toVolume() {
        return CsgVolume.of(this);
    }
}