package com.buildgen.plan;

/** Preferred clear width/height for a room; {@link RoomSpec} still enforces the minimum. */
public record RoomDimensions(int width, int height) {
    public RoomDimensions {
        if (width < 1) {
            throw new IllegalArgumentException("width must be >= 1: " + width);
        }
        if (height < 1) {
            throw new IllegalArgumentException("height must be >= 1: " + height);
        }
    }
}