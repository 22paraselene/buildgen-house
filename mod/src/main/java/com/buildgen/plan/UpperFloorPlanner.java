package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Builds the room-based upper storey inside the ground floor's structural
 * projection plus the supported one-cell overhang from {@link UpperSupport}.
 * The stair exit landing is a slab over the ground stair sub-region; the
 * corridor starts on the first cell beyond it, so the stair opens into the
 * corridor with no wall or door between. The stair core is a protected
 * stairwell, not a room. Bedroom, bathroom, study, storage and a second
 * bedroom attach to the corridor through real shared wall bands; optional
 * rooms prefer the overhang cells. Every room carries its four corner posts in
 * its plan, so the block planner only has to union them. No doors are cut here.
 *
 * <p>Candidates are generated in a fixed coordinate order and rotated by the
 * fixed {@code floor.2} sub-seed, so the same root seed always yields the same
 * upper floor.</p>
 */
public final class UpperFloorPlanner {
    private static final String STAGE = "upper_floor";
    private static final String SUB_SEED = "floor.2";
    private static final String LIVING_ID = "upper_living";
    private static final String CORRIDOR_ID = "upper_corridor";
    private static final String BEDROOM_ID = "upper_bedroom";
    private static final String BATHROOM_ID = "upper_bathroom";
    private static final String STUDY_ID = "upper_study";
    private static final String STORAGE_ID = "upper_storage";
    private static final String SECOND_BEDROOM_ID = "upper_bedroom_2";
    private static final RoomSpec CORRIDOR_SPEC = new RoomSpec(RoomType.CORRIDOR, 1, 1);
    /** Corridor plus bedroom plus bathroom variants that are grown with extras. */
    private static final int FITTED_VARIANTS = 4;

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

        CellSet overhang = UpperSupport.overhangCells(ground, groundShell);
        CellSet allowed = groundShell.structuralCells().union(overhang);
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
        RoomSpec bedroomSpec = GroundFloorSizing.spec(RoomType.BEDROOM, ground.program().size());
        RoomDimensions bedroomTarget =
                GroundFloorSizing.target(RoomType.BEDROOM, ground.program().size());
        RoomSpec bathroomSpec = GroundFloorSizing.spec(RoomType.BATHROOM, ground.program().size());
        RoomDimensions bathroomTarget =
                GroundFloorSizing.target(RoomType.BATHROOM, ground.program().size());
        long roomSeed = random.nextLong();
        List<FloorPlan> fitted = new ArrayList<>();
        for (RectInt rect : corridorRects) {
            CellSet cells = CellSet.of(rect);
            if (!cells.contains(corridorX, corridorZ)
                    || !cells.intersection(protectedCells).isEmpty()
                    || !cells.intersection(core).isEmpty()
                    || !ShellBuilder.dilate(cells).intersection(protectedCells).isEmpty()
                    || !envelopeInside(cells, allowed)) {
                continue;
            }
            for (CellSet livingCells : upperLivingCandidates(
                    ground, cells, allowed, core, protectedCells)) {
                boolean open = !FloorPlan.ringOf(livingCells).intersection(cells).isEmpty();
                Set<String> corridorOpen = open ? Set.of(LIVING_ID) : Set.of();
                Set<String> livingOpen = open ? Set.of(CORRIDOR_ID) : Set.of();
                RoomPlan corridor = new RoomPlan(
                        CORRIDOR_ID, CORRIDOR_SPEC, true, cells, CellSet.of(), Set.of(),
                        RoomPlan.cornerCellsOf(cells), corridorOpen);
                RoomPlan living = new RoomPlan(
                        LIVING_ID, GroundFloorSizing.spec(RoomType.LIVING, ground.program().size()),
                        true, livingCells, CellSet.of(), Set.of(),
                        RoomPlan.cornerCellsOf(livingCells), livingOpen);
                FloorPlan base = new FloorPlan(
                        UpperFloorPlan.LEVEL, upperY, allowed, List.of(living, corridor),
                        protectedCells);
                // The bathroom is smaller and needs the wall band, so it is
                // placed first; trying it after an accepted bedroom leaves too
                // little isolated floor for a second private room.
                List<FloorPlan> bathrooms = privatePlans(base, BATHROOM_ID,
                        RoomType.BATHROOM, bathroomTarget, bathroomSpec,
                        roomSeed ^ 0x9E3779B97F4A7C15L, 12, overhang,
                        Set.of(CORRIDOR_ID, LIVING_ID));
                for (FloorPlan withBathroom : bathrooms) {
                    List<FloorPlan> bedrooms = privatePlans(withBathroom, BEDROOM_ID,
                            RoomType.BEDROOM, bedroomTarget, bedroomSpec, roomSeed, 12, overhang,
                            Set.of(CORRIDOR_ID, LIVING_ID));
                    for (FloorPlan attempt : bedrooms) {
                        if (!attempt.floorCells().contains(corridorX, corridorZ)) {
                            continue;
                        }
                        fitted.add(attempt);
                        if (fitted.size() >= FITTED_VARIANTS) {
                            break;
                        }
                    }
                    if (fitted.size() >= FITTED_VARIANTS) {
                        break;
                    }
                }
                if (fitted.size() >= FITTED_VARIANTS) {
                    break;
                }
            }
            if (fitted.size() >= FITTED_VARIANTS) {
                break;
            }
        }
        if (fitted.isEmpty()) {
            throw fail("no corridor plus bedroom and bathroom fit the ground projection");
        }
        // Extra rooms are optional per variant, and a variant that hosts more of
        // them wins; the overhang count breaks ties so the allowed one-cell
        // extension is used before the interior is filled.
        FloorPlan floor = null;
        int bestRooms = -1;
        int bestOverhang = -1;
        long extraSeed = random.nextLong();
        for (FloorPlan variant : fitted) {
            FloorPlan grown = addExtraRooms(variant, ground.program().size(), overhang, extraSeed);
            int rooms = grown.rooms().size();
            int usedOverhang = grown.floorCells().intersection(overhang).size();
            if (floor == null || rooms > bestRooms
                    || (rooms == bestRooms && usedOverhang > bestOverhang)) {
                floor = grown;
                bestRooms = rooms;
                bestOverhang = usedOverhang;
            }
        }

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

    /**
     * Mirrors the ground living room onto the upper storey. The stair core is
     * subtracted because it is the open shaft, and the corridor is subtracted so
     * the two rooms stay disjoint; when they touch, the edge is declared open so
     * no wall or door is inserted there.
     */
    private static List<CellSet> upperLivingCandidates(
            GroundFloorPlan ground, CellSet corridor, CellSet allowed, CellSet core,
            CellSet protectedCells) {
        RoomPlan groundLiving = ground.floor().roomById("living").orElse(null);
        if (groundLiving == null) {
            return List.of();
        }
        CellSet cells = groundLiving.cells()
                .difference(corridor)
                .difference(ShellBuilder.dilate(protectedCells));
        if (cells.isEmpty() || !cells.isConnected()) {
            return List.of();
        }
        int minimum = (int) Math.ceil(groundLiving.cells().size() * 0.75);
        List<CellSet> candidates = new ArrayList<>();
        if (cells.size() >= minimum
                && ShellBuilder.dilate(cells).difference(allowed).isEmpty()) {
            candidates.add(cells);
        }
        // The one-cell boundary band only carries the wall; a full mirror can
        // leave no legal bathroom. Dropping the band keeps the living room above
        // the 3/4 area floor and still inside the 125% envelope.
        CellSet eroded = erode(cells);
        if (eroded.size() >= minimum && eroded.isConnected()
                && !eroded.equals(cells)
                && ShellBuilder.dilate(eroded).difference(allowed).isEmpty()) {
            candidates.add(eroded);
        }
        return candidates;
    }

    private static CellSet erode(CellSet cells) {
        CellSet result = CellSet.builder().build();
        for (CellSet.Cell cell : cells) {
            boolean interior = true;
            for (Side side : Side.values()) {
                if (!cells.contains(cell.x() + side.dx(), cell.z() + side.dz())) {
                    interior = false;
                    break;
                }
            }
            if (interior) {
                result = result.union(CellSet.of(new RectInt(
                        cell.x(), cell.x() + 1, cell.z(), cell.z() + 1)));
            }
        }
        return result;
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
            int limit,
            CellSet prefer,
            Set<String> anchors) {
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
        if (prefer != null) {
            CellSet projectionBase = floor.allowedFootprint().difference(prefer);
            Map<CellSet.Cell, Integer> depthByCell =
                    projectionDepths(projectionBase, floor.allowedFootprint());
            List<ProjectedRect> projected = new ArrayList<>(candidates.size());
            for (RectInt rect : candidates) {
                projected.add(new ProjectedRect(rect,
                        rectDepth(rect, depthByCell), rectOverlap(rect, prefer)));
            }
            projected.sort(Comparator.comparingInt(ProjectedRect::depth).reversed()
                    .thenComparing(Comparator.comparingInt(ProjectedRect::preferCells).reversed()));
            candidates = projected.stream().map(ProjectedRect::rect).toList();
        }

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
            if (hasDoorWall(result.plan(), id, anchors)) {
                plans.add(result.plan());
                if (plans.size() >= limit) {
                    return plans;
                }
            }
        }
        return plans;
    }

    private record ExtraRoom(String id, RoomType type) {
    }

    /**
     * Grows the optional upper rooms after the required corridor, bedroom and
     * bathroom. Each extra room keeps a wall band to the corridor so the block
     * planner can cut one door for it; capacity is best effort because a small
     * projection may host none of them. The overhang is preferred over the
     * interior so the supported one-cell extension is used first.
     */
    private static FloorPlan addExtraRooms(
            FloorPlan floor, HouseSize size, CellSet overhang, long seed) {
        List<ExtraRoom> extras = List.of(
                new ExtraRoom(STUDY_ID, RoomType.STUDY),
                new ExtraRoom(STORAGE_ID, RoomType.STORAGE),
                new ExtraRoom(SECOND_BEDROOM_ID, RoomType.BEDROOM));
        FloorPlan plan = floor;
        long extraSeed = seed;
        for (ExtraRoom extra : extras) {
            Set<String> anchors = Set.of(CORRIDOR_ID, LIVING_ID);
            List<FloorPlan> plans = privatePlans(plan, extra.id(), extra.type(),
                    GroundFloorSizing.target(extra.type(), size),
                    GroundFloorSizing.spec(extra.type(), size),
                    extraSeed, 1, overhang, anchors);
            if (!plans.isEmpty()) {
                plan = plans.get(0);
            }
            extraSeed = Long.rotateLeft(extraSeed, 21) ^ 0x9E3779B97F4A7C15L;
        }
        return plan;
    }

    /**
     * A private room needs a wall cell with the room on one side and a public
     * room (corridor or the open living room) directly opposite, along the same
     * axis. A corner contact also has a shared wall cell but the block planner
     * cannot cut a straight door through it, so it must not be accepted here.
     */
    private static boolean hasDoorWall(FloorPlan floor, String roomId, Set<String> publicIds) {
        RoomPlan room = floor.roomById(roomId).orElse(null);
        if (room == null) {
            return false;
        }
        List<RoomPlan> publicRooms = publicIds.stream()
                .map(floor::roomById)
                .flatMap(Optional::stream)
                .toList();
        for (CellSet.Cell wall : floor.wallCells()) {
            for (Side side : Side.values()) {
                if (!room.cells().contains(wall.x() + side.dx(), wall.z() + side.dz())) {
                    continue;
                }
                int oppositeX = wall.x() - side.dx();
                int oppositeZ = wall.z() - side.dz();
                for (RoomPlan publicRoom : publicRooms) {
                    if (publicRoom.cells().contains(oppositeX, oppositeZ)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private record ProjectedRect(RectInt rect, int depth, int preferCells) {
    }

    /**
     * Depth of every reachable cell from the ground projection, computed once
     * per planning attempt. Scoring each candidate by re-dilating the whole
     * projection inside the comparator made the sort quadratic in the cell count
     * and could stall a plan for minutes.
     */
    private static Map<CellSet.Cell, Integer> projectionDepths(CellSet base, CellSet allowed) {
        Map<CellSet.Cell, Integer> depthByCell = new HashMap<>();
        CellSet frontier = base;
        for (int depth = 0; depth <= 6; depth++) {
            for (CellSet.Cell cell : frontier) {
                depthByCell.putIfAbsent(cell, depth);
            }
            frontier = ShellBuilder.dilate(frontier).intersection(allowed);
        }
        return depthByCell;
    }

    private static int rectDepth(RectInt rect, Map<CellSet.Cell, Integer> depthByCell) {
        int depth = 0;
        for (int z = rect.z0(); z < rect.z1(); z++) {
            for (int x = rect.x0(); x < rect.x1(); x++) {
                Integer cellDepth = depthByCell.get(new CellSet.Cell(x, z));
                if (cellDepth == null) {
                    return -1;
                }
                depth = Math.max(depth, cellDepth);
            }
        }
        return depth;
    }

    private static int rectOverlap(RectInt rect, CellSet prefer) {
        int overlap = 0;
        for (int z = rect.z0(); z < rect.z1(); z++) {
            for (int x = rect.x0(); x < rect.x1(); x++) {
                if (prefer.contains(x, z)) {
                    overlap++;
                }
            }
        }
        return overlap;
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