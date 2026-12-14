package com.buildgen.plan;

import com.buildgen.config.LayoutConfig;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.OutlineExtractor;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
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

    /** The stair room id; it is open to the living room on the shared edge. */
    private static final String STAIR_ROOM_ID = "stair_room";
    /** The stair room is circulation space, not a sized room of the program. */
    private static final RoomSpec STAIR_ROOM_SPEC = new RoomSpec(RoomType.CORRIDOR, 1, 1);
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
    /** Candidate rounds per room stage; the reference samples up to 160. */
    private static final int STEP3_ROUNDS = 16;
    private static final int CANDIDATE_BUDGET = 800;
    /** Score jitter band that keeps equal layouts seed-dependent but stable. */
    private static final int SCORE_JITTER = 12;
    /** Percentage of attempts that grow a corridor into the living room. */
    private static final int CORRIDOR_CHANCE_PERCENT = 50;
    /** Percentage of houses whose plan leaves one side of the entrance free. */
    private static final int SKEW_CHANCE_PERCENT = 25;
    /** Attempts that keep the skew rule before the planner relaxes it. */
    private static final int SKEW_RELAX_FROM_ATTEMPT = 6;

    /** Largest possible living root (MEDIUM 10x10); the site must hold it. */
    private static final RectInt MAX_ROOT_RECT = new RectInt(0, 14, 0, 12);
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
        CellSet landing = CellSet.of(new RectInt(anchorX - 1, anchorX + 2, -3, -1));
        CellSet wall = CellSet.of(new RectInt(anchorX - 1, anchorX + 2, -1, 0));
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
        return plan(rootSeed, program, site, null, null, LayoutConfig.DEFAULT);
    }

    public static GroundFloorPlan plan(
            long rootSeed, RoomProgram program, CellSet site, StairKind forcedStairOrNull) {
        return plan(rootSeed, program, site, forcedStairOrNull, null, LayoutConfig.DEFAULT);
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
                LayoutConfig.DEFAULT);
    }

    public static GroundFloorPlan plan(
            long rootSeed,
            RoomProgram program,
            CellSet site,
            StairKind forcedStairOrNull,
            Integer forcedTreadCountOrNull,
            LayoutConfig layout) {
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(site, "site");
        Objects.requireNonNull(layout, "layout");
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
        if (!CellSet.of(MAX_ROOT_RECT).difference(site).isEmpty()) {
            throw new PlanValidationException("site", "living-room root must be inside site");
        }
        AttemptFailed lastFailure = null;
        for (int attemptIndex = 0; attemptIndex < ATTEMPT_LIMIT; attemptIndex++) {
            long attemptSeed = SeedResolver.derive(rootSeed, "ground.attempt." + attemptIndex);
            try {
                return planAttempt(
                        attemptSeed, attemptIndex, rootSeed, program, site,
                        forcedStairOrNull, forcedTreadCountOrNull, layout);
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
            Integer forcedTreadCountOrNull,
            LayoutConfig layout) {
        boolean relaxed = attemptIndex >= RELAX_FROM_ATTEMPT;

        FloorPlan floor = new FloorPlan(0, FLOOR_Y, site, List.of(), empty());
        RoomRequest livingRequest = firstRequired(program, RoomType.LIVING);
        int straightRunSpan = straightRunSpan(program, forcedStairOrNull, forcedTreadCountOrNull);
        int rootWidth = Math.max(livingRequest.targetWidth(), straightRunSpan);
        int rootHeight = livingRequest.targetHeight();
        int livingAreaMax = GroundFloorSizing.areaMax(RoomType.LIVING, program.size());
        if (rootWidth * rootHeight > livingAreaMax) {
            rootHeight = Math.max(
                    livingRequest.spec().minHeight(), livingAreaMax / rootWidth);
        }
        RectInt root = new RectInt(0, rootWidth, 0, rootHeight);
        SkewRule skew = skewRule(rootSeed, attemptIndex, root, layout.entranceSkew());
        Entrance entrance = entranceFor(root,
                new StableRandom(SeedResolver.derive(attemptSeed, "ground.entrance")));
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
                floor, living, entrance.anchor(), limits(livingRequest, program.size(), 0, 0));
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
        if (program.targetFloors() > 1) {
            StairPlacement placement = placeStairRoom(
                    floor, program, site, attemptSeed, forcedStairOrNull, forcedTreadCountOrNull,
                    skew);
            if (placement != null) {
                floor = placement.floor();
                stair = Optional.of(placement.reservation());
                effectiveFloors = 2;
                stairGuard = placement.stairCells();
            } else if (!relaxed) {
                throw new AttemptFailed("stair room could not be placed");
            }
        }

        CorridorExtension corridorExtension =
                extendLivingWithCorridor(floor, program, attemptSeed, stairGuard, skew, layout);
        floor = corridorExtension.plan();
        floor = placeMainRooms(floor, program, attemptSeed, stairGuard, skew, layout);
        floor = placeBathroom(floor, program, attemptSeed, stairGuard, skew, layout);
        if (passAllows(layout, attemptSeed, "carve", 100)) {
            floor = carveIrregular(floor, program, attemptSeed);
        }
        if (passAllows(layout, attemptSeed, "finalAlign", 100)) {
            floor = finalAlign(floor, program, attemptSeed, layout.finalAlign());
        }
        if (passAllows(layout, attemptSeed, "weldGaps", 100)) {
            floor = weldGaps(floor, program, layout.weldGaps());
        }
        validateSkew(floor, skew);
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
                corridorExtension.cells());
    }

    // ---------------------------------------------------------------- stages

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
            SkewRule skew, LayoutConfig layout) {
        List<RoomRequest> requiredMain = new ArrayList<>();
        requiredMain.addAll(requiredOfType(program, RoomType.KITCHEN));
        requiredMain.addAll(requiredOfType(program, RoomType.BEDROOM));

        StableRandom pick = new StableRandom(SeedResolver.derive(attemptSeed, "ground.mainrooms"));
        List<RoomRequest> optional = new ArrayList<>(program.optional());
        pick.shuffle(optional);
        int mainTotal = 3 + pick.nextInt(3);
        int extraCount = Math.max(0, Math.min(mainTotal - requiredMain.size(), optional.size()));

        List<RoomRequest> chosen = new ArrayList<>(requiredMain);
        chosen.addAll(optional.subList(0, extraCount));
        chosen = orderMainRooms(chosen, attemptSeed, layout.roomOrder());
        for (RoomRequest request : chosen) {
            Optional<FloorPlan> placed = tryPlace(
                    floor, request, limits(request, program.size(), 25, 2),
                    dimensionOptions(request), Set.of("living"),
                    true, PRIVATE_TYPES.contains(request.type()),
                    stairGuard, skew, attemptSeed, "ground.room." + request.type(), layout);
            if (placed.isEmpty()) {
                placed = tryPlace(
                        floor, request, limits(request, program.size(), 25, 2),
                        dimensionOptions(request), null,
                        true, PRIVATE_TYPES.contains(request.type()),
                        stairGuard, skew, attemptSeed, "ground.room2." + request.type(),
                        layout);
            }
            if (placed.isPresent()) {
                floor = placed.get();
            } else if (request.required()) {
                throw new AttemptFailed("required " + request.type() + " could not be placed");
            }
        }
        return floor;
    }

    private static FloorPlan placeBathroom(
            FloorPlan floor, RoomProgram program, long attemptSeed, CellSet stairGuard,
            SkewRule skew, LayoutConfig layout) {
        List<RoomRequest> requests = requiredOfType(program, RoomType.BATHROOM);
        if (requests.isEmpty()) {
            return floor;
        }
        RoomRequest request = requests.get(0);
        Set<String> hosts = new LinkedHashSet<>();
        for (RoomPlan room : floor.rooms()) {
            if (PUBLIC_TYPES.contains(room.spec().type())) {
                hosts.add(room.id());
            }
        }
        Optional<FloorPlan> placed = tryPlace(
                floor, request, limits(request, program.size(), 0, 1),
                dimensionOptions(request), hosts, false, true,
                stairGuard, skew, attemptSeed, "ground.bathroom", layout);
        if (placed.isEmpty()) {
            throw new AttemptFailed("required BATHROOM could not be placed");
        }
        return placed.get();
    }

    /**
     * The reference corridor is merged into the living room; it is not a room of
     * its own. The extension is attempted on a non-entry side and only when the
     * merged living room stays within its area cap and keeps the wall band.
     */
    private static CorridorExtension extendLivingWithCorridor(
            FloorPlan floor, RoomProgram program, long attemptSeed, CellSet stairGuard,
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
        int areaMax = GroundFloorSizing.areaMax(RoomType.LIVING, program.size());
        CellSet stairCells = stairRoomCells(floor);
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
                if (livingCells.size() > areaMax || livingCells.size() <= living.cells().size()) {
                    continue;
                }
                if (!livingCells.isConnected()
                        || livingCells.size() != living.cells().size() + corridorCells.size()) {
                    continue;
                }
                CellSet corridorEnvelope = envelopeOf(corridorCells);
                if (!corridorEnvelope.difference(floor.allowedFootprint()).isEmpty()
                        || !corridorEnvelope.intersection(floor.protectedCells()).isEmpty()) {
                    continue;
                }
                if (!stairCells.isEmpty() && !corridorEnvelope.intersection(stairCells).isEmpty()) {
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
            List<RoomDimensions> dimensions,
            Set<String> hostIds,
            boolean allowBite,
            boolean requirePublicWall,
            CellSet stairGuard,
            SkewRule skew,
            long attemptSeed,
            String stage,
            LayoutConfig layout) {
        StableRandom random = new StableRandom(SeedResolver.derive(attemptSeed, stage));
        List<Candidate> candidates = new ArrayList<>();
        for (RoomDimensions dims : dimensions) {
            List<Candidate> attached = attachedCandidates(
                    floor, request.type(), dims.width(), dims.height(),
                    hostIds, stairGuard, random, layout.cornerAlignment());
            candidates.addAll(attached);
            for (Candidate candidate : attached) {
                candidates.addAll(pressCandidates(
                        floor, candidate, limits, stairGuard, random));
            }
            if (allowBite) {
                candidates.addAll(biteCandidates(
                        floor, request.type(), dims.width(), dims.height(),
                        stairGuard, random));
            }
        }
        candidates.removeIf(candidate -> skewViolates(skew, candidate.rect()));
        candidates.sort(Comparator
                .comparingInt(Candidate::score)
                .reversed()
                .thenComparingInt(candidate -> candidate.rect().x0())
                .thenComparingInt(candidate -> candidate.rect().z0())
                .thenComparingInt(candidate -> candidate.rect().width())
                .thenComparingInt(candidate -> candidate.rect().height())
                .thenComparing(Candidate::hostId));

        int attempts = 0;
        int heads = Math.max(1, layout.candidateScan().headChoices());
        int head = candidates.size() < 2 ? 0 : random.nextInt(Math.min(heads, candidates.size()));
        for (int index = 0; index < candidates.size(); index++) {
            if (attempts++ >= CANDIDATE_BUDGET) {
                break;
            }
            Candidate candidate = candidates.get((head + index) % candidates.size());
            RoomPlan room = new RoomPlan(
                    roomId(floor, request.type()),
                    request.spec(),
                    request.required(),
                    candidate.cells(),
                    empty(),
                    Set.of(),
                    request.configRoomId(),
                    request.copyIndex());
            CommitResult result = RoomCommitter.tryCommit(floor, room, null, limits);
            if (!result.accepted()) {
                continue;
            }
            RoomPlan placed = result.plan().roomById(room.id()).orElseThrow();
            if (PUBLIC_TYPES.contains(request.type())) {
                if (!placed.id().equals("living")
                        && !hasDoorWallToPublicArea(result.plan(), placed)) {
                    continue;
                }
            } else if (requirePublicWall
                    && !hasDoorWallToPublicArea(result.plan(), placed)) {
                continue;
            }
            RoomPlan livingRoom = result.plan().roomById("living").orElse(null);
            if (livingRoom != null && !placed.id().equals(livingRoom.id())
                    && placed.area() > livingRoom.area()) {
                continue;
            }
            if (!livingFrontWallIsUsable(result.plan())) {
                continue;
            }
            return Optional.of(result.plan());
        }
        return Optional.empty();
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
            StableRandom random,
            LayoutConfig.CornerAlignment cornerAlignment) {
        List<Candidate> result = new ArrayList<>();
        CellSet floorCells = floor.floorCells();
        CellSet stairCells = stairRoomCells(floor);
        List<RoomPlan> hosts = rotate(new ArrayList<>(floor.rooms()),
                random.nextInt(Math.max(1, floor.rooms().size())));
        for (RoomPlan host : hosts) {
            if (hostIds != null && !hostIds.contains(host.id())) {
                continue;
            }
            for (RectInt rect : cornerRects(host, width, height, cornerAlignment)) {
                CellSet cells = CellSet.of(rect);
                if (!cells.difference(floor.allowedFootprint()).isEmpty()) {
                    continue;
                }
                CellSet envelope = envelopeOf(cells);
                if (!envelope.difference(floor.allowedFootprint()).isEmpty()) {
                    continue;
                }
                if (!cells.intersection(floor.protectedCells()).isEmpty()
                        || !envelope.intersection(floor.protectedCells()).isEmpty()) {
                    continue;
                }
                if (!stairCells.isEmpty() && !envelope.intersection(stairCells).isEmpty()) {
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
                    CellSet envelope = envelopeOf(cells);
                    // The clear cells stay inside; the wall band may overhang the
                    // site while the planner is still searching.
                    if (!cells.intersection(floor.protectedCells()).isEmpty()
                            || !envelope.intersection(floor.protectedCells()).isEmpty()) {
                        continue;
                    }
                    CellSet stairCells = stairRoomCells(floor);
                    if (!stairCells.isEmpty() && !envelope.intersection(stairCells).isEmpty()) {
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
            RoomCommitter.Limits limits,
            CellSet stairGuard,
            StableRandom random) {
        List<Candidate> result = new ArrayList<>();
        RectInt rect = base.rect();
        CellSet stairCells = stairRoomCells(floor);
        for (Side side : Side.values()) {
            for (int push = 1; push <= 2; push++) {
                RectInt expanded = expand(rect, side, push);
                if ((long) expanded.width() * expanded.height() > limits.maxArea()) {
                    continue;
                }
                CellSet cells = CellSet.of(expanded);
                if (!cells.difference(floor.allowedFootprint()).isEmpty()) {
                    continue;
                }
                CellSet envelope = envelopeOf(cells);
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
                if (!stairCells.isEmpty() && !envelope.intersection(stairCells).isEmpty()) {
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

    private static List<RectInt> cornerRects(RoomPlan host, int width, int height,
            LayoutConfig.CornerAlignment cornerAlignment) {
        LinkedHashSet<RectInt> result = new LinkedHashSet<>();
        for (BoundaryEdge edge : host.cells().boundaryEdges()) {
            switch (edge.side()) {
                case NORTH -> {
                    int z1 = edge.z() - 1;
                    int z0 = z1 - height;
                    for (int offset : offsets(width, cornerAlignment)) {
                        int x0 = edge.x() - offset;
                        result.add(new RectInt(x0, x0 + width, z0, z1));
                    }
                }
                case SOUTH -> {
                    int z0 = edge.z() + 2;
                    int z1 = z0 + height;
                    for (int offset : offsets(width, cornerAlignment)) {
                        int x0 = edge.x() - offset;
                        result.add(new RectInt(x0, x0 + width, z0, z1));
                    }
                }
                case WEST -> {
                    int x1 = edge.x() - 1;
                    int x0 = x1 - width;
                    for (int offset : offsets(height, cornerAlignment)) {
                        int z0 = edge.z() - offset;
                        result.add(new RectInt(x0, x1, z0, z0 + height));
                    }
                }
                case EAST -> {
                    int x0 = edge.x() + 2;
                    int x1 = x0 + width;
                    for (int offset : offsets(height, cornerAlignment)) {
                        int z0 = edge.z() - offset;
                        result.add(new RectInt(x0, x1, z0, z0 + height));
                    }
                }
                default -> throw new IllegalStateException("unexpected side " + edge.side());
            }
        }
        return List.copyOf(result);
    }

    private static int[] offsets(int span, LayoutConfig.CornerAlignment alignment) {
        if (span <= 1) {
            return new int[] {0};
        }
        LinkedHashSet<Integer> values = new LinkedHashSet<>();
        values.add(0);
        for (int distance = 1; distance <= alignment.extension(); distance++) {
            if (distance < span) {
                values.add(distance);
                values.add(span - 1 - distance);
            }
        }
        if (alignment.includeMiddle()) {
            values.add((span - 1) / 2);
        }
        values.add(span - 1);
        int[] result = new int[values.size()];
        int index = 0;
        for (int value : values) {
            result[index++] = value;
        }
        return result;
    }

    private static RectInt expand(RectInt rect, Side side, int amount) {
        return switch (side) {
            case NORTH -> new RectInt(rect.x0(), rect.x1(), rect.z0() - amount, rect.z1());
            case SOUTH -> new RectInt(rect.x0(), rect.x1(), rect.z0(), rect.z1() + amount);
            case WEST -> new RectInt(rect.x0() - amount, rect.x1(), rect.z0(), rect.z1());
            case EAST -> new RectInt(rect.x0(), rect.x1() + amount, rect.z0(), rect.z1());
        };
    }

    private static List<RoomDimensions> dimensionOptions(RoomRequest request) {
        LinkedHashSet<RoomDimensions> result = new LinkedHashSet<>();
        RoomSpec spec = request.spec();
        int minWidth = spec.minWidth();
        int minHeight = spec.minHeight();
        int width = request.targetWidth();
        int height = request.targetHeight();
        result.add(new RoomDimensions(width, height));
        for (int dw = 0; dw <= 1; dw++) {
            for (int dh = 0; dh <= 1; dh++) {
                int w = width - dw;
                int h = height - dh;
                if (w >= minWidth && h >= minHeight) {
                    result.add(new RoomDimensions(w, h));
                }
            }
        }
        result.add(new RoomDimensions(minWidth, minHeight));
        return List.copyOf(result);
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

    private static StairPlacement placeStairRoom(
            FloorPlan floor,
            RoomProgram program,
            CellSet site,
            long rootSeed,
            StairKind forcedKindOrNull,
            Integer forcedTreadCountOrNull,
            SkewRule skew) {
        List<StairKind> kinds = new ArrayList<>();
        if (forcedKindOrNull != null) {
            kinds.add(forcedKindOrNull);
        } else {
            kinds.add(StairKind.STRAIGHT);
            kinds.add(StairKind.SPIRAL);
        }
        for (StairKind kind : kinds) {
            for (int treads : treadOptions(
                    kind, program.storeyHeight(), forcedTreadCountOrNull)) {
                StairPlacement placement =
                        tryStairRoom(floor, program, site, kind, treads, rootSeed, skew);
                if (placement != null) {
                    return placement;
                }
            }
        }
        return null;
    }

    private static List<Integer> treadOptions(
            StairKind kind, int storeyHeight, Integer forcedTreadCountOrNull) {
        if (forcedTreadCountOrNull != null) {
            return List.of(forcedTreadCountOrNull);
        }
        if (kind == StairKind.SPIRAL) {
            // Ten half treads rise five blocks: eight wind around the well, the
            // last two close the lower and upper halves of the upper slab row.
            return List.of(10);
        }
        // One bottom stair per block: the tread count is the storey height.
        return List.of(storeyHeight);
    }

    private static StairPlacement tryStairRoom(
            FloorPlan floor,
            RoomProgram program,
            CellSet site,
            StairKind kind,
            int treads,
            long rootSeed,
            SkewRule skew) {
        RoomPlan host = floor.roomById("living").orElse(null);
        if (host == null) {
            return null;
        }
        RectInt bounds = host.bounds().orElseThrow();
        // The side order is seeded: a fixed N-E-S-W sweep used to tie the stair
        // kind to one side of the entrance, so every straight flight sat right of
        // the door and every spiral one left of it.
        List<Side> sides = new ArrayList<>(List.of(Side.values()));
        new StableRandom(SeedResolver.derive(rootSeed, "ground.stair.sides." + kind))
                .shuffle(sides);
        for (Side side : sides) {
            if (skew != null && side == skew.side()) {
                continue;
            }
            List<RectInt> rects = kind == StairKind.STRAIGHT
                    ? straightRoomRects(bounds, treads, side)
                    : spiralRoomRects(bounds, side);
            for (RectInt rect : rects) {
                CellSet cells = kind == StairKind.STRAIGHT
                        ? CellSet.of(rect)
                        : spiralRoomCells(rect, side);
                // The stair room sits outside the host clear cells: the two
                // rooms share an edge but no cell.
                if (!cells.intersection(host.cells()).isEmpty()
                        || !cells.difference(site).isEmpty()
                        || !ShellBuilder.dilate(cells).difference(site).isEmpty()
                        || !cells.intersection(floor.protectedCells()).isEmpty()
                        || !ShellBuilder.dilate(cells).intersection(floor.protectedCells()).isEmpty()) {
                    continue;
                }
                StairPlacement placement = kind == StairKind.STRAIGHT
                        ? tryStraightStairRoom(floor, cells, rect, host, side, treads)
                        : trySpiralStairRoom(floor, cells, rect, host, side, rootSeed, treads);
                if (placement != null) {
                    return placement;
                }
            }
        }
        return null;
    }

    /**
     * Straight stair rooms outside one side of the living room. The room's long
     * side lies on the living wall line, so the entry and the upper exit both
     * open into living across the shared edge.
     */
    private static List<RectInt> straightRoomRects(RectInt living, int treads, Side side) {
        // Two cells of standing room at each end plus the treads: a one-cell
        // landing leaves no space to step off the flight without hitting the wall.
        int run = treads + 4;
        List<RectInt> rects = new ArrayList<>();
        switch (side) {
            case NORTH -> {
                int z1 = living.z0();
                for (int x = living.x0(); x + run <= living.x1(); x++) {
                    rects.add(new RectInt(x, x + run, z1 - 2, z1));
                }
            }
            case SOUTH -> {
                int z0 = living.z1();
                for (int x = living.x0(); x + run <= living.x1(); x++) {
                    rects.add(new RectInt(x, x + run, z0, z0 + 2));
                }
            }
            case WEST -> {
                int x1 = living.x0();
                for (int z = living.z0(); z + run <= living.z1(); z++) {
                    rects.add(new RectInt(x1 - 2, x1, z, z + run));
                }
            }
            case EAST -> {
                int x0 = living.x1();
                for (int z = living.z0(); z + run <= living.z1(); z++) {
                    rects.add(new RectInt(x0, x0 + 2, z, z + run));
                }
            }
        }
        return rects;
    }

    /**
     * Spiral stair rooms outside one side of the living room: a 3x3 well plus a
     * 2x3 landing strip against the living wall line, so the entry and the upper
     * exit share one side and both open into living.
     */
    private static List<RectInt> spiralRoomRects(RectInt living, Side side) {
        List<RectInt> rects = new ArrayList<>();
        switch (side) {
            case NORTH -> {
                int z1 = living.z0();
                for (int x = living.x0(); x + 3 <= living.x1(); x++) {
                    rects.add(new RectInt(x, x + 3, z1 - 5, z1));
                }
            }
            case SOUTH -> {
                int z0 = living.z1();
                for (int x = living.x0(); x + 3 <= living.x1(); x++) {
                    rects.add(new RectInt(x, x + 3, z0, z0 + 5));
                }
            }
            case WEST -> {
                int x1 = living.x0();
                for (int z = living.z0(); z + 3 <= living.z1(); z++) {
                    rects.add(new RectInt(x1 - 5, x1, z, z + 3));
                }
            }
            case EAST -> {
                int x0 = living.x1();
                for (int z = living.z0(); z + 3 <= living.z1(); z++) {
                    rects.add(new RectInt(x0, x0 + 5, z, z + 3));
                }
            }
        }
        return rects;
    }

    /**
     * The well ring plus the landing strip: the well centre stays out of the
     * clear cells because it is the newel column.
     */
    private static CellSet spiralRoomCells(RectInt rect, Side side) {
        RectInt well = switch (side) {
            case NORTH -> new RectInt(rect.x0(), rect.x1(), rect.z0(), rect.z0() + 3);
            case SOUTH -> new RectInt(rect.x0(), rect.x1(), rect.z1() - 3, rect.z1());
            case WEST -> new RectInt(rect.x0(), rect.x0() + 3, rect.z0(), rect.z1());
            case EAST -> new RectInt(rect.x1() - 3, rect.x1(), rect.z0(), rect.z1());
        };
        CellSet ring = StairFlightPlanner.ringOf(well);
        // The well centre is the newel column, never a clear cell.
        CellSet newel = CellSet.of(new RectInt(
                well.x0() + 1, well.x0() + 2, well.z0() + 1, well.z0() + 2));
        CellSet strip = CellSet.of(rect).difference(ring).difference(newel);
        return ring.union(strip);
    }

    private static StairPlacement tryStraightStairRoom(
            FloorPlan floor,
            CellSet cells,
            RectInt rect,
            RoomPlan host,
            Side placeSide,
            int treads) {
        Side doorSide = placeSide.opposite();
        boolean horizontal = rect.width() > rect.height();
        int doorDepth = horizontal
                ? (doorSide == Side.NORTH ? rect.z0() : rect.z1() - 1)
                : (doorSide == Side.WEST ? rect.x0() : rect.x1() - 1);
        int[] ends = horizontal
                ? new int[] {rect.x0(), rect.x1() - 1}
                : new int[] {rect.z0(), rect.z1() - 1};
        for (int entryEnd : ends) {
            int run = entryEnd == (horizontal ? rect.x0() : rect.z0()) ? 1 : -1;
            int exitEnd = entryEnd + run * (treads + 3);
            if (exitEnd < (horizontal ? rect.x0() : rect.z0())
                    || exitEnd > (horizontal ? rect.x1() - 1 : rect.z1() - 1)) {
                continue;
            }
            BoundaryEdge entry = horizontal
                    ? new BoundaryEdge(entryEnd, doorDepth, doorSide)
                    : new BoundaryEdge(doorDepth, entryEnd, doorSide);
            BoundaryEdge upper = horizontal
                    ? new BoundaryEdge(exitEnd, doorDepth, doorSide)
                    : new BoundaryEdge(doorDepth, exitEnd, doorSide);
            if (!insideHost(host, cells, entry, 1)
                    || !insideHost(host, cells, upper, 1)) {
                continue;
            }
            StairReservation reservation;
            try {
                reservation = new StairReservation(
                        StairKind.STRAIGHT,
                        host.id(),
                        cells,
                        entry,
                        upper,
                        Optional.empty(),
                        Optional.of(orientationAlong(horizontal, run)),
                        treads);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            return commitStairRoom(floor, reservation, cells);
        }
        return null;
    }

    private static StairPlacement trySpiralStairRoom(
            FloorPlan floor,
            CellSet cells,
            RectInt rect,
            RoomPlan host,
            Side placeSide,
            long rootSeed,
            int treads) {
        Side doorSide = placeSide.opposite();
        CellSet ring = StairFlightPlanner.ringOf(switch (placeSide) {
            case NORTH -> new RectInt(rect.x0(), rect.x1(), rect.z0(), rect.z0() + 3);
            case SOUTH -> new RectInt(rect.x0(), rect.x1(), rect.z1() - 3, rect.z1());
            case WEST -> new RectInt(rect.x0(), rect.x0() + 3, rect.z0(), rect.z1());
            case EAST -> new RectInt(rect.x1() - 3, rect.x1(), rect.z0(), rect.z1());
        });
        CellSet strip = cells.difference(ring);
        List<BoundaryEdge> edges = new ArrayList<>(3);
        for (CellSet.Cell cell : strip) {
            if (StairFlightPlanner.stripRow(doorSide, rect, cell.x(), cell.z())) {
                edges.add(new BoundaryEdge(cell.x(), cell.z(), doorSide));
            }
        }
        if (edges.size() < 2) {
            return null;
        }
        edges.sort(Comparator.comparingInt(edge -> edge.x() * 31 + edge.z()));
        BoundaryEdge entry = edges.get(0);
        BoundaryEdge upper = edges.get(edges.size() - 1);
        if (!insideHost(host, cells, entry, 1) || !insideHost(host, cells, upper, 1)) {
            return null;
        }
        TurnDirection turn = StairFlightPlanner.turnFromSeed(rootSeed);
        StairReservation reservation;
        try {
            reservation = new StairReservation(
                    StairKind.SPIRAL,
                    host.id(),
                    cells,
                    entry,
                    upper,
                    Optional.of(turn),
                    Optional.empty(),
                    treads);
        } catch (IllegalArgumentException rejected) {
            return null;
        }
        return commitStairRoom(floor, reservation, cells);
    }

    /**
     * Commits the stair as its own room open to the host on the shared edge: no
     * wall and no door sit between them, and the host keeps every clear cell.
     */
    private static StairPlacement commitStairRoom(
            FloorPlan floor, StairReservation reservation, CellSet cells) {
        RoomPlan stairRoom = new RoomPlan(
                STAIR_ROOM_ID,
                STAIR_ROOM_SPEC,
                false,
                cells,
                CellSet.of(),
                Set.of(),
                CellSet.of(),
                Set.of(reservation.hostRoomId()));
        CommitResult result = RoomCommitter.tryCommit(
                floor,
                stairRoom,
                null,
                new RoomCommitter.Limits(1, Integer.MAX_VALUE, 1, 100, 0));
        if (!result.accepted()) {
            return null;
        }
        return new StairPlacement(result.plan(), reservation, cells);
    }

    /** True when the edge is an open stair edge whose {@code depth} cells
     * outward are all host clear cells. */
    private static boolean insideHost(
            RoomPlan host, CellSet stairCells, BoundaryEdge edge, int depth) {
        int dx = edge.side().dx();
        int dz = edge.side().dz();
        if (!stairCells.contains(edge.x(), edge.z())) {
            return false;
        }
        for (int step = 1; step <= depth; step++) {
            int x = edge.x() + step * dx;
            int z = edge.z() + step * dz;
            if (stairCells.contains(x, z) || !host.cells().contains(x, z)) {
                return false;
            }
        }
        return true;
    }

    private static List<RoomPlan> publicHosts(FloorPlan floor) {
        List<RoomPlan> hosts = new ArrayList<>();
        for (RoomType type : List.of(
                RoomType.LIVING, RoomType.KITCHEN, RoomType.DINING)) {
            for (RoomPlan room : floor.rooms()) {
                if (room.spec().type() == type && !hosts.contains(room)) {
                    hosts.add(room);
                }
            }
        }
        return hosts;
    }

    private static CellSet roomRing(RectInt rect) {
        CellSet.Builder builder = CellSet.builder();
        for (int x = rect.x0(); x < rect.x1(); x++) {
            for (int z = rect.z0(); z < rect.z1(); z++) {
                if (x == rect.x0() || x == rect.x1() - 1
                        || z == rect.z0() || z == rect.z1() - 1) {
                    builder.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
        }
        return builder.build();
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
            FloorPlan floor, RoomProgram program, long attemptSeed) {
        StableRandom random = new StableRandom(SeedResolver.derive(attemptSeed, "ground.carve"));
        int passes = 1 + random.nextInt(2);
        for (int pass = 0; pass < passes; pass++) {
            FloorPlan carved = carveOnce(floor, program, random);
            if (carved == null) {
                break;
            }
            floor = carved;
        }
        return floor;
    }

    private static FloorPlan carveOnce(FloorPlan floor, RoomProgram program, StableRandom random) {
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
                        floor, program, pair, run, start, length, aFirst);
                if (result == null) {
                    result = tryCarve(
                            floor, program, pair, run, start, length, !aFirst);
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
            RoomProgram program,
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
        if (hostCells.size() > GroundFloorSizing.areaMax(host.spec().type(), program.size())
                || !hostCells.isConnected()
                || !thinCells(hostCells).isEmpty()) {
            return null;
        }
        if (!envelopeOf(hostCells).difference(floor.allowedFootprint()).isEmpty()
                || !envelopeOf(victimCells).difference(floor.allowedFootprint()).isEmpty()) {
            return null;
        }
        if (!ring(hostCells).intersection(victimCells).isEmpty()
                || !ring(victimCells).intersection(hostCells).isEmpty()) {
            return null;
        }
        for (RoomPlan other : floor.rooms()) {
            if (other.id().equals(host.id()) || other.id().equals(victim.id())) {
                continue;
            }
            if (!ring(hostCells).intersection(other.cells()).isEmpty()
                    || !ring(victimCells).intersection(other.cells()).isEmpty()) {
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
     * Final alignment closes a one-cell gap by shifting a whole rectangular room
     * one cell toward a neighbour, in the integer form of the reference
     * {@code finalAlign}. Only free-standing rooms move; anchors stay put.
     */
    private static FloorPlan finalAlign(
            FloorPlan floor, RoomProgram program, long attemptSeed,
            LayoutConfig.FinalAlign config) {
        for (int pass = 0; pass < config.maxPasses(); pass++) {
            boolean changed = false;
            for (RoomPlan room : floor.rooms()) {
                if (!ALIGN_TYPES.contains(room.spec().type())
                        || !isRectangular(room.cells())) {
                    continue;
                }
                RectInt bounds = room.cells().bounds().orElseThrow();
                for (Side side : Side.values()) {
                    RectInt movedRect = bounds.translate(
                            side.dx() * config.step(), side.dz() * config.step());
                    CellSet movedCells = CellSet.of(movedRect);
                    if (!canShift(floor, room, movedCells)) {
                        continue;
                    }
                    FloorPlan next = replace(floor, room.withCells(movedCells));
                    if (!layoutLegal(next)
                            || !gainsDoorWall(floor, next, room.id())) {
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

    /**
     * Gap welding extends a rectangular room by one row toward a nearby room,
     * in the integer form of the reference {@code weldGaps}; a weld only applies
     * when the one-cell wall gap survives and a door wall is still possible.
     */
    private static FloorPlan weldGaps(
            FloorPlan floor, RoomProgram program, LayoutConfig.WeldGaps config) {
        for (int pass = 0; pass < config.maxPasses(); pass++) {
            boolean changed = false;
            for (RoomPlan room : floor.rooms()) {
                if (!ALIGN_TYPES.contains(room.spec().type())
                        || !isRectangular(room.cells())) {
                    continue;
                }
                RectInt bounds = room.cells().bounds().orElseThrow();
                int areaMax = GroundFloorSizing.areaMax(room.spec().type(), program.size());
                for (Side side : Side.values()) {
                      int step = config.step();
                      RectInt layer = switch (side) {
                          case NORTH -> new RectInt(bounds.x0(), bounds.x1(),
                                  bounds.z0() - step, bounds.z0());
                          case SOUTH -> new RectInt(bounds.x0(), bounds.x1(),
                                  bounds.z1(), bounds.z1() + step);
                          case WEST -> new RectInt(bounds.x0() - step, bounds.x0(),
                                  bounds.z0(), bounds.z1());
                          case EAST -> new RectInt(bounds.x1(), bounds.x1() + step,
                                  bounds.z0(), bounds.z1());
                    };
                    CellSet layerCells = CellSet.of(layer);
                    CellSet grown = room.cells().union(layerCells);
                    if (grown.size() > areaMax
                            || !grown.isConnected()
                            || !thinCells(grown).isEmpty()) {
                        continue;
                    }
                    if (!layerCells.difference(floor.allowedFootprint()).isEmpty()
                            || !layerCells.intersection(floor.floorCells()).isEmpty()
                            || !layerCells.intersection(floor.protectedCells()).isEmpty()
                            || !envelopeOf(grown).difference(floor.allowedFootprint()).isEmpty()) {
                        continue;
                    }
                    if (!canShift(floor, room, grown)) {
                        continue;
                    }
                    FloorPlan next = replace(floor, room.withCells(grown));
                    if (!layoutLegal(next)
                            || !gainsDoorWall(floor, next, room.id())) {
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
        if (!envelopeOf(newCells).difference(floor.allowedFootprint()).isEmpty()) {
            return false;
        }
        for (RoomPlan other : floor.rooms()) {
            if (other.id().equals(room.id())) {
                continue;
            }
            if (!newCells.intersection(other.cells()).isEmpty()) {
                return false;
            }
            if (!ring(newCells).intersection(other.cells()).isEmpty()) {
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
        if (!livingFrontWallIsUsable(floor)) {
            throw new AttemptFailed("the entrance front wall is shorter than three cells");
        }
        if (stair.isPresent()) {
            StairReservation reservation = stair.get();
            RoomPlan livingRoom = floor.roomById("living").orElseThrow(
                    () -> new AttemptFailed("no living room"));
            RoomPlan stairRoom = floor.roomById(STAIR_ROOM_ID).orElseThrow(
                    () -> new AttemptFailed("stair room is missing from the floor"));
            if (!reservation.cells().difference(stairRoom.cells()).isEmpty()) {
                throw new AttemptFailed("stair sub-region must lie inside the stair room");
            }
            if (!stairRoom.openRoomIds().contains(livingRoom.id())
                    || !livingRoom.openRoomIds().contains(stairRoom.id())) {
                throw new AttemptFailed(
                        "stair room must share an open edge with the living room");
            }
        }
        for (RoomPlan other : floor.rooms()) {
            if (!other.id().equals(root) && other.area() > livingFloorRoom.area()) {
                throw new AttemptFailed("living room is not the largest room");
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
     * Public rooms have to form one walkable chain rooted at the living room:
     * the door stage opens doors over public-public walls first, so a kitchen
     * that only touches a private room can never be reached without walking
     * through that private room.
     */
    private static Set<String> publicArea(FloorPlan floor) {
        Map<String, RoomPlan> publicRooms = new LinkedHashMap<>();
        for (RoomPlan room : floor.rooms()) {
            if (PUBLIC_TYPES.contains(room.spec().type())) {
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
                if (!doorWalls(floor, currentRoom, other).isEmpty()) {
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

    private static boolean hasThirdEnvelopeAt(
            FloorPlan floor, RoomPlan publicRoom, int x, int z) {
        for (RoomPlan room : floor.rooms()) {
            if (room != publicRoom && room.envelopeCells().contains(x, z)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------- helpers

    private static RoomCommitter.Limits limits(
            RoomRequest request, HouseSize size, int victimPercent, int minSharedWalls) {
        RoomSpec spec = request.spec();
        int minArea = spec.minWidth() * spec.minHeight();
        int maxArea = Math.max(minArea, GroundFloorSizing.areaMax(request.type(), size));
        int minSide = Math.min(spec.minWidth(), spec.minHeight());
        return new RoomCommitter.Limits(
                minArea, maxArea, minSide, victimPercent, minSharedWalls);
    }

    /**
     * Required wall span for a straight stair: the room is {@code treads+4}
     * long (a two-cell landing at each end) and needs one host cell beyond each
     * opening, otherwise a stair entry would face an exterior wall.
     */
    private static int straightRunSpan(
            RoomProgram program, StairKind forcedKindOrNull, Integer forcedTreadCountOrNull) {
        if (forcedKindOrNull == StairKind.SPIRAL) {
            return 0;
        }
        int treads = forcedTreadCountOrNull != null
                ? forcedTreadCountOrNull
                : program.storeyHeight();
        return treads + 4;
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
                    || !ring(cells).intersection(room.cells()).isEmpty()) {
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
            if (!envelopeOf(room.cells()).difference(floor.allowedFootprint()).isEmpty()) {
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
                if (!ring(a.cells()).intersection(b.cells()).isEmpty()
                        || !ring(b.cells()).intersection(a.cells()).isEmpty()) {
                    return false;
                }
            }
        }
        Optional<RoomPlan> livingRoom = floor.roomById("living");
        if (livingRoom.isPresent()) {
            for (RoomPlan other : floor.rooms()) {
                if (!other.id().equals(livingRoom.get().id())
                        && other.area() > livingRoom.get().area()) {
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

    private static CellSet stairRoomCells(FloorPlan floor) {
        // The stair is merged into its host room, so no separate stair room
        // exists to guard against anymore.
        return empty();
    }

    /**
     * Keeps the stair-room door approaches intact: later rooms may not cover
     * the entry wall, the upper wall, or the clear cell behind either wall.
     */
    private static CellSet doorApproach(BoundaryEdge edge) {
        int wallX = edge.x() + edge.side().dx();
        int wallZ = edge.z() + edge.side().dz();
        int behindX = wallX + edge.side().dx();
        int behindZ = wallZ + edge.side().dz();
        return CellSet.of(
                new RectInt(wallX, wallX + 1, wallZ, wallZ + 1),
                new RectInt(behindX, behindX + 1, behindZ, behindZ + 1));
    }

    /**
     * Candidate rectangles are anchored to the host's real boundary cells. For
     * every boundary edge and every one-cell offset along that edge the method
     * yields the gap-1 rectangle (one wall cell between the clear cells).
     */
    private static List<RectInt> adjacentRects(
            RoomPlan host, int width, int height, int minGap, int maxGap) {
        LinkedHashSet<RectInt> out = new LinkedHashSet<>();
        for (BoundaryEdge edge : host.cells().boundaryEdges()) {
            for (int gap = minGap; gap <= maxGap; gap++) {
                switch (edge.side()) {
                    case NORTH -> {
                        int z1 = edge.z() - gap;
                        addHorizontalOffsets(out, edge.x(), z1 - height, z1, width);
                    }
                    case SOUTH -> {
                        int z0 = edge.z() + 1 + gap;
                        addHorizontalOffsets(out, edge.x(), z0, z0 + height, width);
                    }
                    case WEST -> {
                        int x1 = edge.x() - gap;
                        addVerticalOffsets(out, edge.z(), x1 - width, x1, height);
                    }
                    case EAST -> {
                        int x0 = edge.x() + 1 + gap;
                        addVerticalOffsets(out, edge.z(), x0, x0 + width, height);
                    }
                }
            }
        }
        return List.copyOf(out);
    }

    /**
     * Rectangles with a two-cell living-room margin on every side. A spiral ring
     * placed there is fully surrounded by host clear cells, so the wall band in
     * front of the exit opens onto the host instead of empty outdoor space.
     */
    private static List<RectInt> insetRects(RoomPlan host, int width, int height) {
        RectInt bounds = host.bounds().orElseThrow();
        List<RectInt> out = new ArrayList<>();
        for (int x0 = bounds.x0() + 2; x0 + width <= bounds.x1() - 2; x0++) {
            for (int z0 = bounds.z0() + 2; z0 + height <= bounds.z1() - 2; z0++) {
                out.add(new RectInt(x0, x0 + width, z0, z0 + height));
            }
        }
        return out;
    }

    private static void addHorizontalOffsets(
            Set<RectInt> out, int edgeX, int z0, int z1, int width) {
        for (int offset = 0; offset < width; offset++) {
            out.add(new RectInt(edgeX - offset, edgeX - offset + width, z0, z1));
        }
    }

    private static void addVerticalOffsets(
            Set<RectInt> out, int edgeZ, int x0, int x1, int height) {
        for (int offset = 0; offset < height; offset++) {
            out.add(new RectInt(x0, x1, edgeZ - offset, edgeZ - offset + height));
        }
    }

    private static CellSet ring(CellSet cells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                builder.add(new RectInt(x, x + 1, z, z + 1));
            }
        }
        return builder.build().difference(cells);
    }

    /** The one-cell 4-neighbour wall envelope of a clear-cell set. */
    private static CellSet envelopeOf(CellSet cells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            builder.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                builder.add(new RectInt(x, x + 1, z, z + 1));
            }
        }
        return builder.build();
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
                floor.protectedCells().union(extra));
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
            case PORCH, BALCONY -> type.name().toLowerCase(java.util.Locale.ROOT);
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

    private record StairPlacement(
            FloorPlan floor, StairReservation reservation, CellSet stairCells) {
    }

    private record RoomPair(RoomPlan a, RoomPlan b) {
    }

    private static final class AttemptFailed extends RuntimeException {
        private AttemptFailed(String message) {
            super(message);
        }
    }

    /** One house's skew rule: the side of the entry that never joins a room. */
    private record SkewRule(Side side, RectInt root) {
    }

    /**
     * A quarter of the houses keep one side of the entrance free of rooms. The
     * rule is relaxed on later attempts so a tight site still yields a legal
     * layout instead of failing the whole seed.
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
        return skew.side() == Side.WEST
                ? rect.x0() < skew.root().x0()
                : rect.x1() > skew.root().x1();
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

    private static <T> List<T> rotate(List<T> values, int offset) {
        if (values.isEmpty()) {
            return values;
        }
        int shift = Math.floorMod(offset, values.size());
        List<T> out = new ArrayList<>(values.size());
        out.addAll(values.subList(shift, values.size()));
        out.addAll(values.subList(0, shift));
        return out;
    }
}
