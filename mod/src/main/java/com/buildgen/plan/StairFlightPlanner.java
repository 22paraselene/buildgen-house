package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.Direction;

/**
 * Turns a {@link StairReservation} stair room into the concrete C1 flight: two
 * landings, the rising treads, the upper-floor opening and (for spirals) the
 * center column. The stair room is the clear interior; the flight fills it.
 *
 * <p>A straight flight uses one bottom stair per block, so its room is
 * {@code 2 x (storey+2)} and both doors share one long side. A half-tread
 * spiral uses two slabs per block ({@code 2 * storey} treads) and winds around
 * the center column for more than one turn, so its exit ring cell may leave
 * through any outer side; both flights rise exactly one storey.</p>
 */
public final class StairFlightPlanner {
    private static final int RING_SIZE = 8;
    private static final String TURN_SEED = "stair.turn";

    private StairFlightPlanner() {
    }

    public static int treadCount(StairReservation reservation) {
        Objects.requireNonNull(reservation, "reservation");
        return reservation.treadCount();
    }

    /** Floor-to-floor rise derived from the stair's tread count. */
    public static int floorRise(StairReservation reservation) {
        int treads = treadCount(reservation);
        if (reservation.kind() == StairKind.STRAIGHT) {
            return treads;
        }
        // Eight half treads rise four blocks; a six-row storey adds one full
        // straight step, and the last block up onto the landing is the slab.
        return (treads + 1) / 2 + 1;
    }

    /** Plans the segment for an already committed ground floor plan. */
    public static StairFlight plan(GroundFloorPlan ground) {
        Objects.requireNonNull(ground, "ground");
        StairReservation reservation = ground.stair()
                .orElseThrow(() -> new PlanValidationException(
                        "stair_flight", "ground floor has no stair room"));
        return plan(reservation, ground.floor().floorY(), ground.rootSeed());
    }

    /** Plans with the spiral turn stored in the reservation. */
    public static StairFlight plan(StairReservation reservation, int lowerY, long rootSeed) {
        Objects.requireNonNull(reservation, "reservation");
        return reservation.kind() == StairKind.STRAIGHT
                ? straight(reservation, lowerY)
                : spiral(reservation, lowerY,
                        reservation.turnDirection().orElseGet(() -> turnFromSeed(rootSeed)));
    }

    /** Plans with an explicit spiral turn; straight reservations ignore it. */
    public static StairFlight plan(
            StairReservation reservation, int lowerY, TurnDirection forcedTurn) {
        Objects.requireNonNull(reservation, "reservation");
        Objects.requireNonNull(forcedTurn, "forcedTurn");
        return reservation.kind() == StairKind.STRAIGHT
                ? straight(reservation, lowerY)
                : spiral(reservation, lowerY, forcedTurn);
    }

    /**
     * Derives the spiral winding from a named child seed so the same root seed
     * always produces the same turn.
     */
    public static TurnDirection turnFromSeed(long rootSeed) {
        StableRandom random = new StableRandom(SeedResolver.derive(rootSeed, TURN_SEED));
        return random.nextInt(2) == 0 ? TurnDirection.CLOCKWISE : TurnDirection.COUNTER_CLOCKWISE;
    }

    /** Straight flight inside a 6x2 room; both doors share one long side. */
    public static StairFlight straight(StairReservation reservation, int lowerY) {
        Objects.requireNonNull(reservation, "reservation");
        if (reservation.kind() != StairKind.STRAIGHT) {
            throw new PlanValidationException("stair_flight",
                    "straight planner got kind " + reservation.kind());
        }
        RectInt bounds = reservation.cells().bounds()
                .orElseThrow(() -> new PlanValidationException(
                        "stair_flight", "straight stair room is empty"));
        int width = bounds.width();
        int height = bounds.height();
        int treadsCount = reservation.treadCount();
        if (!((width == treadsCount + 4 && height == 2)
                || (width == 2 && height == treadsCount + 4))) {
            throw new PlanValidationException("stair_flight",
                    "straight stair room must be 2x" + (treadsCount + 4)
                            + " or transposed: " + bounds);
        }
        boolean horizontal = width > height;
        BoundaryEdge entry = reservation.entryDoorEdge();
        int entryEnd = horizontal
                ? (entry.x() == bounds.x0() ? bounds.x0() : bounds.x1() - 1)
                : (entry.z() == bounds.z0() ? bounds.z0() : bounds.z1() - 1);
        int run = entryEnd == (horizontal ? bounds.x0() : bounds.z0()) ? 1 : -1;
        Orientation ascent = orientationAlong(horizontal, run);

        // Two cells of standing room at each opening: the first cell hugs the
        // living edge, the second is where the player steps onto the flight.
        int landingLow = Math.min(entryEnd, entryEnd + run);
        int landingHigh = Math.max(entryEnd, entryEnd + run) + 1;
        RectInt landing0 = horizontal
                ? new RectInt(landingLow, landingHigh, bounds.z0(), bounds.z1())
                : new RectInt(bounds.x0(), bounds.x1(), landingLow, landingHigh);
        List<StairTread> treads = new ArrayList<>(treadsCount);
        for (int i = 0; i < treadsCount; i++) {
            int column = entryEnd + run * (i + 2);
            RectInt footprint = horizontal
                    ? new RectInt(column, column + 1, bounds.z0(), bounds.z1())
                    : new RectInt(bounds.x0(), bounds.x1(), column, column + 1);
            treads.add(new StairTread(
                    footprint, lowerY + 1 + i, ascent, StairShape.STRAIGHT, TreadHalf.BOTTOM));
        }
        int exitNext = entryEnd + run * (treadsCount + 2);
        int exitLow = Math.min(exitNext, exitNext + run);
        int exitHigh = Math.max(exitNext, exitNext + run) + 1;
        RectInt landing1 = horizontal
                ? new RectInt(exitLow, exitHigh, bounds.z0(), bounds.z1())
                : new RectInt(bounds.x0(), bounds.x1(), exitLow, exitHigh);

        return new StairFlight(
                StairKind.STRAIGHT,
                reservation.hostRoomId(),
                lowerY,
                lowerY + treadsCount,
                CellSet.of(landing0),
                CellSet.of(landing1),
                CellSet.of(),
                unionTreads(treads),
                CellSet.of(),
                java.util.Optional.empty(),
                java.util.Optional.of(ascent),
                treads,
                reservation.upperDoorEdge());
    }

    /**
     * Spiral flight: eight half treads wind one full turn around the 3x3 well,
     * so the exit comes back to the side the entry is on. A six-row storey adds
     * one full straight tread on the landing strip, which closes the last block
     * between the top half tread and the upper slab.
     */
    public static StairFlight spiral(
            StairReservation reservation, int lowerY, TurnDirection turn) {
        Objects.requireNonNull(reservation, "reservation");
        Objects.requireNonNull(turn, "turn");
        if (reservation.kind() != StairKind.SPIRAL) {
            throw new PlanValidationException("stair_flight",
                    "spiral planner got kind " + reservation.kind());
        }
        RectInt well = spiralWell(reservation.cells());
        if (well == null) {
            throw new PlanValidationException("stair_flight",
                    "spiral stair room must be a 3x3 well with a 2x3 landing strip: "
                            + reservation.cells().bounds());
        }
        CellSet ringCells = ringOf(well);
        CellSet strip = reservation.cells().difference(ringCells);
        Side stripSide = spiralStripSide(well, reservation.cells());
        if (stripSide == null) {
            throw new PlanValidationException("stair_flight",
                    "spiral landing strip must sit on a single side of the well");
        }
        List<RectInt> ring = spiralRing(well);
        int entryIndex = middleRingIndex(stripSide);
        int sign = turn == TurnDirection.CLOCKWISE ? 1 : -1;
        int treadCount = reservation.treadCount();

        List<StairTread> treads = new ArrayList<>(treadCount);
        for (int i = 0; i < RING_SIZE; i++) {
            int index = Math.floorMod(entryIndex + sign * i, RING_SIZE);
            int nextIndex = Math.floorMod(entryIndex + sign * (i + 1), RING_SIZE);
            RectInt current = ring.get(index);
            RectInt next = ring.get(nextIndex);
            Orientation facing = orientationAlong(
                    next.x0() - current.x0(), next.z0() - current.z0());
            boolean corner = current.x0() != well.x0() + 1
                    && current.z0() != well.z0() + 1;
            StairShape shape = corner
                    ? (turn == TurnDirection.CLOCKWISE ? StairShape.INNER : StairShape.OUTER)
                    : StairShape.STRAIGHT;
            TreadHalf half = i % 2 == 0 ? TreadHalf.BOTTOM : TreadHalf.TOP;
            treads.add(new StairTread(current, lowerY + 1 + i / 2, facing, shape, half));
        }
        RectInt topRingCell = ring.get(Math.floorMod(entryIndex + sign * (RING_SIZE - 1), RING_SIZE));
        RectInt extraCell = stripCellOutside(strip, well, edgeOutward(topRingCell, stripSide));
        if (treadCount == RING_SIZE + 1) {
            if (extraCell == null) {
                throw new PlanValidationException("stair_flight",
                        "spiral landing strip has no cell outside the top half tread");
            }
            treads.add(new StairTread(extraCell, lowerY + 5, Orientation.of(
                    outwardDirection(stripSide)), StairShape.STRAIGHT, TreadHalf.FULL));
        }

        CellSet.Builder opening = CellSet.builder();
        for (RectInt cell : ring) {
            opening.add(cell);
        }
        if (extraCell != null && treadCount == RING_SIZE + 1) {
            opening.add(extraCell);
        }
        RectInt center = new RectInt(well.x0() + 1, well.x0() + 2, well.z0() + 1, well.z0() + 2);
        CellSet entryLanding = strip;
        CellSet exitLanding = treadCount == RING_SIZE + 1
                ? strip.difference(CellSet.of(extraCell))
                : strip;

        return new StairFlight(
                StairKind.SPIRAL,
                reservation.hostRoomId(),
                lowerY,
                lowerY + floorRise(reservation),
                entryLanding,
                exitLanding,
                CellSet.of(),
                opening.build(),
                CellSet.of(center),
                java.util.Optional.of(turn),
                java.util.Optional.empty(),
                treads,
                reservation.upperDoorEdge());
    }

    /** The 3x3 well of a spiral room, or null when the cells are not one. */
    public static RectInt spiralWell(CellSet cells) {
        RectInt bounds = cells.bounds().orElse(null);
        if (bounds == null) {
            return null;
        }
        List<RectInt> candidates = new ArrayList<>(2);
        if (bounds.width() == 3 && bounds.height() == 5) {
            candidates.add(new RectInt(bounds.x0(), bounds.x0() + 3,
                    bounds.z0() + 2, bounds.z0() + 5));
            candidates.add(new RectInt(bounds.x0(), bounds.x0() + 3,
                    bounds.z0(), bounds.z0() + 3));
        } else if (bounds.width() == 5 && bounds.height() == 3) {
            candidates.add(new RectInt(bounds.x0() + 2, bounds.x0() + 5,
                    bounds.z0(), bounds.z0() + 3));
            candidates.add(new RectInt(bounds.x0(), bounds.x0() + 3,
                    bounds.z0(), bounds.z0() + 3));
        }
        for (RectInt well : candidates) {
            CellSet ring = ringOf(well);
            boolean full = true;
            for (CellSet.Cell cell : ring) {
                if (!cells.contains(cell.x(), cell.z())) {
                    full = false;
                    break;
                }
            }
            if (!full) {
                continue;
            }
            if (cells.contains(well.x0() + 1, well.z0() + 1)) {
                continue;
            }
            CellSet rest = cells.difference(ring);
            if (rest.size() == 6 && rest.bounds().isPresent()) {
                return well;
            }
        }
        return null;
    }

    /** The eight ring cells of a 3x3 well. */
    public static CellSet ringOf(RectInt well) {
        CellSet.Builder builder = CellSet.builder();
        for (RectInt cell : spiralRing(well)) {
            builder.add(cell);
        }
        return builder.build();
    }

    /** Side of the well the landing strip sits on, or null when it is not one side. */
    public static Side spiralStripSide(RectInt well, CellSet cells) {
        CellSet strip = cells.difference(ringOf(well));
        RectInt stripBounds = strip.bounds().orElse(null);
        if (stripBounds == null) {
            return null;
        }
        if (stripBounds.z1() <= well.z0()) {
            return Side.NORTH;
        }
        if (stripBounds.z0() >= well.z1()) {
            return Side.SOUTH;
        }
        if (stripBounds.x1() <= well.x0()) {
            return Side.WEST;
        }
        if (stripBounds.x0() >= well.x1()) {
            return Side.EAST;
        }
        return null;
    }

    /** Ring index of the middle cell on one side of the well. */
    /** True when the cell lies on the outer row of {@code rect} on {@code side}. */
    public static boolean stripRow(Side side, RectInt rect, int x, int z) {
        return switch (side) {
            case NORTH -> z == rect.z0();
            case SOUTH -> z == rect.z1() - 1;
            case WEST -> x == rect.x0();
            case EAST -> x == rect.x1() - 1;
        };
    }

    private static int middleRingIndex(Side side) {
        return switch (side) {
            case NORTH -> 0;
            case EAST -> 2;
            case SOUTH -> 4;
            case WEST -> 6;
        };
    }

    private static RectInt stripCellOutside(CellSet strip, RectInt well, RectInt wanted) {
        if (wanted == null) {
            return null;
        }
        for (CellSet.Cell cell : strip) {
            if (cell.x() == wanted.x0() && cell.z() == wanted.z0()) {
                return new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1);
            }
        }
        return null;
    }

    private static RectInt edgeOutward(RectInt cell, Side side) {
        return new RectInt(cell.x0() + side.dx(), cell.x0() + side.dx() + 1,
                cell.z0() + side.dz(), cell.z0() + side.dz() + 1);
    }

    private static Direction outwardDirection(Side side) {
        return switch (side) {
            case NORTH -> Direction.NORTH;
            case SOUTH -> Direction.SOUTH;
            case EAST -> Direction.EAST;
            case WEST -> Direction.WEST;
        };
    }

    /** Ring cells in the fixed N, NE, E, SE, S, SW, W, NW order. */
    public static List<RectInt> spiralRing(RectInt bounds) {
        int cx = bounds.x0() + 1;
        int cz = bounds.z0() + 1;
        int[][] offsets = {
            {0, -1}, {1, -1}, {1, 0}, {1, 1},
            {0, 1}, {-1, 1}, {-1, 0}, {-1, -1},
        };
        List<RectInt> ring = new ArrayList<>(RING_SIZE);
        for (int[] offset : offsets) {
            int x = cx + offset[0];
            int z = cz + offset[1];
            ring.add(new RectInt(x, x + 1, z, z + 1));
        }
        return ring;
    }

    /** Ring index of the entry door cell, or -1 when it is not on the ring. */
    public static int spiralEntryIndex(RectInt bounds, BoundaryEdge edge) {
        List<RectInt> ring = spiralRing(bounds);
        for (int i = 0; i < ring.size(); i++) {
            RectInt cell = ring.get(i);
            if (cell.x0() == edge.x() && cell.z0() == edge.z()) {
                return i;
            }
        }
        return -1;
    }

    private static Orientation orientationAlong(boolean horizontal, int run) {
        if (horizontal) {
            return Orientation.of(run > 0 ? Direction.EAST : Direction.WEST);
        }
        return Orientation.of(run > 0 ? Direction.SOUTH : Direction.NORTH);
    }

    private static Orientation orientationAlong(int dx, int dz) {
        if (dx > 0) {
            return Orientation.of(Direction.EAST);
        }
        if (dx < 0) {
            return Orientation.of(Direction.WEST);
        }
        return Orientation.of(dz > 0 ? Direction.SOUTH : Direction.NORTH);
    }

    private static CellSet unionTreads(List<StairTread> treads) {
        CellSet.Builder builder = CellSet.builder();
        for (StairTread tread : treads) {
            builder.add(tread.footprint());
        }
        return builder.build();
    }
}