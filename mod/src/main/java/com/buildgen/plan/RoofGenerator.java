package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.TreeMap;
import net.minecraft.core.Direction;

/**
 * Builds a top gable roof from the true top projection.
 *
 * <p>The projection is cleaned only for roof decomposition; every original
 * column is still checked for coverage at the end. The cleaned shape is split
 * into a largest main rectangle and at most two wings, each with its own
 * two-slope height function. Heights are merged per column by maximum, so the
 * intersection of two pieces produces valleys without polygon clipping.</p>
 *
 * <p>All thresholds and tie-breaks are fixed. The same footprint and wall top
 * therefore always produce the same plan.</p>
 */
public final class RoofGenerator {
    static final int EAVES = 1;
    static final double PITCH = 1.0;
    static final int MAX_PIECES = 3;
    static final int MIN_PIECE_SHORT_SIDE = 4;
    static final int MIN_WING_AREA = 16;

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
        Objects.requireNonNull(footprint, "footprint");
        Objects.requireNonNull(atticArea, "atticArea");
        Objects.requireNonNull(atticHoles, "atticHoles");
        int baseY = wallTopY + 1;
        if (footprint.isEmpty()) {
            return new RoofPlan(footprint, wallTopY, List.of(),
                    Map.of(), Map.of(), CellSet.of(), CellSet.of(), CellSet.of(), List.of(),
                    List.of());
        }

        CellSet clean = clean(footprint);
        List<RectInt> rectangles = decompose(clean, MAX_PIECES);
        List<RoofPlan.Piece> pieces = new ArrayList<>();
        if (!rectangles.isEmpty()
                && shortSide(rectangles.get(0)) >= MIN_PIECE_SHORT_SIDE) {
            RectInt mainRect = rectangles.get(0);
            RoofPlan.Piece main = piece(mainRect, longAxis(mainRect),
                    RoofPlan.PieceRole.MAIN, baseY, slopeDomain(mainRect, longAxis(mainRect)));
            pieces.add(main);
            int minWingArea = Math.max(MIN_WING_AREA,
                    (int) Math.ceil(mainRect.area() * 0.08));
            for (int i = 1; i < rectangles.size() && pieces.size() < MAX_PIECES; i++) {
                RectInt candidate = rectangles.get(i);
                if (shortSide(candidate) < MIN_PIECE_SHORT_SIDE
                        || candidate.area() < minWingArea
                        || !adjacent(candidate, pieces)) {
                    continue;
                }
                RoofPlan.Piece wing = wing(candidate, main, baseY);
                if (wing != null) {
                    pieces.add(wing);
                }
            }
        }
        if (!pieces.isEmpty()) {
            appendSmallPieces(footprint, pieces, baseY);
        }
        return assemble(footprint, clean, wallTopY, pieces, atticArea, atticHoles, rootSeed);
    }

    /**
     * Adds at most two small gable pieces for columns no primary piece reaches.
     * Those columns would otherwise all become flat covers. Narrow leftover
     * strips stay flat; only rectangles with a real perpendicular span become
     * roof pieces.
     */
    private static void appendSmallPieces(
            CellSet footprint, List<RoofPlan.Piece> pieces, int baseY) {
        CellSet covered = CellSet.of();
        for (RoofPlan.Piece piece : pieces) {
            covered = covered.union(piece.domain());
        }
        CellSet remaining = footprint.difference(covered);
        int added = 0;
        int attempts = 0;
        while (added < 2 && attempts < 6) {
            attempts++;
            RectInt rect = maximalRectangle(remaining);
            if (rect == null) {
                return;
            }
            remaining = remaining.difference(CellSet.of(rect));
            if (shortSide(rect) < 2) {
                continue;
            }
            RoofPlan.RidgeAxis axis = longAxis(rect);
            RoofPlan.Piece small = piece(rect, axis, RoofPlan.PieceRole.WING,
                    baseY, slopeDomain(rect, axis));
            // A leftover patch never gets a ridge above the main roof; if it
            // cannot sit below the main ridge it stays a flat cover instead.
            if (small.ridgeY() > pieces.get(0).ridgeY() - 1) {
                continue;
            }
            pieces.add(small);
            added++;
        }
    }

    private static RoofPlan assemble(
            CellSet footprint, CellSet clean, int wallTopY, List<RoofPlan.Piece> pieces,
            CellSet atticArea, CellSet atticHoles, long rootSeed) {
        int baseY = wallTopY + 1;
        TreeMap<RoofPlan.Column, List<RoofPlan.Piece>> contributions = new TreeMap<>();
        for (RoofPlan.Piece piece : pieces) {
            for (CellSet.Cell cell : piece.domain()) {
                OptionalInt height = piece.heightAt(cell.x(), cell.z());
                if (height.isPresent()) {
                    contributions.computeIfAbsent(new RoofPlan.Column(cell.x(), cell.z()),
                            ignored -> new ArrayList<>()).add(piece);
                }
            }
        }

        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        TreeMap<RoofPlan.Column, List<RoofPlan.RoofCell>> extraCells = new TreeMap<>();
        for (Map.Entry<RoofPlan.Column, List<RoofPlan.Piece>> entry : contributions.entrySet()) {
            RoofPlan.Column column = entry.getKey();
            int bestY = Integer.MIN_VALUE;
            List<RoofPlan.Piece> ownersAtBest = new ArrayList<>();
            for (RoofPlan.Piece piece : entry.getValue()) {
                int y = piece.heightAt(column.x(), column.z()).orElseThrow();
                if (y > bestY) {
                    bestY = y;
                    ownersAtBest.clear();
                    ownersAtBest.add(piece);
                } else if (y == bestY) {
                    ownersAtBest.add(piece);
                }
            }
            int ties = ownersAtBest.size();
            RoofPlan.Piece best = ownersAtBest.get(
                    Math.floorMod(column.x() + column.z(), ties));
            RoofPlan.Role role;
            if (!footprint.contains(column.x(), column.z())) {
                role = RoofPlan.Role.EAVE;
            } else if (ties > 1) {
                role = RoofPlan.Role.VALLEY;
            } else if (best.isRidge(column.x(), column.z())) {
                role = RoofPlan.Role.RIDGE;
            } else {
                role = RoofPlan.Role.SLOPE;
            }
            cells.put(column, new RoofPlan.RoofCell(bestY, role, best,
                    best.slopeFacing(column.x(), column.z())));
            // A lower piece under the highest one still has a visible eave or
            // edge. Keep every lower layer as an extra so one column can carry
            // more than one Y value; the top-surface query stays in cells.
            for (RoofPlan.Piece piece : entry.getValue()) {
                int y = piece.heightAt(column.x(), column.z()).orElseThrow();
                if (y < bestY) {
                    addExtra(extraCells, column, new RoofPlan.RoofCell(
                            y, RoofPlan.Role.EAVE, piece,
                            piece.slopeFacing(column.x(), column.z())));
                }
            }
        }

        CellSet.Builder overhangBuilder = CellSet.builder();
        for (RoofPlan.Piece piece : pieces) {
            addGableOverhang(piece, footprint, cells, extraCells, overhangBuilder);
        }
        CellSet overhang = overhangBuilder.build();

        // The outer contour is rebuilt from the footprint, not from whatever a
        // piece happened to put outside it. An earlier piece may already have a
        // higher cell on the ring; leaving it there is what breaks the eave line
        // where two roofs overlap. Only the gable overhang is allowed to keep a
        // surface height, because it is the roof edge itself.
        CellSet.Builder eaveBuilder = CellSet.builder();
        RectInt bounds = footprint.bounds().orElseThrow();
        for (int x = bounds.x0() - EAVES; x <= bounds.x1(); x++) {
            for (int z = bounds.z0() - EAVES; z <= bounds.z1(); z++) {
                if (footprint.contains(x, z)) {
                    continue;
                }
                boolean touches = false;
                for (int dx = -EAVES; dx <= EAVES && !touches; dx++) {
                    for (int dz = -EAVES; dz <= EAVES; dz++) {
                        if ((dx != 0 || dz != 0) && footprint.contains(x + dx, z + dz)) {
                            touches = true;
                            break;
                        }
                    }
                }
                if (!touches) {
                    continue;
                }
                // A cleaned notch is roof surface, not an outer eave; lowering
                // it to the wall top would punch a hole through the slope.
                if (clean.contains(x, z)) {
                    continue;
                }
                RoofPlan.Column column = new RoofPlan.Column(x, z);
                RoofPlan.RoofCell existing = cells.get(column);
                if (existing != null
                        && (existing.role() == RoofPlan.Role.GABLE_OVERHANG
                        || existing.role() == RoofPlan.Role.RIDGE_OVERHANG)) {
                    continue;
                }
                RoofPlan.RoofCell eave = new RoofPlan.RoofCell(wallTopY,
                        RoofPlan.Role.EAVE, null, eaveFacing(x, z, footprint));
                if (existing == null) {
                    cells.put(column, eave);
                } else if (existing.y() == wallTopY) {
                    if (existing.role() != RoofPlan.Role.EAVE) {
                        continue;
                    }
                } else if (existing.y() > wallTopY) {
                    // The top surface may belong to a higher stacked roof; the
                    // lower eave layer is still part of the visible silhouette.
                    addExtra(extraCells, column, eave);
                } else {
                    continue;
                }
                eaveBuilder.add(new RectInt(x, x + 1, z, z + 1));
            }
        }

        CellSet.Builder flatBuilder = CellSet.builder();
        for (CellSet.Cell cell : footprint) {
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            RoofPlan.RoofCell surface = cells.get(column);
            if (surface == null || surface.y() < baseY) {
                cells.put(column, new RoofPlan.RoofCell(baseY,
                        RoofPlan.Role.FLAT_COVER, null, null));
                flatBuilder.add(new RectInt(cell.x(), cell.x() + 1,
                        cell.z(), cell.z() + 1));
            }
        }

        // A flat cover is not a slope: its outer boundary must not grow stairs
        // or overhangs. Drop boundary layers that touch only flat cover, while
        // keeping a layer that also serves a real slope column.
        CellSet slopeColumns = footprint.difference(flatBuilder.build());
        Boundary boundary = dropFlatOnlyBoundary(
                footprint, cells, extraCells, eaveBuilder.build(),
                overhangBuilder.build(), slopeColumns);

        CellSet atticFloor = atticArea.difference(atticHoles).intersection(footprint);
        List<RoofPlan.GableFill> gableFills = gableFills(footprint, cells, pieces, baseY);

        List<RoofPlan.GableWindow> windows = gableWindows(
                footprint, cells, pieces, baseY, rootSeed);
        return new RoofPlan(footprint, wallTopY, pieces, cells, extraCells,
                boundary.eaveCells().difference(boundary.overhangCells()),
                flatBuilder.build(), atticFloor, gableFills, windows);
    }

    /**
     * Extends the final slope surface one cell past each exterior gable end.
     * This is the tile overhang itself, not a separate ridge cap or a stair
     * ring: every outside cell keeps the height and facing of its inside
     * neighbour, so the overhang is supported and continuous.
     */
    private static void addGableOverhang(
            RoofPlan.Piece piece, CellSet footprint,
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, List<RoofPlan.RoofCell>> extraCells,
            CellSet.Builder overhang) {
        RectInt rect = piece.rect();
        boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
        int perp0 = alongX ? rect.z0() : rect.x0();
        int perp1 = alongX ? rect.z1() : rect.x1();
        for (int end = 0; end < 2; end++) {
            boolean low = end == 0;
            int fixed = alongX
                    ? (low ? rect.x0() : rect.x1() - 1)
                    : (low ? rect.z0() : rect.z1() - 1);
            int outside = low ? fixed - 1 : fixed + 1;
            // The gable end also owns the perpendicular eave rows (one row past
            // each rect side). Those rows must overhang too, otherwise the end
            // face is one cell short at its outer corners.
            for (int v = perp0 - EAVES; v < perp1 + EAVES; v++) {
                int fixedX = alongX ? fixed : v;
                int fixedZ = alongX ? v : fixed;
                int x = alongX ? outside : v;
                int z = alongX ? v : outside;
                if (footprint.contains(x, z)) {
                    continue;
                }
                RoofPlan.RoofCell inside = cells.get(new RoofPlan.Column(fixedX, fixedZ));
                if (inside == null || inside.y() < piece.baseY() - 1) {
                    continue;
                }
                RoofPlan.Column target = new RoofPlan.Column(x, z);
                RoofPlan.RoofCell existing = cells.get(target);
                RoofPlan.Role role = inside.role() == RoofPlan.Role.RIDGE
                        ? RoofPlan.Role.RIDGE_OVERHANG
                        : RoofPlan.Role.GABLE_OVERHANG;
                RoofPlan.RoofCell layer = new RoofPlan.RoofCell(
                        inside.y(), role, inside.owner(), inside.facing());
                if (existing == null) {
                    cells.put(target, layer);
                } else if (existing.y() == inside.y()) {
                    // At the same height only a plain eave can be upgraded; a
                    // real slope cell at that row wins.
                    if (existing.role() != RoofPlan.Role.EAVE) {
                        continue;
                    }
                    cells.put(target, layer);
                } else if (existing.y() > inside.y()) {
                    // The higher stacked roof keeps the top-surface query, but
                    // this lower gable edge is still visible from outside.
                    addExtra(extraCells, target, layer);
                } else {
                    continue;
                }
                overhang.add(new RectInt(x, x + 1, z, z + 1));
            }
        }
    }

    private record Boundary(CellSet eaveCells, CellSet overhangCells) {
    }

    /**
     * Adds a lower roof layer without disturbing the top-surface query. The
     * same column may carry several heights when one piece is stacked under
     * another; coverage, windows and gable fills keep reading {@code cells}.
     */
    private static void addExtra(
            Map<RoofPlan.Column, List<RoofPlan.RoofCell>> extraCells,
            RoofPlan.Column column, RoofPlan.RoofCell layer) {
        List<RoofPlan.RoofCell> layers =
                extraCells.computeIfAbsent(column, ignored -> new ArrayList<>());
        for (RoofPlan.RoofCell existing : layers) {
            if (existing.y() == layer.y()) {
                return;
            }
        }
        layers.add(layer);
    }

    /**
     * Flat covers have no slope, so their outer ring must not contain eave or
     * overhang stairs. A ring cell is kept when any of its eight neighbours is
     * a real slope column; otherwise every eave/overhang layer there is
     * removed. Slab flat covers themselves stay in the footprint.
     */
    private static Boundary dropFlatOnlyBoundary(
            CellSet footprint, Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, List<RoofPlan.RoofCell>> extraCells,
            CellSet eaveCells, CellSet overhangCells, CellSet slopeColumns) {
        java.util.TreeSet<RoofPlan.Column> boundary = new java.util.TreeSet<>();
        for (CellSet.Cell cell : eaveCells) {
            boundary.add(new RoofPlan.Column(cell.x(), cell.z()));
        }
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : cells.entrySet()) {
            RoofPlan.Column column = entry.getKey();
            if (!footprint.contains(column.x(), column.z())
                    && entry.getValue().role() == RoofPlan.Role.EAVE) {
                boundary.add(column);
            }
        }

        for (RoofPlan.Column column : boundary) {
            if (footprint.contains(column.x(), column.z())
                    || touchesSlope(column, slopeColumns)
                    || touchesOverhang(column, overhangCells)) {
                continue;
            }
            RoofPlan.RoofCell primary = cells.get(column);
            if (primary != null && primary.role() == RoofPlan.Role.EAVE) {
                cells.remove(column);
            }
            List<RoofPlan.RoofCell> layers = extraCells.get(column);
            if (layers != null) {
                layers.removeIf(layer -> layer.role() == RoofPlan.Role.EAVE);
                if (layers.isEmpty()) {
                    extraCells.remove(column);
                }
            }
        }
        return new Boundary(keepBoundary(eaveCells, slopeColumns, overhangCells),
                overhangCells);
    }

    private static CellSet keepBoundary(
            CellSet boundary, CellSet slopeColumns, CellSet overhangCells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : boundary) {
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            if (touchesSlope(column, slopeColumns)
                    || touchesOverhang(column, overhangCells)) {
                builder.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
        }
        return builder.build();
    }

    private static boolean touchesSlope(RoofPlan.Column column, CellSet slopeColumns) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if ((dx != 0 || dz != 0)
                        && slopeColumns.contains(column.x() + dx, column.z() + dz)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** An eave next to a gable overhang is the continuation of that roof edge. */
    private static boolean touchesOverhang(
            RoofPlan.Column column, CellSet overhangCells) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if ((dx != 0 || dz != 0)
                        && overhangCells.contains(column.x() + dx, column.z() + dz)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Direction from an eave cell toward the roof it supports. */
    private static Direction eaveFacing(int x, int z, CellSet footprint) {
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
        return Direction.NORTH;
    }

    /**
     * Window top follows the middle of the gable, one or two rows lower than
     * the old fixed row. A face of six or more columns is large enough to drop
     * two rows; a shorter face only drops one, so a small gable is not opened
     * all the way to its ridge.
     */
    static int gableWindowFromY(int baseY, int faceSize) {
        return baseY + 2 - (faceSize >= 6 ? 2 : 1);
    }

    /**
     * Places at most one centred window on each exterior gable end. The
     * decision and the parity are derived from the root seed and the end's
     * coordinates, so a rebuild with the same seed is identical.
     */
    private static List<RoofPlan.GableWindow> gableWindows(
            CellSet footprint, Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            List<RoofPlan.Piece> pieces, int baseY, long rootSeed) {
        List<RoofPlan.GableWindow> windows = new ArrayList<>();
        HashSet<RoofPlan.Column> used = new HashSet<>();
        for (RoofPlan.Piece piece : pieces) {
            RectInt rect = piece.rect();
            boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
            int perp0 = alongX ? rect.z0() : rect.x0();
            int perp1 = alongX ? rect.z1() : rect.x1();
            for (int end = 0; end < 2; end++) {
                boolean low = end == 0;
                int fixed = alongX
                        ? (low ? rect.x0() : rect.x1() - 1)
                        : (low ? rect.z0() : rect.z1() - 1);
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
                    if (surface == null || surface.y() - 1 < fromY + 1) {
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
                        "roof.gable.window." + piece.ridgeAxis() + "." + fixed
                                + "." + perp0 + "." + perp1);
                if (Long.remainderUnsigned(decision, 100L) >= 55L) {
                    continue;
                }
                windows.add(new RoofPlan.GableWindow(windowCells, fromY, 2));
                used.addAll(windowCells);
            }
        }
        return windows;
    }

    /**
     * Gable fill follows the final height field of every exterior end face, not
     * only the fixed ends of the main piece. At an exterior end the fill follows
     * the final surface; at an interior end it stops below the neighbouring
     * roof cell, so the wall is closed without rising over another slope.
     */
    private static List<RoofPlan.GableFill> gableFills(
            CellSet footprint, Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            List<RoofPlan.Piece> pieces, int baseY) {
        TreeMap<RoofPlan.Column, Integer> tops = new TreeMap<>();
        for (RoofPlan.Piece piece : pieces) {
            RectInt rect = piece.rect();
            boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
            int perp0 = alongX ? rect.z0() : rect.x0();
            int perp1 = alongX ? rect.z1() : rect.x1();
            for (int end = 0; end < 2; end++) {
                boolean low = end == 0;
                int fixed = alongX
                        ? (low ? rect.x0() : rect.x1() - 1)
                        : (low ? rect.z0() : rect.z1() - 1);
                int outside = low ? fixed - 1 : fixed + 1;
                for (int v = perp0; v < perp1; v++) {
                    int fixedX = alongX ? fixed : v;
                    int fixedZ = alongX ? v : fixed;
                    int x = alongX ? outside : v;
                    int z = alongX ? v : outside;
                    if (!footprint.contains(fixedX, fixedZ)) {
                        continue;
                    }
                    RoofPlan.RoofCell surface = cells.get(
                            new RoofPlan.Column(fixedX, fixedZ));
                    if (surface == null || surface.y() <= baseY) {
                        continue;
                    }
                    int top = surface.y() - 1;
                    if (footprint.contains(x, z)) {
                        // Interior end: close the wall up to this face's own
                        // final surface. A lower neighbouring roof must not
                        // pull the gable down; the fill is one column beside
                        // that roof, not inside it.
                        RoofPlan.RoofCell other = cells.get(new RoofPlan.Column(x, z));
                        if (other == null) {
                            continue;
                        }
                    }
                    if (top >= baseY) {
                        tops.merge(new RoofPlan.Column(fixedX, fixedZ), top, Math::max);
                    }
                }
            }
        }
        List<RoofPlan.GableFill> fills = new ArrayList<>();
        for (Map.Entry<RoofPlan.Column, Integer> entry : tops.entrySet()) {
            fills.add(new RoofPlan.GableFill(entry.getKey(), baseY, entry.getValue()));
        }
        return fills;
    }

    private static RoofPlan.Piece wing(
            RectInt rect, RoofPlan.Piece main, int baseY) {
        RoofPlan.RidgeAxis axis = directionTo(main.rect(), rect);
        RoofPlan.Piece wing = piece(rect, axis, RoofPlan.PieceRole.WING, baseY,
                slopeDomain(rect, axis));
        if (wing.ridgeY() > main.ridgeY() - 1) {
            return null;
        }
        CellSet extension = extensionIntoMain(wing, main);
        return piece(rect, axis, RoofPlan.PieceRole.WING, baseY,
                wing.domain().union(extension));
    }

    /** Ridge axis points from the wing toward the main rectangle. */
    private static RoofPlan.RidgeAxis directionTo(RectInt main, RectInt wing) {
        double mainX = (main.x0() + main.x1() - 1) / 2.0;
        double mainZ = (main.z0() + main.z1() - 1) / 2.0;
        double wingX = (wing.x0() + wing.x1() - 1) / 2.0;
        double wingZ = (wing.z0() + wing.z1() - 1) / 2.0;
        return Math.abs(mainX - wingX) >= Math.abs(mainZ - wingZ)
                ? RoofPlan.RidgeAxis.X : RoofPlan.RidgeAxis.Z;
    }

    private static RoofPlan.Piece piece(
            RectInt rect, RoofPlan.RidgeAxis axis, RoofPlan.PieceRole role,
            int baseY, CellSet domain) {
        int v0 = axis == RoofPlan.RidgeAxis.X ? rect.z0() : rect.x0();
        int v1 = axis == RoofPlan.RidgeAxis.X ? rect.z1() : rect.x1();
        double ridgeLine = v0 + (v1 - v0 - 1) / 2.0;
        double halfSpan = (v1 - v0 - 1) / 2.0;
        return new RoofPlan.Piece(rect, axis, ridgeLine, halfSpan, baseY, PITCH, role, domain);
    }

    private static CellSet extensionIntoMain(RoofPlan.Piece wing, RoofPlan.Piece main) {
        RectInt wingRect = wing.rect();
        RectInt mainRect = main.rect();
        boolean alongX = wing.ridgeAxis() == RoofPlan.RidgeAxis.X;
        int wingAlong0 = alongX ? wingRect.x0() : wingRect.z0();
        int wingAlong1 = alongX ? wingRect.x1() : wingRect.z1();
        int wingPerp0 = alongX ? wingRect.z0() : wingRect.x0();
        int wingPerp1 = alongX ? wingRect.z1() : wingRect.x1();
        int mainAlong0 = alongX ? mainRect.x0() : mainRect.z0();
        int mainAlong1 = alongX ? mainRect.x1() : mainRect.z1();
        int mainPerp0 = alongX ? mainRect.z0() : mainRect.x0();
        int mainPerp1 = alongX ? mainRect.z1() : mainRect.x1();
        int perp0 = Math.max(wingPerp0, mainPerp0);
        int perp1 = Math.min(wingPerp1, mainPerp1);
        if (perp0 >= perp1) {
            return CellSet.of();
        }

        double wingCentre = (wingAlong0 + wingAlong1 - 1) / 2.0;
        int extension0;
        int extension1;
        if (wingCentre < main.ridgeLine()) {
            extension0 = wingAlong1;
            extension1 = Math.min(mainAlong1,
                    Math.max(extension0 + 1, (int) Math.floor(main.ridgeLine()) + 1));
        } else {
            extension1 = wingAlong0;
            extension0 = Math.max(mainAlong0,
                    Math.min(extension1 - 1, (int) Math.ceil(main.ridgeLine())));
        }
        if (extension0 >= extension1) {
            return CellSet.of();
        }
        RectInt extension = alongX
                ? new RectInt(extension0, extension1, perp0, perp1)
                : new RectInt(perp0, perp1, extension0, extension1);
        // A wing ridge that would stand above the main slope punches through
        // it. Keep only the extension cells where the wing sits at or below
        // the main surface, so the overlap reads as a valley, not a bump.
        CellSet.Builder kept = CellSet.builder();
        for (CellSet.Cell cell : CellSet.of(extension)) {
            int wingY = wing.idealHeightAt(cell.x(), cell.z());
            int mainY = main.heightAt(cell.x(), cell.z()).orElse(Integer.MIN_VALUE);
            if (wingY <= mainY) {
                kept.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
        }
        return kept.build();
    }

    private static CellSet slopeDomain(RectInt rect, RoofPlan.RidgeAxis axis) {
        CellSet.Builder builder = CellSet.builder();
        builder.add(rect);
        if (axis == RoofPlan.RidgeAxis.X) {
            builder.add(new RectInt(rect.x0(), rect.x1(), rect.z0() - EAVES, rect.z0()));
            builder.add(new RectInt(rect.x0(), rect.x1(), rect.z1(), rect.z1() + EAVES));
        } else {
            builder.add(new RectInt(rect.x0() - EAVES, rect.x0(), rect.z0(), rect.z1()));
            builder.add(new RectInt(rect.x1(), rect.x1() + EAVES, rect.z0(), rect.z1()));
        }
        return builder.build();
    }

    private static boolean adjacent(RectInt rect, List<RoofPlan.Piece> pieces) {
        for (RoofPlan.Piece piece : pieces) {
            if (rect.expand(1).intersects(piece.rect())) {
                return true;
            }
        }
        return false;
    }

    private static CellSet clean(CellSet raw) {
        RectInt scan = raw.bounds().orElseThrow().expand(EAVES);
        CellSet current = raw;
        for (int pass = 0; pass < 2; pass++) {
            CellSet.Builder filled = CellSet.builder();
            for (int z = scan.z0(); z < scan.z1(); z++) {
                for (int x = scan.x0(); x < scan.x1(); x++) {
                    if (!current.contains(x, z) && neighbours(current, x, z) >= 3) {
                        filled.add(new RectInt(x, x + 1, z, z + 1));
                    }
                }
            }
            current = current.union(filled.build());

            CellSet.Builder removed = CellSet.builder();
            for (CellSet.Cell cell : current) {
                if (neighbours(current, cell.x(), cell.z()) <= 1) {
                    removed.add(new RectInt(cell.x(), cell.x() + 1,
                            cell.z(), cell.z() + 1));
                }
            }
            current = current.difference(removed.build());
        }
        return current;
    }

    private static int neighbours(CellSet cells, int x, int z) {
        int count = 0;
        for (Direction side : SIDES) {
            if (cells.contains(x + side.getStepX(), z + side.getStepZ())) {
                count++;
            }
        }
        return count;
    }

    private static List<RectInt> decompose(CellSet clean, int limit) {
        CellSet remaining = clean;
        List<RectInt> rectangles = new ArrayList<>();
        while (rectangles.size() < limit) {
            RectInt rectangle = maximalRectangle(remaining);
            if (rectangle == null) {
                break;
            }
            rectangles.add(rectangle);
            remaining = remaining.difference(CellSet.of(rectangle));
        }
        return Collections.unmodifiableList(rectangles);
    }

    private static RectInt maximalRectangle(CellSet cells) {
        RectInt bounds = cells.bounds().orElse(null);
        if (bounds == null) {
            return null;
        }
        int width = bounds.width();
        int[] heights = new int[width];
        RectInt best = null;
        int[] stack = new int[width + 1];
        for (int z = bounds.z0(); z < bounds.z1(); z++) {
            for (int i = 0; i < width; i++) {
                int x = bounds.x0() + i;
                heights[i] = cells.contains(x, z) ? heights[i] + 1 : 0;
            }
            int top = 0;
            for (int i = 0; i <= width; i++) {
                int height = i == width ? 0 : heights[i];
                while (top > 0 && heights[stack[top - 1]] > height) {
                    int popped = heights[stack[--top]];
                    int left = top == 0 ? 0 : stack[top - 1] + 1;
                    RectInt candidate = new RectInt(bounds.x0() + left,
                            bounds.x0() + i, z - popped + 1, z + 1);
                    if (better(candidate, best)) {
                        best = candidate;
                    }
                }
                stack[top++] = i;
            }
        }
        return best;
    }

    private static boolean better(RectInt candidate, RectInt best) {
        if (best == null) {
            return true;
        }
        int byArea = Integer.compare(candidate.area(), best.area());
        if (byArea != 0) {
            return byArea > 0;
        }
        int byShort = Integer.compare(shortSide(candidate), shortSide(best));
        if (byShort != 0) {
            return byShort > 0;
        }
        int byLong = Integer.compare(longSide(candidate), longSide(best));
        if (byLong != 0) {
            return byLong > 0;
        }
        if (candidate.x0() != best.x0()) {
            return candidate.x0() < best.x0();
        }
        return candidate.z0() < best.z0();
    }

    private static int shortSide(RectInt rect) {
        return Math.min(rect.width(), rect.height());
    }

    private static int longSide(RectInt rect) {
        return Math.max(rect.width(), rect.height());
    }

    private static RoofPlan.RidgeAxis longAxis(RectInt rect) {
        return rect.width() >= rect.height() ? RoofPlan.RidgeAxis.X : RoofPlan.RidgeAxis.Z;
    }

    }