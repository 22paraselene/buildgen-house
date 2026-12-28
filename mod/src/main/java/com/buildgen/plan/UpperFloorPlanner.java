package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoomStructureRef;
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
        if (ground.effectiveFloors() < 2) {
            throw new PlanValidationException(STAGE,
                    "upper planning requires at least two effective floors, got " + ground.effectiveFloors());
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
        var geometry = ground.geometry(flight);
        CellSet core = geometry.core();
        CellSet exitLanding = geometry.landing();
        CellSet exitApproach = geometry.approach();
        int upperY = flight.upperY();
        CellSet shaft = core.difference(exitLanding);
        // One wall ring around the shaft keeps the open hole enclosed; the exit
        // landing replaces the ring where the stair opens into the room.
        CellSet ring = ShellBuilder.dilate(shaft)
                .difference(shaft).difference(exitLanding);

        RoomPlan groundLiving = ground.floor().roomById("living").orElseThrow(
                () -> new PlanValidationException(STAGE, "ground plan has no living room"));
        CellSet galleryVoid = groundLiving.openAirCells();
        CellSet corridorCells = ground.corridorCells();
        if (!galleryVoid.isEmpty()) {
            if (!galleryVoid.intersection(corridorCells).isEmpty()) {
                throw fail("the template gallery opening overlaps the ground corridor");
            }
            CellSet stairCells = core.union(exitLanding).union(exitApproach);
            if (!galleryVoid.intersection(stairCells).isEmpty()) {
                throw fail("the template gallery opening overlaps the stair reservation");
            }
        }
        CellSet livingCells = groundLiving.cells()
                .difference(corridorCells)
                .difference(galleryVoid);
        boolean templateGallery = !galleryVoid.isEmpty();
        if (!templateGallery) {
            // Legacy copied living rooms keep a wall buffer inside the old living
            // rectangle around the adjacent stair shaft.
            livingCells = livingCells.difference(shaft).difference(ring);
        }
        if (livingCells.isEmpty() || !livingCells.isConnected()) {
            throw fail("the copied living room is not a connected space");
        }

        Set<String> livingOpen = corridorCells.isEmpty() ? Set.of() : Set.of(CORRIDOR_ID);
        BuildingConfig.RoomCount upperLiving = config.upperLiving();
        RoomSpec livingSpec = upperLiving == null ? groundLiving.spec()
                : new RoomSpec(upperLiving.type(), groundLiving.spec().minWidth(),
                        groundLiving.spec().minHeight(),
                        upperLiving.publicSpace() == null
                                ? groundLiving.spec().publicSpace() : upperLiving.publicSpace());
        String livingConfigId = upperLiving == null
                ? groundLiving.configRoomId() : upperLiving.id();
        RoomStructureRef galleryStructure = null;
        if (!galleryVoid.isEmpty()) {
            galleryStructure = groundLiving.roomStructure() != null
                    ? groundLiving.roomStructure()
                    : config.roomStructureFor(groundLiving.configRoomId());
            if (upperLiving != null && upperLiving.roomStructure() != null
                    && !upperLiving.roomStructure().equals(galleryStructure)) {
                throw fail("upperLiving roomStructure differs from the ground gallery template");
            }
        }
        RoomPlan living = new RoomPlan(
                LIVING_ID, livingSpec,
                true, livingCells, CellSet.of(), Set.of(),
                RoomPlan.cornerCellsOf(livingCells), livingOpen,
                RoomCeilingPlan.of(galleryVoid.isEmpty() ? livingCells : livingCells.union(galleryVoid)),
                livingConfigId, groundLiving.copyIndex(),
                galleryStructure != null ? galleryStructure
                        : upperLiving == null ? null : upperLiving.roomStructure(),
                galleryVoid);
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
        CellSet cellsForbidden = templateGallery
                ? shaft.union(reservedFloor).union(galleryVoid)
                : shaft.union(ring).union(reservedFloor);
        var skew = ground.skewSide() == null ? null
                : new GroundFloorPlanner.SkewRule(ground.skewSide(), livingCells.bounds().orElseThrow());
        CellSet stairStructure = ShellBuilder.dilate(core);
        PlanningRules rules = new PlanningRules(skew,
                cellsForbidden, stairStructure, publicIds, config.rules().layout().cornerAlignment());
        FloorPlan base = new FloorPlan(UpperFloorPlan.LEVEL, upperY, site, baseRooms,
                cellsForbidden);

        long roomSeed = new StableRandom(SeedResolver.derive(ground.rootSeed(), SUB_SEED))
                .nextLong();

        List<RoomRequest> required = upperRequests(config.upperRequiredRooms(), ground.rootSeed());
        List<FloorPlan> fitted = new ArrayList<>();
        placeRequiredRooms(base, required, 0, roomSeed, rules, fitted);
        if (fitted.isEmpty() && !required.isEmpty()) {
            throw fail("no required upper rooms fit the upper storey");
        }

        FloorPlan chosen = fitted.isEmpty() ? base : fitted.get(0);
        CellSet workshop = fitted.size() > 1 && AnnexPlanner.coreShackSelected(config, ground.rootSeed())
                ? ShackFurniturePacker.preferredArea(ground, groundShell) : CellSet.of();
        int bestOverlap = Integer.MAX_VALUE;
        int bestCells = -1;
        for (FloorPlan variant : fitted) {
            int cells = variant.floorCells().size();
            int overlap = workshop.isEmpty() ? 0 : HouseBlockPlanner.projectionColumns(variant).intersection(workshop).size();
            if (overlap < bestOverlap || overlap == bestOverlap && cells > bestCells) {
                chosen = variant;
                bestOverlap = overlap;
                bestCells = cells;
            }
        }
        FloorPlan best = completeUpperPlan(chosen, ground, groundLiving, roomSeed, rules,
                config.upperOptionalRooms(), corridorCells, shaft, ring, upperY, site);
        CellSet structural = best.structuralCells().union(stairStructure).union(galleryVoid);
        return new UpperFloorPlan(
                UpperFloorPlan.LEVEL,
                upperY,
                best,
                core,
                structural,
                best.floorCells().union(exitLanding).union(exitApproach),
                geometry.opening(),
                exitLanding,
                exitApproach,
                geometry.columns(),
                galleryVoid);
    }

    /** Placement rules shared by every regenerated upper room. */
    private record PlanningRules(
            GroundFloorPlanner.SkewRule skew,
            CellSet doorForbidden,
            CellSet stairStructure,
            Set<String> anchors, com.buildgen.config.LayoutConfig.CornerAlignment alignment) {
    }

    private static List<RoomRequest> upperRequests(List<BuildingConfig.RoomCount> rules, long seed) {
        List<RoomRequest> requests = new ArrayList<>();
        for (var rule : rules) {
            for (int copy = 0; copy < rule.count(); copy++) {
                requests.add(RoomProgramPolicy.request(seed, true, rule.type(), true,
                        rule.id(), copy, rule.dimensions(), rule.publicSpace()));
            }
        }
        return requests;
    }

    private static void placeRequiredRooms(
            FloorPlan floor,
            List<RoomRequest> requests,
            int index,
            long seed,
            PlanningRules rules,
            List<FloorPlan> fitted) {
        if (index == requests.size()) {
            fitted.add(floor);
            return;
        }
        int limit = FITTED_VARIANTS - fitted.size();
        if (limit <= 0) {
            return;
        }
        RoomRequest request = requests.get(index);
        long roomSeed = index == 0 ? seed ^ 0x9E3779B97F4A7C15L
                : index == 1 ? seed : Long.rotateLeft(seed, index * 21) ^ 0x9E3779B97F4A7C15L;
        List<FloorPlan> plans = privatePlans(floor, request, roomSeed, limit, rules);
        for (FloorPlan plan : plans) {
            placeRequiredRooms(plan, requests, index + 1, seed, rules, fitted);
            if (fitted.size() >= FITTED_VARIANTS) {
                return;
            }
        }
    }

    private static FloorPlan addExtraRooms(
            FloorPlan floor, long rootSeed, long seed, PlanningRules rules,
            List<BuildingConfig.OptionalRoom> extras) {
        FloorPlan plan = floor;
        long extraSeed = seed;
        for (BuildingConfig.OptionalRoom extra : extras) {
            if (extra.chance() < 100) {
                long chanceSeed = SeedResolver.derive(seed, "upper.optional." + extra.id());
                if (Math.floorMod(chanceSeed, 100L) >= extra.chance()) {
                    continue;
                }
            }
            for (int copy = 0; copy < extra.maxCount(); copy++) {
                RoomRequest request = RoomProgramPolicy.request(rootSeed, true, extra.type(), false,
                        extra.id(), copy, extra.dimensions(), extra.publicSpace());
                List<FloorPlan> plans = privatePlans(plan, request, extraSeed, 1, rules);
                if (!plans.isEmpty()) {
                    plan = plans.get(0);
                }
                extraSeed = Long.rotateLeft(extraSeed, 21) ^ 0x9E3779B97F4A7C15L;
            }
        }
        return plan;
    }

    /** Optional rooms and fixed copies follow selection of the required-room layout. */
    private static FloorPlan completeUpperPlan(
            FloorPlan base,
            GroundFloorPlan ground,
            RoomPlan groundLiving,
            long roomSeed,
            PlanningRules rules,
            List<BuildingConfig.OptionalRoom> extras,
            CellSet corridorCells,
            CellSet shaft,
            CellSet ring,
            int upperY,
            CellSet site) {
        FloorPlan best = addExtraRooms(base, ground.rootSeed(), roomSeed, rules, extras);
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
        return best;
    }

    private static List<FloorPlan> privatePlans(FloorPlan floor, RoomRequest request,
            long seed, int limit, PlanningRules rules) {
        String id = request.configRoomId() + (request.copyIndex() == 0 ? "" : "_" + (request.copyIndex() + 1));
        int width = request.targetWidth();
        int depth = request.targetHeight();
        List<int[]> sizes = new ArrayList<>();
        sizes.add(new int[] {width, depth});
        if (width != depth) sizes.add(new int[] {depth, width});

        // A room has to touch the current structure through its wall band, so
        // only rectangles within one room depth of it can ever be committed.
        CellSet structure = floor.structuralCells();
        CellSet occupied = floor.floorCells();
        List<RectInt> candidates = new ArrayList<>();
        for (int[] size : sizes) {
            candidates.addAll(rectsNear(structure, floor.allowedFootprint(), size[0], size[1]));
        }
        if (candidates.isEmpty()) {
            return List.of();
        }
        java.util.Collections.rotate(candidates, -new StableRandom(seed).nextInt(candidates.size()));

        List<FloorPlan> plans = new ArrayList<>();
        RoomAlignment alignment = new RoomAlignment(floor, rules.alignment());
        var seen = new java.util.HashSet<RectInt>();
        for (RectInt original : candidates) {
            RectInt rect = alignment.snap(original, request.spec());
            if (!seen.add(rect)) continue;
            if (rules.skew() != null && rules.skew().crossedBy(rect)) continue;
            CellSet cells = CellSet.of(rect);
            if (!cells.intersection(occupied).isEmpty()) continue;
            CellSet envelope = cells.dilate4();
            if (!envelope.intersection(floor.protectedCells()).isEmpty()
                    || !envelope.difference(floor.allowedFootprint()).isEmpty()
                    || envelope.intersection(structure).isEmpty()) {
                continue;
            }
            RoomPlan candidate = new RoomPlan(id, request.spec(), request.required(), cells, CellSet.of(),
                    Set.of(), request.configRoomId(), request.copyIndex());
            CommitResult result = RoomCommitter.tryCommit(floor, candidate, null,
                    RoomCommitter.Limits.of(candidate.spec()), rules.stairStructure());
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

    private static PlanValidationException fail(String message) {
        return new PlanValidationException(STAGE, message);
    }
}
