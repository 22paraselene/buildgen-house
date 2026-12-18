package com.buildgen.config;

import java.util.List;
import java.util.Locale;

/**
 * Unified wall relation of one template.
 *
 * <ul>
 *   <li>{@code line}: which grid row sits on the wall ({@code 0} = the wall is
 *       one row outside the grid so row 0 touches it; {@code 1} = row 0 is the
 *       wall; {@code 2} = row 1 is the wall; building components use this).</li>
 *   <li>{@code distance}: ordered candidate gaps between the wall and the grid's
 *       back edge (0 = touching the wall); only room templates use it, and
 *       leaving it empty means free placement.</li>
 *   <li>{@code corner}: ordered candidate gaps to a perpendicular side wall;
 *       when present the grid must also sit that close to a side wall. A JSON
 *       number is an exact gap; {@code "N+"} accepts any gap {@code >= N}
 *       (for example {@code [0, "2+"]} means flush or at least two cells,
 *       excluding a one-cell passage).</li>
 *   <li>{@code cornerSide}: which end of the grid measures the side wall
 *       contact: {@code EITHER} (default, either end), {@code START} (the grid's
 *       first column, col 0, on the {@code -tangent} side) or {@code END} (the
 *       last column, on the {@code +tangent} side). An asymmetric L template
 *       needs the {@code START} side so its leg, not its far top-row end, sits
 *       against the perpendicular wall.</li>
 * </ul>
 */
public record WallSpec(
        Integer line,
        List<Integer> distance,
        List<CornerGap> corner,
        CornerSide cornerSide) {

    /** Which tangent side of the grid must touch the perpendicular wall. */
    public enum CornerSide {
        EITHER,
        START,
        END
    }

    /**
     * One accepted side-wall gap: a non-negative number of empty cells between
     * the measured grid column and the perpendicular wall. An exact gap has
     * {@code max == min}; an open-ended minimum ({@code "N+"}) has
     * {@code max == null} and accepts every gap {@code >= min}.
     */
    public record CornerGap(int min, Integer max) {
        public CornerGap {
            if (min < 0) {
                throw new ConfigException("wall corner gap must be >= 0: " + min);
            }
            if (max != null && max < min) {
                throw new ConfigException(
                        "wall corner gap range is inverted: " + min + ".." + max);
            }
        }

        public static CornerGap exact(int gap) {
            return new CornerGap(gap, gap);
        }

        public static CornerGap atLeast(int min) {
            return new CornerGap(min, null);
        }

        /** True when the measured gap is accepted by this candidate. */
        public boolean matches(int gap) {
            return gap >= min && (max == null || gap <= max);
        }

        @Override
        public String toString() {
            return max == null ? min + "+" : Integer.toString(min);
        }
    }

    public WallSpec {
        distance = List.copyOf(distance == null ? List.of() : distance);
        corner = List.copyOf(corner == null ? List.of() : corner);
        cornerSide = cornerSide == null ? CornerSide.EITHER : cornerSide;
        if (line != null && line < 0) {
            throw new ConfigException("wall line must be >= 0: " + line);
        }
        for (int gap : distance) {
            if (gap < 0) {
                throw new ConfigException("wall distance must be >= 0: " + gap);
            }
        }
        if (cornerSide != CornerSide.EITHER && corner.isEmpty()) {
            throw new ConfigException("wall cornerSide " + cornerSide.name().toLowerCase(Locale.ROOT)
                    + " needs a non-empty wall.corner");
        }
    }

    public WallSpec(Integer line, List<Integer> distance, List<CornerGap> corner) {
        this(line, distance, corner, CornerSide.EITHER);
    }

    /** A component wall line: {@code wall: {"line": 2}}. */
    public static WallSpec line(int line) {
        return new WallSpec(line, List.of(), List.of());
    }

    /** True when this spec asks for wall-anchored placement. */
    public boolean anchored() {
        return !distance.isEmpty() || !corner.isEmpty();
    }

    /** Effective distance candidates; a corner-only spec still touches the back wall. */
    public List<Integer> distanceCandidates() {
        return distance.isEmpty() && !corner.isEmpty() ? List.of(0) : distance;
    }

    public int requireLine() {
        if (line == null) {
            throw new ConfigException("template has no wall.line");
        }
        return line;
    }
}
