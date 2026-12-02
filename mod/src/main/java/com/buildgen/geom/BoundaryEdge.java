package com.buildgen.geom;

import java.util.Objects;

/**
 * One unit edge of the cell {@code (x, z)} toward the neighbour in
 * {@code side}; {@link Side} defines the fixed direction convention.
 */
public record BoundaryEdge(int x, int z, Side side) {
    public BoundaryEdge {
        Objects.requireNonNull(side, "side");
    }
}