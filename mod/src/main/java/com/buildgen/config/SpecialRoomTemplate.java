package com.buildgen.config;

import com.buildgen.style.MaterialSlot;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Fixed special-room template. The building config only selects chance/count;
 * this record owns the fixed plan size, the fixed ground-floor storey, the
 * join semantics and the wall overlay.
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
        MaterialSlot defaultWallSlot,
        List<WallSection> sections) {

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

    /**
     * One wall overlay row grid. Row 0 starts at the floor row; a row past the
     * available wall height is ignored at render time. Each row has one cell per
     * run cell of {@link #side()}; an empty optional means NONE (keep the
     * template default wall) and a present slot replaces it.
     */
    public record WallSection(PlaneSide side, List<List<Optional<MaterialSlot>>> rows) {
        public WallSection {
            Objects.requireNonNull(side, "side");
            if (rows == null || rows.isEmpty()) {
                throw new ConfigException("special room wall section needs a grid");
            }
            List<List<Optional<MaterialSlot>>> copy = new java.util.ArrayList<>(rows.size());
            for (List<Optional<MaterialSlot>> row : rows) {
                if (row == null || row.isEmpty()) {
                    throw new ConfigException("special room wall section row must not be empty");
                }
                copy.add(List.copyOf(row));
            }
            rows = List.copyOf(copy);
        }

        /** The slot at {@code row}/{@code column}, or empty for the NONE token. */
        public Optional<MaterialSlot> slotAt(int row, int column) {
            if (row < 0 || row >= rows.size()) {
                return Optional.empty();
            }
            List<Optional<MaterialSlot>> cells = rows.get(row);
            if (column < 0 || column >= cells.size()) {
                return Optional.empty();
            }
            return cells.get(column);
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
        Objects.requireNonNull(defaultWallSlot, "defaultSlot");
        List<WallSection> copy = sections == null ? List.of() : List.copyOf(sections);
        for (WallSection section : copy) {
            int expected = section.side().runLength(width, depth);
            for (List<Optional<MaterialSlot>> row : section.rows()) {
                if (row.size() != expected) {
                    throw new ConfigException("special room wall section " + section.side()
                            + " row must have " + expected + " cells: " + row.size());
                }
            }
        }
        // An empty sections list is allowed: the entire join contact segment is
        // open and every other edge keeps the template default wall.
        storeys = List.copyOf(storeys);
        sections = copy;
    }

    /** True when this template's fixed size matches {@code width} x {@code depth}. */
    public boolean isSize(int expectedWidth, int expectedDepth) {
        return (width == expectedWidth && depth == expectedDepth)
                || (width == expectedDepth && depth == expectedWidth);
    }
}