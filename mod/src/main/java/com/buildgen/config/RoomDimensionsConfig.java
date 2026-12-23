package com.buildgen.config;

import com.buildgen.plan.HouseSize;
import com.buildgen.plan.RoomDimensions;
import com.buildgen.plan.RoomSpec;
import com.buildgen.plan.RoomType;
import java.util.Map;
import java.util.Objects;

/**
 * Per-building room size table. Dimensions are net clear width along x and
 * depth along z per house size; the optional minimums default to the target,
 * so a generated room stays at the configured size unless a rule widens it.
 */
public record RoomDimensionsConfig(
        Map<HouseSize, RoomDimensions> dimensions,
        Integer minWidth,
        Integer minDepth) {

    public RoomDimensionsConfig {
        Objects.requireNonNull(dimensions, "dimensions");
        if (dimensions.isEmpty()) {
            throw new ConfigException("room dimensions need at least one house size");
        }
        dimensions = Map.copyOf(dimensions);
        for (RoomDimensions value : dimensions.values()) {
            Objects.requireNonNull(value, "room dimensions value");
        }
        if (minWidth != null && minWidth < 1) {
            throw new ConfigException("room minWidth must be >= 1: " + minWidth);
        }
        if (minDepth != null && minDepth < 1) {
            throw new ConfigException("room minDepth must be >= 1: " + minDepth);
        }
    }

    public RoomDimensions target(RoomType type, HouseSize size) {
        RoomDimensions target = dimensions.get(size);
        if (target == null) {
            throw new ConfigException("room " + type + " has no dimensions for " + size);
        }
        return target;
    }

    public RoomSpec spec(RoomType type, HouseSize size) {
        return spec(type, size, null);
    }

    public RoomSpec spec(RoomType type, HouseSize size, Boolean publicSpace) {
        RoomDimensions target = target(type, size);
        return new RoomSpec(type,
                minWidth == null ? target.width() : minWidth,
                minDepth == null ? target.height() : minDepth,
                publicSpace == null ? type.publicSpace() : publicSpace);
    }
}
