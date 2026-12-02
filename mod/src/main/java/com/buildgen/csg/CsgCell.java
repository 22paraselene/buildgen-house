package com.buildgen.csg;

/**
 * One block position in the CSG prototype's building-local frame.
 *
 * <p>Iteration order is y, then z, then x so a volume is read layer by layer.
 * The vertical coordinate is absolute within the plan frame; the block-intent
 * writer converts it to a floor-relative {@code LocalPos}.</p>
 */
public record CsgCell(int x, int y, int z) implements Comparable<CsgCell> {
    @Override
    public int compareTo(CsgCell other) {
        int byY = Integer.compare(y, other.y);
        if (byY != 0) {
            return byY;
        }
        int byZ = Integer.compare(z, other.z);
        if (byZ != 0) {
            return byZ;
        }
        return Integer.compare(x, other.x);
    }
}