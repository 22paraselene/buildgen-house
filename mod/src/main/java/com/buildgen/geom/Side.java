package com.buildgen.geom;

/**
 * Four-neighbour side with the fixed direction convention used by every
 * boundary and shared-edge list:
 * {@code NORTH = z - 1}, {@code EAST = x + 1}, {@code SOUTH = z + 1},
 * {@code WEST = x - 1}.
 */
public enum Side {
    NORTH(0, -1),
    EAST(1, 0),
    SOUTH(0, 1),
    WEST(-1, 0);

    private final int dx;
    private final int dz;

    Side(int dx, int dz) {
        this.dx = dx;
        this.dz = dz;
    }

    public int dx() {
        return dx;
    }

    public int dz() {
        return dz;
    }

    public Side opposite() {
        return switch (this) {
            case NORTH -> SOUTH;
            case EAST -> WEST;
            case SOUTH -> NORTH;
            case WEST -> EAST;
        };
    }
}