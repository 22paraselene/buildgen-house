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
import java.util.Optional;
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
        return generateCore(footprint, footprint.union(orthogonalRing(footprint)),
                wallTopY, atticArea, atticHoles, rootSeed);
    }

    /**
     * Roof divided by the room/CSG projection of one storey.
     *
     * <p>The caller passes the union of the room CSG solids, not a wall ring,
     * and the rooms of that storey. Every room box or maximal envelope segment
     * becomes its own piece; the piece expands one cell on its slope sides for
     * the eave. Notches, L/T corners and deck holes stay open because no piece
     * spans them.</p>
     */
    public static RoofPlan generateRectangular(
            CellSet solid, List<RoomPlan> rooms, CellSet atticArea, CellSet atticHoles,
            int wallTopY, long rootSeed) {
        Objects.requireNonNull(solid, "solid");
        Objects.requireNonNull(rooms, "rooms");
        if (solid.isEmpty()) {
            return generateCore(solid, CellSet.of(), wallTopY, atticArea, atticHoles,
                    rootSeed);
        }
        // The roof is divided by the real room/CSG projection, not by one
        // bounding rectangle. Each piece keeps its own footprint and eave;
        // rooms that meet at a notch stay separate instead of being filled.
        List<RectInt> rects = roomRectangles(solid, rooms);
        if (rects.isEmpty()) {
            return generateCore(solid, CellSet.of(), wallTopY, atticArea, atticHoles,
                    rootSeed);
        }
        rects.sort((a, b) -> Integer.compare(b.area(), a.area()));
        int baseY = wallTopY + 1;
        List<RoofPlan.Piece> pieces = new ArrayList<>();
        RectInt mainRect = rects.get(0);
        pieces.add(piece(mainRect, longAxis(mainRect), RoofPlan.PieceRole.MAIN, baseY,
                slopeDomain(mainRect, longAxis(mainRect))));
        for (int i = 1; i < rects.size(); i++) {
            RectInt rect = rects.get(i);
            RoofPlan.RidgeAxis axis = directionTo(mainRect, rect);
            pieces.add(piece(rect, axis, RoofPlan.PieceRole.WING, baseY,
                    slopeDomain(rect, axis)));
        }
        CellSet target = CellSet.of();
        for (RoofPlan.Piece piece : pieces) {
            target = target.union(piece.domain());
        }
        return assemble(solid, solid, target, wallTopY, pieces, atticArea,
                atticHoles, rootSeed);
    }

    /**
     * Decomposes the actual room/CSG projection into disjoint roof segments.
     * A rectangular room contributes its solid box; a carved room contributes
     * the maximal rectangles of its envelope band. Any solid not covered by a
     * room (stair core, posts) is added back as a small leftover segment.
     */
    private static List<RectInt> roomRectangles(CellSet solid, List<RoomPlan> rooms) {
        List<RectInt> rects = new ArrayList<>();
        CellSet covered = CellSet.of();
        for (RoomPlan room : rooms) {
            Optional<RectInt> bounds = room.bounds();
            if (bounds.isEmpty()) {
                continue;
            }
            RectInt rect = bounds.get();
            CellSet envelope = room.envelopeCells();
            if (envelope.isEmpty()) {
                continue;
            }
            if (room.cells().size() == rect.area()) {
                RectInt outer = new RectInt(rect.x0() - 1, rect.x1() + 1,
                        rect.z0() - 1, rect.z1() + 1);
                rects.add(outer);
                covered = covered.union(CellSet.of(outer));
            } else {
                for (RectInt part : decompose(envelope, 16)) {
                    if (shortSide(part) < 2) {
                        continue;
                    }
                    rects.add(part);
                    covered = covered.union(CellSet.of(part));
                }
            }
        }
        CellSet remaining = solid.difference(covered);
        for (RectInt part : decompose(remaining, 16)) {
            rects.add(part);
        }
        return rects;
    }

    /**
     * The one-cell-expanded bounding rectangle of a solid projection.
     *
     * <p>An empty projection stays empty. The rectangle is inclusive of every
     * solid column plus one eave cell on each side; callers that need the raw
     * solid keep their own copy.</p>
     */
    public static CellSet rectangularEnvelope(CellSet solid) {
        Objects.requireNonNull(solid, "solid");
        Optional<RectInt> bounds = solid.bounds();
        if (bounds.isEmpty()) {
            return CellSet.of();
        }
        RectInt rect = bounds.get();
        return CellSet.of(new RectInt(rect.x0() - EAVES, rect.x1() + EAVES,
                rect.z0() - EAVES, rect.z1() + EAVES));
    }

    private static RoofPlan generateCore(
            CellSet footprint, CellSet target, int wallTopY,
            CellSet atticArea, CellSet atticHoles, long rootSeed) {
        Objects.requireNonNull(footprint, "footprint");
        Objects.requireNonNull(target, "target");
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
        } else {
            // A footprint too small or too narrow for a six-cell main piece still
            // needs a real slope: one main gable over the whole clean outline.
            // Otherwise assemble would have no plane at all and the roof would
            // collapse to a flat ring, which is exactly the cover this pass bans.
            RectInt whole = footprint.bounds().orElseThrow();
            pieces.add(piece(whole, longAxis(whole), RoofPlan.PieceRole.MAIN, baseY,
                    slopeDomain(whole, longAxis(whole))));
        }
        return assemble(footprint, footprint, target, wallTopY, pieces, atticArea,
                atticHoles, rootSeed);
    }

    /**
     * Single-slope apron over the exposed ground projection.
     *
     * <p>Each exposed component climbs from its own low edge, so a cross or
     * octagonal projection keeps one uphill side and a uniform stair facing
     * across the whole component instead of restarting per cell. A column with
     * no same-height lateral neighbour is a one-cell fin and is dropped; the
     * remaining columns all take the same rise, never a flat lid.</p>
     *
     * <p>{@code uphill} only chooses the climb direction; {@code blocked} is
     * what the apron may not occupy. Callers pass only the upper structure as
     * uphill but pass the upper structure, posts and the terrace deck as
     * blocked, so the apron cannot write on a column another owner holds.</p>
     *
     * @param exposed ground columns not covered by the upper structure
     * @param uphill structure the apron climbs towards, normally the upper shell
     * @param blocked cells the apron must neither occupy nor treat as open sky
     * @param deck terrace cells cut out of the apron; the roof rim touching
     *         the hole becomes an eave so the deck edge is closed
     * @param maxRise how many rows the surface may rise above {@code wallTopY}
     */
    public static RoofPlan apron(
            CellSet exposed, CellSet uphill, CellSet blocked, int wallTopY, int maxRise) {
        return apron(exposed, uphill, blocked, CellSet.of(), wallTopY, maxRise);
    }

    public static RoofPlan apron(
            CellSet exposed, CellSet uphill, CellSet blocked, CellSet deck,
            int wallTopY, int maxRise) {
        Objects.requireNonNull(exposed, "exposed");
        Objects.requireNonNull(uphill, "uphill");
        Objects.requireNonNull(blocked, "blocked");
        Objects.requireNonNull(deck, "deck");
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
        CellSet.Builder trimmedEaves = CellSet.builder();
        for (CellSet component : footprint.components4()) {
            Direction up = uphillDirection(component, uphill);
            int low = lowCoordinate(component.bounds().orElseThrow(), up);
            for (CellSet.Cell cell : component) {
                int rise = riseOf(cell, up, low, maxRise);
                RoofPlan.Role role = rise == 1
                        ? RoofPlan.Role.EAVE : RoofPlan.Role.SLOPE;
                cells.put(new RoofPlan.Column(cell.x(), cell.z()),
                        new RoofPlan.RoofCell(wallTopY + rise, role, null, up));
                if (role == RoofPlan.Role.EAVE) {
                    eaves.add(unit(cell));
                }
            }
            // One eave lip outside every low-edge column of the component. The
            // lip follows the actual low edge instead of rectangle boundaries,
            // so a merged-away strip cannot leave a gap in the eave.
            Direction outward = up.getOpposite();
            for (CellSet.Cell cell : component) {
                if (stepsFromLow(cell.x(), cell.z(), up, low) != 0) {
                    continue;
                }
                int lx = cell.x() + outward.getStepX();
                int lz = cell.z() + outward.getStepZ();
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
        // A stair row must span at least two cells wide. A column with no
        // same-height lateral neighbour has nowhere to run and would show up
        // as a one-cell fin on the roof; drop the fin instead of tiling it flat.
        for (RoofPlan.Column column : List.copyOf(cells.keySet())) {
            RoofPlan.RoofCell roof = cells.get(column);
            if (roof.role() != RoofPlan.Role.EAVE && roof.role() != RoofPlan.Role.SLOPE) {
                continue;
            }
            Direction facing = roof.facing();
            if (facing == null) {
                continue;
            }
            Direction left = facing.getClockWise();
            Direction right = facing.getCounterClockWise();
            boolean leftRun = sameStair(cells, column, left, roof.y());
            boolean rightRun = sameStair(cells, column, right, roof.y());
            if (!leftRun && !rightRun) {
                cells.remove(column);
                trimmedEaves.add(new RectInt(column.x(), column.x() + 1,
                        column.z(), column.z() + 1));
            }
        }
        // The deck is cut out of the apron and the hole edge is a roof border.
        // Every footprint column touching the deck becomes an eave at its own
        // slope height, with the stair facing the hole; the cut rim then reads
        // as a trim instead of an open slot around the terrace.
        for (CellSet.Cell cell : footprint) {
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            RoofPlan.RoofCell roof = cells.get(column);
            if (roof == null || roof.role() == RoofPlan.Role.EAVE) {
                continue;
            }
            for (Direction side : SIDES) {
                if (!deck.contains(cell.x() + side.getStepX(),
                        cell.z() + side.getStepZ())) {
                    continue;
                }
                cells.put(column, new RoofPlan.RoofCell(roof.y(),
                        RoofPlan.Role.EAVE, roof.owner(), side));
                eaves.add(unit(cell));
                break;
            }
        }
        return new RoofPlan(footprint, wallTopY, List.of(), cells, Map.of(),
                eaves.build().difference(trimmedEaves.build()), CellSet.of(), CellSet.of(),
                CellSet.of(), List.of(), List.of());
    }

    /**
     * Hip-like lower roof under a rectangular envelope.
     *
     * <p>The exposed ground projection is divided by the ground rooms first.
     * Each room/segment gets its own one-cell eave ring and its own inward
     * climb, so an L/T plan keeps its notch instead of being filled by one
     * building-wide rectangle. Upper-floor columns are skipped, but each
     * segment's visible outer eave is still written.</p>
     *
     * <p>A rectangular deck is cut out. Its boundary columns keep one wall-top
     * eave under the slab, and the first non-deck ring also falls to the wall
     * top, so the deck has a visible lower trim instead of an open gap.</p>
     */
    public static RoofPlan lowerRectPlan(
            CellSet groundSolid, CellSet upperBlocked, CellSet deck,
            List<RoomPlan> rooms, int wallTopY, int maxRise) {
        Objects.requireNonNull(groundSolid, "groundSolid");
        Objects.requireNonNull(upperBlocked, "upperBlocked");
        Objects.requireNonNull(deck, "deck");
        Objects.requireNonNull(rooms, "rooms");
        if (maxRise < 1) {
            throw new IllegalArgumentException("maxRise must be positive: " + maxRise);
        }
        List<RectInt> rects = roomRectangles(groundSolid, rooms);
        if (rects.isEmpty()) {
            return new RoofPlan(CellSet.of(), wallTopY, List.of(), Map.of(), Map.of(),
                    CellSet.of(), CellSet.of(), CellSet.of(), CellSet.of(),
                    List.of(), List.of());
        }
        CellSet footprint = CellSet.of();
        CellSet deckEdge = deckBoundary(deck);
        CellSet deckRing = ringOutside(deck);
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        TreeMap<RoofPlan.Column, List<RoofPlan.RoofCell>> extra = new TreeMap<>();
        CellSet.Builder eaves = CellSet.builder();
        for (RectInt solidRect : rects) {
            RectInt rect = new RectInt(solidRect.x0() - EAVES, solidRect.x1() + EAVES,
                    solidRect.z0() - EAVES, solidRect.z1() + EAVES);
            footprint = footprint.union(CellSet.of(rect));
            int halfSpan = Math.max(1, Math.min(rect.x1() - rect.x0(),
                    rect.z1() - rect.z0()) / 2);
            for (CellSet.Cell cell : CellSet.of(rect)) {
                int x = cell.x();
                int z = cell.z();
                RoofPlan.Column column = new RoofPlan.Column(x, z);
                if (upperBlocked.contains(x, z)) {
                    // The 2F body and its posts own this column. Each segment
                    // keeps its outline, but no roof block may enter the floor.
                    continue;
                }
                int distance = Math.min(Math.min(x - rect.x0(), rect.x1() - 1 - x),
                        Math.min(z - rect.z0(), rect.z1() - 1 - z));
                Direction outward = outwardSide(rect, x, z);
                if (deckEdge.contains(x, z)) {
                    // The slab covers this column; keep one eave directly under
                    // its rim so the deck has a visible lower trim.
                    extra.computeIfAbsent(column, key -> new ArrayList<>()).add(
                            new RoofPlan.RoofCell(wallTopY, RoofPlan.Role.EAVE, null,
                                    inwardFacing(deck, x, z)));
                    eaves.add(unit(cell));
                }
                if (deck.contains(x, z)) {
                    continue;
                }
                if (deckRing.contains(x, z)) {
                    mergeCell(cells, column, new RoofPlan.RoofCell(wallTopY,
                            RoofPlan.Role.EAVE, null, inwardFacing(deck, x, z)));
                    eaves.add(unit(cell));
                    continue;
                }
                if (distance == 0) {
                    mergeCell(cells, column, new RoofPlan.RoofCell(wallTopY,
                            RoofPlan.Role.EAVE, null, outward.getOpposite()));
                    eaves.add(unit(cell));
                } else {
                    int rise = 1 + (distance - 1) * (maxRise - 1)
                            / Math.max(1, halfSpan - 1);
                    mergeCell(cells, column, new RoofPlan.RoofCell(
                            wallTopY + Math.min(maxRise, rise),
                            RoofPlan.Role.SLOPE, null, outward.getOpposite()));
                }
            }
        }
        return new RoofPlan(footprint, wallTopY, List.of(), cells, extra,
                eaves.build(), CellSet.of(), CellSet.of(), CellSet.of(),
                List.of(), List.of());
    }

    /** Keeps the highest surface when two room segments overlap on a wall. */
    private static void mergeCell(
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            RoofPlan.Column column, RoofPlan.RoofCell candidate) {
        RoofPlan.RoofCell existing = cells.get(column);
        if (existing == null || candidate.y() > existing.y()) {
            cells.put(column, candidate);
        }
    }

    /** Deck columns that have at least one 4-neighbour outside the deck. */
    private static CellSet deckBoundary(CellSet deck) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : deck) {
            for (Direction side : SIDES) {
                if (!deck.contains(cell.x() + side.getStepX(),
                        cell.z() + side.getStepZ())) {
                    builder.add(unit(cell));
                    break;
                }
            }
        }
        return builder.build();
    }

    /** The 4-neighbour ring just outside a set, excluding the set itself. */
    private static CellSet ringOutside(CellSet cells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            for (Direction side : SIDES) {
                int x = cell.x() + side.getStepX();
                int z = cell.z() + side.getStepZ();
                if (!cells.contains(x, z)) {
                    builder.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
        }
        return builder.build();
    }

    /** Direction from an inside column toward the nearest rectangle edge. */
    private static Direction outwardSide(RectInt rect, int x, int z) {
        int west = x - rect.x0();
        int east = rect.x1() - 1 - x;
        int north = z - rect.z0();
        int south = rect.z1() - 1 - z;
        int nearest = Math.min(Math.min(west, east), Math.min(north, south));
        if (west == nearest) {
            return Direction.WEST;
        }
        if (east == nearest) {
            return Direction.EAST;
        }
        if (north == nearest) {
            return Direction.NORTH;
        }
        return Direction.SOUTH;
    }

    /** Direction from an outside column toward the adjacent set. */
    private static Direction inwardFacing(CellSet target, int x, int z) {
        for (Direction side : SIDES) {
            if (target.contains(x + side.getStepX(), z + side.getStepZ())) {
                return side;
            }
        }
        return Direction.NORTH;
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
            CellSet footprint, CellSet core, CellSet target, int wallTopY,
            List<RoofPlan.Piece> pieces, CellSet atticArea, CellSet atticHoles,
            long rootSeed) {
        int baseY = wallTopY + 1;
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();

        // One continuous surface per column, not per piece: the highest plane
        // among every piece that can reach the column wins. The plane extrapolates
        // one cell past its rectangle, so a side eave falls to wallTopY by the
        // same pitch and a gable end keeps the ridge height. A column outside
        // every plane is not invented as a flat cover.
        for (CellSet.Cell cell : target) {
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            RoofPlan.Piece best = null;
            int bestY = Integer.MIN_VALUE;
            for (RoofPlan.Piece piece : pieces) {
                OptionalInt height = surfaceHeight(piece, cell.x(), cell.z());
                if (height.isPresent() && (height.getAsInt() > bestY
                        || (height.getAsInt() == bestY && best != null
                                && !best.rect().contains(cell.x(), cell.z())
                                && piece.rect().contains(cell.x(), cell.z())))) {
                    bestY = height.getAsInt();
                    best = piece;
                }
            }
            if (best == null) {
                if (core.contains(cell.x(), cell.z())) {
                    cells.put(column, new RoofPlan.RoofCell(
                            baseY, RoofPlan.Role.EAVE, null, null));
                } else {
                    // The outer ring must stay closed even where no slope plane
                    // reaches (a notch between two pieces). This is an eave at
                    // the wall top, never a flat cover over the footprint.
                    cells.put(column, new RoofPlan.RoofCell(
                            wallTopY, RoofPlan.Role.EAVE, null,
                            flatEaveFacing(core, cell.x(), cell.z())));
                }
                continue;
            }
            if (!footprint.contains(cell.x(), cell.z())
                    && isSideOutside(best, cell.x(), cell.z())) {
                bestY = wallTopY;
            } else if (footprint.contains(cell.x(), cell.z())
                    && bestY < baseY) {
                // A solid column can sit one cell past the plane's side foot
                // (corner posts, trimmed spurs). Its lowest legal roof row is
                // the eave row, never a hole below the roof base.
                bestY = baseY;
            }
            cells.put(column, new RoofPlan.RoofCell(bestY, null, best, null));
        }

        // A side eave is the outermost row of the same slope, one row below the
        // slope foot; a gable end keeps the plane height. Classifying here, after
        // every column has a raw height, lets the valley pass see its neighbours.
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
                eaveBuilder.build(), flatEaveBuilder.build(), CellSet.of(),
                atticFloor, gableFills, windows);
    }

    private static boolean sameStair(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, RoofPlan.Column column,
            Direction side, int y) {
        RoofPlan.RoofCell cell = cells.get(new RoofPlan.Column(
                column.x() + side.getStepX(), column.z() + side.getStepZ()));
        return cell != null && cell.y() == y
                && (cell.role() == RoofPlan.Role.EAVE || cell.role() == RoofPlan.Role.SLOPE);
    }

    /** The one-cell 4-neighbour ring around {@code cells}, diagonals excluded. */
    private static CellSet orthogonalRing(CellSet cells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            for (Direction side : SIDES) {
                int x = cell.x() + side.getStepX();
                int z = cell.z() + side.getStepZ();
                if (!cells.contains(x, z)) {
                    builder.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
        }
        return builder.build();
    }

    /**
     * Height of a piece's slope plane at a column. Defined inside the piece
     * rectangle and one cell past its slope-side edge, where it has fallen to
     * the eave row; along the ridge axis the plane may extend one cell for the
     * gable overhang. Outside that reach the column has no surface.
     */
    private static OptionalInt surfaceHeight(RoofPlan.Piece piece, int x, int z) {
        RectInt rect = piece.rect();
        boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
        int along = alongX ? x : z;
        int alongMin = alongX ? rect.x0() : rect.z0();
        int alongMax = alongX ? rect.x1() : rect.z1();
        if (along < alongMin - EAVES || along >= alongMax + EAVES) {
            return OptionalInt.empty();
        }
        int v = alongX ? z : x;
        double distance = Math.abs(v - piece.ridgeLine());
        if (distance > piece.halfSpan() + EAVES + 1e-9) {
            return OptionalInt.empty();
        }
        int y = piece.baseY() + (int) Math.floor(
                (piece.halfSpan() - distance) * piece.pitch() + 1e-9);
        return OptionalInt.of(y);
    }

    private static boolean isSideOutside(RoofPlan.Piece piece, int x, int z) {
        RectInt rect = piece.rect();
        return piece.ridgeAxis() == RoofPlan.RidgeAxis.X
                ? z < rect.z0() || z >= rect.z1()
                : x < rect.x0() || x >= rect.x1();
    }

    private static RoofPlan.RoofCell describeCell(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, CellSet footprint,
            int wallTopY, RoofPlan.Column column, RoofPlan.RoofCell raw) {
        boolean inside = footprint.contains(column.x(), column.z());
        if (raw.owner() == null) {
            if (!inside) {
                return new RoofPlan.RoofCell(wallTopY, RoofPlan.Role.EAVE, null,
                        outsideEaveFacing(cells, footprint, column, wallTopY));
            }
            // An interior column no slope plane reached is a real gap in the
            // footprint, not a licence for a flat lid. It takes the eave row and
            // is classified as a valley when its neighbours stand above it.
            RoofPlan.Role role = higherNeighbours(cells, column, raw.y()) >= 2
                    ? RoofPlan.Role.VALLEY : RoofPlan.Role.SLOPE;
            return new RoofPlan.RoofCell(raw.y(), role, null,
                    insideFacing(cells, column, raw.y(), role, null));
        }
        RoofPlan.Piece owner = raw.owner();
        if (inside && raw.role() == RoofPlan.Role.EAVE && raw.facing() != null) {
            // A deck hole turned its rim column into an eave. That role comes
            // from the hole edge, not from the slope plane, so it survives the
            // classification pass with its own stair facing.
            return raw;
        }
        RectInt rect = owner.rect();
        boolean outsideX = column.x() < rect.x0() || column.x() >= rect.x1();
        boolean outsideZ = column.z() < rect.z0() || column.z() >= rect.z1();
        if (!inside && outsideX && outsideZ) {
            // A convex corner of the expanded rectangle has no roof plane of its
            // own; the side eave and the gable eave meet here at the wall top.
            return new RoofPlan.RoofCell(wallTopY, RoofPlan.Role.EAVE, owner,
                    outsideEaveFacing(cells, footprint, column, wallTopY));
        }
        int cx = Math.max(rect.x0(), Math.min(column.x(), rect.x1() - 1));
        int cz = Math.max(rect.z0(), Math.min(column.z(), rect.z1() - 1));
        int y = raw.y();
        if (!inside) {
            boolean side = owner.ridgeAxis() == RoofPlan.RidgeAxis.X
                    ? outsideZ : outsideX;
            boolean gable = owner.ridgeAxis() == RoofPlan.RidgeAxis.X
                    ? outsideX : outsideZ;
            if (side && !gable) {
                // Side eaves are the bottom row of the slope, one block below
                // its foot and strictly orthogonal to the footprint.
                return new RoofPlan.RoofCell(wallTopY, RoofPlan.Role.EAVE, owner,
                        sideEaveFacing(cells, footprint, column, wallTopY));
            }
            RoofPlan.Role role = y <= wallTopY
                    ? RoofPlan.Role.EAVE
                    : owner.isRidge(cx, cz)
                            ? RoofPlan.Role.RIDGE_OVERHANG
                            : RoofPlan.Role.GABLE_OVERHANG;
            Direction facing = role == RoofPlan.Role.EAVE
                    ? sideEaveFacing(cells, footprint, column, wallTopY)
                    : outsideFacing(cells, footprint, column, y, role, owner);
            return new RoofPlan.RoofCell(y, role, owner, facing);
        }
        RoofPlan.Role role;
        if (!outsideX && !outsideZ && owner.isRidge(cx, cz)
                && y == owner.ridgeY()) {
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

    /**
     * A side eave stair faces the slope it supports. At a convex corner the
     * diagonal slope plane is higher than the inward eave row, so the stair
     * turns to the higher slope; along a straight side both rows stand at the
     * same height and the inward direction wins, because a stair that follows
     * a ring neighbour would split the eave at the seam.
     */
    private static Direction sideEaveFacing(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, CellSet footprint,
            RoofPlan.Column column, int wallTopY) {
        Direction inward = flatEaveFacing(footprint, column.x(), column.z());
        if (inward == null) {
            return null;
        }
        Direction highest = highestFacing(cells, column, wallTopY);
        if (highest == null || highest == inward) {
            return inward;
        }
        RoofPlan.RoofCell in = cells.get(new RoofPlan.Column(
                column.x() + inward.getStepX(), column.z() + inward.getStepZ()));
        RoofPlan.RoofCell high = cells.get(new RoofPlan.Column(
                column.x() + highest.getStepX(), column.z() + highest.getStepZ()));
        if (high == null) {
            return inward;
        }
        int inwardY = in == null ? wallTopY : in.y();
        return high.y() > inwardY ? highest : inward;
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