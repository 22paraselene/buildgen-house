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
     * Detached open annex authored as a rectangular room plan outside the
     * house's clear-room set (currently the blacksmith shack). It never
     * receives a room door, copy-to-upper or ordinary ceiling volume.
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
}
