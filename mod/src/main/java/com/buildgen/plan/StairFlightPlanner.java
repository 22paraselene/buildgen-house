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
        return reservation.kind() == StairKind.STRAIGHT ? treads : treads / 2;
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
        if (!((width == treadsCount + 2 && height == 2)
                || (width == 2 && height == treadsCount + 2))) {
            throw new PlanValidationException("stair_flight",
                    "straight stair room must be 2x" + (treadsCount + 2)
                            + " or transposed: " + bounds);
        }
        boolean horizontal = width > height;
        BoundaryEdge entry = reservation.entryDoorEdge();
        int entryEnd = horizontal
                ? (entry.x() == bounds.x0() ? bounds.x0() : bounds.x1() - 1)
                : (entry.z() == bounds.z0() ? bounds.z0() : bounds.z1() - 1);
        int run = entryEnd == (horizontal ? bounds.x0() : bounds.z0()) ? 1 : -1;
        Orientation ascent = orientationAlong(horizontal, run);

        RectInt landing0 = horizontal
                ? new RectInt(entryEnd, entryEnd + 1, bounds.z0(), bounds.z1())
                : new RectInt(bounds.x0(), bounds.x1(), entryEnd, entryEnd + 1);
        List<StairTread> treads = new ArrayList<>(treadsCount);
        for (int i = 0; i < treadsCount; i++) {
            RectInt footprint = horizontal
                    ? new RectInt(entryEnd + run * (i + 1), entryEnd + run * (i + 1) + 1,
                            bounds.z0(), bounds.z1())
                    : new RectInt(bounds.x0(), bounds.x1(),
                            entryEnd + run * (i + 1), entryEnd + run * (i + 1) + 1);
            treads.add(new StairTread(
                    footprint, lowerY + 1 + i, ascent, StairShape.STRAIGHT, TreadHalf.BOTTOM));
        }
        int exitEnd = entryEnd + run * (treadsCount + 1);
        RectInt landing1 = horizontal
                ? new RectInt(exitEnd, exitEnd + 1, bounds.z0(), bounds.z1())
                : new RectInt(bounds.x0(), bounds.x1(), exitEnd, exitEnd + 1);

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

    /** 3x3 spiral flight; half-slabs alternate bottom and top while winding out. */
    public static StairFlight spiral(
            StairReservation reservation, int lowerY, TurnDirection turn) {
        Objects.requireNonNull(reservation, "reservation");
        Objects.requireNonNull(turn, "turn");
        if (reservation.kind() != StairKind.SPIRAL) {
            throw new PlanValidationException("stair_flight",
                    "spiral planner got kind " + reservation.kind());
        }
        RectInt bounds = reservation.cells().bounds()
                .orElseThrow(() -> new PlanValidationException(
                        "stair_flight", "spiral stair room is empty"));
        if (bounds.width() != 3 || bounds.height() != 3) {
            throw new PlanValidationException("stair_flight",
                    "spiral stair room must be 3x3: " + bounds);
        }
        List<RectInt> ring = spiralRing(bounds);
        int entryIndex = spiralEntryIndex(bounds, reservation.entryDoorEdge());
        if (entryIndex < 0) {
            throw new PlanValidationException("stair_flight",
                    "spiral entry door is not on the ring: " + reservation.entryDoorEdge());
        }
        int sign = turn == TurnDirection.CLOCKWISE ? 1 : -1;
        int start = Math.floorMod(entryIndex + sign, RING_SIZE);
        int treadCount = reservation.treadCount();
        int exitIndex = spiralExitIndex(entryIndex, turn, treadCount);

        List<StairTread> treads = new ArrayList<>(treadCount);
        for (int i = 0; i < treadCount; i++) {
            int index = Math.floorMod(start + sign * i, RING_SIZE);
            int nextIndex = Math.floorMod(start + sign * (i + 1), RING_SIZE);
            RectInt current = ring.get(index);
            RectInt next = ring.get(nextIndex);
            Orientation facing = orientationAlong(
                    next.x0() - current.x0(), next.z0() - current.z0());
            boolean corner = current.x0() != bounds.x0() + 1
                    && current.z0() != bounds.z0() + 1;
            StairShape shape = corner
                    ? (turn == TurnDirection.CLOCKWISE ? StairShape.INNER : StairShape.OUTER)
                    : StairShape.STRAIGHT;
            TreadHalf half = i % 2 == 0 ? TreadHalf.BOTTOM : TreadHalf.TOP;
            treads.add(new StairTread(
                    current, lowerY + 1 + i / 2, facing, shape, half));
        }

        CellSet.Builder opening = CellSet.builder();
        for (int i = 0; i < RING_SIZE; i++) {
            if (i != exitIndex) {
                opening.add(ring.get(i));
            }
        }
        RectInt exit = ring.get(exitIndex);
        RectInt center = new RectInt(bounds.x0() + 1, bounds.x0() + 2,
                bounds.z0() + 1, bounds.z0() + 2);

        return new StairFlight(
                StairKind.SPIRAL,
                reservation.hostRoomId(),
                lowerY,
                lowerY + floorRise(reservation),
                CellSet.of(ring.get(entryIndex)),
                CellSet.of(exit),
                CellSet.of(),
                opening.build(),
                CellSet.of(center),
                java.util.Optional.of(turn),
                java.util.Optional.empty(),
                treads,
                reservation.upperDoorEdge());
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

    /** Exit ring index; the exit cell shares an outer side with the entry cell. */
    public static int spiralExitIndex(int entryIndex, TurnDirection turn, int treads) {
        int sign = turn == TurnDirection.CLOCKWISE ? 1 : -1;
        return Math.floorMod(entryIndex + sign * (treads + 1), RING_SIZE);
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