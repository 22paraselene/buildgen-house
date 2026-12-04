package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.Direction;

/**
 * Builds one continuous roof height field per footprint.
 *
 * <p>There are no independent gable pieces and no flat-cover fallback. Every
 * footprint column gets exactly one surface height; a seam between two surfaces
 * therefore cannot exist. Heights only change by at most one row between
 * orthogonally adjacent columns, so a column never ends in a vertical cliff.</p>
 *
 * <p>Two modes share the same edge rules:</p>
 * <ul>
 *   <li>{@link #generate} is the top roof: a single gable whose ridge follows
 *   the long axis of the footprint, with at most one cell of gable overhang at
 *   each end.</li>
 *   <li>{@link #lowerRoof} is the 1F roof: the height is the scaled distance
 *   from the low boundary (outside edge and deck holes) over the component's
 *   deepest interior, clamped below the 2F wall. Deck holes produce a hidden
 *   inner eave row under the deck slab.</li>
 * </ul>
 *
 * <p>The eave is generated from the actual surface height of each column, not
 * from a fixed wall-top rule. Corner cells are only added when they are
 * orthogonally connected to another eave cell, so no one-cell fin can appear.</p>
 */
public final class RoofGenerator {
    static final int EAVES = 1;

    private static final Direction[] SIDES = {
        Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };

    private RoofGenerator() {
    }

    public static RoofPlan generate(CellSet footprint, int wallTopY) {
        return generate(footprint, wallTopY, footprint, CellSet.of(), 0L);
    }

    /**
     * @param atticArea columns that receive the attic floor; production passes
     *                  the top structural projection, tests usually pass the
     *                  roof footprint
     * @param atticHoles stair shafts, voids and center columns that must stay
     *                   open through the attic floor
     */
    public static RoofPlan generate(
            CellSet footprint, int wallTopY, CellSet atticArea, CellSet atticHoles) {
        return generate(footprint, wallTopY, atticArea, atticHoles, 0L);
    }

    /**
     * @param rootSeed deterministic source for the per-gable window decision;
     *                 the same seed and roof always produce the same windows
     */
    public static RoofPlan generate(
            CellSet footprint, int wallTopY, CellSet atticArea, CellSet atticHoles,
            long rootSeed) {
        return generate(footprint, wallTopY, Integer.MAX_VALUE, atticArea, atticHoles,
                rootSeed);
    }

    /**
     * @param maxRise highest ridge above {@code wallTopY + 1}; the slope keeps its
     *                gable section and is laid at a gentler pitch instead of
     *                growing a storey-tall roof over a wide footprint
     */
    public static RoofPlan generate(
            CellSet footprint, int wallTopY, int maxRise, CellSet atticArea,
            CellSet atticHoles, long rootSeed) {
        Objects.requireNonNull(footprint, "footprint");
        Objects.requireNonNull(atticArea, "atticArea");
        Objects.requireNonNull(atticHoles, "atticHoles");
        if (footprint.isEmpty()) {
            return empty(footprint, wallTopY);
        }
        return topRoof(footprint, wallTopY, maxRise, atticArea, atticHoles, rootSeed);
    }

    /**
     * The 1F roof around the 2F body. {@code blocked} cells are wall/post cells
     * that the roof must not enter; {@code holes} are the deck cells: they are
     * low boundaries and receive a hidden eave row under their slab, but the
     * roof itself never covers them.
     *
     * <p>{@code wallTopY} is the 1F wall top; the slope foot is one row above.
     * {@code maxY} is the highest surface the roof may reach, so the roof stays
     * below the 2F floor and its windows.</p>
     */
    static RoofPlan lowerRoof(
            CellSet footprint, CellSet blocked, CellSet holes, int wallTopY, int maxY) {
        Objects.requireNonNull(footprint, "footprint");
        Objects.requireNonNull(blocked, "blocked");
        Objects.requireNonNull(holes, "holes");
        if (footprint.isEmpty()) {
            return empty(footprint, wallTopY);
        }
        int baseY = wallTopY + 1;
        int rise = Math.max(0, maxY - baseY);
        Map<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        for (CellSet component : footprint.components4()) {
            Map<RoofPlan.Column, Integer> distances = lowBoundaryDistances(
                    component, footprint, blocked, holes);
            int deepest = 0;
            for (int distance : distances.values()) {
                deepest = Math.max(deepest, distance);
            }
            for (CellSet.Cell cell : component) {
                RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
                int distance = distances.getOrDefault(column, 0);
                int step = rise == 0 ? 0
                        : (deepest <= rise ? Math.min(distance, rise)
                                : (rise * distance) / deepest);
                int y = baseY + step;
                cells.put(column, new RoofPlan.RoofCell(
                        y, RoofPlan.Role.SLOPE,
                        uphillFacing(component, distances, column, distance)));
            }
        }
        CellSet.Builder eave = CellSet.builder();
        addEaves(footprint, blocked, holes, wallTopY, cells, eave);
        return new RoofPlan(footprint, wallTopY, cells, Map.of(),
                eave.build(), CellSet.of(), List.of(), List.of());
    }

    private static RoofPlan topRoof(
            CellSet footprint, int wallTopY, int maxRise, CellSet atticArea,
            CellSet atticHoles, long rootSeed) {
        int baseY = wallTopY + 1;
        RectInt bounds = footprint.bounds().orElseThrow();
        RoofPlan.RidgeAxis axis = ridgeAxis(bounds);
        int perpMin = axis == RoofPlan.RidgeAxis.X ? bounds.z0() : bounds.x0();
        int perpMax = axis == RoofPlan.RidgeAxis.X ? bounds.z1() : bounds.x1();
        int ridgeDistance = (perpMax - perpMin - 1) / 2;
        int rise = Math.min(ridgeDistance, Math.max(0, maxRise));

        Map<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        for (CellSet.Cell cell : footprint) {
            int perpendicular = axis == RoofPlan.RidgeAxis.X ? cell.z() : cell.x();
            int distance = Math.min(perpendicular - perpMin, perpMax - 1 - perpendicular);
            int height = ridgeDistance <= rise ? distance
                    : (rise * distance) / ridgeDistance;
            RoofPlan.Role role = distance == ridgeDistance
                    ? RoofPlan.Role.RIDGE : RoofPlan.Role.SLOPE;
            cells.put(new RoofPlan.Column(cell.x(), cell.z()), new RoofPlan.RoofCell(
                    baseY + height, role, slopeFacing(axis, perpendicular, perpMin, perpMax)));
        }

        // One raking overhang at each gable end, including the foot row. The
        // overhang copies the inside surface height and facing, so the rake
        // reaches the eave without a step and can never become a one-cell fin.
        Map<RoofPlan.Column, RoofPlan.RoofCell> surface = new TreeMap<>(cells);
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : surface.entrySet()) {
            RoofPlan.RoofCell cell = entry.getValue();
            RoofPlan.Column column = entry.getKey();
            for (Direction side : axisSides(axis)) {
                int x = column.x() + side.getStepX();
                int z = column.z() + side.getStepZ();
                if (footprint.contains(x, z)) {
                    continue;
                }
                RoofPlan.Role role = cell.role() == RoofPlan.Role.RIDGE
                        ? RoofPlan.Role.RIDGE_OVERHANG : RoofPlan.Role.GABLE_OVERHANG;
                cells.put(new RoofPlan.Column(x, z),
                        new RoofPlan.RoofCell(cell.y(), role, cell.facing()));
            }
        }

        CellSet.Builder eave = CellSet.builder();
        addEaves(footprint, CellSet.of(), CellSet.of(), wallTopY, cells, eave);

        List<RoofPlan.GableFill> fills = gableFills(footprint, cells, wallTopY);
        List<RoofPlan.GableWindow> windows = gableWindows(
                footprint, cells, bounds, axis, baseY, rootSeed);
        CellSet atticFloor = atticArea.difference(atticHoles).intersection(footprint);
        return new RoofPlan(footprint, wallTopY, cells, Map.of(),
                eave.build(), atticFloor, fills, windows);
    }

    /**
     * Adds the eave row on the wall top. A cell is only an eave source when its
     * own surface already sits on the slope foot; a high gable column is closed
     * by its fill instead. Diagonal corner cells are added only when they touch
     * an existing eave orthogonally, which closes the corner without creating a
     * free-standing fin.
     */
    private static void addEaves(
            CellSet footprint, CellSet blocked, CellSet eaveHoles, int wallTopY,
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, CellSet.Builder eave) {
        Set<RoofPlan.Column> ring = new HashSet<>();
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry
                : new ArrayList<>(cells.entrySet())) {
            RoofPlan.Column column = entry.getKey();
            if (!footprint.contains(column.x(), column.z())
                    || entry.getValue().y() != wallTopY + 1) {
                continue;
            }
            for (Direction side : SIDES) {
                RoofPlan.Column outside = new RoofPlan.Column(
                        column.x() + side.getStepX(), column.z() + side.getStepZ());
                if (footprint.contains(outside.x(), outside.z())
                        || blocked.contains(outside.x(), outside.z())) {
                    continue;
                }
                // A cell in a re-entrant notch touches a high slope column on
                // one side; a wall-top eave there would end in a one-row cliff,
                // so the notch stays open instead of gaining a false eave.
                if (!againstLowSlope(footprint, cells, outside, wallTopY)) {
                    continue;
                }
                ring.add(outside);
                cells.putIfAbsent(outside, new RoofPlan.RoofCell(
                        wallTopY, RoofPlan.Role.EAVE,
                        inwardFacing(footprint, outside.x(), outside.z())));
            }
        }

        // Close diagonal corners only where the corner touches the ring on an
        // orthogonal side; otherwise it would be a one-cell eave fin.
        List<RoofPlan.Column> corners = new ArrayList<>();
        RectInt bounds = footprint.bounds().orElseThrow();
        for (int x = bounds.x0() - 1; x <= bounds.x1(); x++) {
            for (int z = bounds.z0() - 1; z <= bounds.z1(); z++) {
                RoofPlan.Column corner = new RoofPlan.Column(x, z);
                if (!footprint.contains(x, z)
                        && !blocked.contains(x, z)
                        && !cells.containsKey(corner)
                        && adjacentToRing(corner, ring)
                        && againstLowSlope(footprint, cells, corner, wallTopY)) {
                    corners.add(corner);
                }
            }
        }
        for (RoofPlan.Column corner : corners) {
            cells.putIfAbsent(corner, new RoofPlan.RoofCell(
                    wallTopY, RoofPlan.Role.EAVE,
                    inwardFacing(footprint, corner.x(), corner.z())));
            ring.add(corner);
        }

        // A deck hole needs its inner eave on every side, including the sides
        // where the slope already climbed above the wall top; the row hides
        // under the deck slab and closes the dark gap at the hole rim.
        for (CellSet.Cell cell : eaveHoles) {
            boolean touchesFootprint = false;
            for (int dx = -1; dx <= 1 && !touchesFootprint; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (footprint.contains(cell.x() + dx, cell.z() + dz)) {
                        touchesFootprint = true;
                        break;
                    }
                }
            }
            if (!touchesFootprint || blocked.contains(cell.x(), cell.z())) {
                continue;
            }
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            if (cells.putIfAbsent(column, new RoofPlan.RoofCell(
                    wallTopY, RoofPlan.Role.EAVE,
                    inwardFacing(footprint, cell.x(), cell.z()))) == null) {
                ring.add(column);
            }
        }
        for (RoofPlan.Column column : ring) {
            RoofPlan.RoofCell cell = cells.get(column);
            if (cell != null && cell.role() == RoofPlan.Role.EAVE) {
                eave.add(new RectInt(column.x(), column.x() + 1, column.z(), column.z() + 1));
            }
        }
    }

    private static boolean adjacentToRing(RoofPlan.Column column, Set<RoofPlan.Column> ring) {
        int orthogonal = 0;
        for (Direction side : SIDES) {
            if (ring.contains(new RoofPlan.Column(
                    column.x() + side.getStepX(), column.z() + side.getStepZ()))) {
                orthogonal++;
            }
        }
        return orthogonal >= 2;
    }

    /**
     * A corner eave belongs to the foot of the slope. Inside a re-entrant
     * notch the corner touches a column that has already climbed, and a
     * wall-top block there would be a one-row cliff; such a corner is skipped
     * and the notch stays open.
     */
    private static boolean againstLowSlope(
            CellSet footprint, Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            RoofPlan.Column corner, int wallTopY) {
        for (Direction side : SIDES) {
            RoofPlan.Column neighbour = new RoofPlan.Column(
                    corner.x() + side.getStepX(), corner.z() + side.getStepZ());
            RoofPlan.RoofCell cell = cells.get(neighbour);
            if (footprint.contains(neighbour.x(), neighbour.z())
                    && cell != null && cell.y() > wallTopY + 1) {
                return false;
            }
        }
        return true;
    }

    /**
     * Distance in cells from every component column to its low boundary. A low
     * boundary is an orthogonal neighbour that is neither footprint nor a
     * blocked wall/post cell; deck holes therefore count as low and the 2F wall
     * does not. Distances are bounded by the component itself.
     */
    private static Map<RoofPlan.Column, Integer> lowBoundaryDistances(
            CellSet component, CellSet footprint, CellSet blocked, CellSet holes) {
        Map<RoofPlan.Column, Integer> distances = new HashMap<>();
        ArrayDeque<RoofPlan.Column> queue = new ArrayDeque<>();
        for (CellSet.Cell cell : component) {
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            boolean low = false;
            for (Direction side : SIDES) {
                int x = cell.x() + side.getStepX();
                int z = cell.z() + side.getStepZ();
                if (!footprint.contains(x, z) && !blocked.contains(x, z)) {
                    low = true;
                    break;
                }
            }
            if (low) {
                distances.put(column, 0);
                queue.add(column);
            }
        }
        if (queue.isEmpty()) {
            // A component completely enclosed by 2F wall/post cells has no low
            // edge to slope from; keep it on the wall top rather than inventing
            // an interior peak.
            for (CellSet.Cell cell : component) {
                RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
                distances.put(column, 0);
            }
            return distances;
        }
        while (!queue.isEmpty()) {
            RoofPlan.Column column = queue.removeFirst();
            int distance = distances.get(column);
            for (Direction side : SIDES) {
                int x = column.x() + side.getStepX();
                int z = column.z() + side.getStepZ();
                RoofPlan.Column next = new RoofPlan.Column(x, z);
                if (component.contains(x, z) && !distances.containsKey(next)) {
                    distances.put(next, distance + 1);
                    queue.addLast(next);
                }
            }
        }
        return distances;
    }

    /** Stairs ascend toward the neighbour with the largest distance to the low edge. */
    private static Direction uphillFacing(
            CellSet component, Map<RoofPlan.Column, Integer> distances,
            RoofPlan.Column column, int distance) {
        Direction best = null;
        int bestDistance = distance;
        for (Direction side : SIDES) {
            int x = column.x() + side.getStepX();
            int z = column.z() + side.getStepZ();
            if (!component.contains(x, z)) {
                continue;
            }
            int candidate = distances.getOrDefault(new RoofPlan.Column(x, z), distance);
            if (candidate > bestDistance) {
                bestDistance = candidate;
                best = side;
            }
        }
        if (best != null) {
            return best;
        }
        for (Direction side : SIDES) {
            if (component.contains(
                    column.x() + side.getStepX(), column.z() + side.getStepZ())) {
                return side;
            }
        }
        return Direction.SOUTH;
    }

    private static RoofPlan.RidgeAxis ridgeAxis(RectInt bounds) {
        return bounds.x1() - bounds.x0() >= bounds.z1() - bounds.z0()
                ? RoofPlan.RidgeAxis.X : RoofPlan.RidgeAxis.Z;
    }

    private static Direction[] axisSides(RoofPlan.RidgeAxis axis) {
        return axis == RoofPlan.RidgeAxis.X
                ? new Direction[] {Direction.WEST, Direction.EAST}
                : new Direction[] {Direction.NORTH, Direction.SOUTH};
    }

    private static Direction slopeFacing(
            RoofPlan.RidgeAxis axis, int perpendicular, int perpMin, int perpMax) {
        int middle = (perpMin + perpMax - 1) / 2;
        if (axis == RoofPlan.RidgeAxis.X) {
            return perpendicular <= middle ? Direction.SOUTH : Direction.NORTH;
        }
        return perpendicular <= middle ? Direction.EAST : Direction.WEST;
    }

    /** Facing from an outside eave cell toward the footprint it serves. */
    static Direction inwardFacing(CellSet footprint, int x, int z) {
        if (footprint.contains(x, z + 1)) {
            return Direction.SOUTH;
        }
        if (footprint.contains(x, z - 1)) {
            return Direction.NORTH;
        }
        if (footprint.contains(x + 1, z)) {
            return Direction.EAST;
        }
        if (footprint.contains(x - 1, z)) {
            return Direction.WEST;
        }
        if (footprint.contains(x + 1, z + 1) || footprint.contains(x + 1, z - 1)) {
            return Direction.EAST;
        }
        if (footprint.contains(x - 1, z + 1) || footprint.contains(x - 1, z - 1)) {
            return Direction.WEST;
        }
        return Direction.NORTH;
    }

    /**
     * A gable face is every footprint column that touches the outside. The fill
     * runs from the wall top to the column's own surface, so the wall closes
     * exactly below the roof and no slot is left under an overhang.
     */
    private static List<RoofPlan.GableFill> gableFills(
            CellSet footprint, Map<RoofPlan.Column, RoofPlan.RoofCell> cells, int wallTopY) {
        TreeMap<RoofPlan.Column, Integer> tops = new TreeMap<>();
        for (CellSet.Cell cell : footprint) {
            boolean edge = false;
            for (int dx = -1; dx <= 1 && !edge; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if ((dx != 0 || dz != 0)
                            && !footprint.contains(cell.x() + dx, cell.z() + dz)) {
                        edge = true;
                        break;
                    }
                }
            }
            if (!edge) {
                continue;
            }
            RoofPlan.RoofCell surface = cells.get(new RoofPlan.Column(cell.x(), cell.z()));
            if (surface == null || surface.y() <= wallTopY) {
                continue;
            }
            tops.put(new RoofPlan.Column(cell.x(), cell.z()), surface.y() - 1);
        }
        List<RoofPlan.GableFill> fills = new ArrayList<>();
        for (Map.Entry<RoofPlan.Column, Integer> entry : tops.entrySet()) {
            fills.add(new RoofPlan.GableFill(entry.getKey(), wallTopY, entry.getValue()));
        }
        return fills;
    }

    /**
     * Places at most one centred window on each exterior gable end. The
     * decision and the parity are derived from the root seed and the end's
     * coordinates, so a rebuild with the same seed is identical.
     */
    private static List<RoofPlan.GableWindow> gableWindows(
            CellSet footprint, Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            RectInt bounds, RoofPlan.RidgeAxis axis, int baseY, long rootSeed) {
        List<RoofPlan.GableWindow> windows = new ArrayList<>();
        HashSet<RoofPlan.Column> used = new HashSet<>();
        boolean alongX = axis == RoofPlan.RidgeAxis.X;
        int perp0 = alongX ? bounds.z0() : bounds.x0();
        int perp1 = alongX ? bounds.z1() : bounds.x1();
        for (int end = 0; end < 2; end++) {
            boolean low = end == 0;
            int fixed = alongX
                    ? (low ? bounds.x0() : bounds.x1() - 1)
                    : (low ? bounds.z0() : bounds.z1() - 1);
            int outside = low ? fixed - 1 : fixed + 1;
            boolean exterior = true;
            for (int v = perp0; v < perp1; v++) {
                int ox = alongX ? outside : v;
                int oz = alongX ? v : outside;
                if (footprint.contains(ox, oz)) {
                    exterior = false;
                    break;
                }
            }
            if (!exterior) {
                continue;
            }
            List<RoofPlan.Column> face = new ArrayList<>();
            for (int v = perp0; v < perp1; v++) {
                int fx = alongX ? fixed : v;
                int fz = alongX ? v : fixed;
                if (!footprint.contains(fx, fz)) {
                    continue;
                }
                RoofPlan.RoofCell surface = cells.get(new RoofPlan.Column(fx, fz));
                if (surface == null || surface.y() <= baseY) {
                    continue;
                }
                face.add(new RoofPlan.Column(fx, fz));
            }
            if (face.size() < 3) {
                continue;
            }
            int width = face.size() % 2 == 0 ? 2 : 1;
            int start = (face.size() - width) / 2;
            if (start < 1 || start + width > face.size() - 1) {
                continue;
            }
            int fromY = gableWindowFromY(baseY, face.size());
            boolean fits = true;
            for (int i = start; i < start + width; i++) {
                RoofPlan.RoofCell surface = cells.get(face.get(i));
                if (surface == null || surface.y() < fromY + 3) {
                    fits = false;
                    break;
                }
            }
            if (!fits) {
                continue;
            }
            List<RoofPlan.Column> windowCells = face.subList(start, start + width);
            if (windowCells.stream().anyMatch(used::contains)) {
                continue;
            }
            long decision = SeedResolver.derive(rootSeed,
                    "roof.gable.window." + axis + "." + fixed + "." + perp0 + "." + perp1);
            if (Long.remainderUnsigned(decision, 100L) >= 55L) {
                continue;
            }
            windows.add(new RoofPlan.GableWindow(windowCells, fromY, 2, axis));
            used.addAll(windowCells);
        }
        return windows;
    }

    /**
     * Keep the pane at least one row above the eave. Large faces need two rows
     * of clearance so the sill does not touch the wall top; the caller still
     * skips the window when the two-row opening does not fit.
     */
    static int gableWindowFromY(int baseY, int faceSize) {
        return baseY + (faceSize >= 8 ? 3 : 2);
    }

    private static RoofPlan empty(CellSet footprint, int wallTopY) {
        return new RoofPlan(footprint, wallTopY, Map.of(), Map.of(),
                CellSet.of(), CellSet.of(), List.of(), List.of());
    }
}