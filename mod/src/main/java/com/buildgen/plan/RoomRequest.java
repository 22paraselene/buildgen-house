package com.buildgen.plan;

import java.util.Objects;

/**
 * One room request. {@code targetWidth}/{@code targetHeight} are the preferred
 * size for this attempt; {@code spec} carries the hard minimum used by A2.
 */
public record RoomRequest(
        RoomType type,
        RoomSpec spec,
        int targetWidth,
        int targetHeight,
        boolean required) {

    public RoomRequest {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(spec, "spec");
        if (spec.type() != type) {
            throw new IllegalArgumentException(
                    "spec type " + spec.type() + " does not match request type " + type);
        }
        if (targetWidth < spec.minWidth()) {
            throw new IllegalArgumentException(
                    "targetWidth " + targetWidth + " is below min " + spec.minWidth());
        }
        if (targetHeight < spec.minHeight()) {
            throw new IllegalArgumentException(
                    "targetHeight " + targetHeight + " is below min " + spec.minHeight());
        }
    }
}