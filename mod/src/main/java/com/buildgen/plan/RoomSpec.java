package com.buildgen.plan;

import java.util.Objects;

/**
 * Initial clear dimensions supplied by the caller or a future style profile.
 * Width is measured along {@code x}, height along {@code z}; walls are not
 * part of these dimensions; commit acceptance does not enforce the initial size.
 */
public record RoomSpec(RoomType type, int minWidth, int minHeight, boolean publicSpace) {
    public RoomSpec(RoomType type, int minWidth, int minHeight) {
        this(type, minWidth, minHeight, type.publicSpace());
    }

    public RoomSpec {
        Objects.requireNonNull(type, "type");
        if (minWidth < 1) {
            throw new IllegalArgumentException("minWidth must be >= 1: " + minWidth);
        }
        if (minHeight < 1) {
            throw new IllegalArgumentException("minHeight must be >= 1: " + minHeight);
        }
    }
}
