package com.buildgen.plan;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * One room type's data: the build size per house size bucket and the building
 * functions it may appear in. A new room type is a catalog entry; the sizing
 * and program layers never special-case a type, so adding a room does not mean
 * editing a switch. Geometry rules that still need a type constant stay in the
 * planners.
 *
 * <p>{@code targets} is the exact net size the committer builds at, and the
 * spec's lower bound equals the target until a definition says otherwise, so a
 * generated room stays at the table size. These numbers are tuning, not rules.</p>
 */
public record RoomDefinition(
        RoomType type,
        Map<HouseSize, RoomDimensions> targets,
        Set<String> functions) {

    public RoomDefinition {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(functions, "functions");
        if (targets.isEmpty()) {
            throw new IllegalArgumentException("room " + type + " needs at least one target size");
        }
        targets = Map.copyOf(targets);
        functions = Set.copyOf(functions);
    }

    public RoomDefinition(RoomType type, Map<HouseSize, RoomDimensions> targets) {
        this(type, targets, Set.of());
    }

    public RoomDimensions target(HouseSize size) {
        Objects.requireNonNull(size, "size");
        RoomDimensions target = targets.get(size);
        if (target == null) {
            throw new IllegalArgumentException("room " + type + " has no target for " + size);
        }
        return target;
    }

    /** The committer's lower bound; equal to the target for the current table. */
    public RoomSpec spec(HouseSize size) {
        RoomDimensions target = target(size);
        return new RoomSpec(type, target.width(), target.height());
    }

    public int areaMin(HouseSize size) {
        RoomSpec spec = spec(size);
        return spec.minWidth() * spec.minHeight();
    }

    public int areaMax(HouseSize size) {
        RoomDimensions target = target(size);
        return target.width() * target.height();
    }

    public int minSide(HouseSize size) {
        RoomSpec spec = spec(size);
        return Math.min(spec.minWidth(), spec.minHeight());
    }
}