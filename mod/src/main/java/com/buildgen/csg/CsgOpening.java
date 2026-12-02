package com.buildgen.csg;

/**
 * One subtractive opening through an already built room solid.
 *
 * <p>An opening is a hole, not a block: it is removed from the solid and added
 * to the air volume, so the block writer never has to fill a wall first and
 * erase it afterwards. {@link #door} and {@link #window} keep their vertical
 * extent strictly between the floor row and the ceiling row; a hole may never
 * consume the slab rows.</p>
 */
public record CsgOpening(Kind kind, CsgBox volume) {
    public enum Kind {
        DOOR,
        PASSAGE,
        WINDOW,
        STAIRWELL,
        VOID
    }

    public CsgOpening {
        if (kind == null) {
            throw new IllegalArgumentException("kind must not be null");
        }
        if (volume == null) {
            throw new IllegalArgumentException("volume must not be null");
        }
    }

    /** A one-cell-wide, two-row door hole standing on the floor row. */
    public static CsgOpening door(int x, int z, int floorY) {
        return new CsgOpening(Kind.DOOR,
                new CsgBox(x, x + 1, floorY + 1, floorY + 3, z, z + 1));
    }

    /**
     * An open passage between two rooms: the same two-row hole as a door, but a
     * separate kind so the comparison can tell a real door leaf from a cased
     * opening.
     */
    public static CsgOpening passage(int x, int z, int floorY) {
        return new CsgOpening(Kind.PASSAGE,
                new CsgBox(x, x + 1, floorY + 1, floorY + 3, z, z + 1));
    }

    /** A one-cell-wide, two-row window hole with one clear row below its sill. */
    public static CsgOpening window(int x, int z, int floorY) {
        return new CsgOpening(Kind.WINDOW,
                new CsgBox(x, x + 1, floorY + 2, floorY + 4, z, z + 1));
    }

    public static CsgOpening stairwell(CsgBox volume) {
        return new CsgOpening(Kind.STAIRWELL, volume);
    }

    public static CsgOpening voidOpening(CsgBox volume) {
        return new CsgOpening(Kind.VOID, volume);
    }
}