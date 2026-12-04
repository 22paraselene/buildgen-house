package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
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
                    Map.of(), Map.of(), CellSet.of(), CellSet.of(),
                    CellSet.of(), CellSet.of(), List.of(), List.of());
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
        }

        TreeMap<RoofPlan.Column, List<RoofPlan.RoofCell>> extraCells = new TreeMap<>();
        CellSet.Builder overhangBuilder = CellSet.builder();
        CellSet.Builder eaveBuilder = CellSet.builder();
        CellSet.Builder flatBuilder = CellSet.builder();
        CellSet.Builder replacedFlatBuilder = CellSet.builder();
        // Fill the flat lower roof before edge details: a slope piece that sits
        // above a flat area needs the flat cell to exist when it claims its own
        // eave. Otherwise the missing outside cell hides the eave entirely.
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
        for (RoofPlan.Piece piece : pieces) {
            addGableOverhang(piece, footprint, cells, extraCells, overhangBuilder);
        }
        for (RoofPlan.Piece piece : pieces) {
            addStackedEaves(piece, footprint, cells, extraCells,
                    eaveBuilder, replacedFlatBuilder);
        }
        CellSet overhang = overhangBuilder.build();

        // The outer contour is rebuilt from the footprint, not from whatever a
        // piece happened to put outside it. An earlier piece may already have a
        // higher cell on the ring; leaving it there is what breaks the eave line
        // where two roofs overlap. Only the gable overhang is allowed to keep a
        // surface height, because it is the roof edge itself.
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
                // A cleaned notch is roof surface only when a piece actually
                // covers it. If the piece budget skipped that column, treating
                // the cleaned cell as roof leaves a one-cell hole in the ring.
                if (clean.contains(x, z)
                        && cells.containsKey(new RoofPlan.Column(x, z))) {
                    continue;
                }
                RoofPlan.Column column = new RoofPlan.Column(x, z);
                RoofPlan.RoofCell existing = cells.get(column);
                if (existing != null
                        && (existing.role() == RoofPlan.Role.GABLE_OVERHANG
                        || existing.role() == RoofPlan.Role.RIDGE_OVERHANG)) {
                    // The gable end is a vertical end face, not an eave line.
                    // Adding a wall-top eave under this overhang would wrap a
                    // horizontal ring around the gable base. Side eaves keep
                    // the normal wall-top ring; stacked layers are added at
                    // their own surface height by addStackedEaves.
                    continue;
                }
                cells.put(column, new RoofPlan.RoofCell(wallTopY,
                        RoofPlan.Role.EAVE, null, eaveFacing(x, z, footprint, cells)));
                eaveBuilder.add(new RectInt(x, x + 1, z, z + 1));
            }
        }

        CellSet eaveCells = eaveBuilder.build().difference(overhang);
        CellSet.Builder flatEaveBuilder = CellSet.builder();
        Set<RoofPlan.Column> flatColumns = new TreeSet<>();
        for (CellSet.Cell cell : eaveCells) {
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            RoofPlan.RoofCell surface = cells.get(column);
            if (surface == null || surface.role() != RoofPlan.Role.EAVE) {
                continue;
            }
            if (!flatOnlyBoundary(column, footprint, cells)) {
                continue;
            }
            flatColumns.add(column);
            // The flat eave is a stair whose high side faces the flat surface.
            // eaveFacing already points inward; rewriting it here makes that
            // contract explicit for the placement layer and covers ring cells
            // that an overhang may have written with a slope facing.
            cells.put(column, new RoofPlan.RoofCell(surface.y(), surface.role(),
                    surface.owner(), flatEaveFacing(footprint, cell.x(), cell.z())));
        }
        for (Map.Entry<RoofPlan.Column, List<RoofPlan.RoofCell>> entry
                : extraCells.entrySet()) {
            RoofPlan.Column column = entry.getKey();
            if (!flatOnlyBoundary(column, footprint, cells)) {
                continue;
            }
            boolean touched = false;
            List<RoofPlan.RoofCell> layers = entry.getValue();
            for (int i = 0; i < layers.size(); i++) {
                RoofPlan.RoofCell layer = layers.get(i);
                if (layer.role() != RoofPlan.Role.EAVE) {
                    continue;
                }
                layers.set(i, new RoofPlan.RoofCell(layer.y(), layer.role(),
                        layer.owner(),
                        flatEaveFacing(footprint, column.x(), column.z())));
                touched = true;
            }
            if (touched) {
                flatColumns.add(column);
            }
        }
        for (RoofPlan.Column column : flatColumns) {
            flatEaveBuilder.add(new RectInt(column.x(), column.x() + 1,
                    column.z(), column.z() + 1));
        }
        retargetEaveFacings(cells, flatColumns);
        retargetValleyFacings(cells);
        resolveOpposedSeams(cells, extraCells);

        CellSet atticFloor = atticArea.difference(atticHoles).intersection(footprint);
        List<RoofPlan.GableFill> gableFills = gableFills(
                footprint, cells, pieces, wallTopY);

        List<RoofPlan.GableWindow> windows = gableWindows(
                footprint, cells, pieces, baseY, rootSeed);
        return new RoofPlan(footprint, wallTopY, pieces, cells, extraCells,
                eaveCells, flatEaveBuilder.build(),
                flatBuilder.build().difference(replacedFlatBuilder.build()),
                atticFloor, gableFills, windows);
    }

    /**
     * A valley stair must rise toward the higher of its two adjacent slopes.
     * The owner chosen to break the height tie can sit on the lower ridge, so
     * its slope facing may be wrong; the final height field is the authority.
     * Equal highest neighbours fall back to the fixed side order.
     */
    private static void retargetEaveFacings(
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Set<RoofPlan.Column> flatEaves) {
        List<RoofPlan.Column> eaves = new ArrayList<>();
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : cells.entrySet()) {
            if (entry.getValue().role() == RoofPlan.Role.EAVE
                    && !flatEaves.contains(entry.getKey())) {
                eaves.add(entry.getKey());
            }
        }
        for (RoofPlan.Column column : eaves) {
            RoofPlan.RoofCell eave = cells.get(column);
            Direction facing = highestNeighbourFacing(column, cells, eave.y());
            if (facing != null) {
                cells.put(column, new RoofPlan.RoofCell(eave.y(), eave.role(),
                        eave.owner(), facing));
            }
        }
    }

    private static void retargetValleyFacings(
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells) {
        List<RoofPlan.Column> valleys = new ArrayList<>();
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : cells.entrySet()) {
            if (entry.getValue().role() == RoofPlan.Role.VALLEY) {
                valleys.add(entry.getKey());
            }
        }
        for (RoofPlan.Column column : valleys) {
            RoofPlan.RoofCell valley = cells.get(column);
            int highest = valley.y();
            Direction facing = null;
            for (Direction side : SIDES) {
                RoofPlan.RoofCell neighbour = cells.get(new RoofPlan.Column(
                        column.x() + side.getStepX(),
                        column.z() + side.getStepZ()));
                if (neighbour != null && neighbour.y() > highest) {
                    highest = neighbour.y();
                    facing = side;
                }
            }
            if (facing != null) {
                cells.put(column, new RoofPlan.RoofCell(valley.y(),
                        valley.role(), valley.owner(), facing));
            }
        }
    }

    /**
     * Two stairs at the same height whose steps face into each other leave a
     * notch on the junction line. This happens where two equal-height pieces
     * meet at an upper-floor projection: each piece climbs toward the other, so
     * the seam is neither a ridge (backs meeting) nor a valley (feet meeting).
     * Turn the first column away from the seam; the other side then faces a
     * slope foot, which is the continuous valley form. Remove this pass if roof
     * pieces are ever raised to a real ridge at equal-height junctions.
     */
    private static void resolveOpposedSeams(
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            TreeMap<RoofPlan.Column, List<RoofPlan.RoofCell>> extraCells) {
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry
                : new ArrayList<>(cells.entrySet())) {
            RoofPlan.Column column = entry.getKey();
            RoofPlan.RoofCell cell = entry.getValue();
            RoofPlan.RoofCell fixed = seamFix(cells, extraCells, column, cell);
            if (fixed != cell) {
                cells.put(column, fixed);
            }
        }
        for (Map.Entry<RoofPlan.Column, List<RoofPlan.RoofCell>> entry
                : new ArrayList<>(extraCells.entrySet())) {
            List<RoofPlan.RoofCell> layers = entry.getValue();
            for (int i = 0; i < layers.size(); i++) {
                RoofPlan.RoofCell layer = layers.get(i);
                RoofPlan.RoofCell fixed = seamFix(cells, extraCells, entry.getKey(), layer);
                if (fixed != layer) {
                    layers.set(i, fixed);
                }
            }
        }
    }

    private static RoofPlan.RoofCell seamFix(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, List<RoofPlan.RoofCell>> extraCells,
            RoofPlan.Column column, RoofPlan.RoofCell cell) {
        if (cell.facing() == null) {
            return cell;
        }
        for (Direction side : SIDES) {
            RoofPlan.RoofCell other = surfaceAt(cells, extraCells,
                    column.x() + side.getStepX(), column.z() + side.getStepZ(), cell.y());
            if (other == null || !faces(cell, side)
                    || !faces(other, side.getOpposite())) {
                continue;
            }
            Direction away = side.getOpposite();
            Direction fixed = canFace(cells, extraCells, column, cell.y(), away)
                    ? away : null;
            if (fixed == null) {
                for (Direction candidate : SIDES) {
                    if (canFace(cells, extraCells, column, cell.y(), candidate)) {
                        fixed = candidate;
                        break;
                    }
                }
            }
            if (fixed != null) {
                cell = new RoofPlan.RoofCell(cell.y(), cell.role(), cell.owner(), fixed);
            }
        }
        return cell;
    }

    private static boolean faces(RoofPlan.RoofCell cell, Direction direction) {
        return cell.facing() != null && cell.facing().getName().equals(direction.getName());
    }

    private static boolean canFace(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, List<RoofPlan.RoofCell>> extraCells,
            RoofPlan.Column column, int y, Direction direction) {
        RoofPlan.RoofCell neighbour = surfaceAt(cells, extraCells,
                column.x() + direction.getStepX(),
                column.z() + direction.getStepZ(), y);
        return neighbour == null || !faces(neighbour, direction.getOpposite());
    }

    /**
     * The surface at one row. Main pieces win over stacked eave layers, as in
     * the placement order; a stack can carry a second stair at the same height.
     */
    private static RoofPlan.RoofCell surfaceAt(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, List<RoofPlan.RoofCell>> extraCells,
            int x, int z, int y) {
        RoofPlan.Column column = new RoofPlan.Column(x, z);
        RoofPlan.RoofCell surface = cells.get(column);
        if (surface != null && surface.y() == y) {
            return surface;
        }
        for (RoofPlan.RoofCell layer : extraCells.getOrDefault(column, List.of())) {
            if (layer.y() == y) {
                return layer;
            }
        }
        return null;
    }

    /**
     * A lower roof can continue under a higher piece. Its own edge then has no
     * outer contour to hang an eave from, so the high piece gets a second eave
     * at its surface height over the lower roof. This is the stacked layer,
     * distinct from the side eave ring at the wall top and from the gable end.
     */
    private static void addStackedEaves(
            RoofPlan.Piece piece, CellSet footprint,
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, List<RoofPlan.RoofCell>> extraCells,
            CellSet.Builder eaveBuilder, CellSet.Builder replacedFlat) {
        RectInt rect = piece.rect();
        for (int z = rect.z0(); z < rect.z1(); z++) {
            stackedEave(piece, footprint, cells, extraCells, eaveBuilder, replacedFlat,
                    rect.x0() - 1, z, rect.x0(), z);
            stackedEave(piece, footprint, cells, extraCells, eaveBuilder, replacedFlat,
                    rect.x1(), z, rect.x1() - 1, z);
        }
        for (int x = rect.x0(); x < rect.x1(); x++) {
            stackedEave(piece, footprint, cells, extraCells, eaveBuilder, replacedFlat,
                    x, rect.z0() - 1, x, rect.z0());
            stackedEave(piece, footprint, cells, extraCells, eaveBuilder, replacedFlat,
                    x, rect.z1(), x, rect.z1() - 1);
        }
    }

    private static void stackedEave(
            RoofPlan.Piece piece, CellSet footprint,
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, List<RoofPlan.RoofCell>> extraCells,
            CellSet.Builder eaveBuilder, CellSet.Builder replacedFlat,
            int outsideX, int outsideZ, int insideX, int insideZ) {
        if (!footprint.contains(outsideX, outsideZ)) {
            return;
        }
        RoofPlan.RoofCell inside = cells.get(new RoofPlan.Column(insideX, insideZ));
        RoofPlan.RoofCell outside = cells.get(new RoofPlan.Column(outsideX, outsideZ));
        if (inside == null || outside == null || inside.y() < piece.baseY()
                || outside.owner() == piece) {
            return;
        }
        if (inside.y() == outside.y()
                && outside.role() == RoofPlan.Role.FLAT_COVER
                && (inside.role() == RoofPlan.Role.SLOPE
                || inside.role() == RoofPlan.Role.RIDGE)) {
            // The slope foot and the flat roof below meet at the same Y. The
            // slope still owns a visible eave; replace the flat border cell
            // instead of placing two blocks at one position.
            RoofPlan.Column column = new RoofPlan.Column(outsideX, outsideZ);
            cells.put(column, new RoofPlan.RoofCell(inside.y(),
                    RoofPlan.Role.EAVE, piece, inside.facing()));
            eaveBuilder.add(new RectInt(outsideX, outsideX + 1,
                    outsideZ, outsideZ + 1));
            replacedFlat.add(new RectInt(outsideX, outsideX + 1,
                    outsideZ, outsideZ + 1));
            return;
        }
        if (inside.y() <= outside.y()) {
            return;
        }
        addExtra(extraCells, new RoofPlan.Column(outsideX, outsideZ),
                new RoofPlan.RoofCell(inside.y(), RoofPlan.Role.EAVE, piece,
                        inside.facing()));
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
            // Only the end face itself overhangs. Extending this loop over the
            // perpendicular eave rows turns the gable base into a ring of
            // GABLE_OVERHANG cells; the side eave ring already owns those
            // corners and keeps the normal eave line.
            for (int v = perp0; v < perp1; v++) {
                int fixedX = alongX ? fixed : v;
                int fixedZ = alongX ? v : fixed;
                int x = alongX ? outside : v;
                int z = alongX ? v : outside;
                if (footprint.contains(x, z)) {
                    continue;
                }
                RoofPlan.RoofCell inside = cells.get(new RoofPlan.Column(fixedX, fixedZ));
                if (inside == null || inside.y() < piece.baseY() - 1
                        || inside.role() == RoofPlan.Role.FLAT_COVER) {
                    continue;
                }
                RoofPlan.Column target = new RoofPlan.Column(x, z);
                RoofPlan.RoofCell existing = cells.get(target);
                RoofPlan.Role role = inside.role() == RoofPlan.Role.RIDGE
                        ? RoofPlan.Role.RIDGE_OVERHANG
                        : RoofPlan.Role.GABLE_OVERHANG;
                if (existing != null && existing.role() != RoofPlan.Role.EAVE) {
                    // A higher eave/overhang holds the top surface. The gable
                    // tile can still form a lower visible layer beneath it.
                    if (inside.y() < existing.y()) {
                        addExtra(extraCells, target, new RoofPlan.RoofCell(
                                inside.y(), role, inside.owner(), inside.facing()));
                    }
                    continue;
                }
                cells.put(target, new RoofPlan.RoofCell(
                        inside.y(), role, inside.owner(), inside.facing()));
                overhang.add(new RectInt(x, x + 1, z, z + 1));
            }
        }
    }

    /**
     * Direction from an eave cell toward the highest adjacent roof surface.
     * Presence alone is not enough at a convex corner: both sides may touch the
     * footprint, but only one continues higher toward a ridge. Flat cover only
     * wins when no slope neighbour sits at the same height.
     */
    private static Direction eaveFacing(
            int x, int z, CellSet footprint,
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells) {
        Direction best = highestNeighbourFacing(new RoofPlan.Column(x, z), cells,
                Integer.MIN_VALUE);
        return best != null ? best : eaveFacingPresence(x, z, footprint);
    }

    private static Direction highestNeighbourFacing(
            RoofPlan.Column column,
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, int minY) {
        Direction best = null;
        int bestY = Integer.MIN_VALUE;
        boolean bestFlat = true;
        for (Direction side : SIDES) {
            RoofPlan.Column neighbour = new RoofPlan.Column(
                    column.x() + side.getStepX(), column.z() + side.getStepZ());
            RoofPlan.RoofCell cell = cells.get(neighbour);
            if (cell == null || cell.role() == RoofPlan.Role.EAVE
                    || cell.y() < minY) {
                continue;
            }
            boolean flat = cell.role() == RoofPlan.Role.FLAT_COVER;
            if (cell.y() > bestY || (cell.y() == bestY && bestFlat && !flat)) {
                bestY = cell.y();
                best = side;
                bestFlat = flat;
            }
        }
        return best;
    }

    /** Direction from an eave cell toward the roof it supports. */
    private static Direction eaveFacingPresence(int x, int z, CellSet footprint) {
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
     * Facing for a flat-boundary eave stair. The ring cell is outside the
     * footprint, so the stair's high side must point at the flat surface.
     *
     * <p>At a convex corner the ring cell only touches the footprint
     * diagonally. The generic {@link #eaveFacing} fallback is NORTH there,
     * which points away from the roof at three of the four corners; the
     * diagonal checks pick an inward axis instead.</p>
     */
    static Direction flatEaveFacing(CellSet footprint, int x, int z) {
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
        return eaveFacingPresence(x, z, footprint);
    }

    /**
     * Adds a lower layer without touching {@link RoofPlan#cells}. Keeping the
     * same Y twice would place the same block from two sources.
     */
    private static void addExtra(
            Map<RoofPlan.Column, List<RoofPlan.RoofCell>> extraCells,
            RoofPlan.Column column, RoofPlan.RoofCell layer) {
        List<RoofPlan.RoofCell> layers = extraCells.computeIfAbsent(
                column, ignored -> new ArrayList<>());
        for (RoofPlan.RoofCell existing : layers) {
            if (existing.y() == layer.y()) {
                return;
            }
        }
        layers.add(layer);
        layers.sort(Comparator.comparingInt(RoofPlan.RoofCell::y).reversed());
    }

    /**
     * True when the eave only borders flat cover, so its stair must be a
     * flat-eave stair rather than part of a slope. Any slope/valley/overhang
     * within the eight neighbours means the eave serves a real roof and keeps
     * the normal slope facing.
     */
    private static boolean flatOnlyBoundary(
            RoofPlan.Column column, CellSet footprint,
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells) {
        boolean flat = false;
        for (int dx = -EAVES; dx <= EAVES; dx++) {
            for (int dz = -EAVES; dz <= EAVES; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                RoofPlan.RoofCell neighbour = cells.get(new RoofPlan.Column(
                        column.x() + dx, column.z() + dz));
                if (neighbour == null) {
                    continue;
                }
                switch (neighbour.role()) {
                    case SLOPE, RIDGE, VALLEY -> {
                        return false;
                    }
                    case FLAT_COVER -> flat = true;
                    default -> {
                        // A neighbouring overhang is a separate roof edge; it
                        // does not turn this flat eave into a slope eave.
                    }
                }
            }
        }
        return flat;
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
                    // One full gable row above the pane and one below it: the
                    // window may not touch the ridge/upper slope or the wall top.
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
                        "roof.gable.window." + piece.ridgeAxis() + "." + fixed
                                + "." + perp0 + "." + perp1);
                if (Long.remainderUnsigned(decision, 100L) >= 55L) {
                    continue;
                }
                windows.add(new RoofPlan.GableWindow(
                        windowCells, fromY, 2, piece.ridgeAxis()));
                used.addAll(windowCells);
            }
        }
        return windows;
    }

    /**
     * Keep the pane at least one row above the eave. Large faces need two rows
     * of clearance so the sill does not touch the wall top; the caller still
     * skips the window when the two-row opening does not fit.
     */
    static int gableWindowFromY(int baseY, int faceSize) {
        // baseY itself is the first roof row; baseY+1 would touch the slope foot.
        return baseY + (faceSize >= 8 ? 3 : 2);
    }

    /**
     * A gable face is every footprint column that touches the outside. Deriving
     * the face from piece ends leaves concave notches and diagonal corners open,
     * and starting above the wall top leaves a one-row slot under the eave.
     * The final height field is the only authority for the filling top.
     */
    private static List<RoofPlan.GableFill> gableFills(
            CellSet footprint, Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            List<RoofPlan.Piece> pieces, int wallTopY) {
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
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            RoofPlan.RoofCell surface = cells.get(column);
            if (surface == null || surface.y() <= wallTopY) {
                continue;
            }
            tops.put(column, surface.y() - 1);
        }
        // An interior end is a visible gable face where a lower wing meets the
        // main roof. The boundary scan cannot see it because the outward cell is
        // still footprint. It fills to its own surface too; clamping it to the
        // lower neighbour is exactly the missing top row the face showed.
        for (RoofPlan.Piece piece : pieces) {
            RectInt rect = piece.rect();
            boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
            int perp0 = alongX ? rect.z0() : rect.x0();
            int perp1 = alongX ? rect.z1() : rect.x1();
            for (int end = 0; end < 2; end++) {
                int fixed = alongX
                        ? (end == 0 ? rect.x0() : rect.x1() - 1)
                        : (end == 0 ? rect.z0() : rect.z1() - 1);
                int outside = end == 0 ? fixed - 1 : fixed + 1;
                for (int v = perp0; v < perp1; v++) {
                    int fixedX = alongX ? fixed : v;
                    int fixedZ = alongX ? v : fixed;
                    int outsideX = alongX ? outside : v;
                    int outsideZ = alongX ? v : outside;
                    if (!footprint.contains(fixedX, fixedZ)
                            || !footprint.contains(outsideX, outsideZ)) {
                        continue;
                    }
                    RoofPlan.RoofCell surface = cells.get(
                            new RoofPlan.Column(fixedX, fixedZ));
                    if (surface == null || surface.y() <= wallTopY) {
                        continue;
                    }
                    tops.merge(new RoofPlan.Column(fixedX, fixedZ),
                            surface.y() - 1, Math::max);
                }
            }
        }
        List<RoofPlan.GableFill> fills = new ArrayList<>();
        for (Map.Entry<RoofPlan.Column, Integer> entry : tops.entrySet()) {
            fills.add(new RoofPlan.GableFill(
                    entry.getKey(), wallTopY, entry.getValue()));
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
            extension1 = Math.min(mainAlong1, (int) Math.floor(main.ridgeLine()) + 1);
        } else {
            extension0 = Math.max(mainAlong0, (int) Math.ceil(main.ridgeLine()));
            extension1 = wingAlong0;
        }
        if (extension0 >= extension1) {
            return CellSet.of();
        }
        RectInt extension = alongX
                ? new RectInt(extension0, extension1, perp0, perp1)
                : new RectInt(perp0, perp1, extension0, extension1);
        return CellSet.of(extension);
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