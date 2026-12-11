package com.buildgen.plan;

import java.util.Objects;

/**
 * Room size table facade for the ground floor. Every value is a
 * {@link RoomCatalog} lookup now; the type-specific table lives in the catalog,
 * so adding a room type is one catalog entry instead of another switch arm.
 *
 * <p>Types that are shaped by circulation rather than sized (entry hall,
 * corridor, porch, balcony) have no catalog row and asking for their size is a
 * programming error. The stair room is sized by its reservation, not here.</p>
 */
public final class GroundFloorSizing {
    private GroundFloorSizing() {
    }

    public static RoomDimensions target(RoomType type, HouseSize size) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(size, "size");
        return RoomCatalog.DEFAULT.target(type, size);
    }

    public static RoomSpec spec(RoomType type, HouseSize size) {
        return RoomCatalog.DEFAULT.spec(type, size);
    }

    /** Lower area bound in block cells: the specification area. */
    public static int areaMin(RoomType type, HouseSize size) {
        return RoomCatalog.DEFAULT.areaMin(type, size);
    }

    /** Upper area bound in block cells: at least the table's target area. */
    public static int areaMax(RoomType type, HouseSize size) {
        return RoomCatalog.DEFAULT.areaMax(type, size);
    }

    /** Smallest allowed side in block cells. */
    public static int minSide(RoomType type, HouseSize size) {
        return RoomCatalog.DEFAULT.minSide(type, size);
    }
}