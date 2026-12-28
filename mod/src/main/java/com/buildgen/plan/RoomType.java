package com.buildgen.plan;

/**
 * Purpose label for a room. Dimensions and style requirements belong to
 * {@link RoomSpec} and the style layer, not to this enum.
 */
public enum RoomType {
    ENTRY_HALL(false, false),
    LIVING(true, true),
    KITCHEN(false, false),
    BATHROOM(false, false),
    BEDROOM(false, false),
    DINING(false, false),
    STUDY(false, false),
    STORAGE(false, false),
    /** Upper-floor public circulation space; not an entrance hall and not a room. */
    CORRIDOR(true, true),
    STAIR_ROOM(true, true),
    SPIRAL_STAIR_ROOM(true, true),
    PORCH(false, false),
    BALCONY(false, false),
    /**
     * Open annex outside the main room graph. An optional work door does not
     * make this a circulation node or give it an upper-storey copy.
     */
    SHACK(false, false);

    private final boolean copyToUpper;
    private final boolean publicSpace;

    RoomType(boolean copyToUpper, boolean publicSpace) {
        this.copyToUpper = copyToUpper;
        this.publicSpace = publicSpace;
    }

    /** True when this type is copied from 1F as a room on an existing 2F. */
    public boolean copyToUpper() {
        return copyToUpper;
    }

    /** Public rooms share wall-free edges only with other public rooms. */
    public boolean publicSpace() {
        return publicSpace;
    }

    /** True for annex-only rooms stored in {@code FloorPlan.annexes()}. */
    public boolean isAnnex() {
        return this == SHACK;
    }

    public boolean isProgramRoom() {
        return switch (this) {
            case ENTRY_HALL, CORRIDOR, STAIR_ROOM, SPIRAL_STAIR_ROOM, PORCH, BALCONY, SHACK -> false;
            default -> true;
        };
    }

    /** Corridors and stairs may anchor other rooms, but never move their own corners. */
    public boolean isCirculation() {
        return this == CORRIDOR || this == STAIR_ROOM || this == SPIRAL_STAIR_ROOM;
    }

}
