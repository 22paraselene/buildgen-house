package com.buildgen.plan;

/**
 * Purpose label for a room. Dimensions and style requirements belong to
 * {@link RoomSpec} and the style layer, not to this enum.
 */
public enum RoomType {
    ENTRY_HALL,
    LIVING,
    KITCHEN,
    BATHROOM,
    BEDROOM,
    DINING,
    STUDY,
    STORAGE,
    /** Upper-floor public circulation space; not an entrance hall and not a room. */
    CORRIDOR,
    PORCH,
    BALCONY
}