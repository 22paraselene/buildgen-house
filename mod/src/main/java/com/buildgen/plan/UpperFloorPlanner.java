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
import java.util.HashSet;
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
    /** Required layouts considered before adding optional rooms. */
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
                .difference(galleryVoid)
                .difference(exitLanding);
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
        int biteLoss = config.rules().layout().mode() == com.buildgen.config.LayoutConfig.Mode.ORGANIC ? 25 : 0;
        PlanningRules rules = new PlanningRules(skew,
                cellsForbidden, publicIds, config.rules().layout().cornerAlignment(), biteLoss, Set.of());
        FloorPlan base = new FloorPlan(UpperFloorPlan.LEVEL, upperY, site, baseRooms,
                cellsForbidden);

        // Reserve explicitly copied ground rooms before any free upper-room
        // candidate is searched. This makes copied outlines stable and turns a
        // real collision or missing entrance into a visible planning failure.
        base = reserveConfiguredCopies(base, ground, groundLiving, config, rules, upperY, site);
        rules = rules.withFixedRooms(base);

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
        FloorPlan best = addExtraRooms(chosen, ground.rootSeed(), roomSeed, rules,
                config.upperOptionalRooms());
        best = appendLegacyStairCopies(best, ground, groundLiving, rules, upperY, site,
                corridorCells, shaft, ring);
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
            Set<String> anchors, com.buildgen.config.LayoutConfig.CornerAlignment alignment,
            int biteLoss, Set<String> fixedRooms) {
        PlanningRules withFixedRooms(FloorPlan base) {
            Set<String> ids = new HashSet<>();
            for (RoomPlan room : base.rooms()) ids.add(room.id());
            return new PlanningRules(skew, doorForbidden, anchors, alignment, biteLoss, Set.copyOf(ids));
        }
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

    private static FloorPlan reserveConfiguredCopies(FloorPlan base, GroundFloorPlan ground,
            RoomPlan groundLiving, BuildingConfig config, PlanningRules rules, int upperY, CellSet site) {
        FloorPlan result = base;
        for (RoomPlan groundRoom : ground.floor().rooms()) {
            // These vertical cores are built by the fixed upper-base path. Do
            // not feed them through the configurable room-copy reservation a
            // second time, or the stair footprint collides with its own shaft.
            if (groundRoom.id().equals(groundLiving.id())
                    || groundRoom.spec().type().isCirculation()
                    || groundRoom.spec().type() == RoomType.LIVING
                    || !config.copyToUpper(groundRoom.configRoomId(), groundRoom.spec().type())) continue;
            // Explicit copies are strict 1:1 projections. Any overlap with the
            // fixed shaft/corridor or a prior upper room is a real conflict,
            // not a reason to trim the requested outline.
            CellSet copied = groundRoom.cells();
            if (copied.isEmpty() || !copied.isConnected()) {
                throw fail("configured upper copy has no connected cells: " + groundRoom.configRoomId());
            }
            if (!result.floorCells().intersection(copied).isEmpty()
                    || !result.protectedCells().intersection(copied).isEmpty()) {
                throw fail("configured upper copy collides with reserved upper space: " + groundRoom.configRoomId());
            }
            String copiedId = "upper_" + groundRoom.id();
            RoomPlan copiedRoom = new RoomPlan(copiedId, groundRoom.spec(), groundRoom.required(),
                    copied, copied, Set.of(), RoomPlan.cornerCellsOf(copied), Set.of(),
                    RoomCeilingPlan.of(copied), groundRoom.configRoomId(), groundRoom.copyIndex(),
                    groundRoom.roomStructure());
            List<RoomPlan> rooms = append(result.rooms(), copiedRoom);
            if (copiedRoom.spec().publicSpace()) {
                boolean open = rooms.stream().filter(room -> room != copiedRoom)
                        .anyMatch(room -> room.spec().publicSpace()
                                && FloorPlan.sharesEdge(copied, room.cells()));
                if (!open) throw fail("configured public upper copy has no open public edge: "
                        + groundRoom.configRoomId());
            } else {
                FloorPlan candidate = new FloorPlan(UpperFloorPlan.LEVEL, upperY, site,
                        rooms, result.protectedCells());
                if (!hasDoorWall(candidate, copiedId, rules.anchors(), rules.doorForbidden())) {
                    throw fail("configured upper copy has no usable room door: " + groundRoom.configRoomId());
                }
            }
            result = new FloorPlan(UpperFloorPlan.LEVEL, upperY, site, rooms,
                    result.protectedCells());
        }
        return result;
    }

    /** Restores the legacy post-layout copy path for stair/circulation rooms. */
    private static FloorPlan appendLegacyStairCopies(FloorPlan base, GroundFloorPlan ground,
            RoomPlan groundLiving, PlanningRules rules, int upperY, CellSet site,
            CellSet corridorCells, CellSet shaft, CellSet ring) {
        FloorPlan result = base;
        for (RoomPlan groundRoom : ground.floor().rooms()) {
            if (groundRoom.id().equals(groundLiving.id())
                    || !groundRoom.spec().type().copyToUpper()
                    || !groundRoom.spec().type().isCirculation()) continue;
            CellSet copied = groundRoom.cells().difference(corridorCells).difference(shaft).difference(ring);
            if (copied.isEmpty() || !copied.isConnected()) continue;
            String copiedId = "upper_" + groundRoom.id();
            if (result.roomById(copiedId).isPresent()) continue;
            RoomPlan copy = new RoomPlan(copiedId, groundRoom.spec(), groundRoom.required(),
                    copied, CellSet.of(), Set.of(), RoomPlan.cornerCellsOf(copied), Set.of(),
                    RoomCeilingPlan.of(copied), groundRoom.configRoomId(), groundRoom.copyIndex(),
                    groundRoom.roomStructure());
            CellSet remainingProtected = result.protectedCells().difference(copied);
            result = new FloorPlan(UpperFloorPlan.LEVEL, upperY, site,
                    append(result.rooms(), copy), remainingProtected);
        }
        return result;
    }

    private static List<RoomPlan> append(List<RoomPlan> rooms, RoomPlan room) {
        List<RoomPlan> result = new ArrayList<>(rooms);
        result.add(room);
        return result;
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
        RoomAlignment alignment = rules.alignment().range() == 0 ? null : new RoomAlignment(floor, rules.alignment());
        var seen = new HashSet<RectInt>();
        for (RectInt rect : candidates) {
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
                    new RoomCommitter.Limits(rules.biteLoss(), 1), rules.fixedRooms());
            if (!result.accepted()) {
                continue;
            }
            FloorPlan placed = result.plan();
            if (!hasDoorWall(placed, id, rules.anchors(), rules.doorForbidden())
                    || !preservesPrivateAccess(floor, placed, rules)) continue;
            if (alignment != null) {
                RectInt snapped = alignment.snap(rect, request.spec());
                if (!snapped.equals(rect) && (rules.skew() == null || !rules.skew().crossedBy(snapped))) {
                    FloorPlan expanded = RoomCommitter.expandIncoming(placed, candidate, snapped, rules.doorForbidden());
                    if (expanded != placed && hasDoorWall(expanded, id, rules.anchors(), rules.doorForbidden())
                            && preservesPrivateAccess(placed, expanded, rules)) {
                        placed = expanded;
                        RoomPlanningMetrics.incomingExpansion();
                    }
                }
                FloorPlan expanded = alignment.expandExisting(placed, rect, id, rules.fixedRooms(), rules.doorForbidden());
                if (expanded != placed && GroundFloorPlanner.oldExpansionRespectsSkew(placed, expanded, rules.skew())
                        && hasDoorWall(expanded, id, rules.anchors(), rules.doorForbidden())
                        && preservesPrivateAccess(placed, expanded, rules)) {
                    placed = expanded;
                    RoomPlanningMetrics.existingExpansion();
                }
            }
            plans.add(placed);
            if (plans.size() >= limit) return plans;
        }
        return plans;
    }

    private static boolean preservesPrivateAccess(FloorPlan before, FloorPlan after, PlanningRules rules) {
        for (int i = 0; i < before.rooms().size(); i++) {
            RoomPlan old = before.rooms().get(i);
            if (rules.anchors().contains(old.id()) || old.spec().publicSpace()
                    || old.cells().equals(after.rooms().get(i).cells())) continue;
            // A connected bite victim can still lose its last wall facing the public rooms.
            if (!hasDoorWall(after, old.id(), rules.anchors(), rules.doorForbidden())
                    && hasDoorWall(before, old.id(), rules.anchors(), rules.doorForbidden())) return false;
        }
        return true;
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
