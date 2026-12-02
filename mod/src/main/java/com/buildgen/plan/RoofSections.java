package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Splits the top-storey footprint into rectangular roof sections before any
 * block is laid.
 *
 * <p>The projection is not necessarily rectangular: a cross or L-shaped plan
 * leaves inner corners. A single scan line would either bridge a notch with the
 * bounding box or stack unrelated gables into one slope. This class splits the
 * footprint at every cell boundary first, then repeatedly merges rectangles that
 * share a full side, so the result is a small set of large rectangles that still
 * follows the concave outline exactly.</p>
 *
 * <p>The largest rectangle is the main section and sets the main ridge direction,
 * along its longer side. Rectangles that are clearly smaller than the main one
 * turn their ridge by a quarter turn, so a wing gets its own cross gable instead
 * of inheriting the main slope; the small threshold is a fixed area or a fixed
 * fraction of the main section, whichever is larger.</p>
 */
public final class RoofSections {
    /** A section smaller than this many cells always counts as a wing. */
    static final int SMALL_SECTION_CELLS = 24;
    /** A section smaller than this fraction of the main section counts as a wing. */
    static final double SMALL_SECTION_RATIO = 0.35;

    public enum Axis {
        X,
        Z
    }

    /**
     * One rectangular roof section.
     *
     * @param rect the cells this section owns; sections are disjoint and cover the footprint
     * @param ridge the axis the ridge runs along
     * @param primary whether this is the largest section
     * @param reversed whether the ridge is deliberately turned from the main ridge
     */
    public record Section(RectInt rect, Axis ridge, boolean primary, boolean reversed) {
        public int area() {
            return rect.area();
        }
    }

    private RoofSections() {
    }

    /** Partitions the footprint; the returned rectangles cover it exactly once. */
    public static List<Section> partition(CellSet footprint) {
        if (footprint.isEmpty()) {
            return List.of();
        }
        List<RectInt> rects = merge(maximalRects(footprint));
        RectInt main = rects.stream()
                .max(Comparator.comparingInt(RectInt::area))
                .orElseThrow();
        Axis mainAxis = main.width() >= main.height() ? Axis.X : Axis.Z;
        int smallLimit = Math.max(SMALL_SECTION_CELLS,
                (int) Math.round(main.area() * SMALL_SECTION_RATIO));
        List<Section> sections = new ArrayList<>(rects.size());
        for (RectInt rect : rects) {
            boolean small = rect.area() < smallLimit;
            Axis ridge = small ? opposite(mainAxis) : mainAxis;
            sections.add(new Section(rect, ridge, rect.equals(main), small));
        }
        return sections;
    }

    /** Missing cells that sit in a concave corner: both perpendicular neighbours exist. */
    static CellSet innerCorners(CellSet footprint) {
        CellSet.Builder corners = CellSet.builder();
        RectInt bounds = footprint.bounds().orElseThrow();
        for (int x = bounds.x0() - 1; x <= bounds.x1(); x++) {
            for (int z = bounds.z0() - 1; z <= bounds.z1(); z++) {
                if (footprint.contains(x, z)) {
                    continue;
                }
                boolean north = footprint.contains(x, z - 1);
                boolean south = footprint.contains(x, z + 1);
                boolean west = footprint.contains(x - 1, z);
                boolean east = footprint.contains(x + 1, z);
                if ((north && west) || (north && east) || (south && west) || (south && east)) {
                    corners.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
        }
        return corners.build();
    }

    /**
     * Extracts maximal rectangles greedily, largest first. Every rectangle is
     * anchored at its top-left cell, grown in x and then in z while each full row
     * stays inside the remaining cells; the largest such rectangle is taken, its
     * cells are removed, and the scan repeats. Concave corners therefore end up on
     * the boundary between two sections instead of being bridged.
     */
    private static List<RectInt> maximalRects(CellSet footprint) {
        CellSet remaining = footprint;
        List<RectInt> rects = new ArrayList<>();
        while (!remaining.isEmpty()) {
            RectInt best = null;
            for (CellSet.Cell cell : remaining) {
                int width = 0;
                while (remaining.contains(cell.x() + width, cell.z())) {
                    width++;
                }
                for (int height = 1; ; height++) {
                    int z = cell.z() + height - 1;
                    int row = 0;
                    while (row < width && remaining.contains(cell.x() + row, z)) {
                        row++;
                    }
                    if (row == 0) {
                        break;
                    }
                    width = row;
                    RectInt candidate = new RectInt(cell.x(), cell.x() + width,
                            cell.z(), cell.z() + height);
                    if (best == null || candidate.area() > best.area()) {
                        best = candidate;
                    }
                }
            }
            rects.add(best);
            remaining = remaining.difference(CellSet.of(best));
        }
        return rects;
    }

    /** Repeatedly joins rectangles that share a full side; larger rectangles win. */
    private static List<RectInt> merge(List<RectInt> rects) {
        List<RectInt> current = new ArrayList<>(rects);
        while (true) {
            int bestI = -1;
            int bestJ = -1;
            RectInt best = null;
            for (int i = 0; i < current.size(); i++) {
                for (int j = i + 1; j < current.size(); j++) {
                    RectInt joined = join(current.get(i), current.get(j));
                    if (joined != null && (best == null || joined.area() > best.area())) {
                        bestI = i;
                        bestJ = j;
                        best = joined;
                    }
                }
            }
            if (best == null) {
                break;
            }
            current.remove(bestJ);
            current.set(bestI, best);
            current.sort(Comparator.comparingInt(RectInt::z0).thenComparingInt(RectInt::x0));
        }
        return current;
    }

    private static RectInt join(RectInt a, RectInt b) {
        if (a.x0() == b.x0() && a.x1() == b.x1()) {
            if (a.z1() == b.z0()) {
                return new RectInt(a.x0(), a.x1(), a.z0(), b.z1());
            }
            if (b.z1() == a.z0()) {
                return new RectInt(a.x0(), a.x1(), b.z0(), a.z1());
            }
        }
        if (a.z0() == b.z0() && a.z1() == b.z1()) {
            if (a.x1() == b.x0()) {
                return new RectInt(a.x0(), b.x1(), a.z0(), a.z1());
            }
            if (b.x1() == a.x0()) {
                return new RectInt(b.x0(), a.x1(), a.z0(), a.z1());
            }
        }
        return null;
    }

    private static Axis opposite(Axis axis) {
        return axis == Axis.X ? Axis.Z : Axis.X;
    }
}