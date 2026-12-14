package com.buildgen.plan;

import java.util.Objects;

/**
 * One room request. {@code targetWidth}/{@code targetHeight} are the preferred
 * size for this attempt; {@code spec} carries the hard minimum used by A2.
 * {@code configRoomId} and {@code copyIndex} are the stable identity of the
 * building-config room entry that produced this request, so component rules
 * never have to be merged back by room type.
 */
public record RoomRequest(
        RoomType type,
        RoomSpec spec,
        int targetWidth,
        int targetHeight,
        boolean required,
        String configRoomId,
        int copyIndex) {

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
        if (configRoomId == null || configRoomId.isBlank()) {
            throw new IllegalArgumentException("configRoomId must not be blank");
        }
        if (copyIndex < 0) {
            throw new IllegalArgumentException("copyIndex must be >= 0");
        }
    }

    public RoomRequest(RoomType type, RoomSpec spec, int targetWidth, int targetHeight,
            boolean required) {
        this(type, spec, targetWidth, targetHeight, required,
                type.name().toLowerCase(java.util.Locale.ROOT), 0);
    }
}
