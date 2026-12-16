package com.buildgen.plan;

import com.buildgen.config.GableWindowRule;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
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
 * Builds a top gable roof from the projected room rectangles.
 *
 * <p>Each room wall ring is expanded by one cell on XZ, the expansions are
 * unioned, and the union is partitioned by three rules: the largest rectangle
 * is the main roof, a rectangle sharing a full axis span with it is merged, and
 * the residual is split at the union concavities. Residual gables follow their
 * long axis; a gable over the main ridge is cut into two back-to-back sheds;
 * narrow leftovers lean on a neighbouring slope or stay flat.</p>
 *
 * <p>All thresholds and tie-breaks are fixed. The same footprint and wall top
 * therefore always produce the same plan.</p>
 */
public final class RoofGenerator {
    static final int EAVES = 1;
    static final double PITCH = 1.0;
    static final int MIN_PIECE_SHORT_SIDE = 4;
    static final int MIN_WING_AREA = 16;
    private static final int NO_EDGE = 0;
    private static final int WALL_EAST = 1;
    private static final int WALL_WEST = 2;
    private static final int WALL_SOUTH = 3;
    private static final int WALL_NORTH = 4;

    private static final Direction[] SIDES = {
        Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };

    /**
     * Pure data: the decomposed faces, shared edges and junctions of a roof
     * outline. Adjacency is measured on the real shared edge, not on a
     * bounding rectangle guessed from the room list.
     */
    public record RoofFacePlan(
            List<RectInt> faces,
            List<RoofAdjacency> adjacencies,
            List<RoofJunction> junctions) {
        public RoofFacePlan {
            faces = List.copyOf(faces);
            adjacencies = List.copyOf(adjacencies);
            junctions = List.copyOf(junctions);
        }

        public static RoofFacePlan of(CellSet outline) {
            return ofFaces(decompose(outline, Integer.MAX_VALUE));
        }

        /**
         * Builds adjacency for a partition whose rectangles are already fixed.
         * The production top roof partitions the expanded room projections
         * first, so a face boundary is always a projection edge, never a
         * bounding box picked by a global area heuristic.
         */
        public static RoofFacePlan ofFaces(List<RectInt> faces) {
            List<RectInt> sorted = List.copyOf(faces);
            List<RoofAdjacency> adjacencies = new ArrayList<>();
            List<RoofJunction> junctions = new ArrayList<>();
            for (int i = 0; i < sorted.size(); i++) {
                for (int j = i + 1; j < sorted.size(); j++) {
                    RectInt left = sorted.get(i);
                    RectInt right = sorted.get(j);
                    boolean vertical = left.x1() == right.x0() || right.x1() == left.x0();
                    boolean horizontal = left.z1() == right.z0() || right.z1() == left.z0();
                    if (vertical && Math.min(left.z1(), right.z1())
                            > Math.max(left.z0(), right.z0())) {
                        adjacencies.add(new RoofAdjacency(left, right,
                                left.x1() == right.x0() ? Direction.EAST : Direction.WEST));
                        junctions.add(new RoofJunction(left, right, "vertical"));
                    } else if (horizontal && Math.min(left.x1(), right.x1())
                            > Math.max(left.x0(), right.x0())) {
                        adjacencies.add(new RoofAdjacency(left, right,
                                left.z1() == right.z0() ? Direction.SOUTH : Direction.NORTH));
                        junctions.add(new RoofJunction(left, right, "horizontal"));
                    }
                }
            }
            return new RoofFacePlan(sorted, adjacencies, junctions);
        }
    }

    /** Pure data: one real shared edge between two roof faces. */
    public record RoofAdjacency(RectInt left, RectInt right, Direction direction) {
    }

    /** Pure data: the junction where two roof faces meet. */
    public record RoofJunction(RectInt left, RectInt right, String type) {
    }

    private RoofGenerator() {
    }

    /**
     * Top roof from a wall projection. Kept for simple fixtures and for code
     * that only has the wall cells: the projection is split into rectangles,
     * each rectangle is expanded once, and the union is split again. Production
     * uses the room overload below.
     */
    public static RoofPlan generateRectangular(
            CellSet outline, CellSet atticHoles, int wallTopY, long rootSeed) {
        Objects.requireNonNull(outline, "outline");
        Objects.requireNonNull(atticHoles, "atticHoles");
        if (outline.isEmpty()) {
            return emptyPlan(wallTopY);
        }
        return generateFromProjections(decompose(outline, Integer.MAX_VALUE),
                outline, atticHoles, wallTopY, rootSeed, null,
                GableWindowRule.legacy());
    }

    /**
     * Top roof from the room rectangles. A room contributes its wall ring
     * ({@code bounds + 1}); structural cells outside every wall ring (stair
     * core, posts, floor slivers) contribute their own maximal rectangles. Each
     * projection rectangle is expanded exactly once by XZ -1/+1, the union is the
     * roof footprint, and that union is split again. A room is therefore never a
     * roof face: the faces come from the projected union, so an L of two
     * neighbouring rooms becomes one rectangle where the union is complete.
     */
    public static RoofPlan generateRectangular(
            List<RoomPlan> rooms, CellSet structural, CellSet atticHoles,
            int wallTopY, long rootSeed) {
        return generateRectangular(rooms, structural, atticHoles, wallTopY,
                rootSeed, null, null, GableWindowRule.legacy());
    }

    /**
     * Same as the room overload, plus one room envelope that is not part of
     * {@code rooms}.
     *
     * <p>The upper floor has no stair room: the stair shaft is structural. If
     * the roof only consumes wall rings, the structural shaft cells are split
     * into a cross and each arm becomes its own face. The stair room's
     * current corner-aligned rectangle is the projection envelope instead, so the roof
     * sees one rectangle exactly like a normal room. The envelope is added to
     * the room projection too, so structural cells inside it are not appended
     * again.</p>
     */
    public static RoofPlan generateRectangular(
            List<RoomPlan> rooms, CellSet structural, CellSet atticHoles,
            int wallTopY, long rootSeed, RectInt extraRoomBounds) {
        return generateRectangular(rooms, structural, atticHoles, wallTopY,
                rootSeed, extraRoomBounds, null, GableWindowRule.legacy());
    }

    /**
     * Same as the room overload, plus the projected wall cells that may carry
     * a gable face. {@code structural} includes floor overhangs and posts, so
     * using it as the gable wall would build a face one cell outside the real
     * wall. {@code gableWalls} is the shell's wall projection; when null the
     * outline itself is the wall plane, which keeps the CellSet fixtures valid.
     */
    public static RoofPlan generateRectangular(
            List<RoomPlan> rooms, CellSet structural, CellSet atticHoles,
            int wallTopY, long rootSeed, RectInt extraRoomBounds,
            CellSet gableWalls) {
        return generateRectangular(rooms, structural, atticHoles, wallTopY, rootSeed,
                extraRoomBounds, gableWalls, GableWindowRule.legacy());
    }

    public static RoofPlan generateRectangular(
            List<RoomPlan> rooms, CellSet structural, CellSet atticHoles,
            int wallTopY, long rootSeed, RectInt extraRoomBounds,
            CellSet gableWalls, GableWindowRule gableWindows) {
        Objects.requireNonNull(rooms, "rooms");
        Objects.requireNonNull(structural, "structural");
        Objects.requireNonNull(atticHoles, "atticHoles");
        if (structural.isEmpty()) {
            return emptyPlan(wallTopY);
        }
        List<RectInt> baseRects = new ArrayList<>();
        for (RoomPlan room : rooms) {
            baseRects.add(room.projectionCube());
        }
        if (extraRoomBounds != null) {
            baseRects.add(extraRoomBounds.expand(1));
        }
        // The main merge runs on the original room-projections, before any
        // residual is cut. Merging only decomposed leftovers cannot rebuild a
        // large opposed rectangle once the cut has split it.
        List<RectInt> mergedRects = mergeRectangles(baseRects);
        CellSet.Builder roomProjection = CellSet.builder();
        List<RectInt> projections = new ArrayList<>();
        for (RectInt rect : mergedRects) {
            projections.add(rect);
            roomProjection.add(rect);
        }
        CellSet leftover = structural.difference(roomProjection.build());
        projections.addAll(decompose(leftover, Integer.MAX_VALUE));
        return generateFromProjections(projections, structural, atticHoles,
                wallTopY, rootSeed, gableWalls, gableWindows);
    }

    /**
     * Shared production path for the top roof.
     *
     * <p>The expanded projections are partitioned by three rules. The largest
     * rectangle is the main roof. A rectangle that shares a full axis span with
     * the main rectangle is merged while their union is that rectangle. Every
     * other column is split at the union's concavities into residual rectangles.
     * A residual rectangle gets a gable on its long axis; when that gable would
     * reach the main ridge the rectangle is cut across the long axis and becomes
     * two back-to-back sheds whose ridges sit on the cut. A narrow residual
     * leans one shed on a neighbouring slope at least two rows above the base,
     * otherwise it keeps the flat cover.</p>
     */
    private static RoofPlan generateFromProjections(
            List<RectInt> projections, CellSet wallProjection, CellSet atticHoles,
            int wallTopY, long rootSeed, CellSet gableWalls,
            GableWindowRule gableWindows) {
        if (projections.isEmpty()) {
            return emptyPlan(wallTopY);
        }
        // The cube keeps the wall row; the eave pass hangs the ring one row
        // below. Starting pieces one row higher keeps the ridge height equal,
        // because the cube is two cells shallower than the old footprint.
        int baseY = wallTopY + 2;
        Set<RectInt> unique = new HashSet<>();
        List<RectInt> candidates = new ArrayList<>();
        CellSet.Builder expandedBuilder = CellSet.builder();
        for (RectInt rect : projections) {
            // The projection is the room cube already (§2.4): no second +1.
            // Growing it again here made every piece one cell bigger than the
            // cube and hid the eave inside the piece geometry.
            expandedBuilder.add(rect);
            if (unique.add(rect)) {
                candidates.add(rect);
            }
        }
        CellSet expanded = expandedBuilder.build();
        candidates.sort(Comparator.comparingInt(RectInt::area).reversed()
                .thenComparingInt(RectInt::x0).thenComparingInt(RectInt::z0));
        List<RoofPlan.Piece> pieces = buildPieces(
                candidates, expanded, wallProjection, baseY);
        return assemble(expanded, wallProjection, pieces,
                atticHoles, wallTopY, rootSeed, gableWalls, gableWindows);
    }

    /**
     * Builds the piece partition. Rects never overlap: the main rectangle owns
     * its cells, each residual rectangle is either one gable or two disjoint
     * shed halves, and narrow leftovers only own their own rect when a lean-to
     * is possible. Everything else stays outside the piece list and is flat.
     */
    private static List<RoofPlan.Piece> buildPieces(
            List<RectInt> candidates, CellSet expanded, CellSet outline, int baseY) {
        RectInt main = candidates.get(0);

        RoofPlan.RidgeAxis mainAxis = mainAxis(main, outline);
        RoofPlan.Piece mainPiece = gablePiece(
                main, mainAxis, RoofPlan.PieceRole.MAIN, baseY);
        List<RoofPlan.Piece> pieces = new ArrayList<>();
        pieces.add(mainPiece);

        CellSet covered = CellSet.of(main);
        for (int i = 1; i < candidates.size(); i++) {
            covered = covered.union(CellSet.of(candidates.get(i)));
        }
        List<RectInt> regions = new ArrayList<>();
        for (int i = 1; i < candidates.size(); i++) {
            RectInt candidate = candidates.get(i);
            if (inside(candidate, main)) {
                continue;
            }
            // Every non-main candidate keeps its whole rectangle so its ridge
            // and classification stay intact. A candidate wholly inside the
            // main rectangle has no outside contact; running it independently
            // would raise a second plane over the main slope, so it is dropped.
            regions.add(candidate);
        }
        CellSet uncovered = expanded.difference(covered);
        regions.addAll(decompose(uncovered, Integer.MAX_VALUE));
        regions.sort(Comparator.comparingInt(RectInt::area).reversed()
                .thenComparingInt(RectInt::x0).thenComparingInt(RectInt::z0));
        List<RectInt> narrow = new ArrayList<>();
        for (RectInt region : regions) {
            if (!canSlope(region)) {
                narrow.add(region);
                continue;
            }
            RectInt contact = completeContact(region, main);
            if (contact == null) {
                RectInt independent = trimSharedSide(region, main);
                if (canSlope(independent)) {
                    pieces.add(gablePiece(independent, longAxis(independent),
                            RoofPlan.PieceRole.WING, baseY));
                }
                continue;
            }
            region = contact;
            int gableEdge = gableSideContact(region, main, mainAxis);
            if (gableEdge != NO_EDGE) {
                // A wing on a main gable wall is a gable roof in the same
                // orientation as the wall. Its back edge extends one cell into
                // the wall face so the roof meets the wall instead of leaving a
                // one-cell trench; the roof sits above the wall top and never
                // owns the wall cells themselves.
                addLeanAgainstMain(region, gableEdge, baseY, mainAxis, pieces);
                continue;
            }
            int edge = fullSharedEdge(region, main);
            if (edge != NO_EDGE) {
                // A wing on a main slope whose own ridge would run parallel to
                // the main ridge is turned across the shared edge. The two
                // slopes then meet on that edge instead of running side by side.
                addRelativeToMain(region, mainAxis, baseY, edge,
                        mainPiece, main, pieces);
                continue;
            }
            // A region that only touches a corner or part of an edge is
            // relatively independent: it becomes one triangle on its long axis,
            // stepped one cell back from the shared face so the abutment does
            // not push a block past the main projection.
            RectInt independent = trimSharedSide(region, main);
            if (canSlope(independent)) {
                pieces.add(gablePiece(independent, longAxis(independent),
                        RoofPlan.PieceRole.WING, baseY));
            }
        }
        for (RectInt region : narrow) {
            addLeanToPiece(region, baseY, pieces);
        }
        return pieces;
    }

    /**
     * Repeatedly joins two original rectangles: the round starts from the
     * largest remaining rectangle, prefers the longest shared edge, and only
     * accepts a union that is itself a rectangle. This is the single merge
     * stage; residual pieces are cut afterwards and are never merged again.
     */
    private static List<RectInt> mergeRectangles(List<RectInt> rects) {
        // The main roof is the largest original rectangle. The merge stage only
        // runs on the remaining rectangles outside the main roof.
        List<RectInt> work = new ArrayList<>(rects);
        work.sort(Comparator.comparingInt(RectInt::area).reversed()
                .thenComparingInt(RectInt::x0).thenComparingInt(RectInt::z0));
        if (work.isEmpty()) {
            return work;
        }
        RectInt main = work.remove(0);
        List<RectInt> merged = new ArrayList<>();
        merged.add(main);
        List<RectInt> residual = new ArrayList<>();
        while (!work.isEmpty()) {
            work.sort(Comparator.comparingInt(RectInt::area).reversed()
                    .thenComparingInt(RectInt::x0).thenComparingInt(RectInt::z0));
            RectInt candidate = work.get(0);
            int hit = -1;
            for (int i = 0; i < merged.size(); i++) {
                if (mergeable(candidate, merged.get(i))) {
                    hit = i;
                    break;
                }
            }
            if (hit >= 0) {
                merged.set(hit, union(merged.get(hit), candidate));
            } else {
                residual.add(candidate);
            }
            work.remove(0);
        }
        merged.addAll(residual);
        return merged;
    }

    /**
     * Returns the part of a candidate that lies outside the main rectangle,
     * but only when the candidate meets the main over its full span on one
     * axis. A partial overlap (an L-shaped remainder, a corner contact or a
     * candidate fully inside the main roof) is not a complete contact and
     * must stay an independent gable instead of borrowing a lean-to or a
     * relative slope.
     */
    private static RectInt completeContact(RectInt region, RectInt main) {
        if (!region.intersects(main)) {
            return null;
        }
        List<RectInt> outside = region.subtract(main);
        if (outside.size() != 1) {
            return null;
        }
        RectInt contact = outside.get(0);
        if (contact.area() <= 0) {
            return null;
        }
        RectInt overlap = region.intersection(main).orElseThrow();
        boolean zFull = overlap.z0() == region.z0() && overlap.z1() == region.z1();
        boolean xFull = overlap.x0() == region.x0() && overlap.x1() == region.x1();
        if (!zFull && !xFull) {
            return null;
        }
        return contact;
    }

    /**
     * A residual slopes only when it can carry a four-cell short side and
     * sixteen cells. Below that a gable degenerates into a flat strip with a
     * ridge on every row, so the flat path is the honest cover.
     */
    private static boolean canSlope(RectInt rect) {
        return shortSide(rect) >= MIN_PIECE_SHORT_SIDE
                && rect.area() >= MIN_WING_AREA;
    }

    /**
     * The side a residual shares with the main rectangle, but only when the
     * residual's whole side lies on the main side. A partial or corner contact
     * is not a full edge and cannot carry a lean-to or a relative gable.
     */
    /**
     * Returns the main gable wall this region touches, including a partial
     * contact, when the region stays inside that wall's span. A wing that
     * sticks past the gable corner is no longer "inside the gable side" and
     * must not be forced into a lean-to; it takes the independent branch.
     */
    private static int gableSideContact(
            RectInt region, RectInt wall, RoofPlan.RidgeAxis mainAxis) {
        if (mainAxis == RoofPlan.RidgeAxis.X) {
            if (region.z0() < wall.z0() || region.z1() > wall.z1()) {
                return NO_EDGE;
            }
            if (region.x1() == wall.x0() && sharedLength(region, wall) > 0) {
                return WALL_EAST;
            }
            if (region.x0() == wall.x1() && sharedLength(region, wall) > 0) {
                return WALL_WEST;
            }
            return NO_EDGE;
        }
        if (region.x0() < wall.x0() || region.x1() > wall.x1()) {
            return NO_EDGE;
        }
        if (region.z1() == wall.z0() && sharedLength(region, wall) > 0) {
            return WALL_SOUTH;
        }
        if (region.z0() == wall.z1() && sharedLength(region, wall) > 0) {
            return WALL_NORTH;
        }
        return NO_EDGE;
    }

    private static int fullSharedEdge(RectInt region, RectInt wall) {
        if (region.x1() == wall.x0()
                && sharedLength(region, wall) == region.height()) {
            return WALL_EAST;
        }
        if (region.x0() == wall.x1()
                && sharedLength(region, wall) == region.height()) {
            return WALL_WEST;
        }
        if (region.z1() == wall.z0()
                && sharedLength(region, wall) == region.width()) {
            return WALL_SOUTH;
        }
        if (region.z0() == wall.z1()
                && sharedLength(region, wall) == region.width()) {
            return WALL_NORTH;
        }
        return NO_EDGE;
    }

    /**
     * Steps an independent residual one cell off a partially shared or
     * corner-touching face. The exposed sides keep the projection outline; only
     * the side that would abut the main face is pulled back, so the junction
     * reads flush instead of showing a block pushed one cell outward.
     */
    private static RectInt trimSharedSide(RectInt region, RectInt main) {
        if (region.x1() == main.x0()
                && region.z1() > main.z0() && region.z0() < main.z1()) {
            return new RectInt(region.x0(), region.x1() - 1,
                    region.z0(), region.z1());
        }
        if (region.x0() == main.x1()
                && region.z1() > main.z0() && region.z0() < main.z1()) {
            return new RectInt(region.x0() + 1, region.x1(),
                    region.z0(), region.z1());
        }
        if (region.z1() == main.z0()
                && region.x1() > main.x0() && region.x0() < main.x1()) {
            return new RectInt(region.x0(), region.x1(),
                    region.z0(), region.z1() - 1);
        }
        if (region.z0() == main.z1()
                && region.x1() > main.x0() && region.x0() < main.x1()) {
            return new RectInt(region.x0(), region.x1(),
                    region.z0() + 1, region.z1());
        }
        return region;
    }

    private static boolean inside(RectInt inner, RectInt outer) {
        return inner.x0() >= outer.x0() && inner.x1() <= outer.x1()
                && inner.z0() >= outer.z0() && inner.z1() <= outer.z1();
    }

    /**
     * A main side perpendicular to the main ridge is a gable wall; a side
     * parallel to it is an eave/slope. Only the gable wall can carry a lean-to.
     */
    private static boolean isGableWall(int edge,
            RoofPlan.RidgeAxis mainAxis) {
        boolean vertical = edge == WALL_EAST || edge == WALL_WEST;
        return mainAxis == RoofPlan.RidgeAxis.X ? vertical : !vertical;
    }

    /**
     * Leans a residual on a main gable wall as a rectangular two-sided roof.
     *
     * <p>The wing keeps the main ridge axis. Its short-axis centre line is the
     * ridge, and both parallel sides fall one row per column; the far end is a
     * gable closed by the piece-end fill pass. The contact region was already
     * clipped at the main roof outline, so the boundary moves two cells: one
     * returns to the outline, the second reaches the wall plane. The rect end
     * is exclusive, so the moved rect covers the wall-plane cell; the roof base
     * is above the wall top, so it never owns a wall cell. The contact end is
     * marked so the fill pass leaves the main gable wall as the only face at
     * that seam.
     */
    private static void addLeanAgainstMain(
            RectInt region, int edge, int baseY,
            RoofPlan.RidgeAxis mainAxis, List<RoofPlan.Piece> pieces) {
        RectInt moved;
        int contact;
        switch (edge) {
            case WALL_EAST -> {
                moved = new RectInt(region.x0(), region.x1() + 1,
                        region.z0(), region.z1());
                contact = moved.x1();
            }
            case WALL_WEST -> {
                moved = new RectInt(region.x0() - 1, region.x1(),
                        region.z0(), region.z1());
                contact = moved.x0();
            }
            case WALL_SOUTH -> {
                moved = new RectInt(region.x0(), region.x1(),
                        region.z0(), region.z1() + 1);
                contact = moved.z1();
            }
            case WALL_NORTH -> {
                moved = new RectInt(region.x0(), region.x1(),
                        region.z0() - 1, region.z1());
                contact = moved.z0();
            }
            default -> {
                moved = region;
                contact = RoofPlan.Piece.NO_CONTACT_END;
            }
        }
        pieces.add(gablePiece(moved, mainAxis, RoofPlan.PieceRole.WING, baseY)
                .withContactEnd(contact));
    }

    /**
     * A residual on a main slope whose long axis is the main axis would put two
     * parallel ridges side by side. Turn its ridge across the shared edge so
     * the two slopes meet on that edge at the common eave. If the turned gable
     * would reach the main ridge, split it into back-to-back sheds across the
     * turned axis so no second ridge rises above the main one.
     */
    private static void addRelativeToMain(
            RectInt region, RoofPlan.RidgeAxis mainAxis, int baseY, int edge,
            RoofPlan.Piece mainPiece, RectInt mainRect,
            List<RoofPlan.Piece> pieces) {
        int mainRidgeY = mainPiece.ridgeY();
        RoofPlan.RidgeAxis axis = mainAxis == RoofPlan.RidgeAxis.X
                ? RoofPlan.RidgeAxis.Z : RoofPlan.RidgeAxis.X;
        int perpendicular = axis == RoofPlan.RidgeAxis.Z
                ? region.width() : region.height();
        if (perpendicular <= 2) {
            // A two-cell-wide residual cannot carry a cross ridge: its far
            // "gable" plane would sit one cell outside the main wall. Lean it
            // on the main slope instead; if no slope is high enough it falls
            // back to the flat cover.
            addLeanToPiece(region, baseY, pieces);
            return;
        }
        int peak = baseY + (perpendicular - 1) / 2;
        if (peak <= mainRidgeY) {
            // The relative wing may extend its ridge across the main rectangle
            // until the two planes meet. ownerAt picks the higher surface per
            // column, so the seam is a continuous diagonal instead of a
            // vertical cut at the eave.
            // Extend only into the half of the main roof on the wing's side.
            // Uniting the whole main rectangle would repeat a perpendicular
            // wing plane across both main slopes and leave a raised stripe on
            // the far eave (the stair-side extra roof).
            CellSet domain = CellSet.of(region)
                    .union(CellSet.of(nearHalf(mainRect.expand(1), edge)));
            int contact = edge == WALL_EAST ? region.x1()
                    : edge == WALL_WEST ? region.x0()
                    : edge == WALL_SOUTH ? region.z1()
                    : edge == WALL_NORTH ? region.z0()
                    : RoofPlan.Piece.NO_CONTACT_END;
            pieces.add(gablePiece(region, axis, RoofPlan.PieceRole.WING,
                    baseY, domain).withContactEnd(contact));
            return;
        }
        int target = Math.max(baseY + 1, mainRidgeY - 1);
        splitWithAxis(region, axis, target, baseY, pieces);
    }

    /**
     * The half of the main roof between the shared edge and the main ridge.
     * A relative wing only meets its own main slope there; carrying its plane
     * over the ridge would put the same height on the opposite eave.
     */
    private static RectInt nearHalf(RectInt main, int edge) {
        if (edge == WALL_EAST) {
            int mid = (main.x0() + main.x1()) / 2;
            return new RectInt(main.x0(), mid, main.z0(), main.z1());
        }
        if (edge == WALL_WEST) {
            int mid = (main.x0() + main.x1()) / 2;
            return new RectInt(mid, main.x1(), main.z0(), main.z1());
        }
        if (edge == WALL_SOUTH) {
            int mid = (main.z0() + main.z1()) / 2;
            return new RectInt(main.x0(), main.x1(), main.z0(), mid);
        }
        if (edge == WALL_NORTH) {
            int mid = (main.z0() + main.z1()) / 2;
            return new RectInt(main.x0(), main.x1(), mid, main.z1());
        }
        return main;
    }

    /**
     * Squares carry no axis of their own. The main square follows the wall
     * outline so expansion cannot rotate a rectangular house; a wing square
     * follows the axis of its own larger dimension, which is X on a tie.
     */
    private static RoofPlan.RidgeAxis mainAxis(RectInt main, CellSet outline) {
        if (main.width() != main.height()) {
            return longAxis(main);
        }
        RectInt bounds = outline.bounds().orElseThrow();
        return bounds.width() >= bounds.height()
                ? RoofPlan.RidgeAxis.X : RoofPlan.RidgeAxis.Z;
    }

    private static void addSlopePieces(
            RectInt region, int baseY, int mainRidgeY,
            RectInt main, List<RoofPlan.Piece> pieces) {
        int gablePeak = baseY + (shortSide(region) - 1) / 2;
        if (gablePeak <= mainRidgeY) {
            pieces.add(gablePiece(region, slopeAxis(region, main),
                    RoofPlan.PieceRole.WING, baseY));
            return;
        }
        splitIntoBackToBackSheds(region, baseY, mainRidgeY, main, pieces);
    }

    /**
     * A residual with a clear long side follows it. A square has no long side;
     * it follows the edge shared with the main rectangle, so a square below the
     * main roof does not rotate its ridge across the junction.
     */
    private static RoofPlan.RidgeAxis slopeAxis(RectInt region, RectInt main) {
        if (region.width() != region.height()) {
            return longAxis(region);
        }
        if (region.z0() == main.z1() || region.z1() == main.z0()) {
            return RoofPlan.RidgeAxis.Z;
        }
        return RoofPlan.RidgeAxis.X;
    }

    /**
     * A gable that would meet or pass the main ridge is cut across its long
     * axis. Both halves keep the long axis and put the ridge on the cut, so the
     * two slopes run away from the seam: a back-to-back pair, not a second
     * ridge above the main roof.
     */
    private static void splitIntoBackToBackSheds(
            RectInt region, int baseY, int mainRidgeY,
            RectInt main, List<RoofPlan.Piece> pieces) {
        int target = Math.max(baseY + 1, mainRidgeY - 1);
        splitWithAxis(region, slopeAxis(region, main), target, baseY, pieces);
    }

    /**
     * Cuts a rectangle across the ridge axis. Both halves keep that axis and
     * put their ridge on the cut, so their slopes run away from the seam.
     */
    private static void splitWithAxis(
            RectInt region, RoofPlan.RidgeAxis axis, int target, int baseY,
            List<RoofPlan.Piece> pieces) {
        int mid;
        RectInt first;
        RectInt second;
        if (axis == RoofPlan.RidgeAxis.X) {
            mid = (region.z0() + region.z1()) / 2;
            first = new RectInt(region.x0(), region.x1(), region.z0(), mid);
            second = new RectInt(region.x0(), region.x1(), mid, region.z1());
        } else {
            mid = (region.x0() + region.x1()) / 2;
            first = new RectInt(region.x0(), mid, region.z0(), region.z1());
            second = new RectInt(mid, region.x1(), region.z0(), region.z1());
        }
        if (axis == RoofPlan.RidgeAxis.X) {
            addShed(first, axis, mid - 1, region.z0(), target, baseY, pieces);
            addShed(second, axis, mid, region.z1() - 1, target, baseY, pieces);
        } else {
            addShed(first, axis, mid - 1, region.x0(), target, baseY, pieces);
            addShed(second, axis, mid, region.x1() - 1, target, baseY, pieces);
        }
    }

    /**
     * One shed: the ridge is the high edge, the far edge is the low edge. The
     * pitch is chosen so the ridge lands one row below the main ridge and never
     * above it, whatever the half span is.
     */
    private static void addShed(
            RectInt rect, RoofPlan.RidgeAxis axis, int ridgeCoord,
            int farCoord, int target, int baseY,
            List<RoofPlan.Piece> pieces) {
        int halfSpan = Math.abs(farCoord - ridgeCoord);
        if (halfSpan < 1 || target <= baseY) {
            return;
        }
        double pitch = (target - baseY) / (double) halfSpan;
        pieces.add(new RoofPlan.Piece(rect, axis, ridgeCoord, halfSpan,
                baseY, pitch, RoofPlan.PieceRole.WING, CellSet.of(rect)));
    }

    /**
     * A narrow residual leans one shed on the nearest slope whose shared edge
     * stands at least two rows above the base. The ridge is the wall column and
     * the pitch reaches that wall height, so no ridge is added on the narrow
     * side. Without such a wall the residual stays flat; the misplaced part of
     * an offset wall is closed by the ordinary gable fill.
     */
    private static void addLeanToPiece(
            RectInt region, int baseY, List<RoofPlan.Piece> pieces) {
        RoofPlan.Piece best = null;
        int bestWall = -1;
        int bestOverlap = -1;
        RoofPlan.RidgeAxis bestAxis = null;
        int bestEdge = NO_EDGE;
        double bestRidge = 0;
        int bestSpan = 0;
        for (RoofPlan.Piece piece : pieces) {
            RectInt wall = piece.rect();
            if (region.x0() == wall.x1()) {
                int z0 = Math.max(region.z0(), wall.z0());
                int z1 = Math.min(region.z1(), wall.z1());
                if (z0 < z1) {
                    int height = wallHeight(piece, region.x0() - 1, z0, z1, true);
                    if (height >= baseY + 2
                            && (height > bestWall
                            || (height == bestWall && z1 - z0 > bestOverlap))) {
                        best = piece;
                        bestWall = height;
                        bestOverlap = z1 - z0;
                        bestAxis = RoofPlan.RidgeAxis.Z;
                        bestRidge = region.x0();
                        bestSpan = region.width() - 1;
                        bestEdge = WALL_WEST;
                    }
                }
            }
            if (region.x1() == wall.x0()) {
                int z0 = Math.max(region.z0(), wall.z0());
                int z1 = Math.min(region.z1(), wall.z1());
                if (z0 < z1) {
                    int height = wallHeight(piece, region.x1(), z0, z1, true);
                    if (height >= baseY + 2
                            && (height > bestWall
                            || (height == bestWall && z1 - z0 > bestOverlap))) {
                        best = piece;
                        bestWall = height;
                        bestOverlap = z1 - z0;
                        bestAxis = RoofPlan.RidgeAxis.Z;
                        bestRidge = region.x1() - 1;
                        bestSpan = region.width() - 1;
                        bestEdge = WALL_EAST;
                    }
                }
            }
            if (region.z0() == wall.z1()) {
                int x0 = Math.max(region.x0(), wall.x0());
                int x1 = Math.min(region.x1(), wall.x1());
                if (x0 < x1) {
                    int height = wallHeight(piece, region.z0() - 1, x0, x1, false);
                    if (height >= baseY + 2
                            && (height > bestWall
                            || (height == bestWall && x1 - x0 > bestOverlap))) {
                        best = piece;
                        bestWall = height;
                        bestOverlap = x1 - x0;
                        bestAxis = RoofPlan.RidgeAxis.X;
                        bestRidge = region.z0();
                        bestSpan = region.height() - 1;
                        bestEdge = WALL_NORTH;
                    }
                }
            }
            if (region.z1() == wall.z0()) {
                int x0 = Math.max(region.x0(), wall.x0());
                int x1 = Math.min(region.x1(), wall.x1());
                if (x0 < x1) {
                    int height = wallHeight(piece, region.z1(), x0, x1, false);
                    if (height >= baseY + 2
                            && (height > bestWall
                            || (height == bestWall && x1 - x0 > bestOverlap))) {
                        best = piece;
                        bestWall = height;
                        bestOverlap = x1 - x0;
                        bestAxis = RoofPlan.RidgeAxis.X;
                        bestRidge = region.z1() - 1;
                        bestSpan = region.height() - 1;
                        bestEdge = WALL_SOUTH;
                    }
                }
            }
        }
        if (best == null || bestWall < baseY + 2) {
            return;
        }
        RectInt rect = region;
        int ridge;
        if (bestEdge == WALL_WEST) {
            ridge = region.x0();
        } else if (bestEdge == WALL_EAST) {
            ridge = region.x1() - 1;
        } else if (bestEdge == WALL_NORTH) {
            ridge = region.z0();
        } else {
            ridge = region.z1() - 1;
        }
        int fullPeak = bestAxis == RoofPlan.RidgeAxis.Z
                ? rect.width() - 1 : rect.height() - 1;
        int peak = bestAxis == RoofPlan.RidgeAxis.Z
                ? Math.min(fullPeak, (rect.height() - 1) / 2)
                : Math.min(fullPeak, (rect.width() - 1) / 2);
        if (peak < 1 || baseY + fullPeak > bestWall) {
            return;
        }
        pieces.add(new RoofPlan.Piece(rect, bestAxis, ridge, peak,
                baseY, 1.0, RoofPlan.PieceRole.WING, CellSet.of(rect),
                RoofPlan.LeanShape.THREE_WAY));
    }

    /** Lowest surface along one shared edge, so a lean-to never pokes above it. */
    private static int wallHeight(
            RoofPlan.Piece piece, int fixed, int from, int to, boolean vertical) {
        int lowest = Integer.MAX_VALUE;
        for (int v = from; v < to; v++) {
            int x = vertical ? fixed : v;
            int z = vertical ? v : fixed;
            OptionalInt height = surfaceHeight(piece, x, z);
            if (height.isPresent()) {
                lowest = Math.min(lowest, height.getAsInt());
            }
        }
        return lowest;
    }

    private static boolean mergeable(RectInt a, RectInt b) {
        if (a.x0() == b.x0() && a.x1() == b.x1()) {
            return a.z0() <= b.z1() && b.z0() <= a.z1();
        }
        if (a.z0() == b.z0() && a.z1() == b.z1()) {
            return a.x0() <= b.x1() && b.x0() <= a.x1();
        }
        return false;
    }

    private static RectInt union(RectInt a, RectInt b) {
        return new RectInt(
                Math.min(a.x0(), b.x0()), Math.max(a.x1(), b.x1()),
                Math.min(a.z0(), b.z0()), Math.max(a.z1(), b.z1()));
    }

    private static RoofPlan emptyPlan(int wallTopY) {
        return new RoofPlan(CellSet.of(), wallTopY, List.of(), Map.of(), Map.of(),
                CellSet.of(), CellSet.of(), List.of(), List.of(), CellSet.of());
    }

    /**
     * Lower roof over the weather-required 1F rooms only. The clear cells that
     * still need cover, plus the wall band directly touching them, are the roof
     * area. One strict outer ring is the eave; no ring is grown around exposed
     * structure under the 2F, the deck, or a non-weather wall.
     */

    /** Keeps the highest surface when two room segments overlap on a wall. */
    private static void mergeCell(
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            RoofPlan.Column column, RoofPlan.RoofCell candidate) {
        RoofPlan.RoofCell existing = cells.get(column);
        if (existing == null || candidate.y() > existing.y()) {
            cells.put(column, candidate);
        }
    }

    /** The kept maximal rectangles: disjoint, each short side at least two. */
    static List<RectInt> mergedRectangles(CellSet cells) {
        return mergedRectangles(cells, false);
    }

    /**
     * The kept maximal rectangles. A platform roof must also keep one-cell-wide
     * residuals so they can be built as narrow roofs; dropping them leaves the
     * last exposed cells with no roof at all.
     */
    static List<RectInt> mergedRectangles(CellSet cells, boolean keepNarrow) {
        Objects.requireNonNull(cells, "cells");
        CellSet remaining = cells;
        List<RectInt> rectangles = new ArrayList<>();
        while (true) {
            RectInt rectangle = maximalRectangle(remaining);
            if (rectangle == null) {
                return List.copyOf(rectangles);
            }
            remaining = remaining.difference(CellSet.of(rectangle));
            if (keepNarrow || largeEnough(rectangle)) {
                rectangles.add(rectangle);
            }
        }
    }

    private static boolean largeEnough(RectInt rectangle) {
        return shortSide(rectangle) >= 2 && rectangle.area() >= 4;
    }

    private static RectInt unit(CellSet.Cell cell) {
        return new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1);
    }

    private static RoofPlan assemble(
            CellSet footprint, CellSet core, List<RoofPlan.Piece> pieces,
            CellSet atticHoles, int wallTopY, long rootSeed, CellSet gableWalls,
            GableWindowRule gableWindows) {
        int baseY = wallTopY + 1;
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();

        // Every piece owns exactly the columns inside its own rect; the rects
        // are disjoint by construction. Columns outside all pieces are the
        // narrow leftovers and get the flat cover.
        CellSet.Builder flatAreaBuilder = CellSet.builder();
        for (CellSet.Cell cell : footprint) {
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            RoofPlan.Piece owner = ownerAt(pieces, cell.x(), cell.z());
            if (owner == null) {
                flatAreaBuilder.add(unit(cell));
                cells.put(column, new RoofPlan.RoofCell(
                        baseY, null, null, null));
            } else {
                int y = surfaceHeight(owner, cell.x(), cell.z())
                        .orElseThrow(() -> new IllegalStateException(
                                "a face rect must contain its own columns"));
                cells.put(column, new RoofPlan.RoofCell(y, null, owner, null));
            }
        }

        // The outermost slope row is the eave, one row above the wall top.
        // Classifying after every column has a height lets a valley see its
        // neighbours and keeps the ridge exactly on the ridge line.
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> rawCells = new TreeMap<>(cells);
        CellSet flatArea = flatAreaBuilder.build();
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry
                : rawCells.entrySet()) {
            if (entry.getValue().owner() == null) {
                continue;
            }
            cells.put(entry.getKey(), describeCell(rawCells, footprint, wallTopY,
                    entry.getKey(), entry.getValue()));
        }
        retargetValleyFacings(cells);
        flatArea = flatArea.intersection(footprint);

        // A fragment that cannot form a complete gable face is a flat roof at
        // the roof base. It keeps exactly one layer: an eave stair on a straight
        // outer edge, a slab at corners and against a slope. Nothing is stacked
        // below the surface, so the attic floor never shows as a second eave.
        CellSet.Builder flatCoverBuilder = CellSet.builder();
        for (CellSet.Cell cell : flatArea) {
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            Direction stair = flatStairFacing(footprint,
                    cell.x(), cell.z());
            if (stair != null) {
                cells.put(column, new RoofPlan.RoofCell(
                        baseY, RoofPlan.Role.EAVE, null, stair));
            } else {
                cells.put(column, new RoofPlan.RoofCell(
                        baseY, RoofPlan.Role.FLAT_COVER, null, null));
                flatCoverBuilder.add(unit(cell));
            }
        }

        // Eaves are a later pass: every surface exists, then the shared code
        // hangs one row outside the piece footprint. Flat leftovers keep their
        // own cover and are not eave sources.
        CellSet eaveSources = footprint.difference(flatArea);
        Set<RoofPlan.Column> addedEaveCols = new HashSet<>();
        Set<RoofPlan.Column> tripwireCols = new HashSet<>();
        Map<RoofPlan.Column, RoofPlan.RoofCell> eaveUnder = new HashMap<>();
        RoofEaves.addOutside(eaveSources, CellSet.of(), CellSet.of(), wallTopY + 1,
                cells, eaveUnder, addedEaveCols, Set.of(), tripwireCols);
        RoofEaves.addCorners(eaveSources, CellSet.of(), CellSet.of(), cells, addedEaveCols);
        replaceRidgeAtEaveCrossings(cells);
        CellSet.Builder eaveFootprint = CellSet.builder();
        for (RoofPlan.Column column : addedEaveCols) {
            eaveFootprint.add(new RectInt(column.x(), column.x() + 1,
                    column.z(), column.z() + 1));
        }
        CellSet footprintWithEaves = footprint.union(eaveFootprint.build());
        Map<RoofPlan.Column, RoofPlan.RoofCell> underRoofs =
                underRoofs(footprintWithEaves, cells, pieces, wallTopY, atticHoles);
        if (!eaveUnder.isEmpty()) {
            Map<RoofPlan.Column, RoofPlan.RoofCell> mergedUnder = new TreeMap<>(underRoofs);
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : eaveUnder.entrySet()) {
                mergedUnder.putIfAbsent(entry.getKey(), entry.getValue());
            }
            underRoofs = mergedUnder;
        }
        RoofEaves.addLowerGableEnds(cells, underRoofs);
        markValleyConflicts(cells, underRoofs, tripwireCols);
        underRoofs = dropPerpendicularEaveLayers(cells, underRoofs, footprint, tripwireCols);
        RoofEaves.alignPerpendicularSlopeLayers(cells, underRoofs);
        CellSet.Builder tripwireCells = CellSet.builder();
        for (RoofPlan.Column column : tripwireCols) {
            tripwireCells.add(new RectInt(column.x(), column.x() + 1,
                    column.z(), column.z() + 1));
        }
        CellSet.Builder eaveBuilder = CellSet.builder();
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : cells.entrySet()) {
            RoofPlan.Column column = entry.getKey();
            RoofPlan.RoofCell cell = entry.getValue();
            if (cell.role() == RoofPlan.Role.EAVE) {
                eaveBuilder.add(new RectInt(column.x(), column.x() + 1,
                        column.z(), column.z() + 1));
            }
        }
        GableFillSet gableFillSet = gableFills(cells, wallTopY, pieces);
        List<RoofPlan.GableFill> gableFills = gableFillSet.merged();
        List<RoofPlan.GableWindow> windows = gableWindows(
                gableFillSet.faces(), cells, baseY, rootSeed, gableWindows);
        return new RoofPlan(footprintWithEaves, wallTopY, pieces, cells, underRoofs,
                eaveBuilder.build(), flatCoverBuilder.build(), gableFills, windows,
                tripwireCells.build());
    }

    /**
     * Rule 2 runs after the eave pass and on every layer. A valley bottom is a
     * column with two symmetric rising slopes (or a three-way valley) falling
     * into it; an eave with a rising slope on the side it faces is a valley
     * between that eave and another plane. Layers are judged separately so a
     * top eave never hides the lower eave that forms the valley.
     */
    private static void markValleyConflicts(
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, RoofPlan.RoofCell> under,
            Set<RoofPlan.Column> tripwires) {
        markValleyConflictsInLayer(cells, tripwires);
        markValleyConflictsInLayer(under, tripwires);
    }

    private static void markValleyConflictsInLayer(
            Map<RoofPlan.Column, RoofPlan.RoofCell> layer,
            Set<RoofPlan.Column> tripwires) {
        List<RoofPlan.Column> hits = new ArrayList<>();
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : layer.entrySet()) {
            RoofPlan.Column column = entry.getKey();
            RoofPlan.RoofCell cell = entry.getValue();
            if (cell.role() == RoofPlan.Role.FLAT_COVER
                    || cell.role() == RoofPlan.Role.SOLID
                    || cell.role() == RoofPlan.Role.RIDGE_OVERHANG) {
                continue;
            }
            if (cell.role() == RoofPlan.Role.EAVE
                    && isEaveCorner(layer, column, cell)) {
                // A corner where two eave rows meet is still one eave step;
                // the valley test below would otherwise turn every such
                // corner into a full block.
                continue;
            }
            int rising = 0;
            boolean oppositeValley = plateauTowards(layer, column, Direction.WEST)
                    && plateauTowards(layer, column, Direction.EAST)
                    || plateauTowards(layer, column, Direction.NORTH)
                    && plateauTowards(layer, column, Direction.SOUTH);
            for (Direction side : Direction.Plane.HORIZONTAL) {
                if (plateauTowards(layer, column, side)) {
                    rising++;
                }
            }
            // A symmetric pocket is a valley for an eave too. Do not extend the
            // three-way test to eaves: a sloping eave row is not a valley chain.
            boolean valley = oppositeValley
                    || cell.role() != RoofPlan.Role.EAVE && rising >= 3;
            RoofPlan.RoofCell behind = cell.role() == RoofPlan.Role.EAVE
                    && cell.facing() != null ? layer.get(new RoofPlan.Column(
                            column.x() - cell.facing().getStepX(),
                            column.z() - cell.facing().getStepZ())) : null;
            if (!valley && cell.role() == RoofPlan.Role.EAVE
                    && cell.facing() != null
                    && risingTowards(layer, column, cell.facing())
                    && behind != null
                    && (behind.y() == cell.y() || behind.y() == cell.y() + 1)) {
                // The backing surface must share the valley row or rise one
                // row; a lower or taller roof is separate from this valley.
                valley = true;
            }
            if (valley) {
                // Valleys are collected first so neighbouring roles stay stable.
                hits.add(column);
            }
        }
        for (RoofPlan.Column column : hits) {
            RoofPlan.RoofCell cell = layer.get(column);
            layer.put(column, new RoofPlan.RoofCell(
                    cell.y(), RoofPlan.Role.SOLID, cell.owner(), null));
            tripwires.add(column);
        }
    }

    /** Two perpendicular neighbours are eaves on the same row as this cell. */
    private static boolean isEaveCorner(
            Map<RoofPlan.Column, RoofPlan.RoofCell> layer, RoofPlan.Column column,
            RoofPlan.RoofCell cell) {
        Direction[] sides = Direction.Plane.HORIZONTAL.stream()
                .toArray(Direction[]::new);
        for (int i = 0; i < sides.length; i++) {
            Direction a = sides[i];
            Direction b = sides[(i + 1) % sides.length];
            if (a.getAxis() == b.getAxis()) {
                continue;
            }
            RoofPlan.RoofCell first = layer.get(new RoofPlan.Column(
                    column.x() + a.getStepX(), column.z() + a.getStepZ()));
            RoofPlan.RoofCell second = layer.get(new RoofPlan.Column(
                    column.x() + b.getStepX(), column.z() + b.getStepZ()));
            if (first != null && second != null
                    && first.role() == RoofPlan.Role.EAVE
                    && second.role() == RoofPlan.Role.EAVE
                    && first.y() == cell.y() && second.y() == cell.y()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The neighbour on {@code side} is a roof surface one row up facing away:
     * a slope, a valley floor, or an eave row. A slope wedged between such
     * surfaces on opposite sides is the bottom of a valley that includes an
     * eave plane.
     */
    private static boolean plateauTowards(
            Map<RoofPlan.Column, RoofPlan.RoofCell> layer, RoofPlan.Column column,
            Direction side) {
        RoofPlan.RoofCell neighbour = layer.get(new RoofPlan.Column(
                column.x() + side.getStepX(), column.z() + side.getStepZ()));
        return neighbour != null
                && neighbour.y() == layer.get(column).y() + 1
                && (((neighbour.role() == RoofPlan.Role.SLOPE
                        || neighbour.role() == RoofPlan.Role.VALLEY
                        || neighbour.role() == RoofPlan.Role.EAVE)
                && neighbour.facing() == side)
                || oneWidthRidgeTowards(neighbour, side));
    }

    /** The neighbour on {@code side} is a slope/valley one row up, rising away. */
    private static boolean risingTowards(
            Map<RoofPlan.Column, RoofPlan.RoofCell> layer, RoofPlan.Column column,
            Direction side) {
        RoofPlan.RoofCell neighbour = layer.get(new RoofPlan.Column(
                column.x() + side.getStepX(), column.z() + side.getStepZ()));
        return neighbour != null
                && neighbour.y() == layer.get(column).y() + 1
                && (((neighbour.role() == RoofPlan.Role.SLOPE
                        || neighbour.role() == RoofPlan.Role.VALLEY)
                && neighbour.facing() == side)
                || oneWidthRidgeTowards(neighbour, side));
    }

    /** A one-width ridge is a bottom slab and rises on both perpendicular sides. */
    private static boolean oneWidthRidgeTowards(
            RoofPlan.RoofCell neighbour, Direction side) {
        if (neighbour.role() != RoofPlan.Role.RIDGE || neighbour.owner() == null
                || neighbour.owner().ridgeWidth() != 1 || neighbour.facing() != null) {
            return false;
        }
        return neighbour.owner().ridgeAxis() == RoofPlan.RidgeAxis.X
                ? side.getAxis() == Direction.Axis.Z : side.getAxis() == Direction.Axis.X;
    }

    /**
     * Perpendicular eaves on adjacent rows of an existing roof face form one
     * crossing: the upper becomes a full block and the lower is removed. At an
     * open notch outside every source face they are free eave ends, not a
     * valley bottom, so both stairs stay. A larger height gap also keeps both.
     */
    private static Map<RoofPlan.Column, RoofPlan.RoofCell> dropPerpendicularEaveLayers(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, RoofPlan.RoofCell> underRoofs,
            CellSet roofFaces, Set<RoofPlan.Column> tripwires) {
        Map<RoofPlan.Column, RoofPlan.RoofCell> kept = new TreeMap<>();
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : underRoofs.entrySet()) {
            RoofPlan.RoofCell top = cells.get(entry.getKey());
            RoofPlan.RoofCell under = entry.getValue();
            if (top != null && top.role() == RoofPlan.Role.EAVE
                    && roofFaces.contains(entry.getKey().x(), entry.getKey().z())) {
                if (under.role() == RoofPlan.Role.EAVE
                        && top.facing() != null && under.facing() != null
                        && top.facing() != under.facing()
                        && top.facing().getOpposite() != under.facing()
                        && top.y() == under.y() + 1) {
                    // Only adjacent rows can form this crossing's valley bottom.
                    // Separated perpendicular eaves keep both stair layers.
                    // Two eave lines crossing at a valley bottom: the upper stair
                    // becomes a full block, and the row above gets the safety
                    // string, exactly like the same-cell opposite-eave rule.
                    cells.put(entry.getKey(), new RoofPlan.RoofCell(
                            top.y(), RoofPlan.Role.SOLID, null, null));
                    tripwires.add(entry.getKey());
                    continue;
                }
            }
            kept.put(entry.getKey(), under);
        }
        return kept;
    }

    /**
     * An eave line crossing a ridge ends on the ridge stair. That block is the
     * eave's step, not a ridge slab: the ridge cell takes the eave row and its
     * facing. This applies to one- and two-column ridges; the separate
     * RIDGE_OVERHANG cells at one-width ridge ends remain slabs.
     */
    private static void replaceRidgeAtEaveCrossings(
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells) {
        for (RoofPlan.Column column : new ArrayList<>(cells.keySet())) {
            RoofPlan.RoofCell cell = cells.get(column);
            if (cell.role() != RoofPlan.Role.RIDGE || cell.owner() == null) {
                continue;
            }
            boolean alongX = cell.owner().ridgeAxis() == RoofPlan.RidgeAxis.X;
            Direction[] sides = alongX
                    ? new Direction[]{Direction.NORTH, Direction.SOUTH}
                    : new Direction[]{Direction.WEST, Direction.EAST};
            for (Direction side : sides) {
                RoofPlan.RoofCell neighbour = cells.get(new RoofPlan.Column(
                        column.x() + side.getStepX(), column.z() + side.getStepZ()));
                if (neighbour == null || neighbour.role() != RoofPlan.Role.EAVE
                        || neighbour.y() != cell.y() + 1
                        || neighbour.facing() == null) {
                    continue;
                }
                cells.put(column, new RoofPlan.RoofCell(
                        cell.y(), RoofPlan.Role.EAVE, null, neighbour.facing()));
                break;
            }
        }
    }

    /**
     * A lower roof surface is hidden below the primary eave where the primary
     * eave overhangs it. The one-surface map cannot hold both; keep the highest
     * lower layer separately. Only a column whose primary surface is an eave
     * row of its own piece is exposed; an interior overlap is roof volume and
     * must not be stacked.
     *
     * <p>Pieces are sorted by ridge height for a deterministic tie-break. The
     * layer itself is chosen by the actual column height, not by ridge order:
     * a lower-ridge piece can still have the higher local surface.</p>
     */
    private static Map<RoofPlan.Column, RoofPlan.RoofCell> underRoofs(
            CellSet footprint,
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            List<RoofPlan.Piece> pieces, int wallTopY, CellSet atticHoles) {
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> under = new TreeMap<>();
        List<RoofPlan.Piece> order = new ArrayList<>(pieces);
        order.sort(Comparator.comparingInt(RoofPlan.Piece::ridgeY).reversed());
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : cells.entrySet()) {
            RoofPlan.Column column = entry.getKey();
            RoofPlan.RoofCell primary = entry.getValue();
            RoofPlan.Piece owner = primary.owner();
            if (owner == null
                    || !isEaveColumn(owner, column)
                    || isGableFaceColumn(owner, column)
                    || atticHoles.contains(column.x(), column.z())) {
                continue;
            }
            RoofPlan.RoofCell best = null;
            for (RoofPlan.Piece piece : order) {
                if (piece == owner
                        || !piece.domain().contains(column.x(), column.z())) {
                    continue;
                }
                OptionalInt height = surfaceHeight(piece, column.x(), column.z());
                if (height.isEmpty()) {
                    continue;
                }
                int y = height.getAsInt();
                if (y <= wallTopY || y >= primary.y()) {
                    continue;
                }
                if (best != null && y <= best.y()) {
                    continue;
                }
                Direction facing = slopeFacing(piece, column);
                if (facing == null) {
                    facing = eaveFacing(cells, footprint, column, y);
                }
                if (facing == null) {
                    facing = Direction.NORTH;
                }
                best = new RoofPlan.RoofCell(
                        y, RoofPlan.Role.SLOPE, piece, facing);
            }
            if (best != null) {
                under.put(column, best);
            }
        }
        return under;
    }

    /**
     * True when the column is on the outer ring of the piece's roof rectangle.
     * That ring is the eave overhang on all four sides; columns inside it are
     * the piece's own roof interior and must not stack. {@code RectInt} is
     * end-exclusive, so the far ring is x1-1 or z1-1.
     */
    private static boolean isEaveColumn(
            RoofPlan.Piece piece, RoofPlan.Column column) {
        if (piece.leanShape() != RoofPlan.LeanShape.GABLE) {
            return false;
        }
        RectInt rect = piece.rect();
        return column.x() == rect.x0() || column.x() == rect.x1() - 1
                || column.z() == rect.z0() || column.z() == rect.z1() - 1;
    }

    /**
     * True when the column is on one of the piece's two gable end planes. Those
     * planes are wall faces, not eave overhangs; a lower surface must not be
     * stacked under them or the main gable wall would be shortened.
     */
    private static boolean isGableFaceColumn(
            RoofPlan.Piece piece, RoofPlan.Column column) {
        if (piece.leanShape() != RoofPlan.LeanShape.GABLE) {
            return false;
        }
        RectInt rect = piece.rect();
        boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
        int low = alongX ? rect.x0() : rect.z0();
        int high = alongX ? rect.x1() : rect.z1();
        int value = alongX ? column.x() : column.z();
        int lowPlane = low + 1;
        int highPlane = high - 2;
        return (lowPlane < highPlane && value == lowPlane)
                || (highPlane > lowPlane && value == highPlane);
    }

    /**
     * The one-cell expansion of a projection's outer boundary. Each maximal
     * rectangle is expanded once on its own bounds by one cell on all four
     * sides (x0-1, x1+1, z0-1, z1+1), so the four corner cells come with the
     * rectangle and no per-cell neighbour enumeration is needed. Using one
     * whole-building bounding box here would fill an L or T notch, so the
     * projection is split into rectangles first and the expansions unioned.
     */
    private static CellSet expandProjection(CellSet projection) {
        CellSet.Builder builder = CellSet.builder();
        for (RectInt rect : decompose(projection, Integer.MAX_VALUE)) {
            builder.add(rect.expand(1));
        }
        return builder.build();
    }

    /** The 8-neighbour dilation, shared by the lower roof wall band. */
    private static CellSet dilate(CellSet cells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    builder.add(new RectInt(cell.x() + dx, cell.x() + dx + 1,
                            cell.z() + dz, cell.z() + dz + 1));
                }
            }
        }
        return builder.build();
    }

    /**
     * Height of a piece's slope plane at a column. The plane is constant along
     * the ridge axis and extends over the piece domain; a relative wing may
     * reach across the main rectangle until the two planes meet. Across the
     * slope it ends at the base row of the rectangle.
     */
    private static OptionalInt surfaceHeight(
            RoofPlan.Piece piece, int x, int z) {
        if (piece.leanShape() == RoofPlan.LeanShape.THREE_WAY) {
            int peak = (int) Math.floor(piece.halfSpan() * piece.pitch() + 1e-9);
            int distance = Math.min(piece.threeWayDistance(x, z), peak);
            return OptionalInt.of(piece.baseY() + peak
                    - (int) Math.floor(distance * piece.pitch() + 1e-9));
        }
        int v = piece.ridgeAxis() == RoofPlan.RidgeAxis.X ? z : x;
        double distance = Math.abs(v - piece.ridgeLine());
        if (distance > piece.halfSpan() + 1e-9) {
            return OptionalInt.empty();
        }
        int y = piece.baseY() + (int) Math.floor(
                (piece.halfSpan() - distance) * piece.pitch() + 1e-9);
        return OptionalInt.of(y);
    }

    /**
     * The highest surface over the column, or null for a leftover. A relative
     * wing may extend its domain across the main rectangle until the planes
     * meet; the higher plane owns each overlapping column, so the seam is a
     * continuous diagonal instead of a vertical wall. Ties prefer a ridge
     * column, then the smaller rectangle, then the earlier piece, which keeps
     * the choice deterministic without ever throwing on a legal overlap.
     */
    private static RoofPlan.Piece ownerAt(
            List<RoofPlan.Piece> pieces, int x, int z) {
        RoofPlan.Piece best = null;
        int bestY = Integer.MIN_VALUE;
        for (RoofPlan.Piece piece : pieces) {
            if (!piece.domain().contains(x, z)) {
                continue;
            }
            OptionalInt height = surfaceHeight(piece, x, z);
            if (height.isEmpty()) {
                continue;
            }
            int y = height.getAsInt();
            if (best == null || y > bestY
                    || (y == bestY && prefers(piece, best, x, z, y))) {
                best = piece;
                bestY = y;
            }
        }
        return best;
    }

    private static boolean prefers(RoofPlan.Piece candidate,
            RoofPlan.Piece current, int x, int z, int y) {
        // A relative wing whose gable has two ridge columns must keep the
        // ridge column where it meets the main slope. Without this the tie
        // goes to MAIN, the wing ridge stops one row short, and the stair at
        // the contact keeps the main slope facing. The axis check separates a
        // relative wing (perpendicular ridge) from a gable-side wing.
        if (candidate.role() == RoofPlan.PieceRole.WING
                && current.role() == RoofPlan.PieceRole.MAIN
                && candidate.leanShape() == RoofPlan.LeanShape.GABLE
                && candidate.contactEnd() != RoofPlan.Piece.NO_CONTACT_END
                && candidate.ridgeWidth() == 2
                && candidate.ridgeAxis() != current.ridgeAxis()
                && candidate.isRidge(x, z) && y == candidate.ridgeY()
                && !(current.isRidge(x, z) && y == current.ridgeY())) {
            return true;
        }
        if (candidate.role() != current.role()) {
            return candidate.role() == RoofPlan.PieceRole.MAIN;
        }
        boolean candidateRidge = candidate.isRidge(x, z)
                && y == candidate.ridgeY();
        boolean currentRidge = current.isRidge(x, z)
                && y == current.ridgeY();
        if (candidateRidge != currentRidge) {
            return candidateRidge;
        }
        int candidateArea = candidate.rect().area();
        int currentArea = current.rect().area();
        return candidateArea != currentArea
                ? candidateArea < currentArea : false;
    }

    private static RoofPlan.RoofCell describeCell(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, CellSet footprint,
            int wallTopY, RoofPlan.Column column, RoofPlan.RoofCell raw) {
        RoofPlan.Piece owner = raw.owner();
        if (owner == null) {
            return raw;
        }
        int y = raw.y();
        RoofPlan.Role role;
        // The cube's own edge rows are slope, not eave: the eave ring is hung
        // afterwards by RoofEaves, outside the cube.
        if (owner.isRidge(column.x(), column.z())
                && y == owner.ridgeY()) {
            role = RoofPlan.Role.RIDGE;
        } else if (higherNeighbours(cells, column, y) >= 2) {
            role = RoofPlan.Role.VALLEY;
        } else {
            role = RoofPlan.Role.SLOPE;
        }
        Direction facing;
        if (role == RoofPlan.Role.RIDGE) {
            facing = ridgeFacing(owner, column, y);
        } else {
            // A stair belongs to its own piece's plane: its rise direction comes
            // from that piece's ridge line, never from a neighbour of another
            // piece. Neighbour-driven facing is only the fallback for a column
            // that lies exactly on the ridge line.
            facing = slopeFacing(owner, column);
            if (facing == null && role == RoofPlan.Role.EAVE) {
                facing = eaveFacing(cells, footprint, column, y);
            }
            if (facing == null && role != RoofPlan.Role.EAVE) {
                facing = insideFacing(cells, column, y, role, owner);
            }
            if (facing == null) {
                facing = Direction.NORTH;
            }
        }
        return new RoofPlan.RoofCell(y, role, owner, facing);
    }

    /**
     * Rise direction of one piece's plane at one column: the stairs open down
     * the slope, away from the piece's own ridge, so {@code facing} points at
     * the ridge. Every piece uses this, not only a wing: a main piece can sit
     * next to a wing whose higher cells would otherwise pull the seam stairs
     * sideways. This stays defined for a one-row ridge.
     */
    private static Direction slopeFacing(
            RoofPlan.Piece owner, RoofPlan.Column column) {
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

    private static boolean isOuterColumn(CellSet footprint, int x, int z) {
        for (Direction side : SIDES) {
            if (!footprint.contains(x + side.getStepX(), z + side.getStepZ())) {
                return true;
            }
        }
        return false;
    }

    private static Direction eaveFacing(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, CellSet footprint,
            RoofPlan.Column column, int y) {
        Direction higher = highestFacing(cells, column, y);
        if (higher != null) {
            return higher;
        }
        // A convex corner touches the footprint only diagonally. The stair
        // must climb toward that diagonal instead of facing the open outside,
        // which would point every other corner stair away from its roof.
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
            if (valley.owner() != null
                    && slopeFacing(valley.owner(), column) != null) {
                // A valley keeps the slope facing chosen at describeCell:
                // retargeting it to the highest neighbour flips one row at the
                // contact seam and makes the stair row turn.
                continue;
            }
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
     * Facing for a flat-roof eave stair, or null for a slab. Only a cell on a
     * straight outer edge becomes a stair: exactly one orthogonal neighbour is
     * outside the footprint, and its opposite is inside the run. Corners, a
     * one-cell-wide strip and an enclosed seam stay slabs, so the run turns at
     * the corner through a half block instead of two stairs sharing a corner.
     */
    private static Direction flatStairFacing(CellSet footprint, int x, int z) {
        int outside = 0;
        Direction open = null;
        for (Direction side : SIDES) {
            if (!footprint.contains(x + side.getStepX(), z + side.getStepZ())) {
                outside++;
                open = side;
            }
        }
        if (outside == 0 || open == null) {
            return null;
        }
        if (outside == 1) {
            return open.getOpposite();
        }
        // At a convex corner the orthogonal neighbour is inside the strip but
        // the actual roof corner is diagonal. Climb toward that diagonal so
        // the stair does not point back along the strip.
        if (footprint.contains(x + 1, z + 1) || footprint.contains(x + 1, z - 1)) {
            return Direction.EAST;
        }
        if (footprint.contains(x - 1, z + 1) || footprint.contains(x - 1, z - 1)) {
            return Direction.WEST;
        }
        if (footprint.contains(x + 1, z + 1) || footprint.contains(x - 1, z + 1)) {
            return Direction.SOUTH;
        }
        return Direction.NORTH;
    }

    /**
     * Places gable windows on exterior gable faces from the configured rule.
     * The component span height is the actual available wall band, not a fixed
     * two rows: the layer table addresses it from the top, so a taller gable may
     * keep more wall above the glass.
     */
    private static List<RoofPlan.GableWindow> gableWindows(
            List<GableFace> faces,
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            int baseY, long rootSeed, GableWindowRule rule) {
        if (!rule.enabled() || rule.chance() <= 0 || rule.count().max() == 0) {
            return List.of();
        }
        List<RoofPlan.GableWindow> windows = new ArrayList<>();
        Set<RoofPlan.Column> used = new HashSet<>();
        int total = 0;
        for (GableFace faceGroup : faces) {
            RoofPlan.Piece piece = faceGroup.piece();
            RoofPlan.RidgeAxis axis = piece.ridgeAxis();
            boolean alongX = axis == RoofPlan.RidgeAxis.X;
            Map<Integer, List<RoofPlan.GableFill>> byFixed = new TreeMap<>();
            for (RoofPlan.GableFill fill : faceGroup.fills()) {
                int fixed = alongX ? fill.column().x() : fill.column().z();
                byFixed.computeIfAbsent(fixed, ignored -> new ArrayList<>()).add(fill);
            }
            for (Map.Entry<Integer, List<RoofPlan.GableFill>> fixedEntry : byFixed.entrySet()) {
                if (rule.maxTotal() > 0 && total >= rule.maxTotal()) {
                    break;
                }
                List<RoofPlan.GableFill> filled = new ArrayList<>(fixedEntry.getValue());
                filled.sort(Comparator.comparingInt(
                        fill -> alongX ? fill.column().z() : fill.column().x()));
                int fixed = fixedEntry.getKey();
                int startIndex = 0;
                while (startIndex < filled.size()) {
                    int endIndex = startIndex + 1;
                    while (endIndex < filled.size()) {
                        int previous = alongX ? filled.get(endIndex - 1).column().z()
                                : filled.get(endIndex - 1).column().x();
                        int current = alongX ? filled.get(endIndex).column().z()
                                : filled.get(endIndex).column().x();
                        if (current != previous + 1) {
                            break;
                        }
                        endIndex++;
                    }
                    List<RoofPlan.GableFill> face = new ArrayList<>(
                            filled.subList(startIndex, endIndex));
                    startIndex = endIndex;
                    if (face.size() < 3) {
                        continue;
                    }
                    int perp0 = alongX ? face.get(0).column().z() : face.get(0).column().x();
                    int perp1 = alongX
                            ? face.get(face.size() - 1).column().z()
                            : face.get(face.size() - 1).column().x();
                    long decision = SeedResolver.derive(rootSeed,
                            "roof.gable.window." + axis + "." + fixed
                                    + "." + perp0 + "." + perp1);
                    if (Long.remainderUnsigned(decision, 100L) >= rule.chance()) {
                        continue;
                    }
                    StableRandom random = new StableRandom(decision);
                    int wanted = ComponentRuleResolver.chooseCount(rule.count(), random);
                    if (rule.maxTotal() > 0) {
                        wanted = Math.min(wanted, rule.maxTotal() - total);
                    }
                    for (int n = 0; n < wanted; n++) {
                        RoofPlan.GableWindow window = placeFaceWindow(
                                face, piece, axis, fixed, perp0, perp1, cells, baseY,
                                rule, used);
                        if (window == null) {
                            break;
                        }
                        windows.add(window);
                        used.addAll(window.cells());
                        total++;
                        if (rule.maxTotal() > 0 && total >= rule.maxTotal()) {
                            break;
                        }
                    }
                }
            }
        }
        return windows;
    }

    private static RoofPlan.GableWindow placeFaceWindow(
            List<RoofPlan.GableFill> face,
            RoofPlan.Piece piece,
            RoofPlan.RidgeAxis axis,
            int fixed,
            int perp0,
            int perp1,
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            int baseY,
            GableWindowRule rule,
            Set<RoofPlan.Column> used) {
        int anchor = gableWindowFromY(baseY, face.size());
        int outside = outsideCoordinate(piece, fixed, axis == RoofPlan.RidgeAxis.X);
        for (int glassWidth : rule.widthPriority()) {
            int componentWidth = glassWidth + 2;
            if (glassWidth < 1 || componentWidth > face.size()) {
                continue;
            }
            int maxStart = face.size() - 1 - glassWidth;
            int center = (face.size() - glassWidth) / 2;
            for (int shift = 0; shift < face.size(); shift++) {
                int start = center + (shift % 2 == 0 ? shift / 2 : -(shift + 1) / 2);
                if (start < 1 || start > maxStart) {
                    continue;
                }
                List<RoofPlan.Column> windowCells = new ArrayList<>();
                int bottom = anchor;
                int top = Integer.MAX_VALUE;
                boolean fits = true;
                for (int i = start; i < start + glassWidth; i++) {
                    RoofPlan.GableFill fill = face.get(i);
                    windowCells.add(fill.column());
                    bottom = Math.max(bottom, fill.fromY());
                    top = Math.min(top, fill.toY());
                }
                if (top < bottom || top - bottom + 1 < 3) {
                    continue;
                }
                int height = top - bottom + 1;
                for (RoofPlan.Column cell : windowCells) {
                    if (used.contains(cell)) {
                        fits = false;
                        break;
                    }
                    RoofPlan.RoofCell surface = cells.get(new RoofPlan.Column(
                            axis == RoofPlan.RidgeAxis.X ? outside : cell.x(),
                            axis == RoofPlan.RidgeAxis.X ? cell.z() : outside));
                    if (surface != null && surface.y() >= bottom
                            && surface.y() < bottom + height) {
                        fits = false;
                        break;
                    }
                }
                if (!fits) {
                    continue;
                }
                return new RoofPlan.GableWindow(windowCells, bottom, height, axis);
            }
        }
        return null;
    }

    /** The column just outside a gable wall plane, away from the piece interior. */
    private static int outsideCoordinate(RoofPlan.Piece piece, int fixed, boolean alongX) {
        double middle = alongX
                ? (piece.rect().x0() + piece.rect().x1() - 1) / 2.0
                : (piece.rect().z0() + piece.rect().z1() - 1) / 2.0;
        return fixed <= middle ? fixed - 1 : fixed + 1;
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
     * Closes each gable end of a piece. The face is the plane one cell inside
     * the rect end, filled from the wall top to the roof surface below it. The
     * contact end of a wing is internal: the main gable wall already closes
     * that seam, so it is skipped. THREE_WAY pieces have no gable ends.
     */
    private record GableFace(RoofPlan.Piece piece, List<RoofPlan.GableFill> fills) {
    }

    private record GableFillSet(
            List<RoofPlan.GableFill> merged, List<GableFace> faces) {
    }

    private static GableFillSet gableFills(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, int wallTopY,
            List<RoofPlan.Piece> pieces) {
        TreeMap<RoofPlan.Column, Integer> tops = new TreeMap<>();
        List<GableFace> faces = new ArrayList<>();
        for (RoofPlan.Piece piece : pieces) {
            if (piece.leanShape() != RoofPlan.LeanShape.GABLE) {
                continue;
            }
            RectInt rect = piece.rect();
            boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
            int low = alongX ? rect.x0() : rect.z0();
            int high = alongX ? rect.x1() : rect.z1();
            int perp0 = alongX ? rect.z0() : rect.x0();
            int perp1 = alongX ? rect.z1() : rect.x1();
            boolean lowContact = piece.contactEnd() == low;
            boolean highContact = piece.contactEnd() == high;
            // The gable wall spans the piece's whole end row, corners included:
            // the cube edge is the wall plane and the eave hangs outside it.
            int inner0 = perp0;
            int inner1 = perp1 - 1;
            // The piece is the room cube: its own end rows are the wall planes,
            // and the eave ring is hung outside them afterwards.
            int lowPlane = low;
            int highPlane = high - 1;
            TreeMap<RoofPlan.Column, Integer> ownTops = new TreeMap<>();
            if (inner0 <= inner1) {
                int sweep1 = inner1 + 1;
                if (lowPlane == highPlane) {
                    // A one-cell ridge span has one wall row for both ends.
                    if (!(lowContact && highContact)) {
                        addGablePlane(ownTops, cells, wallTopY, piece, alongX,
                                lowPlane, inner0, sweep1);
                    }
                } else {
                    if (!lowContact) {
                        addGablePlane(ownTops, cells, wallTopY, piece, alongX,
                                lowPlane, inner0, sweep1);
                    }
                    if (!highContact) {
                        addGablePlane(ownTops, cells, wallTopY, piece, alongX,
                                highPlane, inner0, sweep1);
                    }
                }
            }
            if (!ownTops.isEmpty()) {
                List<RoofPlan.GableFill> pieceFills = new ArrayList<>();
                for (Map.Entry<RoofPlan.Column, Integer> entry : ownTops.entrySet()) {
                    pieceFills.add(new RoofPlan.GableFill(
                            entry.getKey(), gableBaseY(wallTopY), entry.getValue(),
                            false));
                    tops.merge(entry.getKey(), entry.getValue(), Math::max);
                }
                faces.add(new GableFace(piece, pieceFills));
            }
        }
        List<RoofPlan.GableFill> fills = new ArrayList<>();
        for (Map.Entry<RoofPlan.Column, Integer> entry : tops.entrySet()) {
            fills.add(new RoofPlan.GableFill(
                    entry.getKey(), gableBaseY(wallTopY), entry.getValue(),
                    false));
        }
        return new GableFillSet(fills, faces);
    }

    private static void addGablePlane(
            TreeMap<RoofPlan.Column, Integer> tops,
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, int wallTopY,
            RoofPlan.Piece piece,
            boolean alongX, int fixed, int from, int to) {
        int fillBaseY = gableBaseY(wallTopY);
        for (int v = from; v < to; v++) {
            RoofPlan.Column column = alongX
                    ? new RoofPlan.Column(fixed, v)
                    : new RoofPlan.Column(v, fixed);
            OptionalInt ownHeight = surfaceHeight(piece, column.x(), column.z());
            if (ownHeight.isEmpty() || ownHeight.getAsInt() <= fillBaseY) {
                continue;
            }
            RoofPlan.RoofCell primary = cells.get(column);
            int top = ownHeight.getAsInt() - 1;
            if (primary != null && primary.owner() != piece) {
                // A main gable end is the actual wall face and must close even
                // when another piece owns the surface at that column. A wing
                // face is only closed when it stays under an exposed eave; an
                // interior column would become a pillar inside the upper roof.
                // The shared eave pass writes eave cells without a piece owner,
                // so a null owner counts as an exposed eave too.
                if (piece.role() != RoofPlan.PieceRole.MAIN) {
                    RoofPlan.Piece primaryOwner = primary.owner();
                    if (primary.y() <= wallTopY
                            || (primaryOwner != null
                                    && !isEaveColumn(primaryOwner, column))
                            || (primaryOwner != null
                                    && isGableFaceColumn(primaryOwner, column))) {
                        continue;
                    }
                    top = Math.min(top, primary.y() - 1);
                }
            }
            if (top < fillBaseY) {
                continue;
            }
            tops.merge(column, top, Math::max);
        }
    }

    /** The roof cube's lowest surface row; gable fills must not touch the room ceiling below it. */
    private static int gableBaseY(int wallTopY) {
        return wallTopY + 2;
    }

    private static int sharedLength(RectInt a, RectInt b) {
        if (a.x1() == b.x0() || b.x1() == a.x0()) {
            return Math.min(a.z1(), b.z1()) - Math.max(a.z0(), b.z0());
        }
        if (a.z1() == b.z0() || b.z1() == a.z0()) {
            return Math.min(a.x1(), b.x1()) - Math.max(a.x0(), b.x0());
        }
        return 0;
    }

    /**
     * A symmetric gable: the ridge is the middle row of the short axis and the
     * pitch is one row per step. This is the only piece shape that does not
     * depend on a neighbour; height over the main ridge is handled by
     * {@link #splitIntoBackToBackSheds}.
     */
    private static RoofPlan.Piece gablePiece(
            RectInt rect, RoofPlan.RidgeAxis axis, RoofPlan.PieceRole role,
            int baseY) {
        return gablePiece(rect, axis, role, baseY, CellSet.of(rect));
    }

    private static RoofPlan.Piece gablePiece(
            RectInt rect, RoofPlan.RidgeAxis axis, RoofPlan.PieceRole role,
            int baseY, CellSet domain) {
        int v0 = axis == RoofPlan.RidgeAxis.X ? rect.z0() : rect.x0();
        int v1 = axis == RoofPlan.RidgeAxis.X ? rect.z1() : rect.x1();
        double ridgeLine = v0 + (v1 - v0 - 1) / 2.0;
        double halfSpan = (v1 - v0 - 1) / 2.0;
        return new RoofPlan.Piece(rect, axis, ridgeLine, halfSpan, baseY, PITCH,
                role, domain);
    }

    private static List<RectInt> decompose(CellSet clean, int limit) {
        CellSet remaining = clean;
        List<RectInt> rectangles = new ArrayList<>();
        while (rectangles.size() < limit) {
            CellSet.Cell anchor = null;
            for (CellSet.Cell cell : remaining) {
                if (anchor == null || cell.x() < anchor.x()
                        || (cell.x() == anchor.x() && cell.z() < anchor.z())) {
                    anchor = cell;
                }
            }
            if (anchor == null) {
                break;
            }
            int x0 = anchor.x();
            int z0 = anchor.z();
            int x1 = x0;
            while (remaining.contains(x1, z0)) {
                x1++;
            }
            int z1 = z0;
            while (fullRow(remaining, x0, x1, z1)) {
                z1++;
            }
            RectInt rectangle = new RectInt(x0, x1, z0, z1);
            rectangles.add(rectangle);
            remaining = remaining.difference(CellSet.of(rectangle));
        }
        return Collections.unmodifiableList(rectangles);
    }

    private static boolean fullRow(CellSet cells, int x0, int x1, int z) {
        for (int x = x0; x < x1; x++) {
            if (!cells.contains(x, z)) {
                return false;
            }
        }
        return true;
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
