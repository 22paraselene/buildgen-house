package com.buildgen.config;

import com.buildgen.plan.RoomType;
import java.util.List;
import java.util.Objects;

/**
 * Fixed special-room template. The building config only selects chance/count;
 * this record owns the fixed plan size, the fixed ground-floor storey and the
 * join semantics. Walls are a separate layer-table component, exactly like the
 * chimney; no template carries block data.
 *
 * <p>Template sides are plane-local, not world sides: {@code BOTTOM} is the
 * last row of the plane grid (the row that faces the host when placed), never
 * the Y-axis floor row. The runtime rotation to a world side lives in
 * {@code com.buildgen.plan.SpecialRoomPlan}.</p>
 */
public record SpecialRoomTemplate(
        String id,
        String kind,
        int width,
        int depth,
        List<Integer> storeys,
        boolean optional,
        boolean joinable,
        PlaneSide joinSide,
        boolean mergeIntoHost,
        RoomType roomType,
        RoomStructureRef roomStructure,
        List<com.buildgen.geom.Side> hostSides, String stairProfile) {

    public SpecialRoomTemplate(
            String id, String kind, int width, int depth, List<Integer> storeys,
            boolean optional, boolean joinable, PlaneSide joinSide,
            boolean mergeIntoHost, RoomType roomType) {
        this(id, kind, width, depth, storeys, optional, joinable, joinSide,
                mergeIntoHost, roomType, null, List.of(), null);
    }

    public SpecialRoomTemplate(
            String id,
            String kind,
            int width,
            int depth,
            List<Integer> storeys,
            boolean optional,
            boolean joinable,
            PlaneSide joinSide,
            boolean mergeIntoHost) {
        this(id, kind, width, depth, storeys, optional, joinable, joinSide,
                mergeIntoHost, null, null, List.of(), null);
    }

    /** Plane-local side names: TOP is the first row, BOTTOM the last row. */
    public enum PlaneSide {
        TOP,
        BOTTOM,
        LEFT,
        RIGHT;

        /** Run length of this side for a template of {@code width} x {@code depth}. */
        public int runLength(int width, int depth) {
            return this == TOP || this == BOTTOM ? width : depth;
        }

        public PlaneSide opposite() {
            return switch (this) {
                case TOP -> BOTTOM;
                case BOTTOM -> TOP;
                case LEFT -> RIGHT;
                case RIGHT -> LEFT;
            };
        }
    }

    public SpecialRoomTemplate {
        if (id == null || id.isBlank()) {
            throw new ConfigException("special room template id must not be blank");
        }
        if (kind == null || kind.isBlank()) {
            throw new ConfigException("special room template kind must not be blank");
        }
        if (width < 1 || depth < 1) {
            throw new ConfigException("special room template size must be positive");
        }
        if (storeys == null || !storeys.equals(List.of(1))) {
            throw new ConfigException(
                    "special room template storeys must be [1] (ground floor only): " + storeys);
        }
        if (joinable && joinSide == null) {
            throw new ConfigException("joinable special room needs a join side");
        }
        if (!joinable && joinSide != null) {
            throw new ConfigException("non-joinable special room must not declare a join side");
        }
        storeys = List.copyOf(storeys);
        hostSides = List.copyOf(hostSides);
        if ((!joinable && !hostSides.isEmpty()) || hostSides.stream().distinct().count() != hostSides.size()) {
            throw new ConfigException("hostSides requires a joinable template and distinct sides");
        }
    }

    /** True when this template's fixed size matches {@code width} x {@code depth}. */
    public boolean isSize(int expectedWidth, int expectedDepth) {
        return (width == expectedWidth && depth == expectedDepth)
                || (width == expectedDepth && depth == expectedWidth);
    }
}
