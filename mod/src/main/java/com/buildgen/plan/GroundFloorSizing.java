package com.buildgen.plan;

import java.util.Objects;

/**
 * Room size table for the ground floor.
 *
 * <p>Every returned value is a fixed integer cell count from the current user
 * table: {@link #target} is the exact net size a room is built at, {@link #spec}
 * is the committer's lower bound, and {@link #areaMax} is the table's target
 * area. For the sized rooms the lower bound equals the target, so the committer
 * admits no trimming and the generated rooms stay at the table size; that is a
 * property of these numbers, not a separate rule. The sizes are current tuning
 * and can change.</p>

 *
 * <p>The stair room is the one exception: it is sized by the stair reservation
 * (straight 9 x 2, spiral 3 x 3), so its specification keeps the 3 x 2 minimum
 * while the target stays the 9 x 2 straight run. An entry hall is no longer a
 * ground-floor room type: the entrance opens directly into the living room.</p>
 */
public final class GroundFloorSizing {
    private GroundFloorSizing() {
    }

    public static RoomDimensions target(RoomType type, HouseSize size) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(size, "size");
        return switch (type) {
            case ENTRY_HALL -> throw new IllegalArgumentException(
                    "B1 does not size " + type + ": the entrance opens into the living room");
            case LIVING -> pick(size, 10, 10, 14, 12);
            case KITCHEN -> new RoomDimensions(8, 6);
            case BATHROOM -> new RoomDimensions(5, 4);
            case BEDROOM -> pick(size, 6, 6, 7, 8);
            case DINING -> pick(size, 5, 6, 6, 6);
            case STUDY -> new RoomDimensions(5, 5);
            case STORAGE -> new RoomDimensions(3, 3);
            case CORRIDOR -> throw new IllegalArgumentException(
                    "B1 does not size " + type + ": a corridor is merged into the living room");
            case PORCH, BALCONY -> throw new IllegalArgumentException(
                    "B1 does not size " + type);
        };
    }

    public static RoomSpec spec(RoomType type, HouseSize size) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(size, "size");
        RoomDimensions target = target(type, size);
        return new RoomSpec(type, target.width(), target.height());
    }

    /** Lower area bound in block cells: the specification area. */
    public static int areaMin(RoomType type, HouseSize size) {
        RoomSpec spec = spec(type, size);
        return spec.minWidth() * spec.minHeight();
    }

    /** Upper area bound in block cells: at least the table's target area. */
    public static int areaMax(RoomType type, HouseSize size) {
        RoomDimensions target = target(type, size);
        return target.width() * target.height();
    }

    /** Smallest allowed side in block cells. */
    public static int minSide(RoomType type, HouseSize size) {
        RoomSpec spec = spec(type, size);
        return Math.min(spec.minWidth(), spec.minHeight());
    }

    private static RoomDimensions pick(
            HouseSize size, int smallWidth, int smallHeight, int mediumWidth, int mediumHeight) {
        return size == HouseSize.SMALL
                ? new RoomDimensions(smallWidth, smallHeight)
                : new RoomDimensions(mediumWidth, mediumHeight);
    }
}