package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.Objects;

/**
 * One tread of a stair flight: its block footprint, the block y it occupies,
 * the logical ascent facing, the geometric shape category and the half-block
 * surface the block stage will use. The footprint is one block wide and at
 * most two blocks deep (straight treads are 1x2, spiral treads are 1x1).
 *
 * <p>The half surface is a flight-level rule, not a tread-level one: straight
 * flights always use bottom stairs, while spiral flights alternate bottom and
 * top slabs so consecutive treads rise half a block.</p>
 */
public record StairTread(
        RectInt footprint, int blockY, Orientation facing, StairShape shape, TreadHalf half) {
    public StairTread {
        Objects.requireNonNull(footprint, "footprint");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(shape, "shape");
        Objects.requireNonNull(half, "half");
        if (footprint.area() > 2) {
            throw new IllegalArgumentException("tread footprint must be 1x1 or 1x2: " + footprint);
        }
    }

    /** Tread cells as a cell set; used for opening and headroom checks. */
    public CellSet cells() {
        return CellSet.of(footprint);
    }
}