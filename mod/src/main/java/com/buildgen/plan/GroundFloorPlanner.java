package com.buildgen.plan;

import com.buildgen.config.LayoutConfig;
import com.buildgen.config.BayLayout;
import com.buildgen.config.RoofConfig.RidgeAxis;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.OutlineExtractor;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.plan.SpecialRoomHandler.StairPlacement;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialSlot;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Ground-floor room generation. The stages follow the residential reference
 * plan generator: a fixed entry room anchors the layout, the living room is the
 * first grown room, an optional stair room and a corridor extension follow, the
 * main rooms grow next, the bathroom is placed last among the required rooms,
 * and irregular carving, gap welding and final alignment polish the result.
 *
 * <p>The reference works in metres with zero-thickness walls; this planner uses
 * integer block cells with a mandatory one-cell wall band. Every stage keeps
 * two invariants: two rooms' clear cells are never 4-adjacent, and the wall is
 * always the complement {@code structural - floor}. A grown room may take
 * clear cells from an older room (the old room becomes L- or T-shaped); the
 * one-cell band around the new room is taken from the old room as well, which
 * is the integer-cell form of the reference complement.</p>
 *
 * <p>The entrance opens directly into the living room, as in the reference: the
 * living room's root rectangle sits at the fixed entrance wall, and there is no
 * separate entry hall. The reference corridor is a sub-rectangle merged into
 * the living room; the same merge is used here, so a corridor is an L-extension
 * of the living room and never a separate room.</p>
 *
 * <p>Rooms never sit on the building edge when they need a wall opening: the
 * stair entry wall (the only stair passage) is only accepted when all four of
 * its neighbours are structural, so {@code WallInfo.exterior} is false there
 * and the door stage does not need its temporary stair-wall exception.</p>
 */
public final class GroundFloorPlanner {

    /** B1 placeholder height; the block/material stage will supply the real one. */
    private static final int FLOOR_Y = 64;
    /**
     * Layout attempts before the plan is rejected. The first attempts use the
     * target sizes, later attempts also accept a one-floor fallback when the
     * stair cannot be placed; this mirrors the reference retry budget, which
     * keeps a legal lower result instead of rerolling forever.
     */
    private static final int ATTEMPT_LIMIT = 24;
    private static final int RELAX_FROM_ATTEMPT = 8;
    private static final int CANDIDATE_BUDGET = 800;
    /** Score jitter band that keeps equal layouts seed-dependent but stable. */
    private static final int SCORE_JITTER = 12;
    /** Percentage of attempts that grow a corridor into the living room. */
    private static final int CORRIDOR_CHANCE_PERCENT = 50;

    /**
     * One attempt's front door: the anchor cell is a seeded position on the
     * living room's north wall, at least two cells away from either corner. The
     * porch strip is the three wide, two deep landing outside that wall.
     */
    record Entrance(BoundaryEdge anchor, CellSet landing, CellSet wallCells) {
    }

    private static Entrance entranceFor(RectInt root, StableRandom random) {
        int positions = Math.max(1, root.width() - 3);
        int anchorX = root.x0() + 2 + random.nextInt(positions);
        return entranceFor(new BoundaryEdge(anchorX, 0, Side.NORTH));
    }

    private static Entrance entranceFor(BoundaryEdge anchor) {
        int anchorX = anchor.x();
        int z = anchor.z();
        CellSet landing = CellSet.of(new RectInt(anchorX - 1, anchorX + 2, z - 3, z - 1));
        CellSet wall = CellSet.of(new RectInt(anchorX - 1, anchorX + 2, z - 1, z));
        return new Entrance(anchor, landing, wall);
    }

    /**
     * The entrance front wall has to stay a real wall, not a two-cell notch: at
     * least three contiguous living cells must still have a wall cell in front
     * of them. Bites that would shrink it below that are rejected.
     */
    private static boolean livingFrontWallIsUsable(FloorPlan floor) {
        RoomPlan living = floor.roomById("living").orElse(null);
        if (living == null) {
            return false;
        }
        CellSet walls = floor.wallCells();
        RectInt bounds = living.cells().bounds().orElseThrow();
        int run = 0;
        int best = 0;
        for (int x = bounds.x0(); x < bounds.x1(); x++) {
            if (living.cells().contains(x, 0) && walls.contains(x, -1)) {
                run++;
                best = Math.max(best, run);
            } else {
                run = 0;
            }
        }
        return best >= 3;
    }

    private static final Set<RoomType> PUBLIC_TYPES = EnumSet.of(
            RoomType.LIVING, RoomType.KITCHEN, RoomType.DINING);
    private static final Set<RoomType> PRIVATE_TYPES = EnumSet.of(
            RoomType.BATHROOM, RoomType.BEDROOM, RoomType.STUDY, RoomType.STORAGE);
    /** Rooms the irregular carve may reshape; anchors and wet rooms stay intact. */
    private static final Set<RoomType> CARVE_TYPES = EnumSet.of(
            RoomType.KITCHEN, RoomType.BEDROOM, RoomType.DINING,
            RoomType.STUDY, RoomType.STORAGE);
    /** Rooms the align/weld passes may move; anchors and wet rooms stay intact. */
    private static final Set<RoomType> ALIGN_TYPES = EnumSet.of(
            RoomType.BEDROOM, RoomType.DINING, RoomType.STUDY, RoomType.STORAGE);
    private GroundFloorPlanner() {
    }

    public static GroundFloorPlan plan(long rootSeed, RoomProgram program, CellSet site) {
        return plan(rootSeed, program, site, null, null, LayoutConfig.DEFAULT,
                SpecialRoomHandler.defaultPlans());
    }

    public static GroundFloorPlan plan(
            long rootSeed, RoomProgram program, CellSet site, StairKind forcedStairOrNull) {
        return plan(rootSeed, program, site, forcedStairOrNull, null, LayoutConfig.DEFAULT,
                SpecialRoomHandler.defaultPlans());
    }

    /**
     * Plans with an optional forced stair kind and tread count. A null value
     * means the seed chooses it; a supplied tread count must be 5 (or 8 for a
     * spiral) and is used only for straight stairs, so tests can pin the
     * derived floor rise.
     */
    public static GroundFloorPlan plan(
            long rootSeed,
            RoomProgram program,
            CellSet site,
            StairKind forcedStairOrNull,
            Integer forcedTreadCountOrNull) {
        return plan(rootSeed, program, site, forcedStairOrNull, forcedTreadCountOrNull,
                LayoutConfig.DEFAULT, SpecialRoomHandler.defaultPlans());
    }

    public static GroundFloorPlan plan(
            long rootSeed,
            RoomProgram program,
            CellSet site,
            StairKind forcedStairOrNull,
            Integer forcedTreadCountOrNull,
            LayoutConfig layout) {
        return plan(rootSeed, program, site, forcedStairOrNull, forcedTreadCountOrNull,
                layout, SpecialRoomHandler.defaultPlans());
    }

    /**
     * Plans with the resolved special-room selection. The templates drive the
     * fixed stair-annex sizes; a selection without a matching stair variant
     * leaves the house at one storey instead of inventing a hardcoded room.
     */
    public static GroundFloorPlan plan(
            long rootSeed,
            RoomProgram program,
            CellSet site,
            StairKind forcedStairOrNull,
            Integer forcedTreadCountOrNull,
            LayoutConfig layout,
            List<SpecialRoomPlan> specialRooms) {
        return plan(rootSeed, program, site, forcedStairOrNull, forcedTreadCountOrNull, layout, specialRooms, null);
    }

    static GroundFloorPlan plan(long rootSeed, RoomProgram program, CellSet site, StairKind forcedStairOrNull,
            Integer forcedTreadCountOrNull, LayoutConfig layout, List<SpecialRoomPlan> specialRooms,
            BuildingBlueprint compositionBlueprint) {
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(site, "site");
        Objects.requireNonNull(layout, "layout");
        Objects.requireNonNull(specialRooms, "specialRooms");
        if (forcedTreadCountOrNull != null
                && forcedTreadCountOrNull != 5 && forcedTreadCountOrNull != 10) {
            throw new PlanValidationException(
                    "ground_floor",
                    "forced tread count must be 5 for a straight run or 10 for a spiral: "
                            + forcedTreadCountOrNull);
        }
        if (site.isEmpty()) {
            throw new PlanValidationException("site", "site must not be empty");
        }
        RoomRequest living = firstRequired(program, RoomType.LIVING);
        if (layout.composed()) {
            return compose(rootSeed, program, site, layout, Objects.requireNonNull(compositionBlueprint), living);
        }
        int width = Math.max(living.targetWidth(), straightRunSpan(forcedStairOrNull, specialRooms));
        RectInt root = new RectInt(0, width, 0, living.targetHeight());
        RectInt bounds = site.bounds().orElseThrow();
        if (!bounds.contains(0, 0) || root.x1() > bounds.x1() || root.z1() > bounds.z1()
                || !CellSet.of(root).difference(site).isEmpty()) {
            throw new PlanValidationException("site", "living-room root must be inside site");
        }
        AttemptFailed lastFailure = null;
        for (int attemptIndex = 0; attemptIndex < ATTEMPT_LIMIT; attemptIndex++) {
            long attemptSeed = SeedResolver.derive(rootSeed, "ground.attempt." + attemptIndex);
            try {
                return planAttempt(
                        attemptSeed, attemptIndex, rootSeed, program, site,
                        forcedStairOrNull, living, root, layout, specialRooms);
            } catch (AttemptFailed failure) {
                lastFailure = failure;
            }
        }
        throw new PlanValidationException(
                "ground_floor",
                "no legal layout after " + ATTEMPT_LIMIT + " attempts"
                        + (lastFailure == null ? "" : ": " + lastFailure.getMessage()));
    }

    private static GroundFloorPlan planAttempt(
            long attemptSeed,
            int attemptIndex,
            long rootSeed,
            RoomProgram program,
            CellSet site,
            StairKind forcedStairOrNull,
            RoomRequest livingRequest,
            RectInt root,
            LayoutConfig layout,
            List<SpecialRoomPlan> specialRooms) {
        boolean relaxed = attemptIndex >= RELAX_FROM_ATTEMPT;
        boolean organic = layout.mode() == LayoutConfig.Mode.ORGANIC;
        Integer axis = layout.mode() == LayoutConfig.Mode.AXIAL ? root.x0() + root.x1() : null;

        FloorPlan floor = new FloorPlan(0, FLOOR_Y, site, List.of(), empty());
        SkewRule skew = axis == null ? skewRule(rootSeed, attemptIndex, root, layout.entranceSkew()) : null;
        Entrance entrance = axis == null
                ? entranceFor(root, new StableRandom(SeedResolver.derive(attemptSeed, "ground.entrance")))
                : entranceFor(new BoundaryEdge(Math.floorDiv(axis - 1, 2), 0, Side.NORTH));
        if (!entrance.landing().difference(site).isEmpty()) {
            throw new AttemptFailed("entry landing must be inside site");
        }
        CellSet doorCell = CellSet.of(new RectInt(
                entrance.anchor().x(), entrance.anchor().x() + 1,
                entrance.anchor().z(), entrance.anchor().z() + 1));
        // The entrance opens directly into the living room: its root rectangle is
        // the anchor room. Only the door cell is reserved, so every other cell of
        // the root can still be taken by the reference complement.
        RoomPlan living = new RoomPlan(
                "living",
                livingRequest.spec(),
                true,
                CellSet.of(root),
                doorCell,
                Set.of(),
                livingRequest.configRoomId(),
                livingRequest.copyIndex());
        CommitResult livingResult = RoomCommitter.tryCommit(
                floor, living, entrance.anchor(), limits(livingRequest, 0, 0));
        if (!livingResult.accepted()) {
            throw new AttemptFailed("living: " + livingResult.failure()
                    + ": " + livingResult.detail());
        }
        floor = livingResult.plan();
        if (!entrance.landing().intersection(floor.structuralCells()).isEmpty()) {
            throw new AttemptFailed("entry landing overlaps the living room");
        }
        for (CellSet.Cell wallCell : entrance.wallCells()) {
            if (!floor.wallCells().contains(wallCell.x(), wallCell.z())
                    || floor.floorCells().contains(wallCell.x(), wallCell.z())) {
                throw new AttemptFailed("the entrance front wall is not a solid wall run");
            }
        }
        // The door position, its wall run and the porch are fixed here, before
        // any other room grows: later candidates are rejected against these
        // protected cells, and the door graph reuses this position unchanged.
        CellSet doorstep = ShellBuilder.dilate(entrance.landing().union(entrance.wallCells()))
                .difference(living.cells());
        floor = withProtected(floor,
                entrance.landing().union(entrance.wallCells()).union(doorstep));

        Optional<StairReservation> stair = Optional.empty();
        int effectiveFloors = 1;
        CellSet stairGuard = empty();
        SpecialRoomPlan placedStairPlan = null;
        List<StairReservation> extraStairs = new ArrayList<>();
        Side placedStairSide = null;
        if (program.targetFloors() > 1) {
            List<SpecialRoomPlan> stairPlans = stairPlansFor(forcedStairOrNull, specialRooms);
            StairPlacement placement = stairPlans.isEmpty() ? null
                    : placeStairRoom(floor, program, site, attemptSeed, stairPlans, skew);
            if (placement != null) {
                floor = placement.floor();
                stair = Optional.of(placement.reservation());
                effectiveFloors = 2;
                stairGuard = placement.stairCells();
                placedStairSide = placement.placementSide();
                placedStairPlan = placement.plan();
                // Each copy uses the same host and template, with an independent opening on a free side.
                var occupied = java.util.EnumSet.of(placedStairSide);
                for (int i = 1; i < placedStairPlan.count(); i++) {
                    var copy = new SpecialRoomPlan(placedStairPlan.ruleId(), placedStairPlan.template(),
                            placedStairPlan.stairKind(), placedStairPlan.roomId() + "_" + (i + 1), 1);
                    var next = SpecialRoomHandler.placeStair(floor, program, site, attemptSeed, copy,
                            skew == null ? null : skew.side(), occupied)
                            .orElseThrow(() -> new AttemptFailed("no free side for stair " + copy.roomId()));
                    floor = next.floor();
                    occupied.add(next.placementSide());
                    extraStairs.add(next.reservation());
                    stairGuard = stairGuard.union(next.stairCells());
                }
            } else if (!stairPlans.isEmpty() && !relaxed) {
                // A configured stair room that cannot be placed retries the
                // other stair kind; the one-storey program stays the last fallback.
                throw new AttemptFailed("stair room could not be placed");
            }
        }

        CorridorExtension corridorExtension = organic
                ? extendLivingWithCorridor(floor, attemptSeed, stairGuard, skew, layout)
                : new CorridorExtension(floor, empty());
        floor = corridorExtension.plan();
        floor = placeDeclaredAttachments(floor, program, layout, stairGuard);
        floor = placeMainRooms(floor, program, attemptSeed, stairGuard, skew, layout, axis);
        if (organic) {
            floor = placeBathroom(floor, program, attemptSeed, stairGuard, skew, layout);
        }
        if (organic && passAllows(layout, attemptSeed, "carve", 100)) {
            floor = carveIrregular(floor, attemptSeed);
        }
        if (organic && passAllows(layout, attemptSeed, "finalAlign", 100)) {
            floor = extendForDoor(floor, layout.finalAlign().maxPasses(), layout.finalAlign().step());
        }
        if (organic && passAllows(layout, attemptSeed, "weldGaps", 100)) {
            floor = extendForDoor(floor, layout.weldGaps().maxPasses(), layout.weldGaps().step());
        }
        validateSkew(floor, skew);
        BayPlan bays = BayPlan.of(floor, layout.bays(), program.storeyHeight());
        validateDoorGraph(floor, stair);

        // The porch is outdoor ground: no later stage may grow a wall band into
        // it. A retry picks another layout, which keeps the strict landing rule
        // instead of silently building a wall across the front door.
        if (!entrance.landing().intersection(floor.structuralCells()).isEmpty()) {
            throw new AttemptFailed("entry landing overlaps a wall grown beside the porch");
        }
        return new GroundFloorPlan(
                floor,
                program,
                effectiveFloors,
                stair,
                entrance.landing(),
                entrance.anchor(),
                rootSeed,
                skew == null ? null : skew.side(),
                corridorExtension.cells(), Map.of(), bays, Map.of(), List.of(), null, List.of(),
                extraStairs, placedStairPlan == null ? null : placedStairPlan.template().stairProfile());
    }

    // ---------------------------------------------------------------- stages

    private record Arrangement(FloorPlan floor, RoomRequest request) {}
    private record RootChoice(Arrangement arrangement, Entrance entrance) {}
    private record Weighted<T>(T value, int weight) {}

    /** Enumerates finite placement domains from the actual site and shared wall interval, not random retries. */
    private static GroundFloorPlan compose(long seed, RoomProgram program, CellSet site,
            LayoutConfig layout, BuildingBlueprint blueprint, RoomRequest entranceRequest) {
        Map<String, RoomRequest> specs = new LinkedHashMap<>();
        Map<String, List<com.buildgen.config.RoomDimensionsConfig.Choice>> dimensions = new LinkedHashMap<>();
        for (RoomRequest request : program.required()) {
            specs.put(request.configRoomId(), request);
            dimensions.put(request.configRoomId(), RoomProgramPolicy.composedDimensions(blueprint, request.configRoomId(), layout));
        }
        List<Weighted<RootChoice>> roots = new ArrayList<>();
        RectInt siteBounds = site.bounds().orElseThrow();
        for (var choice : dimensions.get(entranceRequest.configRoomId())) {
            var request = withTarget(entranceRequest, choice.target());
            if (!siteBounds.contains(0, 0) || request.targetWidth() > siteBounds.x1()
                    || request.targetHeight() > siteBounds.z1()) continue;
            long rootStart = layout.entry() == null ? 0 : 1L + dimensions.get(layout.entry()).stream()
                    .mapToInt(size -> size.target().height()).max().orElseThrow();
            if (rootStart + request.targetHeight() > siteBounds.z1()) continue;
            int rootZ = (int) rootStart;
            var root = new RectInt(0, request.targetWidth(), rootZ, rootZ + request.targetHeight());
            var entrance = entranceFor(new BoundaryEdge(Math.floorDiv(root.width() - 1, 2), rootZ, Side.NORTH));
            if (!CellSet.of(layout.entry() == null ? root : root.expand(1)).difference(site).isEmpty()
                    || !entrance.landing().difference(site).isEmpty()) continue;
            var emptyFloor = new FloorPlan(0, FLOOR_Y, site, List.of(), empty());
            CellSet reserve = layout.entry() == null ? CellSet.of(new RectInt(entrance.anchor().x(), entrance.anchor().x() + 1, 0, 1)) : empty();
            RoomPlan room = new RoomPlan("living", request.spec(), true, CellSet.of(root), reserve, Set.of(),
                    request.configRoomId(), request.copyIndex());
            CommitResult result = RoomCommitter.tryCommit(emptyFloor, room, entrance.anchor(), limits(request, 0, 0));
            if (!result.accepted()) continue;
            FloorPlan floor = layout.entry() == null ? withProtected(result.plan(),
                    ShellBuilder.dilate(entrance.landing().union(entrance.wallCells())).difference(room.cells())) : result.plan();
            if (canComplete(floor, layout.compositions(), 0, specs, dimensions, layout.entry())) {
                roots.add(new Weighted<>(new RootChoice(new Arrangement(floor, request), entrance), choice.weight()));
            }
        }
        if (roots.isEmpty()) throw new PlanValidationException("ground_floor",
                "layout.compose has no legal joint placement for " + specs.keySet());
        RootChoice root = weighted(roots, seed, "composition.anchor." + entranceRequest.configRoomId());
        FloorPlan floor = root.arrangement().floor();
        var placed = new ArrayList<>(List.of(root.arrangement().request()));
        var hosts = new LinkedHashMap<String, String>();
        var joins = layout.compositions();
        for (int i = 0; i < joins.size(); i++) {
            var join = joins.get(i);
            var bySize = new LinkedHashMap<RoomDimensions, List<Arrangement>>();
            int suffix = i + 1;
            visitCompositionCandidates(floor, join, specs.get(join.room()), dimensions.get(join.room()), candidate -> {
                if (join.room().equals(layout.entry()) && !centeredEntry(candidate, join.host())) return false;
                if (canComplete(candidate.floor(), joins, suffix, specs, dimensions, layout.entry())) {
                    var request = candidate.request();
                    bySize.computeIfAbsent(new RoomDimensions(request.targetWidth(), request.targetHeight()), unused -> new ArrayList<>())
                            .add(candidate);
                }
                return false;
            });
            var feasible = dimensions.get(join.room()).stream().filter(choice -> bySize.containsKey(choice.target()))
                    .map(choice -> new Weighted<>(choice.target(), choice.weight())).toList();
            RoomDimensions size = weighted(feasible, seed, "composition.dimensions." + join.room());
            List<Arrangement> positions = bySize.get(size);
            Arrangement picked = positions.get(Math.floorMod(SeedResolver.derive(seed, "composition.join." + join.room()), positions.size()));
            floor = picked.floor();
            placed.add(picked.request());
            hosts.put(join.room(), join.host());
        }
        Entrance finalEntry = root.entrance();
        if (layout.entry() != null) {
            RoomPlan vestibule = floor.rooms().stream().filter(room -> room.configRoomId().equals(layout.entry())).findFirst().orElseThrow();
            RectInt entry = vestibule.bounds().orElseThrow();
            finalEntry = entranceFor(new BoundaryEdge(entry.x0() + (entry.width() - 1) / 2, entry.z0(), Side.NORTH));
            floor = withProtected(floor, ShellBuilder.dilate(finalEntry.landing().union(finalEntry.wallCells())).difference(vestibule.cells()));
        }
        var selectedOptional = new ArrayList<RoomRequest>();
        for (var group : layout.compositionGroups()) {
            var choices = new ArrayList<Weighted<LayoutConfig.CompositionChoice>>();
            if (group.emptyWeight() > 0) choices.add(new Weighted<>(null, group.emptyWeight()));
            for (var choice : group.choices()) {
                if (!optionalPlacements(floor, blueprint, layout, choice, true).isEmpty()) {
                    choices.add(new Weighted<>(choice, choice.weight()));
                }
            }
            if (choices.isEmpty()) throw new PlanValidationException("ground_floor",
                    "layout.compose group '" + group.id() + "' has no feasible placement and no emptyWeight");
            var selected = weighted(choices, seed, "composition.group." + group.id());
            if (selected == null) continue;
            var candidates = optionalPlacements(floor, blueprint, layout, selected, false);
            var bySize = new LinkedHashMap<RoomDimensions, List<OptionalPlacement>>();
            for (var candidate : candidates) {
                bySize.computeIfAbsent(candidate.size(), unused -> new ArrayList<>()).add(candidate);
            }
            var sizes = bySize.entrySet().stream().map(entry -> new Weighted<>(entry.getKey(),
                    entry.getValue().getFirst().sizeWeight())).toList();
            var placements = bySize.get(weighted(sizes, seed, "composition.group.size." + group.id()));
            var choice = placements.get(Math.floorMod(SeedResolver.derive(seed, "composition.group.site." + group.id()), placements.size()));
            floor = choice.floor();
            for (RoomRequest request : choice.requests()) {
                selectedOptional.add(request);
                hosts.put(request.configRoomId(), choice.host());
            }
        }
        int towerStep = 0;
        com.buildgen.config.RoofConfig.RidgeAxis towerAxis = null;
        String primaryId = entranceRequest.configRoomId();
        if (layout.vertical() != null && layout.aisles() != null
                && layout.aisles().hosts().stream().anyMatch(h -> h.room().equals(primaryId) && h.axialLight())) {
            var roof = blueprint.roof();
            var profile = roof.rooms().get(primaryId);
            if (profile == null) profile = roof.pieces().values().stream().filter(p -> p.rooms().equals(List.of(primaryId)))
                    .map(p -> roof.profile(p.profile())).findFirst().orElse(null);
            if (profile != null && profile.sequence().bays() != null) {
                towerStep = layout.aisles().arcade().step();
                towerAxis = profile.ridgeAxis();
            }
        }
        TowerPlan towers = layout.vertical() == null ? null : TowerPlan.reserve(floor, layout.vertical(), layout.entry(),
                primaryId, seed, towerStep, towerAxis);
        if (towers != null) floor = withProtected(floor, towers.reserve());
        List<AislePlan> aisles = List.of();
        if (layout.aisles() != null) {
            var enriched = placeAisles(floor, blueprint.roof(), layout.aisles(), program.storeyHeight(), seed);
            floor = enriched.floor();
            aisles = enriched.aisles();
            for (var aisle : aisles) {
                String parent = floor.roomById(aisle.bays().host()).orElseThrow().configRoomId();
                for (var wall : aisle.walls()) {
                    String id = floor.roomById(wall.sideRoom()).orElseThrow().configRoomId();
                    hosts.put(id, parent);
                }
            }
        }
        try {
            validateDoorGraph(floor, Optional.empty(), layout.entry() == null);
        } catch (AttemptFailed noAccess) {
            throw new PlanValidationException("ground_floor", "layout.compose: " + noAccess.getMessage());
        }
        var fitted = new RoomProgram(1, program.storeyHeight(), placed, selectedOptional);
        var arcades = compositionArcades(floor, layout, hosts);
        return new GroundFloorPlan(floor, fitted, 1, Optional.empty(), finalEntry.landing(), finalEntry.anchor(),
                seed, null, empty(), Map.of(), null, hosts, aisles, towers, arcades);
    }

    private static List<BayPlan> compositionArcades(FloorPlan floor, LayoutConfig layout, Map<String, String> hosts) {
        if (layout.compositionArcades().isEmpty()) return List.of();
        var source = layout.aisles().arcade();
        var entryGeometry = BayLayout.geometry("compositionArcades", source.step(), source.openHeight());
        var annexGeometry = BayLayout.geometry("compositionArcades",
                layout.compositionArcadeStep() == null ? source.step() : layout.compositionArcadeStep(),
                layout.compositionArcadeOpenHeight() == null ? source.openHeight() : layout.compositionArcadeOpenHeight());
        var rooms = new LinkedHashMap<String, RoomPlan>();
        for (RoomPlan room : floor.rooms()) rooms.put(room.configRoomId(), room);
        var plans = new ArrayList<BayPlan>();
        for (String id : layout.compositionArcades()) {
            RoomPlan room = rooms.get(id);
            if (room == null) continue;
            var geometry = id.equals(layout.entry()) ? entryGeometry : annexGeometry;
            RoomPlan host = rooms.get(hosts.get(id));
            RectInt h = host.bounds().orElseThrow(), r = room.bounds().orElseThrow();
            Side side = r.x1() + 1 == h.x0() ? Side.WEST : r.x0() - 1 == h.x1() ? Side.EAST
                    : r.z1() + 1 == h.z0() ? Side.NORTH : Side.SOUTH;
            boolean lateral = side == Side.WEST || side == Side.EAST;
            var columns = doorWalls(floor, host, room);
            int min = columns.stream().mapToInt(cell -> lateral ? cell.z() : cell.x()).min().orElseThrow();
            int max = columns.stream().mapToInt(cell -> lateral ? cell.z() : cell.x()).max().orElseThrow();
            boolean adaptive = layout.adaptiveCompositionArcades() && !id.equals(layout.entry());
            if ((!adaptive && max - min + 2 < geometry.step()) || max - min + 1 != columns.size()) {
                throw BayPlan.fail("layout.compositionArcades room '" + id + "' has no continuous wall for a complete bay");
            }
            int cross = lateral ? columns.getFirst().x() : columns.getFirst().z();
            // Shared net columns are inside the frame; its two terminal columns are jambs, not approaches.
            int start = min - 1, end = max + 1;
            var wall = adaptive ? new BayPlan.Wall(room.id(), side, cross, start, end, cross,
                    BayPlan.symmetricSpans(min, max - min + 1, geometry.step() - 1))
                    : new BayPlan.Wall(room.id(), side, cross, start, end);
            plans.add(new BayPlan(geometry, host.id(), start, end, List.of(wall), lateral ? RidgeAxis.Z : RidgeAxis.X,
                    List.of(), true, false, true, false, true));
        }
        return plans;
    }

    private static boolean centeredEntry(Arrangement arrangement, String parent) {
        RectInt room = arrangement.floor().rooms().getLast().bounds().orElseThrow();
        RectInt host = arrangement.floor().rooms().stream().filter(p -> p.configRoomId().equals(parent)).findFirst().orElseThrow().bounds().orElseThrow();
        return room.z0() >= 0 && room.width() >= 3 && room.x0() == host.x0() + (host.width() - room.width()) / 2;
    }

    private record AisleArrangement(FloorPlan floor, List<AislePlan> aisles) {}
    private record AisleSize(int width, long length) {}
    private record AisleSite(AisleSize size, int offset, Side side, FloorPlan floor, List<BayPlan.Wall> walls) {}

    private static AisleArrangement placeAisles(FloorPlan floor, com.buildgen.config.RoofConfig roof,
            com.buildgen.config.AisleLayout spec, int height, long seed) {
        var result = new ArrayList<AislePlan>();
        for (var option : spec.hosts()) {
            RoomPlan host = floor.rooms().stream().filter(room -> room.configRoomId().equals(option.room())).findFirst().orElse(null);
            if (host == null) continue;
            var piece = roof.pieces().values().stream().filter(p -> p.rooms().equals(List.of(option.room()))).findFirst().orElse(null);
            var parent = piece == null ? roof.rooms().get(option.room()) : roof.profile(piece.profile());
            var low = roof.profile(spec.profile()).withAxis(parent.ridgeAxis());
            RectInt frame = host.projectionCube();
            int base = spec.baseY() - height;
            int gapAbove = (piece == null ? 0 : piece.baseY()) - base;
            if (gapAbove < 1 || spec.baseY() <= Math.max(2, spec.outer().size()) || spec.arcade().wall().size() >= height + (piece == null ? 0 : piece.baseY())) {
                throw new PlanValidationException("bays", "layout.aisles wall or outer window reaches the roof of '" + option.room() + "'");
            }
            boolean zAxis = parent.ridgeAxis() == com.buildgen.config.RoofConfig.RidgeAxis.Z;
            Side first = zAxis ? Side.WEST : Side.NORTH, second = zAxis ? Side.EAST : Side.SOUTH;
            var lengths = spec.projectedLengths((zAxis ? frame.height() : frame.width()) - 2);
            boolean mirror = percent(seed, "aisles.mirror." + option.room(), option.mirrorChance());
            var walls = new ArrayList<BayPlan.Wall>();
            boolean single = !mirror && percent(seed, "aisles.single." + option.room(), 50);
            List<Side> sides = mirror ? List.of(first) : single && percent(seed, "aisles.side." + option.room(), 50)
                    ? List.of(second, first) : List.of(first, second);
            for (Side side : percent(seed, "aisles.chance." + option.room(), option.chance()) ? sides : List.<Side>of()) {
                var candidates = aisleCandidates(floor, host, side, second, mirror, spec, lengths, low, spec.baseY(), gapAbove);
                if (candidates.isEmpty()) continue;
                var weights = spec.widths().stream().filter(w -> candidates.stream().anyMatch(c -> c.size().width() == w.width()))
                        .map(w -> new Weighted<>(w.width(), w.weight())).toList();
                String stream = "aisles." + option.room() + "." + side;
                int width = weighted(weights, seed, stream + ".width");
                var counts = lengths.stream().filter(n -> candidates.stream()
                        .anyMatch(c -> c.size().equals(new AisleSize(width, n)))).toList();
                long count = counts.get(Math.floorMod(SeedResolver.derive(seed, stream + ".bays"), counts.size()));
                var places = candidates.stream().filter(c -> c.size().equals(new AisleSize(width, count))).toList();
                var pick = places.get(Math.floorMod(SeedResolver.derive(seed, stream + ".position"), places.size()));
                floor = pick.floor();
                walls.addAll(pick.walls());
                if (single) break;
            }
            int start = zAxis ? frame.z0() : frame.x0(), end = zAxis ? frame.z1() - 1 : frame.x1() - 1;
            result.add(new AislePlan(new BayPlan(option.lighting(spec.arcade()), host.id(), start, end, walls, parent.ridgeAxis(),
                    spec.outer(), true, mirror && !walls.isEmpty(), spec.structure() != null, option.axialLight(), false), low, base));
        }
        return new AisleArrangement(floor, result);
    }

    private static boolean percent(long seed, String stream, int chance) {
        return Math.floorMod(SeedResolver.derive(seed, stream), 100) < chance;
    }

    private static List<AisleSite> aisleCandidates(FloorPlan floor, RoomPlan host, Side side, Side other,
            boolean mirror, com.buildgen.config.AisleLayout spec, List<Long> lengths, com.buildgen.config.RoomRoofProfile roof,
            int aisleBase, int gapAbove) {
        RectInt h = host.bounds().orElseThrow();
        boolean zAxis = side == Side.WEST || side == Side.EAST;
        int start = zAxis ? h.z0() : h.x0(), span = zAxis ? h.height() : h.width(), step = spec.arcade().step();
        var candidates = new ArrayList<AisleSite>();
        for (var option : spec.widths()) for (long count : lengths) {
            long depth = count - 2;
            if (depth > span || option.width() > (zAxis ? floor.allowedFootprint().bounds().orElseThrow().width()
                    : floor.allowedFootprint().bounds().orElseThrow().height())) continue;
            var part = side == Side.WEST || side == Side.NORTH ? com.buildgen.config.RoofConfig.Part.LEFT
                    : com.buildgen.config.RoofConfig.Part.RIGHT;
            if (!aisleRoofFits(roof, part, option.width() + 1, (int) depth + 2, step, aisleBase, gapAbove)
                    || mirror && !aisleRoofFits(roof, com.buildgen.config.RoofConfig.Part.RIGHT,
                            option.width() + 1, (int) depth + 2, step, aisleBase, gapAbove)) continue;
            for (int offset = 0; offset <= span - depth; offset += step) {
                RectInt rect = aisleRect(h, side, start + offset, option.width(), (int) depth);
                FloorPlan a = commitAisle(floor, host, side, rect, spec.type(), spec.structure());
                if (a == null) continue;
                var wall = aisleWall(a.rooms().getLast(), side, rect);
                if (!mirror) candidates.add(new AisleSite(new AisleSize(option.width(), count), offset, side, a, List.of(wall)));
                else {
                    RectInt reflected = aisleRect(h, other, start + offset, option.width(), (int) depth);
                    FloorPlan b = commitAisle(a, host, other, reflected, spec.type(), spec.structure());
                    if (b != null) candidates.add(new AisleSite(new AisleSize(option.width(), count), offset, side,
                            b, List.of(wall, aisleWall(b.rooms().getLast(), other, reflected))));
                }
            }
        }
        return candidates;
    }

    private static boolean aisleRoofFits(com.buildgen.config.RoomRoofProfile roof, com.buildgen.config.RoofConfig.Part part,
            int width, int length, int step, int base, int gapAbove) {
        var selected = roof.sequence().resolveAisle(step, length);
        if (roof.halfSizeGap(width, length, part, selected) != null) return false;
        var compiled = roof.compile(width, length, part, selected);
        // The occupied roof must remain above walking height and below the live host eave.
        return compiled.sections().values().stream().flatMap(List::stream)
                .allMatch(cell -> cell.relativeY() < gapAbove && cell.relativeY() + (long) base > 2);
    }

    private static RectInt aisleRect(RectInt h, Side side, int start, int width, int depth) {
        return switch (side) {
            case WEST -> new RectInt(h.x0() - width - 1, h.x0() - 1, start, start + depth);
            case EAST -> new RectInt(h.x1() + 1, h.x1() + 1 + width, start, start + depth);
            case NORTH -> new RectInt(start, start + depth, h.z0() - width - 1, h.z0() - 1);
            case SOUTH -> new RectInt(start, start + depth, h.z1() + 1, h.z1() + 1 + width);
        };
    }

    private static FloorPlan commitAisle(FloorPlan floor, RoomPlan host, Side side, RectInt rect, RoomType type, String structure) {
        // Unlike a door-sized room join, the entire side band, including its ends, must be free of other rooms.
        if (floor.rooms().stream().anyMatch(room -> !room.id().equals(host.id()) && overlaps(room.projectionCube(), rect.expand(1)))) return null;
        String id = host.configRoomId() + ".aisle." + side.name().toLowerCase(java.util.Locale.ROOT);
        if (floor.rooms().stream().anyMatch(room -> room.configRoomId().equals(id))) {
            throw new PlanValidationException("bays", "layout.aisles generated room ID collides with configured room '" + id + "'");
        }
        FloorPlan committed = commitComposition(floor, host, new RoomRequest(type, new RoomSpec(type, 1, 1, true),
                rect.width(), rect.height(), false, id, 0), rect);
        if (committed == null || structure == null) return committed;
        RoomPlan room = committed.rooms().getLast();
        return committed.replaceRoom(new RoomPlan(room.id(), room.spec(), room.required(), room.cells(), room.reservedCells(),
                room.doorIds(), room.cornerPostCells(), room.openRoomIds(), room.ceilingPlan(), room.configRoomId(),
                room.copyIndex(), new com.buildgen.config.RoomStructureRef("rectangle", structure), room.openAirCells()));
    }

    private static BayPlan.Wall aisleWall(RoomPlan room, Side side, RectInt rect) {
        RectInt frame = rect.expand(1);
        return switch (side) {
            case WEST -> new BayPlan.Wall(room.id(), side, frame.x1() - 1, frame.z0(), frame.z1() - 1, frame.x0());
            case EAST -> new BayPlan.Wall(room.id(), side, frame.x0(), frame.z0(), frame.z1() - 1, frame.x1() - 1);
            case NORTH -> new BayPlan.Wall(room.id(), side, frame.z1() - 1, frame.x0(), frame.x1() - 1, frame.z0());
            case SOUTH -> new BayPlan.Wall(room.id(), side, frame.z0(), frame.x0(), frame.x1() - 1, frame.z1() - 1);
        };
    }

    private record OptionalPlacement(FloorPlan floor, List<RoomRequest> requests, String host, RoomDimensions size,
            int sizeWeight) {}

    private static List<OptionalPlacement> optionalPlacements(FloorPlan floor, BuildingBlueprint blueprint,
            LayoutConfig layout, LayoutConfig.CompositionChoice choice, boolean firstOnly) {
        var result = new ArrayList<OptionalPlacement>();
        if (floor.rooms().stream().noneMatch(room -> choice.hosts().contains(room.configRoomId()))) return result;
        var role = blueprint.optionalRooms().stream().filter(rule -> rule.configRoomId().equals(choice.room())).findFirst().orElseThrow();
        var mirrored = choice.mirror() == null ? null : blueprint.optionalRooms().stream()
                .filter(rule -> rule.configRoomId().equals(choice.mirror())).findFirst().orElseThrow();
        var sizes = RoomProgramPolicy.optionalCompositionDimensions(blueprint, role, layout);
        var mirrorSizes = mirrored == null ? Set.<RoomDimensions>of() : RoomProgramPolicy.optionalCompositionDimensions(blueprint,
                mirrored, layout).stream().map(com.buildgen.config.RoomDimensionsConfig.Choice::target)
                        .collect(java.util.stream.Collectors.toSet());
        for (String hostId : new LinkedHashSet<>(choice.hosts())) {
            RoomPlan host = floor.rooms().stream().filter(room -> room.configRoomId().equals(hostId)).findFirst().orElse(null);
            if (host == null) continue;
            RectInt hostRect = host.bounds().orElseThrow();
            for (var size : sizes) {
                if (mirrored != null && !mirrorSizes.contains(size.target())) continue;
                RoomRequest request = RoomProgramPolicy.composedOptional(role, size.target());
                var sides = mirrored == null ? choice.sides() : choice.sides().stream()
                        .filter(side -> side == Side.WEST || side == Side.EAST).limit(1).toList();
                if (sides.isEmpty()) continue;
                var join = new LayoutConfig.Composition(choice.room(), hostId, sides, choice.offsetMin(), choice.offsetMax());
                boolean done = visitCompositionCandidates(floor, join, request, List.of(size), choice.inside(), first -> {
                    RoomPlan added = first.floor().rooms().getLast();
                    RectInt a = added.bounds().orElseThrow();
                    if (mirrored == null) {
                        result.add(new OptionalPlacement(first.floor(), List.of(request), hostId, size.target(), size.weight()));
                    } else if (a.x1() <= hostRect.x0() || a.x0() >= hostRect.x1()) {
                        int axis = hostRect.x0() + hostRect.x1();
                        var other = new RectInt(axis - a.x1(), axis - a.x0(), a.z0(), a.z1());
                        RoomRequest counterpart = RoomProgramPolicy.composedOptional(mirrored, size.target());
                        FloorPlan pair = commitComposition(first.floor(), host, counterpart, other);
                        if (pair != null) result.add(new OptionalPlacement(pair, List.of(request, counterpart),
                                hostId, size.target(), size.weight()));
                    }
                    return firstOnly && !result.isEmpty();
                });
                if (done) return result;
            }
        }
        return result;
    }

    private static boolean canComplete(FloorPlan floor, List<LayoutConfig.Composition> joins, int index,
            Map<String, RoomRequest> specs, Map<String, List<com.buildgen.config.RoomDimensionsConfig.Choice>> dimensions,
            String entry) {
        if (index == joins.size()) return true;
        var join = joins.get(index);
        return visitCompositionCandidates(floor, join, specs.get(join.room()), dimensions.get(join.room()),
                next -> (!join.room().equals(entry) || centeredEntry(next, join.host()))
                        && canComplete(next.floor(), joins, index + 1, specs, dimensions, entry));
    }

    private static boolean visitCompositionCandidates(FloorPlan floor, LayoutConfig.Composition join,
            RoomRequest spec, List<com.buildgen.config.RoomDimensionsConfig.Choice> sizes,
            java.util.function.Predicate<Arrangement> visitor) {
        return visitCompositionCandidates(floor, join, spec, sizes, 0, visitor);
    }

    private static boolean visitCompositionCandidates(FloorPlan floor, LayoutConfig.Composition join,
            RoomRequest spec, List<com.buildgen.config.RoomDimensionsConfig.Choice> sizes, int margin,
            java.util.function.Predicate<Arrangement> visitor) {
        var host = floor.rooms().stream().filter(room -> room.configRoomId().equals(join.host())).findFirst().orElseThrow();
        RectInt rect = host.bounds().orElseThrow();
        RectInt site = floor.allowedFootprint().bounds().orElseThrow();
        for (var choice : sizes) for (Side side : new LinkedHashSet<>(join.sides())) {
            var request = withTarget(spec, choice.target());
            int w = request.targetWidth(), d = request.targetHeight();
            boolean lateral = side == Side.WEST || side == Side.EAST;
            int length = lateral ? d : w;
            int start = lateral ? rect.z0() : rect.x0(), stop = lateral ? rect.z1() : rect.x1();
            long low = Math.max((long) start + join.offsetMin(), Math.max(start - (long) length + 2,
                    lateral ? site.z0() : site.x0()));
            long high = Math.min((long) start + join.offsetMax(), Math.min(stop - 2L,
                    (lateral ? site.z1() : site.x1()) - (long) length));
            if (margin > 0) {
                low = Math.max(low, start + (long) margin);
                high = Math.min(high, stop - (long) margin - length);
            }
            for (long along = low; along <= high; along++) {
                long x = lateral ? (side == Side.WEST ? (long) rect.x0() - w - 1 : (long) rect.x1() + 1) : along;
                long z = lateral ? along : (side == Side.NORTH ? (long) rect.z0() - d - 1 : (long) rect.z1() + 1);
                if (x < site.x0() || x + w > site.x1() || z < site.z0() || z + d > site.z1()) continue;
                RectInt candidate = new RectInt((int) x, (int) (x + w), (int) z, (int) (z + d));
                FloorPlan next = commitComposition(floor, host, request, candidate);
                if (next != null && visitor.test(new Arrangement(next, request))) return true;
            }
        }
        return false;
    }

    private static FloorPlan commitComposition(FloorPlan floor, RoomPlan host, RoomRequest request, RectInt candidate) {
        RectInt site = floor.allowedFootprint().bounds().orElseThrow();
        if (candidate.x0() < site.x0() || candidate.x1() > site.x1()
                || candidate.z0() < site.z0() || candidate.z1() > site.z1()) return null;
        if ((request.type() == RoomType.ENTRY_HALL || floor.rooms().stream().anyMatch(r -> r.spec().type() == RoomType.ENTRY_HALL))
                && !CellSet.of(candidate.expand(1)).difference(floor.allowedFootprint()).isEmpty()) return null;
        // Adjacent clear cells have no common supporting wall, and any actual overlap is forbidden.
        if (floor.rooms().stream().map(room -> room.bounds().orElseThrow())
                        .anyMatch(old -> overlaps(old, candidate)
                                || overlaps(new RectInt(old.x0() - 1, old.x1() + 1, old.z0(), old.z1()), candidate)
                                || overlaps(new RectInt(old.x0(), old.x1(), old.z0() - 1, old.z1() + 1), candidate))) return null;
                if (floor.rooms().stream().anyMatch(room -> !room.id().equals(host.id())
                        && !independentWallFrames(room.projectionCube(), candidate.expand(1), host.projectionCube()))) return null;
                CellSet cells = CellSet.of(candidate);
                if (!cells.dilate4().intersection(floor.protectedCells()).isEmpty()) return null;
                RoomPlan child = roomForCandidate(floor, request, cells, false);
                var commit = RoomCommitter.tryCommit(floor, child, null, limits(request, 0, 2));
                return commit.accepted() && doorWalls(commit.plan(), host, child).size() >= 2 ? commit.plan() : null;
    }

    private static boolean overlaps(RectInt a, RectInt b) {
        return a.x0() < b.x1() && b.x0() < a.x1() && a.z0() < b.z1() && b.z0() < a.z1();
    }

    private static boolean independentWallFrames(RectInt a, RectInt b, RectInt host) {
        if (!overlaps(a, b)) return true;
        int x0 = Math.max(a.x0(), b.x0()), x1 = Math.min(a.x1(), b.x1());
        int z0 = Math.max(a.z0(), b.z0()), z1 = Math.min(a.z1(), b.z1());
        return x1 == x0 + 1 && z1 == z0 + 1 && host.contains(x0, z0)
                && (x0 == host.x0() || x0 == host.x1() - 1 || z0 == host.z0() || z0 == host.z1() - 1);
    }

    private static RoomRequest withTarget(RoomRequest room, RoomDimensions size) {
        return new RoomRequest(room.type(), room.spec(), size.width(), size.height(), room.required(),
                room.configRoomId(), room.copyIndex());
    }

    private static <T> T weighted(List<Weighted<T>> options, long seed, String stream) {
        long total = options.stream().mapToLong(Weighted::weight).sum();
        if (total == 0) throw new IllegalStateException("validated composition has no suffix at " + stream);
        long index = Math.floorMod(SeedResolver.derive(seed, stream), total);
        for (Weighted<T> candidate : options) {
            index -= candidate.weight();
            if (index < 0) return candidate.value();
        }
        throw new IllegalStateException("uncovered composition roll");
    }

    private static FloorPlan placeDeclaredAttachments(FloorPlan floor, RoomProgram program,
            LayoutConfig layout, CellSet stairGuard) {
        for (var attachment : layout.attached()) {
            var requests = program.required().stream()
                    .filter(request -> request.configRoomId().equals(attachment.room())).toList();
            var hosts = floor.rooms().stream()
                    .filter(room -> room.configRoomId().equals(attachment.host())).toList();
            String label = "layout.attached " + attachment.room() + " to " + attachment.host();
            if (requests.size() != 1 || hosts.size() != 1 || floor.rooms().stream()
                    .anyMatch(room -> room.configRoomId().equals(attachment.room()))) {
                throw new PlanValidationException("ground_floor", label + " needs one unplaced room and one committed host");
            }
            RoomRequest request = requests.getFirst();
            RectInt host = hosts.getFirst().bounds().orElseThrow();
            int width = request.targetWidth();
            int depth = request.targetHeight();
            long x = switch (attachment.side()) {
                case WEST -> (long) host.x0() - width - 1;
                case EAST -> (long) host.x1() + 1;
                default -> (long) host.x0() + attachment.offset();
            };
            long z = switch (attachment.side()) {
                case NORTH -> (long) host.z0() - depth - 1;
                case SOUTH -> (long) host.z1() + 1;
                default -> (long) host.z0() + attachment.offset();
            };
            RectInt site = floor.allowedFootprint().bounds().orElseThrow();
            if (x < site.x0() || x + width > site.x1() || z < site.z0() || z + depth > site.z1()) {
                throw new PlanValidationException("ground_floor", label + " lies outside the site at (" + x + ", " + z + ")");
            }
            boolean lateral = attachment.side() == Side.WEST || attachment.side() == Side.EAST;
            long overlap = lateral ? Math.min(z + depth, host.z1()) - Math.max(z, host.z0())
                    : Math.min(x + width, host.x1()) - Math.max(x, host.x0());
            CellSet cells = CellSet.of(new RectInt((int) x, (int) x + width, (int) z, (int) z + depth));
            if (overlap < 1 || !cells.dilate4().intersection(stairGuard).isEmpty()) {
                throw new PlanValidationException("ground_floor", label + " misses its host wall or overlaps stairs");
            }
            RoomPlan room = roomForCandidate(floor, request, cells, false);
            CommitResult result = RoomCommitter.tryCommit(floor, room, null, limits(request, 0, 1));
            if (!result.accepted()) {
                throw new PlanValidationException("ground_floor", label + " at (" + x + ", " + z + "): "
                        + result.failure() + ": " + result.detail());
            }
            floor = result.plan();
        }
        return floor;
    }

    /**
     * Optional layout passes keep the historical chance when the building does
     * not name them; a pass listed at 0 disables the stage for that attempt.
     */
    private static boolean passAllows(
            LayoutConfig layout, long attemptSeed, String name, int fallbackChance) {
        int chance = layout.passChance(name, fallbackChance);
        if (chance >= 100) {
            return true;
        }
        if (chance <= 0) {
            return false;
        }
        long seed = SeedResolver.derive(attemptSeed, "ground.pass." + name);
        return Math.floorMod(seed, 100L) < chance;
    }

    /**
     * Config order is used only when the roomOrder chance hits; rooms not listed
     * keep their deterministic relative order, and optional rooms stay after the
     * required list in the seeded order.
     */
    private static List<RoomRequest> orderMainRooms(
            List<RoomRequest> rooms, long attemptSeed, LayoutConfig.RoomOrder order) {
        if (order.sequence().isEmpty() || order.chance() <= 0) {
            return rooms;
        }
        long seed = SeedResolver.derive(attemptSeed, "ground.roomorder");
        if (Math.floorMod(seed, 100L) >= order.chance()) {
            return rooms;
        }
        List<RoomRequest> sorted = new ArrayList<>(rooms);
        sorted.sort(Comparator.comparingInt(request -> {
            int index = order.sequence().indexOf(request.configRoomId());
            return index < 0 ? Integer.MAX_VALUE : index;
        }));
        return sorted;
    }

    private static FloorPlan placeMainRooms(
            FloorPlan floor, RoomProgram program, long attemptSeed, CellSet stairGuard,
            SkewRule skew, LayoutConfig layout, Integer axis) {
        boolean organic = layout.mode() == LayoutConfig.Mode.ORGANIC;
        List<RoomRequest> requiredMain = new ArrayList<>();
        RoomRequest living = firstRequired(program, RoomType.LIVING);
        for (RoomRequest request : program.required()) {
            if (request.type() != RoomType.BATHROOM
                    && (organic ? request.type() != RoomType.LIVING : request != living)) {
                requiredMain.add(request);
            }
        }

        StableRandom pick = new StableRandom(SeedResolver.derive(attemptSeed, "ground.mainrooms"));
        List<RoomRequest> optional = new ArrayList<>(program.optional());
        pick.shuffle(optional);
        int mainTotal = 3 + pick.nextInt(3);
        int extraCount = Math.max(0, Math.min(mainTotal - requiredMain.size(), optional.size()));

        List<RoomRequest> chosen = new ArrayList<>(requiredMain);
        if (axis == null) {
            chosen.addAll(optional.subList(0, extraCount));
        } else {
            chooseAxialOptional(chosen, optional, extraCount);
        }
        chosen = orderMainRooms(chosen, attemptSeed, layout.roomOrder());
        if (!organic) {
            chosen.addAll(requiredOfType(program, RoomType.BATHROOM));
        }
        if (!layout.attached().isEmpty()) {
            Set<String> declared = layout.attached().stream().map(LayoutConfig.Attachment::room)
                    .collect(java.util.stream.Collectors.toSet());
            chosen.removeIf(room -> declared.contains(room.configRoomId()));
        }
        for (int index = 0; index < chosen.size(); index++) {
            RoomRequest request = chosen.get(index);
            RoomRequest partner = axis == null ? null : takePartner(chosen, index, request);
            if (partner != null && partner.copyIndex() < request.copyIndex()) {
                RoomRequest first = partner;
                partner = request;
                request = first;
            }
            boolean bathroom = !organic && request.type() == RoomType.BATHROOM;
            Set<String> hosts = bathroom ? publicHosts(floor) : Set.of("living");
            int minWalls = bathroom ? 1 : 2;
            Optional<FloorPlan> placed = tryPlace(
                    floor, request, limits(request, organic ? 25 : 0, minWalls),
                    hosts, organic, PRIVATE_TYPES.contains(request.type()),
                    stairGuard, skew, attemptSeed, "ground.room." + request.type(), layout, axis, partner);
            if (placed.isEmpty() && !bathroom && !layout.insetSideRooms().contains(request.configRoomId())) {
                placed = tryPlace(
                        floor, request, limits(request, organic ? 25 : 0, minWalls),
                        null, organic, PRIVATE_TYPES.contains(request.type()),
                        stairGuard, skew, attemptSeed, "ground.room2." + request.type(), layout, axis, partner);
            }
            if (placed.isPresent()) {
                floor = placed.get();
            } else if (request.required() || partner != null && partner.required()) {
                throw new AttemptFailed("required " + request.type() + " could not be placed"
                        + (organic ? "" : ": " + request.configRoomId() + " copy " + request.copyIndex()
                                + (partner == null ? "" : " and copy " + partner.copyIndex())));
            }
        }
        return floor;
    }

    private static RoomRequest takePartner(List<RoomRequest> chosen, int index, RoomRequest request) {
        for (int next = index + 1; next < chosen.size(); next++) {
            RoomRequest other = chosen.get(next);
            if (other.configRoomId().equals(request.configRoomId())
                    && other.copyIndex() == (request.copyIndex() ^ 1)) {
                return chosen.remove(next);
            }
        }
        return null;
    }

    private static void chooseAxialOptional(List<RoomRequest> chosen, List<RoomRequest> optional, int slots) {
        for (int index = 0; index < optional.size() && slots > 0; index++) {
            RoomRequest request = optional.get(index);
            RoomRequest partner = takePartner(optional, index, request);
            if (partner != null) {
                if (slots < 2) continue;
                chosen.add(partner);
                slots--;
            }
            chosen.add(request);
            slots--;
        }
    }

    private static FloorPlan placeBathroom(
            FloorPlan floor, RoomProgram program, long attemptSeed, CellSet stairGuard,
            SkewRule skew, LayoutConfig layout) {
        List<RoomRequest> requests = requiredOfType(program, RoomType.BATHROOM);
        if (requests.isEmpty()) {
            return floor;
        }
        RoomRequest request = requests.get(0);
        Optional<FloorPlan> placed = tryPlace(
                floor, request, limits(request, 0, 1),
                publicHosts(floor), false, true,
                stairGuard, skew, attemptSeed, "ground.bathroom", layout, null, null);
        if (placed.isEmpty()) {
            throw new AttemptFailed("required BATHROOM could not be placed");
        }
        return placed.get();
    }

    private static Set<String> publicHosts(FloorPlan floor) {
        Set<String> hosts = new LinkedHashSet<>();
        for (RoomPlan room : floor.rooms()) {
            if (PUBLIC_TYPES.contains(room.spec().type())) {
                hosts.add(room.id());
            }
        }
        return hosts;
    }

    /**
     * The reference corridor is merged into the living room; it is not a room of
     * its own. The extension is attempted on a non-entry side and only when the
     * merged living room stays connected and keeps the wall band.
     */
    private static CorridorExtension extendLivingWithCorridor(
            FloorPlan floor, long attemptSeed, CellSet stairGuard,
            SkewRule skew, LayoutConfig layout) {
        StableRandom random = new StableRandom(SeedResolver.derive(attemptSeed, "ground.corridor"));
        int corridorChance = layout.passChance("corridor", CORRIDOR_CHANCE_PERCENT);
        if (corridorChance == 0 || random.nextInt(100) >= corridorChance) {
            return new CorridorExtension(floor, CellSet.builder().build());
        }
        Optional<RoomPlan> livingOptional = floor.roomById("living");
        if (livingOptional.isEmpty()) {
            return new CorridorExtension(floor, CellSet.builder().build());
        }
        RoomPlan living = livingOptional.get();
        RectInt bounds = living.cells().bounds().orElseThrow();
        int length = 4 + random.nextInt(3);
        for (Side side : List.of(Side.EAST, Side.WEST, Side.SOUTH)) {
            if (skew != null && side == skew.side()) {
                continue;
            }
            for (int span = length; span >= 3; span--) {
                RectInt corridor = switch (side) {
                    case EAST -> new RectInt(bounds.x1(), bounds.x1() + 2,
                            bounds.z0() + 1, bounds.z0() + 1 + span);
                    case WEST -> new RectInt(bounds.x0() - 2, bounds.x0(),
                            bounds.z0() + 1, bounds.z0() + 1 + span);
                    case SOUTH -> new RectInt(bounds.x0() + 1, bounds.x0() + 1 + span,
                            bounds.z1(), bounds.z1() + 2);
                    default -> null;
                };
                if (corridor == null) {
                    continue;
                }
                CellSet corridorCells = CellSet.of(corridor);
                if (!corridorCells.difference(floor.allowedFootprint()).isEmpty()) {
                    continue;
                }
                if (!corridorCells.intersection(floor.floorCells()).isEmpty()
                        || !corridorCells.intersection(floor.protectedCells()).isEmpty()) {
                    continue;
                }
                CellSet livingCells = living.cells().union(corridorCells);
                if (!livingCells.isConnected()
                        || livingCells.size() != living.cells().size() + corridorCells.size()) {
                    continue;
                }
                CellSet corridorEnvelope = corridorCells.dilate4();
                if (!corridorEnvelope.difference(floor.allowedFootprint()).isEmpty()
                        || !corridorEnvelope.intersection(floor.protectedCells()).isEmpty()) {
                    continue;
                }
                if (!stairGuard.isEmpty() && !corridorEnvelope.intersection(stairGuard).isEmpty()) {
                    continue;
                }
                if (!touchesNoOtherRoom(floor, living.id(), corridorCells,
                        corridorEnvelope, stairGuard)) {
                    continue;
                }
                FloorPlan extended = replace(floor, living.withCells(livingCells));
                if (!layoutLegal(extended)) {
                    continue;
                }
                return new CorridorExtension(extended, corridorCells);
            }
        }
        return new CorridorExtension(floor, CellSet.builder().build());
    }

    /** The committed corridor extension; empty when this attempt grew no corridor. */
    private record CorridorExtension(FloorPlan plan, CellSet cells) {
    }

    // ------------------------------------------------------- room placement

    private static Optional<FloorPlan> tryPlace(
            FloorPlan floor,
            RoomRequest request,
            RoomCommitter.Limits limits,
            Set<String> hostIds,
            boolean allowBite,
            boolean requirePublicWall,
            CellSet stairGuard,
            SkewRule skew,
            long attemptSeed,
            String stage,
            LayoutConfig layout,
            Integer axis,
            RoomRequest partner) {
        boolean organic = layout.mode() == LayoutConfig.Mode.ORGANIC;
        StableRandom random = new StableRandom(SeedResolver.derive(attemptSeed, stage));
        List<Candidate> candidates = new ArrayList<>();
        int width = request.targetWidth();
        int depth = request.targetHeight();
        List<Candidate> attached = attachedCandidates(floor, request.type(), width, depth,
                hostIds, stairGuard, random);
        if (request.spec().publicSpace()) {
            candidates.addAll(openPublicCandidates(floor, attached, stairGuard));
        }
        candidates.addAll(attached);
        if (organic) {
            for (Candidate candidate : attached) {
                candidates.addAll(pressCandidates(floor, candidate, stairGuard, random));
            }
        }
        if (allowBite) {
            candidates.addAll(biteCandidates(floor, request.type(), width, depth, stairGuard, random));
        }
        candidates.removeIf(candidate -> skewViolates(skew, candidate.rect()));
        boolean inset = layout.insetSideRooms().contains(request.configRoomId());
        if (inset) candidates.removeIf(candidate -> !insetSideOfLiving(floor, candidate.rect()));
        if (axis != null) {
            candidates.removeIf(candidate -> partner == null
                    ? Math.abs((long) candidate.rect().x0() + candidate.rect().x1() - axis) > 1
                    : 2L * candidate.rect().x1() > axis);
        }
        candidates.sort(Comparator
                .comparingInt(Candidate::score)
                .reversed()
                .thenComparingInt(candidate -> candidate.rect().x0())
                .thenComparingInt(candidate -> candidate.rect().z0())
                .thenComparingInt(candidate -> candidate.rect().width())
                .thenComparingInt(candidate -> candidate.rect().height())
                .thenComparing(Candidate::hostId));
        if (candidates.isEmpty()) return Optional.empty();
        RoomAlignment alignment = axis == null ? new RoomAlignment(floor, layout.cornerAlignment()) : null;
        int heads = layout.candidateScan().headChoices();
        int head = candidates.size() < 2 ? 0 : random.nextInt(Math.min(heads, candidates.size()));
        Set<RectInt> seen = new LinkedHashSet<>();
        int limit = Math.min(candidates.size(), CANDIDATE_BUDGET);
        for (int index = 0; index < limit; index++) {
            Candidate candidate = candidates.get((head + index) % candidates.size());
            RectInt rect = alignment == null ? candidate.rect() : alignment.snap(candidate.rect(), request.spec());
            if (inset && !insetSideOfLiving(floor, rect)) continue;
            CellSet cells = candidate.cells();
            if (!rect.equals(candidate.rect())) {
                CellSet adjusted = CellSet.of(rect);
                CellSet envelope = adjusted.dilate4();
                // Keep the intended host contact: snapping cannot turn a shared open
                // edge into a partition, or create a new bite into another room.
                if (skewViolates(skew, rect) || !envelope.intersection(stairGuard).isEmpty()
                        || !envelope.intersection(floor.protectedCells()).isEmpty()
                        || !envelope.difference(floor.allowedFootprint()).isEmpty()
                        || !organic && !keepsAttachment(floor, candidate, rect)
                        || !adjusted.difference(cells).intersection(floor.floorCells()).isEmpty()
                        || request.spec().publicSpace() && !cells.ring4().intersection(floor.floorCells()).isEmpty()
                                && adjusted.ring4().intersection(floor.floorCells()).isEmpty()) {
                    rect = candidate.rect();
                } else {
                    cells = adjusted;
                }
            }
            if (!seen.add(rect)) continue;
            RoomPlan room = roomForCandidate(floor, request, cells, organic);
            CommitResult result = RoomCommitter.tryCommit(floor, room, null, limits);
            if (!result.accepted()) {
                continue;
            }
            FloorPlan placed = result.plan();
            if (partner != null) {
                RectInt mirrored = new RectInt(axis - rect.x1(), axis - rect.x0(), rect.z0(), rect.z1());
                CellSet mirrorCells = CellSet.of(mirrored);
                CellSet envelope = mirrorCells.dilate4();
                if (mirrored.width() < partner.spec().minWidth()
                        || mirrored.height() < partner.spec().minHeight()
                        || !envelope.difference(floor.allowedFootprint()).isEmpty()
                        || !envelope.intersection(floor.protectedCells()).isEmpty()
                        || !envelope.intersection(stairGuard).isEmpty()) {
                    continue;
                }
                RoomPlan mirror = roomForCandidate(placed, partner, mirrorCells, false);
                CommitResult other = RoomCommitter.tryCommit(placed, mirror, null,
                        limits(partner, 0, limits.minSharedWalls()));
                if (!other.accepted() || !hasRequiredAccess(other.plan(), mirror.id(), requirePublicWall)) {
                    continue;
                }
                placed = other.plan();
            }
            if (!hasRequiredAccess(placed, room.id(), requirePublicWall) || !livingFrontWallIsUsable(placed)) {
                continue;
            }
            return Optional.of(placed);
        }
        return Optional.empty();
    }

    private static boolean keepsAttachment(FloorPlan floor, Candidate candidate, RectInt snapped) {
        RectInt host = floor.roomById(candidate.hostId()).orElseThrow().bounds().orElseThrow();
        RectInt original = candidate.rect();
        if (original.z1() <= host.z0()) {
            return snapped.z1() == original.z1() && snapped.x0() < host.x1() && host.x0() < snapped.x1();
        }
        if (original.z0() >= host.z1()) {
            return snapped.z0() == original.z0() && snapped.x0() < host.x1() && host.x0() < snapped.x1();
        }
        if (original.x1() <= host.x0()) {
            return snapped.x1() == original.x1() && snapped.z0() < host.z1() && host.z0() < snapped.z1();
        }
        return snapped.x0() == original.x0() && snapped.z0() < host.z1() && host.z0() < snapped.z1();
    }

    private static RoomPlan roomForCandidate(FloorPlan floor, RoomRequest request, CellSet cells, boolean organic) {
        String base = roomId(floor, request.type());
        String id = base;
        if (!organic) {
            for (int suffix = 2; floor.roomById(id).isPresent(); suffix++) {
                id = base + "_" + suffix;
            }
        }
        return new RoomPlan(id, request.spec(), request.required(), cells, empty(), Set.of(),
                request.configRoomId(), request.copyIndex());
    }

    private static boolean hasRequiredAccess(FloorPlan floor, String roomId, boolean requirePublicWall) {
        RoomPlan placed = floor.roomById(roomId).orElseThrow();
        if (placed.id().equals("living")) {
            return true;
        }
        if (placed.spec().publicSpace()) {
            return hasOpenPublicArea(floor, placed) && !hasWallToPublicArea(floor, placed);
        }
        return !requirePublicWall && !PUBLIC_TYPES.contains(placed.spec().type())
                || hasDoorWallToPublicArea(floor, placed);
    }

    /**
     * Attachment candidates: for every boundary edge of a host room, a room of
     * the requested size sits one wall cell outside it, aligned to either end of
     * that edge or to its middle. This is the integer form of the reference
     * corner snapping and slide, with a mandatory one-cell wall gap.
     */
    private static List<Candidate> attachedCandidates(
            FloorPlan floor,
            RoomType type,
            int width,
            int height,
            Set<String> hostIds,
            CellSet stairGuard,
            StableRandom random) {
        List<Candidate> result = new ArrayList<>();
        CellSet floorCells = floor.floorCells();
        List<RoomPlan> hosts = new ArrayList<>(floor.rooms());
        java.util.Collections.rotate(hosts, -random.nextInt(Math.max(1, hosts.size())));
        for (RoomPlan host : hosts) {
            if (hostIds != null && !hostIds.contains(host.id())) {
                continue;
            }
            for (RectInt rect : cornerRects(host, width, height)) {
                CellSet cells = CellSet.of(rect);
                if (!cells.difference(floor.allowedFootprint()).isEmpty()) {
                    continue;
                }
                CellSet envelope = cells.dilate4();
                if (!envelope.difference(floor.allowedFootprint()).isEmpty()) {
                    continue;
                }
                if (!cells.intersection(floor.protectedCells()).isEmpty()
                        || !envelope.intersection(floor.protectedCells()).isEmpty()) {
                    continue;
                }
                if (!stairGuard.isEmpty() && !envelope.intersection(stairGuard).isEmpty()) {
                    continue;
                }
                if (!cells.intersection(floorCells).isEmpty()) {
                    continue;
                }
                result.add(new Candidate(
                        cells, rect, host.id(),
                        score(floor, host, type, cells, envelope, rect) + random.nextInt(SCORE_JITTER)));
            }
        }
        return result;
    }

    /**
     * Bite candidates follow the reference overlap candidate: a room of the
     * requested size crosses one edge of the living room, keeps a margin at one
     * end so the living room never gets a one-cell sliver, and takes a strip of
     * living clear cells. The committer turns the rest of the band into wall.
     */
    private static List<Candidate> biteCandidates(
            FloorPlan floor,
            RoomType type,
            int width,
            int height,
            CellSet stairGuard,
            StableRandom random) {
        Optional<RoomPlan> livingOptional = floor.roomById("living");
        if (livingOptional.isEmpty()) {
            return List.of();
        }
        RoomPlan living = livingOptional.get();
        RectInt bounds = living.cells().bounds().orElseThrow();
        List<Candidate> result = new ArrayList<>();
        for (Side side : Side.values()) {
            boolean horizontal = side == Side.NORTH || side == Side.SOUTH;
            int along = horizontal ? width : height;
            int depth = horizontal ? height : width;
            int span = horizontal ? bounds.width() : bounds.height();
            if (span < along + 3) {
                continue;
            }
            int[] offsets = {0, span - along};
            for (int offset : offsets) {
                for (int inward = 1; inward <= 2; inward++) {
                    int outward = depth - inward;
                    if (outward < 1) {
                        continue;
                    }
                    RectInt rect = switch (side) {
                        case NORTH -> new RectInt(
                                bounds.x0() + offset, bounds.x0() + offset + width,
                                bounds.z0() - outward, bounds.z0() - outward + depth);
                        case SOUTH -> new RectInt(
                                bounds.x0() + offset, bounds.x0() + offset + width,
                                bounds.z1() - inward, bounds.z1() - inward + depth);
                        case WEST -> new RectInt(
                                bounds.x0() - outward, bounds.x0() - outward + width,
                                bounds.z0() + offset, bounds.z0() + offset + height);
                        case EAST -> new RectInt(
                                bounds.x1() - inward, bounds.x1() - inward + width,
                                bounds.z0() + offset, bounds.z0() + offset + height);
                        default -> null;
                    };
                    if (rect == null) {
                        continue;
                    }
                    CellSet cells = CellSet.of(rect);
                    if (!cells.difference(floor.allowedFootprint()).isEmpty()) {
                        continue;
                    }
                    CellSet envelope = cells.dilate4();
                    // The clear cells stay inside; the wall band may overhang the
                    // site while the planner is still searching.
                    if (!cells.intersection(floor.protectedCells()).isEmpty()
                            || !envelope.intersection(floor.protectedCells()).isEmpty()) {
                        continue;
                    }
                    if (!stairGuard.isEmpty() && !envelope.intersection(stairGuard).isEmpty()) {
                        continue;
                    }
                    // Only the living room may be bitten.
                    CellSet overlapped = cells.intersection(floor.floorCells());
                    if (!overlapped.difference(living.cells()).isEmpty()) {
                        continue;
                    }
                    // The inward strip must really be living cells.
                    CellSet inwardCells = switch (side) {
                        case NORTH -> CellSet.of(new RectInt(
                                rect.x0(), rect.x1(), bounds.z0(), bounds.z0() + inward));
                        case SOUTH -> CellSet.of(new RectInt(
                                rect.x0(), rect.x1(), bounds.z1() - inward, bounds.z1()));
                        case WEST -> CellSet.of(new RectInt(
                                bounds.x0(), bounds.x0() + inward, rect.z0(), rect.z1()));
                        case EAST -> CellSet.of(new RectInt(
                                bounds.x1() - inward, bounds.x1(), rect.z0(), rect.z1()));
                        default -> empty();
                    };
                    if (inwardCells.isEmpty()
                            || !inwardCells.difference(living.cells()).isEmpty()) {
                        continue;
                    }
                    int base = 55 + envelope.intersection(living.cells()).size() * 8;
                    result.add(new Candidate(
                            cells, rect, living.id(), base + random.nextInt(SCORE_JITTER)));
                }
            }
        }
        return result;
    }

    /**
     * Press candidates expand an attached candidate into a room behind its wall,
     * the integer form of the reference {@code pressInto}: one cell gives a
     * flush bite, two cells overlap the neighbour by one row.
     */
    private static List<Candidate> pressCandidates(
            FloorPlan floor,
            Candidate base,
            CellSet stairGuard,
            StableRandom random) {
        List<Candidate> result = new ArrayList<>();
        RectInt rect = base.rect();
        for (Side side : Side.values()) {
            for (int push = 1; push <= 2; push++) {
                RectInt expanded = expand(rect, side, push);
                CellSet cells = CellSet.of(expanded);
                if (!cells.difference(floor.allowedFootprint()).isEmpty()) {
                    continue;
                }
                CellSet envelope = cells.dilate4();
                if (!envelope.difference(floor.allowedFootprint()).isEmpty()) {
                    continue;
                }
                if (!cells.intersection(floor.protectedCells()).isEmpty()
                        || !envelope.intersection(floor.protectedCells()).isEmpty()) {
                    continue;
                }
                if (!stairGuard.isEmpty() && !envelope.intersection(stairGuard).isEmpty()) {
                    continue;
                }
                // Pressing may only take cells from an existing room; that is
                // exactly the reference bite, and the committer trims the band.
                result.add(new Candidate(
                        cells, expanded, base.hostId(),
                        base.score() + 18 + random.nextInt(SCORE_JITTER)));
            }
        }
        return result;
    }

    private static boolean insetSideOfLiving(FloorPlan floor, RectInt room) {
        RectInt host = floor.roomById("living").orElseThrow().bounds().orElseThrow();
        return (room.x1() == host.x0() - 1 || room.x0() == host.x1() + 1)
                && room.z0() >= host.z0() + 2 && room.z1() <= host.z1() - 2;
    }

    private static List<RectInt> cornerRects(RoomPlan host, int width, int height) {
        LinkedHashSet<RectInt> result = new LinkedHashSet<>();
        for (BoundaryEdge edge : host.cells().boundaryEdges()) {
            switch (edge.side()) {
                case NORTH -> {
                    int z1 = edge.z() - 1;
                    int z0 = z1 - height;
                    for (int offset : offsets(width)) {
                        int x0 = edge.x() - offset;
                        result.add(new RectInt(x0, x0 + width, z0, z1));
                    }
                }
                case SOUTH -> {
                    int z0 = edge.z() + 2;
                    int z1 = z0 + height;
                    for (int offset : offsets(width)) {
                        int x0 = edge.x() - offset;
                        result.add(new RectInt(x0, x0 + width, z0, z1));
                    }
                }
                case WEST -> {
                    int x1 = edge.x() - 1;
                    int x0 = x1 - width;
                    for (int offset : offsets(height)) {
                        int z0 = edge.z() - offset;
                        result.add(new RectInt(x0, x1, z0, z0 + height));
                    }
                }
                case EAST -> {
                    int x0 = edge.x() + 2;
                    int x1 = x0 + width;
                    for (int offset : offsets(height)) {
                        int z0 = edge.z() - offset;
                        result.add(new RectInt(x0, x1, z0, z0 + height));
                    }
                }
                default -> throw new IllegalStateException("unexpected side " + edge.side());
            }
        }
        return List.copyOf(result);
    }

    /** Shifts ordinary attached candidates into the shared wall gap so public clear cells touch. */
    private static List<Candidate> openPublicCandidates(
            FloorPlan floor, List<Candidate> attached, CellSet stairGuard) {
        List<Candidate> result = new ArrayList<>();
        for (Candidate candidate : attached) {
            RoomPlan host = floor.roomById(candidate.hostId()).orElse(null);
            if (host == null || !host.spec().publicSpace()) {
                continue;
            }
            RectInt rect = candidate.rect();
            RectInt bounds = host.cells().bounds().orElseThrow();
            RectInt shifted;
            if (rect.z1() <= bounds.z0()) {
                shifted = new RectInt(rect.x0(), rect.x1(), rect.z0() + 1, rect.z1() + 1);
            } else if (rect.z0() >= bounds.z1()) {
                shifted = new RectInt(rect.x0(), rect.x1(), rect.z0() - 1, rect.z1() - 1);
            } else if (rect.x1() <= bounds.x0()) {
                shifted = new RectInt(rect.x0() + 1, rect.x1() + 1, rect.z0(), rect.z1());
            } else if (rect.x0() >= bounds.x1()) {
                shifted = new RectInt(rect.x0() - 1, rect.x1() - 1, rect.z0(), rect.z1());
            } else {
                continue;
            }
            CellSet cells = CellSet.of(shifted);
            CellSet envelope = cells.dilate4();
            if (!cells.difference(floor.allowedFootprint()).isEmpty()
                    || !envelope.difference(floor.allowedFootprint()).isEmpty()
                    || !cells.intersection(floor.protectedCells()).isEmpty()
                    || !envelope.intersection(floor.protectedCells()).isEmpty()
                    || !stairGuard.isEmpty() && !envelope.intersection(stairGuard).isEmpty()) {
                continue;
            }
            result.add(new Candidate(cells, shifted, candidate.hostId(), candidate.score() + 240));
        }
        return result;
    }

    private static boolean hasOpenPublicArea(FloorPlan floor, RoomPlan room) {
        for (RoomPlan other : floor.rooms()) {
            if (!other.id().equals(room.id()) && other.spec().publicSpace()
                    && room.openRoomIds().contains(other.id())
                    && other.openRoomIds().contains(room.id())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasWallToPublicArea(FloorPlan floor, RoomPlan room) {
        for (RoomPlan other : floor.rooms()) {
            if (other.id().equals(room.id()) || !other.spec().publicSpace()) {
                continue;
            }
            if (!doorWalls(floor, room, other).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static int[] offsets(int span) {
        if (span <= 1) {
            return new int[] {0};
        }
        LinkedHashSet<Integer> values = new LinkedHashSet<>();
        values.add(0);
        values.add((span - 1) / 2);
        values.add(span - 1);
        return values.stream().mapToInt(Integer::intValue).toArray();
    }

    static RectInt expand(RectInt rect, Side side, int amount) {
        return switch (side) {
            case NORTH -> new RectInt(rect.x0(), rect.x1(), rect.z0() - amount, rect.z1());
            case SOUTH -> new RectInt(rect.x0(), rect.x1(), rect.z0(), rect.z1() + amount);
            case WEST -> new RectInt(rect.x0() - amount, rect.x1(), rect.z0(), rect.z1());
            case EAST -> new RectInt(rect.x0(), rect.x1() + amount, rect.z0(), rect.z1());
        };
    }

    private static int score(
            FloorPlan floor,
            RoomPlan host,
            RoomType type,
            CellSet cells,
            CellSet envelope,
            RectInt rect) {
        int score = envelope.intersection(host.cells()).size() * 12;
        RectInt hostBounds = host.bounds().orElseThrow();
        if (rect.x0() == hostBounds.x0() || rect.x1() == hostBounds.x1()) {
            score += 12;
        }
        if (rect.z0() == hostBounds.z0() || rect.z1() == hostBounds.z1()) {
            score += 12;
        }
        if (PUBLIC_TYPES.contains(type)) {
            if (host.spec().type() == RoomType.LIVING) {
                score += 120;
            }
        } else if (PRIVATE_TYPES.contains(type)) {
            if (host.spec().type() == RoomType.LIVING) {
                score += 90;
            } else if (PUBLIC_TYPES.contains(host.spec().type())) {
                score += 50;
            } else {
                score += 20;
            }
        }
        score += Math.min(24, distanceToEntry(floor, rect));
        return score;
    }

    private static int distanceToEntry(FloorPlan floor, RectInt rect) {
        for (RoomPlan room : floor.rooms()) {
            if (room.spec().type() == RoomType.LIVING) {
                RectInt entry = room.bounds().orElseThrow();
                int entryX = entry.x0() + entry.width() / 2;
                int entryZ = entry.z0() + entry.height() / 2;
                int rectX = rect.x0() + rect.width() / 2;
                int rectZ = rect.z0() + rect.height() / 2;
                return Math.abs(entryX - rectX) + Math.abs(entryZ - rectZ);
            }
        }
        return 0;
    }

    // ------------------------------------------------------- stair room

    /**
     * Selected stair templates for this attempt. A forced kind only keeps that
     * variant; otherwise the historical STRAIGHT-then-SPIRAL order is kept so
     * the same seed reproduces the old layout.
     */
    private static List<SpecialRoomPlan> stairPlansFor(
            StairKind forcedKindOrNull, List<SpecialRoomPlan> specialRooms) {
        List<StairKind> kinds = forcedKindOrNull == null
                ? List.of(StairKind.STRAIGHT, StairKind.SPIRAL)
                : List.of(forcedKindOrNull);
        List<SpecialRoomPlan> plans = new ArrayList<>();
        for (StairKind kind : kinds) {
            for (SpecialRoomPlan plan : specialRooms) {
                if (plan.isStair() && plan.stairKind() == kind) {
                    plans.add(plan);
                }
            }
        }
        return plans;
    }

    private static StairPlacement placeStairRoom(
            FloorPlan floor,
            RoomProgram program,
            CellSet site,
            long attemptSeed,
            List<SpecialRoomPlan> plans,
            SkewRule skew) {
        for (SpecialRoomPlan plan : plans) {
            Optional<StairPlacement> placement = SpecialRoomHandler.placeStair(
                    floor, program, site, attemptSeed, plan, skew == null ? null : skew.side());
            if (placement.isPresent()) {
                return placement.get();
            }
        }
        return null;
    }


    private static boolean outerSide(RectInt bounds, int x, int z, Side side) {
        return switch (side) {
            case WEST -> x == bounds.x0();
            case EAST -> x == bounds.x1() - 1;
            case NORTH -> z == bounds.z0();
            case SOUTH -> z == bounds.z1() - 1;
        };
    }

    private static Orientation orientationAlong(boolean horizontal, int run) {
        if (horizontal) {
            return Orientation.of(run > 0 ? Direction.EAST : Direction.WEST);
        }
        return Orientation.of(run > 0 ? Direction.SOUTH : Direction.NORTH);
    }

    static StairKind chooseStairKind(long rootSeed) {
        long seed = SeedResolver.derive(rootSeed, "ground.stair");
        return new StableRandom(seed).nextInt(2) == 0
                ? StairKind.STRAIGHT
                : StairKind.SPIRAL;
    }

    // ------------------------------------------------------- carve / align

    private static FloorPlan carveIrregular(
            FloorPlan floor, long attemptSeed) {
        StableRandom random = new StableRandom(SeedResolver.derive(attemptSeed, "ground.carve"));
        int passes = 1 + random.nextInt(2);
        for (int pass = 0; pass < passes; pass++) {
            FloorPlan carved = carveOnce(floor, random);
            if (carved == null) {
                break;
            }
            floor = carved;
        }
        return floor;
    }

    private static FloorPlan carveOnce(FloorPlan floor, StableRandom random) {
        List<RoomPlan> carvable = new ArrayList<>();
        for (RoomPlan room : floor.rooms()) {
            if (CARVE_TYPES.contains(room.spec().type())) {
                carvable.add(room);
            }
        }
        List<RoomPair> pairs = new ArrayList<>();
        for (int i = 0; i < carvable.size(); i++) {
            for (int j = i + 1; j < carvable.size(); j++) {
                pairs.add(new RoomPair(carvable.get(i), carvable.get(j)));
            }
        }
        // Living may be the victim of a carve even though it is never a host:
        // losing a side strip is the only way a single-root living room becomes
        // L/T shaped without adding an artificial void.
        floor.roomById("living").ifPresent(living -> {
            for (RoomPlan room : carvable) {
                if (!room.id().equals(living.id())) {
                    pairs.add(new RoomPair(room, living));
                }
            }
        });
        random.shuffle(pairs);
        for (RoomPair pair : pairs) {
            CellSet wall = wallCellsBetween(floor, pair.a(), pair.b());
            if (wall.isEmpty()) {
                continue;
            }
            List<RectInt> runs = wallRuns(wall);
            random.shuffle(runs);
            for (RectInt run : runs) {
                int runLength = Math.max(run.width(), run.height());
                int maxLength = Math.min(4, runLength - 2);
                if (maxLength < 2) {
                    continue;
                }
                int length = 2 + random.nextInt(maxLength - 1);
                int margin = runLength - length - 1;
                if (margin < 1) {
                    continue;
                }
                int start = 1 + random.nextInt(margin);
                boolean aFirst = random.nextInt(2) == 0;
                FloorPlan result = tryCarve(
                        floor, pair, run, start, length, aFirst);
                if (result == null) {
                    result = tryCarve(
                            floor, pair, run, start, length, !aFirst);
                }
                if (result != null) {
                    return result;
                }
            }
        }
        return null;
    }

    private static FloorPlan tryCarve(
            FloorPlan floor,
            RoomPair pair,
            RectInt run,
            int start,
            int length,
            boolean aIsHost) {
        RoomPlan host = aIsHost ? pair.a() : pair.b();
        RoomPlan victim = aIsHost ? pair.b() : pair.a();
        boolean horizontal = run.width() > 1;
        // Find the side from a wall cell toward the host.
        int sampleX = horizontal ? run.x0() + start : run.x0();
        int sampleZ = horizontal ? run.z0() : run.z0() + start;
        int dx = 0;
        int dz = 0;
        for (Side side : Side.values()) {
            if (host.cells().contains(sampleX + side.dx(), sampleZ + side.dz())) {
                dx = side.dx();
                dz = side.dz();
                break;
            }
        }
        if (dx == 0 && dz == 0) {
            return null;
        }
        CellSet.Builder hostGain = CellSet.builder();
        CellSet.Builder victimLoss = CellSet.builder();
        for (int i = 0; i < length; i++) {
            int wx = horizontal ? run.x0() + start + i : run.x0();
            int wz = horizontal ? run.z0() : run.z0() + start + i;
            if (!floor.wallCells().contains(wx, wz)) {
                return null;
            }
            if (!host.cells().contains(wx + dx, wz + dz)
                    || !victim.cells().contains(wx - dx, wz - dz)) {
                return null;
            }
            if (floor.protectedCells().contains(wx, wz)
                    || floor.protectedCells().contains(wx - dx, wz - dz)) {
                return null;
            }
            if (!wallTouchesOnly(floor, wx, wz, host, victim)) {
                return null;
            }
            hostGain.add(new RectInt(wx, wx + 1, wz, wz + 1));
            victimLoss.add(new RectInt(wx - dx, wx - dx + 1, wz - dz, wz - dz + 1));
        }
        CellSet gain = hostGain.build();
        CellSet loss = victimLoss.build();
        if (!loss.intersection(victim.reservedCells()).isEmpty()) {
            return null;
        }
        CellSet hostCells = host.cells().union(gain);
        CellSet victimCells = victim.cells().difference(loss);
        if (victimCells.isEmpty()
                || victimCells.size() < victim.spec().minWidth() * victim.spec().minHeight()
                || !victimCells.isConnected()
                || !thinCells(victimCells).isEmpty()) {
            return null;
        }
        RectInt victimBounds = victimCells.bounds().orElseThrow();
        if (victimBounds.width() < victim.spec().minWidth()
                || victimBounds.height() < victim.spec().minHeight()) {
            return null;
        }
        if (!hostCells.isConnected()
                || !thinCells(hostCells).isEmpty()) {
            return null;
        }
        if (!hostCells.dilate4().difference(floor.allowedFootprint()).isEmpty()
                || !victimCells.dilate4().difference(floor.allowedFootprint()).isEmpty()) {
            return null;
        }
        if (!hostCells.ring4().intersection(victimCells).isEmpty()
                || !victimCells.ring4().intersection(hostCells).isEmpty()) {
            return null;
        }
        for (RoomPlan other : floor.rooms()) {
            if (other.id().equals(host.id()) || other.id().equals(victim.id())) {
                continue;
            }
            if (!hostCells.ring4().intersection(other.cells()).isEmpty()
                    || !victimCells.ring4().intersection(other.cells()).isEmpty()) {
                return null;
            }
        }
        RoomPlan newHost = host.withCells(hostCells);
        RoomPlan newVictim = victim.withCells(victimCells);
        FloorPlan next = rebuild(floor, Map.of(host.id(), newHost, victim.id(), newVictim));
        return layoutLegal(next) ? next : null;
    }

    private static CellSet wallCellsBetween(FloorPlan floor, RoomPlan a, RoomPlan b) {
        CellSet walls = floor.wallCells();
        CellSet.Builder result = CellSet.builder();
        for (CellSet.Cell cell : a.cells()) {
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (!walls.contains(x, z)) {
                    continue;
                }
                if (b.cells().contains(x + side.dx(), z + side.dz())) {
                    result.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
        }
        return result.build();
    }

    private static List<RectInt> wallRuns(CellSet wall) {
        Set<CellSet.Cell> remaining = new LinkedHashSet<>();
        for (CellSet.Cell cell : wall) {
            remaining.add(cell);
        }
        List<RectInt> runs = new ArrayList<>();
        for (CellSet.Cell cell : wall) {
            if (!remaining.contains(cell)) {
                continue;
            }
            int x = cell.x();
            int z = cell.z();
            if (remaining.contains(new CellSet.Cell(x + 1, z))) {
                int x1 = x + 1;
                while (remaining.contains(new CellSet.Cell(x1, z))) {
                    x1++;
                }
                for (int i = x; i < x1; i++) {
                    remaining.remove(new CellSet.Cell(i, z));
                }
                runs.add(new RectInt(x, x1, z, z + 1));
            } else if (remaining.contains(new CellSet.Cell(x, z + 1))) {
                int z1 = z + 1;
                while (remaining.contains(new CellSet.Cell(x, z1))) {
                    z1++;
                }
                for (int i = z; i < z1; i++) {
                    remaining.remove(new CellSet.Cell(x, i));
                }
                runs.add(new RectInt(x, x + 1, z, z1));
            } else {
                remaining.remove(cell);
                runs.add(new RectInt(x, x + 1, z, z + 1));
            }
        }
        return runs;
    }

    /**
     * Adjust one face of a free-standing room only when this gains a door contact.
     */
    private static FloorPlan extendForDoor(FloorPlan floor, int maxPasses, int step) {
        for (int pass = 0; pass < maxPasses; pass++) {
            boolean changed = false;
            for (RoomPlan room : floor.rooms()) {
                if (!ALIGN_TYPES.contains(room.spec().type())
                        || !isRectangular(room.cells())) {
                    continue;
                }
                RectInt bounds = room.cells().bounds().orElseThrow();
                for (Side side : Side.values()) {
                    RectInt movedRect = expand(bounds, side, step);
                    CellSet movedCells = CellSet.of(movedRect);
                    if (!canShift(floor, room, movedCells)) {
                        continue;
                    }
                    FloorPlan next = replace(floor, room.withCells(movedCells));
                    if (!layoutLegal(next) || !gainsDoorWall(floor, next, room.id())) {
                        continue;
                    }
                    floor = next;
                    changed = true;
                    break;
                }
                if (changed) {
                    break;
                }
            }
            if (!changed) {
                break;
            }
        }
        return floor;
    }

    private static boolean canShift(FloorPlan floor, RoomPlan room, CellSet newCells) {
        if (!newCells.difference(floor.allowedFootprint()).isEmpty()) {
            return false;
        }
        if (!newCells.intersection(floor.protectedCells()).isEmpty()) {
            return false;
        }
        if (!newCells.dilate4().difference(floor.allowedFootprint()).isEmpty()) {
            return false;
        }
        for (RoomPlan other : floor.rooms()) {
            if (other.id().equals(room.id())) {
                continue;
            }
            if (!newCells.intersection(other.cells()).isEmpty()) {
                return false;
            }
            if (!newCells.ring4().intersection(other.cells()).isEmpty()) {
                return false;
            }
        }
        return newCells.isConnected();
    }

    private static boolean gainsDoorWall(FloorPlan before, FloorPlan after, String roomId) {
        RoomPlan room = after.roomById(roomId).orElseThrow();
        for (RoomPlan other : after.rooms()) {
            if (other.id().equals(roomId)) {
                continue;
            }
            if (!doorWalls(after, room, other).isEmpty()) {
                RoomPlan old = before.roomById(roomId).orElseThrow();
                RoomPlan oldOther = before.roomById(other.id()).orElseThrow();
                if (doorWalls(before, old, oldOther).isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------- door geometry

    /**
     * Verifies that every room is reachable through door-capable walls and that
     * the stair entry wall is interior. This mirrors the door stage's hard
     * constraints so a layout that cannot be wired is not returned.
     */
    private static void validateDoorGraph(FloorPlan floor, Optional<StairReservation> stair) {
        validateDoorGraph(floor, stair, true);
    }

    private static void validateDoorGraph(FloorPlan floor, Optional<StairReservation> stair, boolean livingFront) {
        if (floor.rooms().isEmpty()) {
            throw new AttemptFailed("no rooms");
        }
        Map<String, Set<String>> adjacency = new LinkedHashMap<>();
        for (RoomPlan room : floor.rooms()) {
            adjacency.put(room.id(), new LinkedHashSet<>());
        }
        for (int i = 0; i < floor.rooms().size(); i++) {
            RoomPlan a = floor.rooms().get(i);
            for (int j = i + 1; j < floor.rooms().size(); j++) {
                RoomPlan b = floor.rooms().get(j);
                if (!doorWalls(floor, a, b).isEmpty()
                        || a.openRoomIds().contains(b.id())
                        || b.openRoomIds().contains(a.id())) {
                    adjacency.get(a.id()).add(b.id());
                    adjacency.get(b.id()).add(a.id());
                }
            }
        }
        RoomPlan livingFloorRoom = floor.roomById("living").orElseThrow(
                () -> new AttemptFailed("no living room"));
        String root = livingFloorRoom.id();
        Set<String> reached = new LinkedHashSet<>();
        List<String> queue = new ArrayList<>();
        queue.add(root);
        reached.add(root);
        while (!queue.isEmpty()) {
            String current = queue.remove(0);
            for (String next : adjacency.get(current)) {
                if (reached.add(next)) {
                    queue.add(next);
                }
            }
        }
        if (reached.size() != floor.rooms().size()) {
            List<String> missing = new ArrayList<>(adjacency.keySet());
            missing.removeAll(reached);
            throw new AttemptFailed("rooms without a door path: " + missing);
        }
        Set<String> publicArea = publicArea(floor);
        for (RoomPlan room : floor.rooms()) {
            if (PUBLIC_TYPES.contains(room.spec().type())
                    && !publicArea.contains(room.id())) {
                throw new AttemptFailed("public room '" + room.id()
                        + "' is not connected to the living room through public rooms");
            }
        }
        if (livingFront && !livingFrontWallIsUsable(floor)) {
            throw new AttemptFailed("the entrance front wall is shorter than three cells");
        }
        if (stair.isPresent()) {
            StairReservation reservation = stair.get();
            RoomPlan livingRoom = floor.roomById("living").orElseThrow(
                    () -> new AttemptFailed("no living room"));
            // The annex is the room holding the reservation cells and open to the
            // host; no hardcoded room name is needed for either side.
            RoomPlan stairRoom = null;
            for (RoomPlan room : floor.rooms()) {
                if (room.id().equals(reservation.hostRoomId())) {
                    continue;
                }
                if (reservation.cells().difference(room.cells()).isEmpty()
                        && room.openRoomIds().contains(livingRoom.id())) {
                    stairRoom = room;
                    break;
                }
            }
            if (stairRoom == null) {
                throw new AttemptFailed("stair room is missing from the floor");
            }
            if (!stairRoom.openRoomIds().contains(livingRoom.id())
                    || !livingRoom.openRoomIds().contains(stairRoom.id())) {
                throw new AttemptFailed(
                        "stair room must share an open edge with the living room");
            }
        }
    }

    private static List<CellSet.Cell> doorWalls(FloorPlan floor, RoomPlan a, RoomPlan b) {
        List<CellSet.Cell> result = new ArrayList<>();
        CellSet walls = floor.wallCells();
        for (CellSet.Cell cell : a.cells()) {
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (!walls.contains(x, z)
                        || floor.protectedCells().contains(x, z)) {
                    continue;
                }
                if (!b.cells().contains(x + side.dx(), z + side.dz())) {
                    continue;
                }
                if (wallTouchesOnly(floor, x, z, a, b)) {
                    result.add(new CellSet.Cell(x, z));
                }
            }
        }
        return result;
    }

    private static boolean wallTouchesOnly(
            FloorPlan floor, int wallX, int wallZ, RoomPlan a, RoomPlan b) {
        int aCount = 0;
        int bCount = 0;
        int other = 0;
        for (Side side : Side.values()) {
            int x = wallX + side.dx();
            int z = wallZ + side.dz();
            if (a.cells().contains(x, z)) {
                aCount++;
            } else if (b.cells().contains(x, z)) {
                bCount++;
            } else if (floor.floorCells().contains(x, z)) {
                other++;
            }
        }
        return aCount == 1 && bCount == 1 && other == 0
                && hasOppositePair(a.cells(), b.cells(), wallX, wallZ);
    }

    private static boolean hasOppositePair(
            CellSet a, CellSet b, int wallX, int wallZ) {
        for (Side side : Side.values()) {
            if (a.contains(wallX + side.dx(), wallZ + side.dz())
                    && b.contains(wallX - side.dx(), wallZ - side.dz())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Public rooms have to form one walkable chain rooted at the living room.
     * Both door-capable walls and declared open edges carry that chain, so a
     * kitchen that only touches a private room cannot satisfy the public area.
     */
    private static Set<String> publicArea(FloorPlan floor) {
        Map<String, RoomPlan> publicRooms = new LinkedHashMap<>();
        for (RoomPlan room : floor.rooms()) {
            if (PUBLIC_TYPES.contains(room.spec().type()) || room.spec().publicSpace()) {
                publicRooms.put(room.id(), room);
            }
        }
        Set<String> reached = new LinkedHashSet<>();
        if (!publicRooms.containsKey("living")) {
            return reached;
        }
        reached.add("living");
        List<String> queue = new ArrayList<>();
        queue.add("living");
        while (!queue.isEmpty()) {
            String current = queue.remove(0);
            RoomPlan currentRoom = publicRooms.get(current);
            for (RoomPlan other : publicRooms.values()) {
                if (reached.contains(other.id())
                        || other.id().equals(current)) {
                    continue;
                }
                if (!doorWalls(floor, currentRoom, other).isEmpty()
                        || (currentRoom.openRoomIds().contains(other.id())
                        && other.openRoomIds().contains(currentRoom.id()))) {
                    reached.add(other.id());
                    queue.add(other.id());
                }
            }
        }
        return reached;
    }

    private static boolean hasDoorWallToPublicArea(FloorPlan floor, RoomPlan room) {
        Set<String> area = publicArea(floor);
        for (RoomPlan other : floor.rooms()) {
            if (other.id().equals(room.id()) || !area.contains(other.id())) {
                continue;
            }
            if (!doorWalls(floor, room, other).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------- helpers

    private static RoomCommitter.Limits limits(
            RoomRequest request, int victimPercent, int minSharedWalls) {
        RoomSpec spec = request.spec();
        int minArea = spec.minWidth() * spec.minHeight();
        int minSide = Math.min(spec.minWidth(), spec.minHeight());
        return new RoomCommitter.Limits(
                minArea, Integer.MAX_VALUE, minSide, victimPercent, minSharedWalls);
    }

    /**
     * Required host-side run for a straight stair template: the annex is one
     * template width long and needs one host cell beyond each opening, otherwise
     * a stair entry would face an exterior wall. The template owns the number.
     */
    private static int straightRunSpan(
            StairKind forcedKindOrNull,
            List<SpecialRoomPlan> specialRooms) {
        if (forcedKindOrNull == StairKind.SPIRAL) {
            return 0;
        }
        for (SpecialRoomPlan plan : specialRooms) {
            if (plan.isStair() && plan.stairKind() == StairKind.STRAIGHT) {
                return plan.joinRunLength();
            }
        }
        return 0;
    }

    private static boolean isRectangular(CellSet cells) {
        RectInt bounds = cells.bounds().orElseThrow();
        return cells.size() == bounds.width() * bounds.height();
    }

    private static boolean touchesNoOtherRoom(
            FloorPlan floor, String roomId, CellSet cells, CellSet envelope, CellSet extra) {
        for (RoomPlan room : floor.rooms()) {
            if (room.id().equals(roomId)) {
                continue;
            }
            if (!cells.intersection(room.cells()).isEmpty()
                    || !cells.ring4().intersection(room.cells()).isEmpty()) {
                return false;
            }
            if (!extra.isEmpty() && !envelope.intersection(extra).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static boolean layoutLegal(FloorPlan floor) {
        for (RoomPlan room : floor.rooms()) {
            if (room.cells().isEmpty() || !room.cells().isConnected()) {
                return false;
            }
            if (!room.cells().dilate4().difference(floor.allowedFootprint()).isEmpty()) {
                return false;
            }
        }
        for (int i = 0; i < floor.rooms().size(); i++) {
            for (int j = i + 1; j < floor.rooms().size(); j++) {
                RoomPlan a = floor.rooms().get(i);
                RoomPlan b = floor.rooms().get(j);
                if (a.openRoomIds().contains(b.id()) || b.openRoomIds().contains(a.id())) {
                    continue;
                }
                if (!a.cells().ring4().intersection(b.cells()).isEmpty()
                        || !b.cells().ring4().intersection(a.cells()).isEmpty()) {
                    return false;
                }
            }
        }
        RectInt search = floor.allowedFootprint().bounds().orElseThrow().expand(1);
        return OutlineExtractor.enclosedVoids(floor.structuralCells(), search).isEmpty();
    }

    private static FloorPlan rebuild(FloorPlan floor, Map<String, RoomPlan> replacements) {
        List<RoomPlan> rooms = new ArrayList<>(floor.rooms().size());
        for (RoomPlan room : floor.rooms()) {
            rooms.add(replacements.getOrDefault(room.id(), room));
        }
        return new FloorPlan(
                floor.level(), floor.floorY(), floor.allowedFootprint(),
                rooms, floor.protectedCells());
    }

    private static FloorPlan replace(FloorPlan floor, RoomPlan room) {
        return floor.replaceRoom(room);
    }

    private static CellSet thinCells(CellSet cells) {
        CellSet.Builder thin = CellSet.builder();
        boolean any = false;
        for (CellSet.Cell cell : cells) {
            int neighbours = 0;
            for (Side side : Side.values()) {
                if (cells.contains(cell.x() + side.dx(), cell.z() + side.dz())) {
                    neighbours++;
                }
            }
            if (neighbours < 2) {
                thin.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
                any = true;
            }
        }
        return any ? thin.build() : empty();
    }

    private static FloorPlan withProtected(FloorPlan floor, CellSet extra) {
        return new FloorPlan(
                floor.level(),
                floor.floorY(),
                floor.allowedFootprint(),
                floor.rooms(),
                floor.protectedCells().union(extra),
                floor.annexPlans());
    }

    private static String roomId(FloorPlan floor, RoomType type) {
        return switch (type) {
            case ENTRY_HALL -> "entry_hall";
            case LIVING -> "living";
            case KITCHEN -> "kitchen";
            case BATHROOM -> "bathroom";
            case DINING -> "dining";
            case STUDY -> "study";
            case STORAGE -> "storage";
            case BEDROOM -> nextBedroomId(floor);
            case CORRIDOR -> "corridor";
            case STAIR_ROOM -> "stair_room";
            case SPIRAL_STAIR_ROOM -> "spiral_stair_room";
            case PORCH, BALCONY -> type.name().toLowerCase(java.util.Locale.ROOT);
            case SHACK -> "shack";
        };
    }

    private static String nextBedroomId(FloorPlan floor) {
        int index = 1;
        while (floor.roomById("bedroom_" + index).isPresent()) {
            index++;
        }
        return "bedroom_" + index;
    }

    private static RoomRequest firstRequired(RoomProgram program, RoomType type) {
        List<RoomRequest> requests = requiredOfType(program, type);
        if (requests.isEmpty()) {
            throw new PlanValidationException(
                    "program", "required request missing for " + type);
        }
        return requests.get(0);
    }

    private static List<RoomRequest> requiredOfType(RoomProgram program, RoomType type) {
        List<RoomRequest> requests = new ArrayList<>();
        for (RoomRequest request : program.required()) {
            if (request.type() == type) {
                requests.add(request);
            }
        }
        return requests;
    }

    private static CellSet empty() {
        return CellSet.builder().build();
    }

    private record Candidate(CellSet cells, RectInt rect, String hostId, int score) {
    }


    private record RoomPair(RoomPlan a, RoomPlan b) {
    }

    private static final class AttemptFailed extends RuntimeException {
        private AttemptFailed(String message) {
            super(message);
        }
    }

    record SkewRule(Side side, RectInt root) {
        boolean crossedBy(RectInt rect) {
            return side == Side.WEST ? rect.x0() < root.x0() : rect.x1() > root.x1();
        }
    }

    /**
     * Relax the configured entrance setback on later attempts for tight sites.
     */
    private static SkewRule skewRule(long rootSeed, int attemptIndex, RectInt root,
            LayoutConfig.EntranceSkew config) {
        if (attemptIndex >= config.relaxFromAttempt()) {
            return null;
        }
        StableRandom chance = new StableRandom(SeedResolver.derive(rootSeed, "ground.skew"));
        if (chance.nextInt(100) >= config.chance()) {
            return null;
        }
        StableRandom side = new StableRandom(SeedResolver.derive(rootSeed, "ground.skew.side"));
        return new SkewRule(side.nextInt(2) == 0 ? Side.EAST : Side.WEST, root);
    }

    /** True when a candidate crosses the skew side beyond the living root edge. */
    private static boolean skewViolates(SkewRule skew, RectInt rect) {
        if (skew == null) {
            return false;
        }
        return skew.crossedBy(rect);
    }

    /** Final gate: carving, aligning and welding may move rooms after placement. */
    private static void validateSkew(FloorPlan floor, SkewRule skew) {
        if (skew == null) {
            return;
        }
        for (RoomPlan room : floor.rooms()) {
            if (room.id().equals("living")) {
                continue;
            }
            if (skewViolates(skew, room.bounds().orElseThrow())) {
                throw new AttemptFailed(
                        "room " + room.id() + " crosses the free side " + skew.side());
            }
        }
    }

}
