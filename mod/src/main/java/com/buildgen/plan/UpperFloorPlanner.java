package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoomDimensionsConfig;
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
 * Builds the room-based upper storey. The design rule is a 1:1 copy: the upper
 * living room, corridor and stair well sit on exactly the ground floor's cells,
 * so the three spaces that are connected on the ground floor stay connected
 * upstairs without re-solving anything. Every other room is regenerated with
 * the ground floor's room rules and is <em>not</em> constrained to the ground
 * floor's structural projection; the supported overhang under such a room is
 * added by the block planner, not treated as a placement condition.
 *
 * <p>The stair core stays a protected stairwell, never a room. A one-cell ring
 * around the open shaft is kept free so the shaft keeps a real wall on the
 * living side except where the exit landing opens into the copied corridor or
 * living room.</p>
 */
public final class UpperFloorPlanner {
    private static final String STAGE = "upper_floor";
    private static final String SUB_SEED = "floor.2";
    private static final String LIVING_ID = "upper_living";
    private static final String CORRIDOR_ID = "upper_corridor";
    private static final RoomSpec CORRIDOR_SPEC = new RoomSpec(RoomType.CORRIDOR, 1, 1);
    /** Variants of bathroom plus bedroom that are grown with extras. */
    private static final int FITTED_VARIANTS = 4;

    private UpperFloorPlanner() {
    }

    /** Plans the upper storey for a committed two-floor ground plan. */
    public static UpperFloorPlan plan(GroundFloorPlan ground) {
        return plan(ground, ConfigLoader.loadBundledBuilding("house"));
    }

    public static UpperFloorPlan plan(GroundFloorPlan ground, BuildingConfig config) {
        Objects.requireNonNull(ground, "ground");
        Objects.requireNonNull(config, "config");
        if (ground.effectiveFloors() != 2) {
            throw new PlanValidationException(STAGE,
                    "C2 builds exactly two effective floors, got " + ground.effectiveFloors());
        }
        StairReservation reservation = ground.stair()
                .orElseThrow(() -> new PlanValidationException(STAGE,
                        "two-floor plan requires a stair room"));
        BuildingShell groundShell = ShellBuilder.build(ground);
        StairFlight flight = StairFlightPlanner.plan(ground);
        return plan(ground, groundShell, reservation, flight, config);
    }

    public static UpperFloorPlan plan(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            StairReservation reservation,
            StairFlight flight) {
        return plan(ground, groundShell, reservation, flight,
                ConfigLoader.loadBundledBuilding("house"));
    }

    public static UpperFloorPlan plan(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            StairReservation reservation,
            StairFlight flight,
            BuildingConfig config) {
        Objects.requireNonNull(ground, "ground");
        Objects.requireNonNull(groundShell, "groundShell");
        Objects.requireNonNull(reservation, "reservation");
        Objects.requireNonNull(flight, "flight");
        Objects.requireNonNull(config, "config");

        CellSet site = ground.floor().allowedFootprint();
        CellSet core = reservation.cells();
        CellSet exitLanding = flight.exitLanding();
        CellSet exitApproach = flight.exitApproach();
        int upperY = flight.upperY();
        CellSet shaft = core.difference(exitLanding);
        // One wall ring around the shaft keeps the open hole enclosed; the exit
        // landing replaces the ring where the stair opens into the room.
        CellSet ring = ShellBuilder.dilate(shaft)
                .difference(shaft).difference(exitLanding);

        RoomPlan groundLiving = ground.floor().roomById("living").orElseThrow(
                () -> new PlanValidationException(STAGE, "ground plan has no living room"));
        CellSet corridorCells = ground.corridorCells();
        CellSet livingCells = groundLiving.cells()
                .difference(corridorCells)
                .difference(shaft)
                .difference(ring);
        if (livingCells.isEmpty() || !livingCells.isConnected()) {
            throw fail("the copied living room is not a connected space");
        }

        Set<String> livingOpen = corridorCells.isEmpty() ? Set.of() : Set.of(CORRIDOR_ID);
        RoomPlan living = new RoomPlan(
                LIVING_ID, groundLiving.spec(),
                true, livingCells, CellSet.of(), Set.of(),
                RoomPlan.cornerCellsOf(livingCells), livingOpen,
                RoomCeilingPlan.of(livingCells),
                groundLiving.configRoomId(), groundLiving.copyIndex());
        List<RoomPlan> baseRooms = new ArrayList<>();
        baseRooms.add(living);
        Set<String> publicIds = new java.util.LinkedHashSet<>(List.of(CORRIDOR_ID, LIVING_ID));
        if (!corridorCells.isEmpty() && RoomType.CORRIDOR.copyToUpper()) {
            baseRooms.add(new RoomPlan(CORRIDOR_ID, CORRIDOR_SPEC, true, corridorCells,
                    CellSet.of(), Set.of(), RoomPlan.cornerCellsOf(corridorCells),
                    Set.of(LIVING_ID)));
        } else {
            publicIds.remove(CORRIDOR_ID);
        }
        CellSet reservedFloor = exitLanding.union(exitApproach);
        CellSet cellsForbidden = shaft.union(ring).union(reservedFloor);
        RectInt skewRoot = livingCells.bounds().orElseThrow();
        PlanningRules rules = new PlanningRules(
                ground.skewSide(), skewRoot, cellsForbidden, publicIds);
        FloorPlan base = new FloorPlan(UpperFloorPlan.LEVEL, upperY, site, baseRooms,
                cellsForbidden);

        BuildingConfig.RoomCount bathroomRule = requiredUpperRule(config, RoomType.BATHROOM);
        BuildingConfig.RoomCount bedroomRule = requiredUpperRule(config, RoomType.BEDROOM);
        RoomDimensions bathroomTarget = upperDimensions(bathroomRule)
                .target(RoomType.BATHROOM, ground.program().size());
        RoomDimensions bedroomTarget = upperDimensions(bedroomRule)
                .target(RoomType.BEDROOM, ground.program().size());
        RoomSpec bathroomSpec = upperDimensions(bathroomRule)
                .spec(RoomType.BATHROOM, ground.program().size());
        RoomSpec bedroomSpec = upperDimensions(bedroomRule)
                .spec(RoomType.BEDROOM, ground.program().size());
        long roomSeed = new StableRandom(SeedResolver.derive(ground.rootSeed(), SUB_SEED))
                .nextLong();

        List<FloorPlan> fitted = new ArrayList<>();
        List<FloorPlan> bathrooms = privatePlans(base, "upper_" + bathroomRule.id(),
                RoomType.BATHROOM, bathroomTarget, bathroomSpec,
                roomSeed ^ 0x9E3779B97F4A7C15L, FITTED_VARIANTS, rules);
        for (FloorPlan withBathroom : bathrooms) {
            fitted.addAll(privatePlans(withBathroom, "upper_" + bedroomRule.id(),
                    RoomType.BEDROOM, bedroomTarget, bedroomSpec,
                    roomSeed, FITTED_VARIANTS - fitted.size(), rules));
            if (fitted.size() >= FITTED_VARIANTS) {
                break;
            }
        }
        if (fitted.isEmpty()) {
            throw fail("no bathroom plus bedroom fit the upper storey");
        }

        FloorPlan chosen = fitted.get(0);
        int bestCells = -1;
        for (FloorPlan variant : fitted) {
            int cells = variant.floorCells().size();
            if (cells > bestCells) {
                chosen = variant;
                bestCells = cells;
            }
        }
        FloorPlan best = addExtraRooms(chosen, ground.program().size(), roomSeed, rules,
                config);
        // A room type with copyToUpper joins the finished floor after private
        // room planning, so it does not change the layout of existing seeds.
        for (RoomPlan groundRoom : ground.floor().rooms()) {
            if (groundRoom.id().equals(groundLiving.id())
                    || !groundRoom.spec().type().copyToUpper()) {
                continue;
            }
            CellSet copied = groundRoom.cells()
                    .difference(corridorCells).difference(shaft).difference(ring);
            if (copied.isEmpty() || !copied.isConnected()) {
                continue;
            }
            String copiedId = "upper_" + groundRoom.id();
            if (best.roomById(copiedId).isPresent()) {
                continue;
            }
            List<RoomPlan> nextRooms = new ArrayList<>(best.rooms());
            nextRooms.add(new RoomPlan(
                    copiedId, groundRoom.spec(), groundRoom.required(),
                    copied, CellSet.of(), Set.of(),
                    RoomPlan.cornerCellsOf(copied), Set.of(),
                    RoomCeilingPlan.of(copied),
                    groundRoom.configRoomId(), groundRoom.copyIndex(),
                    groundRoom.roomStructure()));
            best = new FloorPlan(UpperFloorPlan.LEVEL, upperY, site, nextRooms,
                    best.protectedCells().difference(copied));
        }
        CellSet structural = best.structuralCells().union(ShellBuilder.dilate(core));
        return new UpperFloorPlan(
                UpperFloorPlan.LEVEL,
                upperY,
                best,
                core,
                structural,
                best.floorCells().union(exitLanding).union(exitApproach),
                flight.openingCells(),
                exitLanding,
                exitApproach,
                flight.centerColumn());
    }

    /** Placement rules shared by every regenerated upper room. */
    private record PlanningRules(
            Side skew,
            RectInt skewRoot,
            CellSet doorForbidden,
            Set<String> anchors) {
    }

    private static FloorPlan addExtraRooms(
            FloorPlan floor, HouseSize size, long seed, PlanningRules rules,
            BuildingConfig config) {
        FloorPlan plan = floor;
        long extraSeed = seed;
        for (BuildingConfig.OptionalRoom extra : config.upperOptionalRooms()) {
            if (!extra.sizes().isEmpty() && !extra.sizes().contains(size)) {
                continue;
            }
            if (extra.chance() < 100) {
                long chanceSeed = SeedResolver.derive(seed, "upper.optional." + extra.id());
                if (Math.floorMod(chanceSeed, 100L) >= extra.chance()) {
                    continue;
                }
            }
            RoomDimensionsConfig dimensions = upperDimensions(extra);
            for (int copy = 0; copy < extra.maxCount(); copy++) {
                List<FloorPlan> plans = privatePlans(plan, "upper_" + extra.id(),
                        extra.type(), dimensions.target(extra.type(), size),
                        dimensions.spec(extra.type(), size), extraSeed, 1, rules);
                if (!plans.isEmpty()) {
                    plan = plans.get(0);
                }
                extraSeed = Long.rotateLeft(extraSeed, 21) ^ 0x9E3779B97F4A7C15L;
            }
        }
        return plan;
    }

    private static BuildingConfig.RoomCount requiredUpperRule(
            BuildingConfig config, RoomType type) {
        for (BuildingConfig.RoomCount room : config.upperRequiredRooms()) {
            if (room.type() == type) {
                return room;
            }
        }
        throw fail("building '" + config.id()
                + "' has no upper required " + type + " room");
    }

    private static RoomDimensionsConfig upperDimensions(BuildingConfig.RoomCount room) {
        if (room.dimensions() == null) {
            throw fail("upper room '" + room.id() + "' has no dimensions");
        }
        return room.dimensions();
    }

    private static RoomDimensionsConfig upperDimensions(BuildingConfig.OptionalRoom room) {
        if (room.dimensions() == null) {
            throw fail("upper optional room '" + room.id() + "' has no dimensions");
        }
        return room.dimensions();
    }

    private static List<FloorPlan> privatePlans(
            FloorPlan floor,
            String id,
            RoomType type,
            RoomDimensions target,
            RoomSpec spec,
            long seed,
            int limit,
            PlanningRules rules) {
        List<int[]> sizes = new ArrayList<>();
        sizes.add(new int[] {target.width(), target.height()});
        if (target.width() != target.height()) {
            sizes.add(new int[] {target.height(), target.width()});
        }
        sizes.add(new int[] {spec.minWidth(), spec.minHeight()});
        if (spec.minWidth() != spec.minHeight()) {
            sizes.add(new int[] {spec.minHeight(), spec.minWidth()});
        }

        // A room has to touch the current structure through its wall band, so
        // only rectangles within one room depth of it can ever be committed.
        // Scanning the whole site here made a single storey take seconds.
        List<RectInt> candidates = new ArrayList<>();
        for (int[] size : sizes) {
            candidates.addAll(rectsNear(
                    floor.structuralCells(), floor.allowedFootprint(),
                    size[0], size[1]));
        }
        if (candidates.isEmpty()) {
            return List.of();
        }
        candidates = rotate(candidates, new StableRandom(seed).nextInt(candidates.size()));

        List<FloorPlan> plans = new ArrayList<>();
        for (RectInt rect : candidates) {
            CellSet cells = CellSet.of(rect);
            if (!cells.intersection(floor.protectedCells()).isEmpty()
                    || !cells.intersection(floor.floorCells()).isEmpty()
                    || !ShellBuilder.dilate(cells).intersection(floor.protectedCells()).isEmpty()
                    || !envelopeInside(cells, floor.allowedFootprint())) {
                continue;
            }
            if (ShellBuilder.dilate(cells).intersection(floor.structuralCells()).isEmpty()) {
                continue;
            }
            if (rules.skew() != null && skewViolates(rules, rect)) {
                continue;
            }
            RoomPlan candidate = new RoomPlan(id, spec, true, cells, CellSet.of(), Set.of());
            CommitResult result = RoomCommitter.tryCommit(floor, candidate, null);
            if (!result.accepted()) {
                continue;
            }
            if (hasDoorWall(result.plan(), id, rules.anchors(), rules.doorForbidden())) {
                plans.add(result.plan());
                if (plans.size() >= limit) {
                    return plans;
                }
            }
        }
        return plans;
    }

    private static boolean skewViolates(PlanningRules rules, RectInt rect) {
        return rules.skew() == Side.WEST
                ? rect.x0() < rules.skewRoot().x0()
                : rect.x1() > rules.skewRoot().x1();
    }

    /**
     * A private room needs a wall cell with the room on one side and a public
     * room (corridor or the copied living room) directly opposite along the same
     * axis. Shaft, ring and landing cells never carry a door.
     */
    private static boolean hasDoorWall(
            FloorPlan floor, String roomId, Set<String> publicIds, CellSet forbidden) {
        RoomPlan room = floor.roomById(roomId).orElse(null);
        if (room == null) {
            return false;
        }
        List<RoomPlan> publicRooms = publicIds.stream()
                .map(floor::roomById)
                .flatMap(Optional::stream)
                .toList();
        for (CellSet.Cell wall : floor.wallCells()) {
            if (forbidden.contains(wall.x(), wall.z())) {
                continue;
            }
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

    private static boolean envelopeInside(CellSet cells, CellSet allowed) {
        return ShellBuilder.dilate(cells).difference(allowed).isEmpty();
    }

    private static List<RectInt> rectsNear(
            CellSet anchors, CellSet allowed, int width, int height) {
        RectInt bounds = allowed.bounds().orElseThrow();
        RectInt anchorBounds = anchors.bounds().orElseThrow();
        int x0Min = Math.max(bounds.x0(), anchorBounds.x0() - width);
        int x0Max = Math.min(bounds.x1() - width, anchorBounds.x1() + 1);
        int z0Min = Math.max(bounds.z0(), anchorBounds.z0() - height);
        int z0Max = Math.min(bounds.z1() - height, anchorBounds.z1() + 1);
        List<RectInt> result = new ArrayList<>();
        for (int z = z0Min; z <= z0Max; z++) {
            for (int x = x0Min; x <= x0Max; x++) {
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
