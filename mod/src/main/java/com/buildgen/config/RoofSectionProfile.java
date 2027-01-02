package com.buildgen.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Authored cross-section of a symmetric double-pitch roof. Heights are relative
 * to the eave surface B, ordered from the left eave across the ridge to the
 * right eave. The compiler records the solid interval below every surface so
 * folded rises can be backed without guessing a single pitch.
 */
public record RoofSectionProfile(
        String id,
        List<Integer> heights,
        List<Integer> fixedRises,
        List<Integer> repeatRises,
        Integer flatTop) {

    public RoofSectionProfile(String id, List<Integer> heights) {
        this(id, heights, List.of(), List.of(), null);
    }

    public RoofSectionProfile(String id, List<Integer> heights,
            List<Integer> fixedRises, List<Integer> repeatRises) {
        this(id, heights, fixedRises, repeatRises, null);
    }

    public RoofSectionProfile {
        if (id == null || id.isBlank()) {
            throw new ConfigException("roof section profile id must not be blank");
        }
        heights = List.copyOf(heights == null ? List.of() : heights);
        fixedRises = List.copyOf(fixedRises == null ? List.of() : fixedRises);
        repeatRises = List.copyOf(repeatRises == null ? List.of() : repeatRises);
        if (flatTop != null && flatTop < 0) {
            throw new ConfigException("roof section '" + id + "' flatTop must be a non-negative integer");
        }
        if (!heights.isEmpty()) {
            if (!fixedRises.isEmpty() || !repeatRises.isEmpty()) {
                throw new ConfigException("roof section '" + id + "' uses either heights or rise fragments");
            }
            validate(heights, id);
        } else {
            if (fixedRises.isEmpty() && repeatRises.isEmpty()) {
                throw new ConfigException("roof section '" + id + "' needs heights or rise fragments");
            }
            validateRises(id, fixedRises, "fixedRises");
            validateRises(id, repeatRises, "repeatRises");
            if (!repeatRises.isEmpty() && repeatRises.getLast() != 1) {
                throw new ConfigException("roof section '" + id
                        + "' repeatRises must end with rise 1 into the ridge");
            }
            if (!fixedRises.isEmpty() && !fixedRises.getLast().equals(1)) {
                // Fixed-only sections still have to close at the ridge; when a
                // repeat follows, its last rise is the closing rise instead.
                if (repeatRises.isEmpty() && fixedRises.getLast() != 1) {
                    throw new ConfigException("roof section '" + id
                            + "' fixedRises must end with rise 1 into the ridge");
                }
            }
        }
    }

    public boolean fixedWidth() {
        return !heights.isEmpty();
    }

    private static void validateRises(String id, List<Integer> rises, String field) {
        for (Integer rise : rises) {
            if (rise == null || rise <= 0) {
                throw new ConfigException("roof section '" + id + "' " + field
                        + " must contain positive integer rises");
            }
        }
    }

    private static void validate(List<Integer> heights, String id) {
        int width = heights.size();
        if (width < 3) {
            throw new ConfigException("roof section '" + id + "' needs at least three columns");
        }
        if (heights.getFirst() != 0 || heights.getLast() != 0) {
            throw new ConfigException("roof section '" + id + "' eave heights must be 0 relative to B");
        }
        for (int i = 0; i < width; i++) {
            Integer current = heights.get(i);
            Integer mirror = heights.get(width - 1 - i);
            if (current == null || current < 0) {
                throw new ConfigException("roof section '" + id + "' heights must be non-negative integers");
            }
            if (!current.equals(mirror)) {
                throw new ConfigException("roof section '" + id + "' currently requires a symmetric double pitch");
            }
        }
        int peak = Collections.max(heights);
        int ridgeStart = heights.indexOf(peak);
        int ridgeWidth = 0;
        while (ridgeStart + ridgeWidth < width && heights.get(ridgeStart + ridgeWidth) == peak) {
            ridgeWidth++;
        }
        int expectedRidge = width % 2 == 1 ? 1 : 2;
        if (ridgeWidth != expectedRidge) {
            throw new ConfigException("roof section '" + id + "' needs " + expectedRidge
                    + " ridge column(s) for width " + width + ", got " + ridgeWidth);
        }
        for (int i = 1; i <= ridgeStart; i++) {
            if (heights.get(i) <= heights.get(i - 1)) {
                throw new ConfigException("roof section '" + id + "' must rise strictly toward the ridge at column " + i);
            }
            if (i == ridgeStart && heights.get(i) - heights.get(i - 1) != 1) {
                throw new ConfigException("roof section '" + id
                        + "' last rise into the ridge must be one row so the ridge underside stays open");
            }
        }
        for (int i = ridgeStart + ridgeWidth; i < width; i++) {
            if (heights.get(i) >= heights.get(i - 1)) {
                throw new ConfigException("roof section '" + id + "' must fall strictly away from the ridge at column " + i);
            }
        }
        int rightRidgeEdge = ridgeStart + ridgeWidth - 1;
        if (heights.get(rightRidgeEdge) - heights.get(rightRidgeEdge + 1) != 1) {
            throw new ConfigException("roof section '" + id
                    + "' last rise into the ridge must be one row so the ridge underside stays open");
        }
    }

    public Compiled compile() {
        if (!fixedWidth()) {
            throw new ConfigException("roof section '" + id + "' needs a target width to compile rise fragments");
        }
        return Compiled.of(this);
    }

    /**
     * Fits fixed rises first and then whole repeat units into the available
     * slope steps for a target total width (odd: one ridge column, even: two).
     */
    public Compiled compile(int width) {
        if (fixedWidth()) {
            if (width != heights.size()) {
                throw new com.buildgen.plan.PlanValidationException("roof_section",
                        "section '" + id + "' needs " + heights.size() + " columns, got " + width);
            }
            return compile();
        }
        if (width < 3) {
            throw new ConfigException("roof section '" + id + "' needs width >= 3, got " + width);
        }
        int ridgeWidth = width % 2 == 1 ? 1 : 2;
        int steps = (width - ridgeWidth) / 2;
        int fixed = fixedRises.size();
        if (fixed > steps) {
            throw new com.buildgen.plan.PlanValidationException("roof_section",
                    "section '" + id + "' fixedRises need " + fixed
                            + " slope steps but width " + width + " provides " + steps);
        }
        int remainder = steps - fixed;
        int repeats = 0;
        if (repeatRises.isEmpty()) {
            if (remainder != 0) {
                throw new com.buildgen.plan.PlanValidationException("roof_section",
                        "section '" + id + "' leaves " + remainder + " slope steps unfilled at width " + width);
            }
        } else {
            if (remainder % repeatRises.size() != 0) {
                int missing = repeatRises.size() - remainder % repeatRises.size();
                throw new com.buildgen.plan.PlanValidationException("roof_section",
                        "section '" + id + "' leaves " + remainder + " slope steps after fixed rises; "
                                + "cannot fit whole repeat of " + repeatRises.size()
                                + ", needs " + missing + " more slope steps at width " + width);
            }
            repeats = remainder / repeatRises.size();
        }
        List<Integer> rises = new ArrayList<>(steps);
        rises.addAll(fixedRises);
        for (int i = 0; i < repeats; i++) {
            rises.addAll(repeatRises);
        }
        if (rises.size() != steps || rises.getLast() != 1) {
            throw new ConfigException("roof section '" + id + "' fragments do not close at the ridge");
        }
        List<Integer> half = new ArrayList<>(steps + 1);
        int y = 0;
        half.add(y);
        for (int rise : rises) {
            y += rise;
            half.add(y);
        }
        int peak = half.getLast();
        List<Integer> full = new ArrayList<>(width);
        for (int i = 0; i < steps; i++) {
            full.add(half.get(i));
        }
        for (int i = 0; i < ridgeWidth; i++) {
            full.add(peak);
        }
        for (int i = steps - 1; i >= 0; i--) {
            full.add(half.get(i));
        }
        validate(full, id);
        return Compiled.of(new RoofSectionProfile(id, full, List.of(), List.of(), flatTop));
    }

    /** One column of the compiled profile; x is counted from the left eave. */
    public record Column(int x, int surface, int solidFrom, boolean ridge, boolean flat) {
        public Column(int x, int surface, int solidFrom, boolean ridge) {
            this(x, surface, solidFrom, ridge, false);
        }

        public Column {
            if (surface < 0 || solidFrom < 0 || solidFrom > surface) {
                throw new IllegalArgumentException("invalid compiled roof column: " + x);
            }
        }
    }

    /**
     * Compiled section. {@code solidFrom} is inclusive relative to B; the
     * surface row itself is always part of the interval. Backing cells are the
     * rows below the surface when {@code solidFrom < surface}.
     */
    public record Compiled(
            int width,
            int ridgeStart,
            int ridgeWidth,
            int peak,
            List<Column> columns,
            List<Fill> backing) {

        public Compiled {
            columns = List.copyOf(columns);
            backing = List.copyOf(backing);
        }

        public static Compiled of(RoofSectionProfile profile) {
            List<Integer> heights = profile.heights();
            int width = heights.size();
            int peak = Collections.max(heights);
            int ridgeStart = heights.indexOf(peak);
            int ridgeWidth = 0;
            while (ridgeStart + ridgeWidth < width && heights.get(ridgeStart + ridgeWidth) == peak) {
                ridgeWidth++;
            }
            int ridgeEnd = ridgeStart + ridgeWidth - 1;
            Integer flatTop = profile.flatTop();
            List<Integer> effective = new ArrayList<>(width);
            boolean clamped = false;
            for (int height : heights) {
                int y = flatTop == null ? height : Math.min(height, flatTop);
                effective.add(y);
                clamped |= y < height;
            }
            if (flatTop != null && flatTop == 0 && clamped) {
                effective.replaceAll(y -> 0);
            }
            List<Integer> oldSurfaces = List.copyOf(heights);
            heights = effective;
            peak = Collections.max(effective);
            ridgeStart = effective.indexOf(peak);
            int peakEnd = ridgeStart;
            while (peakEnd < width && effective.get(peakEnd) == peak) {
                peakEnd++;
            }
            ridgeWidth = peakEnd - ridgeStart;
            List<Column> columns = new ArrayList<>(width);
            List<Fill> fills = new ArrayList<>();
            for (int x = 0; x < width; x++) {
                int surface = effective.get(x);
                boolean plateau = surface == peak;
                boolean ridge = !clamped && plateau;
                boolean flat = clamped && plateau;
                int solidFrom = surface;
                if (!plateau) {
                    int eaveSide = x < ridgeStart ? x - 1 : x + 1;
                    if (eaveSide >= 0 && eaveSide < width) {
                        int neighbour = heights.get(eaveSide);
                        int gap = surface - neighbour;
                        if (gap > 1) {
                            solidFrom = neighbour + 1;
                            fills.add(new Fill(x, solidFrom, surface - 1));
                        }
                    }
                }
                columns.add(new Column(x, surface, solidFrom, ridge, flat));
            }
            int effectiveRidge = clamped ? 0 : ridgeWidth;
            return new Compiled(width, ridgeStart, effectiveRidge, peak, columns, fills);
        }

        /**
         * Slope columns from the left eave up to (but excluding) the ridge or
         * flat-top plateau. A standalone half inherits eave-zero baselines.
         */
        public List<Column> leftHalf() {
            List<Column> half = new ArrayList<>();
            for (Column column : columns) {
                if (column.ridge() || column.flat()) {
                    break;
                }
                half.add(column);
            }
            return List.copyOf(half);
        }

        /**
         * Slope columns from the right eave up to (but excluding) the ridge or
         * plateau, reversed into the same eave-to-high-edge order as the left.
         */
        public List<Column> rightHalf() {
            List<Column> half = new ArrayList<>();
            for (int i = columns.size() - 1; i >= 0; i--) {
                Column column = columns.get(i);
                if (column.ridge() || column.flat()) {
                    break;
                }
                half.add(column);
            }
            return List.copyOf(half);
        }
    }

    /** Inclusive backing rows below a surface cell, relative to B. */
    public record Fill(int x, int from, int to) {
        public Fill {
            if (from > to || from < 0) {
                throw new IllegalArgumentException("invalid roof backing interval: " + x);
            }
        }
    }
}
