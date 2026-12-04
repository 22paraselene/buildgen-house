package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
     * Single-slope apron over the exposed ground projection.
     *
     * <p>The exposed columns are merged into a few large rectangles first, and
     * only those rectangles get a slope. A cross or octagonal projection
     * therefore becomes a handful of wide planes instead of one stair per
     * exposed cell. Each exposed component picks one uphill side and shares it
     * across all of its rectangles, so stair facing stays uniform at rectangle
     * seams. Columns the merge leaves out keep a flush flat cover: they are
     * mostly one-cell leftovers, and a stair of their own would rebuild the
     * ragged step edge the merge removed.</p>
     *
     * <p>{@code uphill} only chooses the climb direction; {@code blocked} is
     * what the apron may not occupy. Callers pass only the upper structure as
     * uphill but pass the upper structure, posts and the terrace deck as
     * blocked, so the apron cannot write on a column another owner holds.</p>
     *
     * @param exposed ground columns not covered by the upper structure
     * @param uphill structure the apron climbs towards, normally the upper shell
     * @param blocked cells the apron must neither occupy nor treat as open sky
     * @param maxRise how many rows the surface may rise above {@code wallTopY}
     */
    public static RoofPlan apron(
            CellSet exposed, CellSet uphill, CellSet blocked, int wallTopY, int maxRise) {
        Objects.requireNonNull(exposed, "exposed");
        Objects.requireNonNull(uphill, "uphill");
        Objects.requireNonNull(blocked, "blocked");
        if (maxRise < 1) {
            throw new IllegalArgumentException("maxRise must be positive: " + maxRise);
        }
        CellSet footprint = exposed.difference(blocked);
        if (footprint.isEmpty()) {
            return new RoofPlan(footprint, wallTopY, List.of(), Map.of(), Map.of(),
                    CellSet.of(), CellSet.of(), CellSet.of(), CellSet.of(),
                    List.of(), List.of());
        }
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        CellSet.Builder eaves = CellSet.builder();
        for (CellSet component : footprint.components4()) {
            Direction up = uphillDirection(component, uphill);
            int low = lowCoordinate(component.bounds().orElseThrow(), up);
            List<RectInt> rectangles = mergedRectangles(component);
            CellSet sloped = cellsOf(rectangles);
            for (CellSet.Cell cell : component) {
                int rise = riseOf(cell, up, low, maxRise);
                RoofPlan.Role role = !sloped.contains(cell.x(), cell.z())
                        ? RoofPlan.Role.FLAT_COVER
                        : rise == 1 ? RoofPlan.Role.EAVE : RoofPlan.Role.SLOPE;
                cells.put(new RoofPlan.Column(cell.x(), cell.z()),
                        new RoofPlan.RoofCell(wallTopY + rise, role, null, up));
                if (role == RoofPlan.Role.EAVE) {
                    eaves.add(unit(cell));
                }
            }
            // One eave lip on the low edge of every rectangle that reaches the
            // component edge. Rectangles higher up the slope sit on a seam, and
            // a lip there would be a one-row cliff inside the roof.
            for (RectInt rect : rectangles) {
                if (rectLowCoordinate(rect, up) != low) {
                    continue;
                }
                Direction outward = up.getOpposite();
                for (int x = rect.x0(); x < rect.x1(); x++) {
                    for (int z = rect.z0(); z < rect.z1(); z++) {
                        int step = stepsFromLow(x, z, up, low);
                        if (step != 0) {
                            continue;
                        }
                        int lx = x + outward.getStepX();
                        int lz = z + outward.getStepZ();
                        if (footprint.contains(lx, lz) || blocked.contains(lx, lz)
                                || uphill.contains(lx, lz)
                                || cells.containsKey(new RoofPlan.Column(lx, lz))) {
                            continue;
                        }
                        cells.put(new RoofPlan.Column(lx, lz), new RoofPlan.RoofCell(
                                wallTopY + 1, RoofPlan.Role.EAVE, null, up));
                        eaves.add(new RectInt(lx, lx + 1, lz, lz + 1));
                    }
                }
            }
        }
        return new RoofPlan(footprint, wallTopY, List.of(), cells, Map.of(),
                eaves.build(), CellSet.of(), CellSet.of(),
                CellSet.of(), List.of(), List.of());
    }

    /**
     * Merges a ragged ground-storey projection into the few large rectangles
     * the apron may slope on. The cover is the greedy maximal-rectangle cover,
     * keeping only rectangles at least two cells wide: one-cell strips stay out
     * and are covered as flat leftovers, so the merge never produces a
     * one-cell-wide stair edge. The result is a subset of the input.
     */
    static CellSet mergeFootprint(CellSet footprint) {
        Objects.requireNonNull(footprint, "footprint");
        return cellsOf(mergedRectangles(footprint));
    }

    /** The kept maximal rectangles: disjoint, each short side at least two. */
    static List<RectInt> mergedRectangles(CellSet cells) {
        Objects.requireNonNull(cells, "cells");
        CellSet remaining = cells;
        List<RectInt> rectangles = new ArrayList<>();
        while (true) {
            RectInt rectangle = maximalRectangle(remaining);
            if (rectangle == null) {
                return List.copyOf(rectangles);
            }
            remaining = remaining.difference(CellSet.of(rectangle));
            if (shortSide(rectangle) >= 2 && rectangle.area() >= 4) {
                rectangles.add(rectangle);
            }
        }
    }

    private static CellSet cellsOf(List<RectInt> rectangles) {
        CellSet.Builder builder = CellSet.builder();
        for (RectInt rectangle : rectangles) {
            builder.add(rectangle);
        }
        return builder.build();
    }

    private static Direction uphillDirection(CellSet component, CellSet uphill) {
        Direction best = null;
        int bestCount = 0;
        for (Direction side : SIDES) {
            int count = 0;
            for (CellSet.Cell cell : component) {
                if (uphill.contains(cell.x() + side.getStepX(),
                        cell.z() + side.getStepZ())) {
                    count++;
                }
            }
            if (count > bestCount) {
                bestCount = count;
                best = side;
            }
        }
        // A component that touches no upper structure still needs a slope; the
        // first side keeps the plan deterministic instead of leaving it flat.
        return best == null ? SIDES[0] : best;
    }

    private static int lowCoordinate(RectInt bounds, Direction up) {
        return rectLowCoordinate(bounds, up);
    }

    private static int rectLowCoordinate(RectInt rect, Direction up) {
        return switch (up) {
            case NORTH -> rect.z1() - 1;
            case SOUTH -> rect.z0();
            case EAST -> rect.x0();
            case WEST -> rect.x1() - 1;
            default -> throw new IllegalArgumentException("horizontal side: " + up);
        };
    }

    private static int riseOf(CellSet.Cell cell, Direction up, int low, int maxRise) {
        return 1 + Math.min(stepsFromLow(cell.x(), cell.z(), up, low), maxRise - 1);
    }

    private static int stepsFromLow(int x, int z, Direction up, int low) {
        return switch (up) {
            case NORTH -> low - z;
            case SOUTH -> z - low;
            case EAST -> x - low;
            case WEST -> low - x;
            default -> throw new IllegalArgumentException("horizontal side: " + up);
        };
    }

    private static RectInt unit(CellSet.Cell cell) {
        return new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1);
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
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();

        // One continuous surface per piece. The rectangle is expanded one cell on
        // every side; the height at an expanded cell is the height of the nearest
        // rectangle column. The gable-end overhang therefore keeps the slope
        // height, while the side eave falls to wallTopY by the slope itself.
        for (RoofPlan.Piece piece : pieces) {
            RectInt rect = piece.rect();
            for (int x = rect.x0() - EAVES; x < rect.x1() + EAVES; x++) {
                for (int z = rect.z0() - EAVES; z < rect.z1() + EAVES; z++) {
                    RoofPlan.Column column = new RoofPlan.Column(x, z);
                    int y = expandedHeight(piece, x, z);
                    RoofPlan.RoofCell existing = cells.get(column);
                    if (existing == null || y > existing.y()) {
                        cells.put(column, new RoofPlan.RoofCell(y, null, piece, null));
                    }
                }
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

        // The expanded rectangles cover the ring around each piece; a diagonal
        // corner between two pieces can still be missed. Fill every outdoor cell
        // that touches the footprint at the wall top, never above it.
        RectInt bounds = footprint.bounds().orElseThrow();
        for (int x = bounds.x0() - EAVES; x <= bounds.x1(); x++) {
            for (int z = bounds.z0() - EAVES; z <= bounds.z1(); z++) {
                if (footprint.contains(x, z)
                        || cells.containsKey(new RoofPlan.Column(x, z))) {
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
                if (touches) {
                    cells.put(new RoofPlan.Column(x, z), new RoofPlan.RoofCell(
                            wallTopY, RoofPlan.Role.EAVE, null, null));
                }
            }
        }

        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> rawCells = new TreeMap<>(cells);
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry
                : rawCells.entrySet()) {
            cells.put(entry.getKey(), describeCell(rawCells, footprint, wallTopY,
                    entry.getKey(), entry.getValue()));
        }
        retargetValleyFacings(cells);

        CellSet.Builder eaveBuilder = CellSet.builder();
        CellSet.Builder flatEaveBuilder = CellSet.builder();
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : cells.entrySet()) {
            RoofPlan.Column column = entry.getKey();
            RoofPlan.RoofCell cell = entry.getValue();
            if (cell.role() == RoofPlan.Role.EAVE) {
                eaveBuilder.add(new RectInt(column.x(), column.x() + 1,
                        column.z(), column.z() + 1));
                if (flatOnlyBoundary(column, footprint, cells)) {
                    flatEaveBuilder.add(new RectInt(column.x(), column.x() + 1,
                            column.z(), column.z() + 1));
                }
            }
        }

        CellSet atticFloor = atticArea.difference(atticHoles).intersection(footprint);
        List<RoofPlan.GableFill> gableFills = gableFills(
                footprint, cells, pieces, wallTopY);
        List<RoofPlan.GableWindow> windows = gableWindows(
                footprint, cells, pieces, baseY, rootSeed);
        return new RoofPlan(footprint, wallTopY, pieces, cells, Map.of(),
                eaveBuilder.build(), flatEaveBuilder.build(), flatBuilder.build(),
                atticFloor, gableFills, windows);
    }

    private static int expandedHeight(RoofPlan.Piece piece, int x, int z) {
        RectInt rect = piece.rect();
        int cx = Math.max(rect.x0(), Math.min(x, rect.x1() - 1));
        int cz = Math.max(rect.z0(), Math.min(z, rect.z1() - 1));
        return piece.heightAt(cx, cz).orElseThrow();
    }

    private static RoofPlan.RoofCell describeCell(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, CellSet footprint,
            int wallTopY, RoofPlan.Column column, RoofPlan.RoofCell raw) {
        if (raw.owner() == null) {
            if (!footprint.contains(column.x(), column.z())) {
                return new RoofPlan.RoofCell(wallTopY, RoofPlan.Role.EAVE, null,
                        outsideEaveFacing(cells, footprint, column, wallTopY));
            }
            return raw;
        }
        if (raw.role() == RoofPlan.Role.FLAT_COVER) {
            return raw;
        }
        RoofPlan.Piece owner = raw.owner();
        RectInt rect = owner.rect();
        boolean outsideX = column.x() < rect.x0() || column.x() >= rect.x1();
        boolean outsideZ = column.z() < rect.z0() || column.z() >= rect.z1();
        if (!footprint.contains(column.x(), column.z()) && outsideX && outsideZ) {
            // A convex corner of the expanded rectangle has no roof plane of its
            // own; the side eave and the gable eave meet here at the wall top.
            return new RoofPlan.RoofCell(wallTopY, RoofPlan.Role.EAVE, owner,
                    outsideEaveFacing(cells, footprint, column, wallTopY));
        }
        int cx = Math.max(rect.x0(), Math.min(column.x(), rect.x1() - 1));
        int cz = Math.max(rect.z0(), Math.min(column.z(), rect.z1() - 1));
        int y = raw.y();
        if (!footprint.contains(column.x(), column.z())) {
            RoofPlan.Role role;
            if (y <= wallTopY) {
                role = RoofPlan.Role.EAVE;
            } else if (owner.isRidge(cx, cz)) {
                role = RoofPlan.Role.RIDGE_OVERHANG;
            } else {
                role = RoofPlan.Role.GABLE_OVERHANG;
            }
            Direction facing = outsideFacing(cells, footprint, column, y, role, owner);
            return new RoofPlan.RoofCell(y, role, owner, facing);
        }
        RoofPlan.Role role;
        if (owner.isRidge(cx, cz) && y == owner.ridgeY()) {
            role = RoofPlan.Role.RIDGE;
        } else if (higherNeighbours(cells, column, y) >= 2) {
            role = RoofPlan.Role.VALLEY;
        } else {
            role = RoofPlan.Role.SLOPE;
        }
        Direction facing = insideFacing(cells, column, y, role, owner);
        return new RoofPlan.RoofCell(y, role, owner, facing);
    }

    private static Direction outsideFacing(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, CellSet footprint,
            RoofPlan.Column column, int y, RoofPlan.Role role, RoofPlan.Piece owner) {
        if (role == RoofPlan.Role.RIDGE_OVERHANG) {
            return ridgeFacing(owner, column, y);
        }
        if (role == RoofPlan.Role.GABLE_OVERHANG) {
            RoofPlan.Column inside = new RoofPlan.Column(
                    clampToRect(column.x(), owner.rect().x0(), owner.rect().x1()),
                    clampToRect(column.z(), owner.rect().z0(), owner.rect().z1()));
            RoofPlan.RoofCell source = cells.get(inside);
            if (source != null && source.facing() != null) {
                return source.facing();
            }
        }
        Direction facing = highestFacing(cells, column, y);
        if (facing != null) {
            return facing;
        }
        return flatEaveFacing(footprint, column.x(), column.z());
    }

    private static Direction insideFacing(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, RoofPlan.Column column,
            int y, RoofPlan.Role role, RoofPlan.Piece owner) {
        if (role == RoofPlan.Role.RIDGE) {
            return ridgeFacing(owner, column, y);
        }
        Direction facing = highestFacing(cells, column, y);
        if (facing != null) {
            return facing;
        }
        Direction equal = equalFacing(cells, column, y);
        if (equal != null) {
            return equal;
        }
        if (role == RoofPlan.Role.VALLEY) {
            return Direction.NORTH;
        }
        return Direction.NORTH;
    }

    private static Direction ridgeFacing(
            RoofPlan.Piece owner, RoofPlan.Column column, int y) {
        if (owner.ridgeWidth() == 1) {
            return null;
        }
        if (owner.ridgeAxis() == RoofPlan.RidgeAxis.X) {
            if (column.z() < owner.ridgeLine()) {
                return Direction.SOUTH;
            }
            if (column.z() > owner.ridgeLine()) {
                return Direction.NORTH;
            }
            return null;
        }
        if (column.x() < owner.ridgeLine()) {
            return Direction.EAST;
        }
        if (column.x() > owner.ridgeLine()) {
            return Direction.WEST;
        }
        return null;
    }

    private static int higherNeighbours(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            RoofPlan.Column column, int y) {
        int higher = 0;
        for (Direction side : SIDES) {
            RoofPlan.RoofCell neighbour = cells.get(new RoofPlan.Column(
                    column.x() + side.getStepX(), column.z() + side.getStepZ()));
            if (neighbour != null && neighbour.y() > y) {
                higher++;
            }
        }
        return higher;
    }

    private static Direction highestFacing(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            RoofPlan.Column column, int y) {
        Direction best = null;
        int bestY = y;
        for (Direction side : SIDES) {
            RoofPlan.RoofCell neighbour = cells.get(new RoofPlan.Column(
                    column.x() + side.getStepX(), column.z() + side.getStepZ()));
            if (neighbour != null && neighbour.y() > bestY) {
                bestY = neighbour.y();
                best = side;
            }
        }
        return best;
    }

    private static Direction equalFacing(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            RoofPlan.Column column, int y) {
        for (Direction side : SIDES) {
            RoofPlan.RoofCell neighbour = cells.get(new RoofPlan.Column(
                    column.x() + side.getStepX(), column.z() + side.getStepZ()));
            if (neighbour != null && neighbour.y() == y) {
                return side;
            }
        }
        return null;
    }

    private static Direction outsideEaveFacing(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, CellSet footprint,
            RoofPlan.Column column, int wallTopY) {
        Direction highest = highestFacing(cells, column, wallTopY);
        return highest != null
                ? highest : flatEaveFacing(footprint, column.x(), column.z());
    }

    private static int clampToRect(int value, int low, int highExclusive) {
        return Math.max(low, Math.min(value, highExclusive - 1));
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
                boolean diagonal = dx != 0 && dz != 0;
                RoofPlan.RoofCell neighbour = cells.get(new RoofPlan.Column(
                        column.x() + dx, column.z() + dz));
                if (neighbour == null) {
                    continue;
                }
                switch (neighbour.role()) {
                    case SLOPE, RIDGE, VALLEY -> {
                        if (!diagonal) {
                            return false;
                        }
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