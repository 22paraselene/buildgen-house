package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Builds the room-based upper storey inside the ground floor's structural
 * projection. The stair exit landing is a slab over the ground stair
 * sub-region; the corridor starts on the first cell beyond it, so the stair
 * opens into the corridor with no wall or door between. The stair core is a
 * protected stairwell, not a room. Bedroom and bathroom attach to the corridor
 * through real shared wall bands. No doors are cut here.
 *
 * <p>Candidates are generated in a fixed coordinate order and rotated by the
 * fixed {@code floor.2} sub-seed, so the same root seed always yields the same
 * upper floor.</p>
 */
public final class UpperFloorPlanner {
    private static final String STAGE = "upper_floor";
    private static final String SUB_SEED = "floor.2";
    private static final String CORRIDOR_ID = "upper_corridor";
    private static final String BEDROOM_ID = "upper_bedroom";
    private static final String BATHROOM_ID = "upper_bathroom";
    private static final RoomSpec CORRIDOR_SPEC = new RoomSpec(RoomType.CORRIDOR, 1, 1);

    private UpperFloorPlanner() {
    }

    /** Plans the upper storey for a committed two-floor ground plan. */
    public static UpperFloorPlan plan(GroundFloorPlan ground) {
        Objects.requireNonNull(ground, "ground");
        if (ground.effectiveFloors() != 2) {
            throw new PlanValidationException(STAGE,
                    "C2 builds exactly two effective floors, got " + ground.effectiveFloors());
        }
        StairReservation reservation = ground.stair()
                .orElseThrow(() -> new PlanValidationException(STAGE,
                        "two-floor plan requires a stair room"));
        BuildingShell groundShell = ShellBuilder.build(ground);
        StairFlight flight = StairFlightPlanner.plan(ground);
        return plan(ground, groundShell, reservation, flight);
    }

    /**
     * Plans against a supplied ground shell and flight. The package-private
     * shape lets tests feed a deliberately small projection to prove the
     * planner fails instead of emitting an empty upper floor.
     */
    public static UpperFloorPlan plan(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            StairReservation reservation,
            StairFlight flight) {
        Objects.requireNonNull(ground, "ground");
        Objects.requireNonNull(groundShell, "groundShell");
        Objects.requireNonNull(reservation, "reservation");
        Objects.requireNonNull(flight, "flight");

        CellSet allowed = groundShell.structuralCells()
                .union(UpperSupport.overhangCells(ground, groundShell));
        CellSet core = reservation.cells();
        CellSet exitLanding = flight.exitLanding();
        CellSet protectedCells = core.difference(exitLanding);
        int upperY = flight.upperY();

        if (!exitLanding.difference(core).isEmpty()) {
            throw fail("the upper stair exit must sit inside the ground stair sub-region");
        }
        if (!ShellBuilder.dilate(exitLanding).difference(allowed).isEmpty()) {
            throw fail("the upper stair exit does not fit the ground projection");
        }
        StableRandom random = new StableRandom(SeedResolver.derive(ground.rootSeed(), SUB_SEED));
        Side doorSide = flight.upperDoorEdge().side();
        // The stair opens straight into the upper corridor: the corridor starts
        // on the first floor cell beyond the exit landing, with no wall between.
        int corridorX = flight.upperDoorEdge().x() + doorSide.dx();
        int corridorZ = flight.upperDoorEdge().z() + doorSide.dz();
        if (!allowed.contains(corridorX, corridorZ)) {
            throw fail("the upper stair exit has no ground structural cell for the corridor");
        }

        List<RectInt> corridorRects = corridorRects(corridorX, corridorZ);
        corridorRects = rotate(corridorRects, random.nextInt(corridorRects.size()));
        FloorPlan withCorridor = null;
        RoomSpec bedroomSpec = GroundFloorSizing.spec(RoomType.BEDROOM, ground.program().size());
        RoomDimensions bedroomTarget =
                GroundFloorSizing.target(RoomType.BEDROOM, ground.program().size());
        RoomSpec bathroomSpec = GroundFloorSizing.spec(RoomType.BATHROOM, ground.program().size());
        RoomDimensions bathroomTarget =
                GroundFloorSizing.target(RoomType.BATHROOM, ground.program().size());
        long roomSeed = random.nextLong();
        for (RectInt rect : corridorRects) {
            CellSet cells = CellSet.of(rect);
            if (!cells.contains(corridorX, corridorZ)
                    || !cells.intersection(protectedCells).isEmpty()
                    || !cells.intersection(core).isEmpty()
                    || !ShellBuilder.dilate(cells).intersection(protectedCells).isEmpty()
                    || !envelopeInside(cells, allowed)) {
                continue;
            }
            RoomPlan corridor = new RoomPlan(
                    CORRIDOR_ID, CORRIDOR_SPEC, true, cells, CellSet.of(), Set.of());
            FloorPlan base = new FloorPlan(
                    UpperFloorPlan.LEVEL, upperY, allowed, List.of(corridor), protectedCells);
            // The bedroom and the bathroom interact: a bedroom that accepts may
            // leave no legal bathroom, so every bedroom variant is tried before
            // the hall candidate is abandoned.
            List<FloorPlan> dbgBedrooms = privatePlans(base, BEDROOM_ID, RoomType.BEDROOM,
                    bedroomTarget, bedroomSpec, roomSeed, 12);
            for (FloorPlan withBedroom : dbgBedrooms) {
                List<FloorPlan> dbgBathPlans = privatePlans(withBedroom, BATHROOM_ID, RoomType.BATHROOM,
                        bathroomTarget, bathroomSpec, roomSeed ^ 0x9E3779B97F4A7C15L, 12);
                for (FloorPlan attempt : dbgBathPlans) {
                    if (attempt.floorCells().contains(corridorX, corridorZ)) {
                        withCorridor = attempt;
                        break;
                    }
                }
                if (withCorridor != null) {
                    break;
                }
            }
            if (withCorridor != null) {
                break;
            }
        }
        if (withCorridor == null) {
            throw fail("no corridor plus bedroom and bathroom fit the ground projection");
        }
        FloorPlan floor = withCorridor;

        CellSet structural = floor.structuralCells().union(ShellBuilder.dilate(core));
        return new UpperFloorPlan(
                UpperFloorPlan.LEVEL,
                upperY,
                floor,
                core,
                structural,
                floor.floorCells().union(exitLanding).union(flight.exitApproach()),
                flight.openingCells(),
                exitLanding,
                flight.exitApproach(),
                flight.centerColumn());
    }

    private static List<RectInt> corridorRects(int corridorX, int corridorZ) {
        List<RectInt> rects = new ArrayList<>();
        for (int[] dims : new int[][] {{2, 2}, {2, 3}, {3, 2}, {2, 4}, {4, 2}}) {
            int width = dims[0];
            int height = dims[1];
            int[] startsX = {corridorX, corridorX - width + 1};
            int[] startsZ = {corridorZ, corridorZ - height + 1};
            for (int x0 : startsX) {
                for (int z0 : startsZ) {
                    rects.add(new RectInt(x0, x0 + width, z0, z0 + height));
                }
            }
        }
        return rects;
    }

    private static List<FloorPlan> privatePlans(
            FloorPlan floor,
            String id,
            RoomType type,
            RoomDimensions target,
            RoomSpec spec,
            long seed,
            int limit) {
        List<int[]> sizes = new ArrayList<>();
        sizes.add(new int[] {target.width(), target.height()});
        if (target.width() != target.height()) {
            sizes.add(new int[] {target.height(), target.width()});
        }
        sizes.add(new int[] {spec.minWidth(), spec.minHeight()});
        if (spec.minWidth() != spec.minHeight()) {
            sizes.add(new int[] {spec.minHeight(), spec.minWidth()});
        }

        List<RectInt> candidates = new ArrayList<>();
        for (int[] size : sizes) {
            candidates.addAll(rects(floor.allowedFootprint(), size[0], size[1]));
        }
        List<FloorPlan> plans = new ArrayList<>();
        if (candidates.isEmpty()) {
            return plans;
        }
        candidates = rotate(candidates, new StableRandom(seed).nextInt(candidates.size()));

        for (RectInt rect : candidates) {
            CellSet cells = CellSet.of(rect);
            if (!cells.intersection(floor.protectedCells()).isEmpty()
                    || !ShellBuilder.dilate(cells).intersection(floor.protectedCells()).isEmpty()
                    || !cells.intersection(floor.floorCells()).isEmpty()
                    || !envelopeInside(cells, floor.allowedFootprint())) {
                continue;
            }
            if (ShellBuilder.dilate(cells).intersection(floor.structuralCells()).isEmpty()) {
                continue;
            }
            // A private room keeps one clear cell between itself and the hall:
            // that gap is the door-capable wall band. Rooms touching the hall
            // directly would lose hall cells to the candidate envelope.
            RoomPlan corridor = floor.roomById(CORRIDOR_ID).orElse(null);
            if (corridor != null
                    && !ShellBuilder.dilate(corridor.cells()).intersection(cells).isEmpty()) {
                continue;
            }
            RoomPlan candidate = new RoomPlan(id, spec, true, cells, CellSet.of(), Set.of());
            CommitResult result = RoomCommitter.tryCommit(floor, candidate, null);
            if (!result.accepted()) {
                continue;
            }
            if (sharesWall(result.plan(), id, CORRIDOR_ID)) {
                plans.add(result.plan());
                if (plans.size() >= limit) {
                    return plans;
                }
            }
        }
        return plans;
    }

    private static boolean sharesWall(FloorPlan floor, String first, String second) {
        CellSet firstCells = floor.roomById(first).orElseThrow().cells();
        CellSet secondCells = floor.roomById(second).orElseThrow().cells();
        for (CellSet.Cell wall : floor.wallCells()) {
            boolean touchesFirst = false;
            boolean touchesSecond = false;
            for (Side side : Side.values()) {
                int x = wall.x() + side.dx();
                int z = wall.z() + side.dz();
                if (firstCells.contains(x, z)) {
                    touchesFirst = true;
                }
                if (secondCells.contains(x, z)) {
                    touchesSecond = true;
                }
            }
            if (touchesFirst && touchesSecond) {
                return true;
            }
        }
        return false;
    }

    private static boolean envelopeInside(CellSet cells, CellSet allowed) {
        return ShellBuilder.dilate(cells).difference(allowed).isEmpty();
    }

    private static List<RectInt> rects(CellSet allowed, int width, int height) {
        RectInt bounds = allowed.bounds().orElseThrow();
        List<RectInt> result = new ArrayList<>();
        for (int z = bounds.z0(); z + height <= bounds.z1(); z++) {
            for (int x = bounds.x0(); x + width <= bounds.x1(); x++) {
                result.add(new RectInt(x, x + width, z, z + height));
            }
        }
        return result;
    }

    private static <T> List<T> rotate(List<T> values, int offset) {
        if (values.isEmpty()) {
            return values;
        }
        int start = Math.floorMod(offset, values.size());
        List<T> result = new ArrayList<>(values.size());
        result.addAll(values.subList(start, values.size()));
        result.addAll(values.subList(0, start));
        return result;
    }

    private static PlanValidationException fail(String message) {
        return new PlanValidationException(STAGE, message);
    }
}