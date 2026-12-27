package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigException;
import com.buildgen.config.SpecialRoomTemplate;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePack;
import com.buildgen.style.StylePackRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Registered special-room algorithms. Batch D registers only {@code stair}:
 * the handler selects the style-pack template whose fixed rectangle fits the
 * actual {@link StairKind}, proves it against the real {@link StairReservation}
 * validation, then commits the annex open to its LIVING host.
 *
 * <p>Selection reads the building rule's chance/count, but the template alone
 * owns size, the fixed ground-floor storey, join semantics and the wall
 * overlay. Runtime still reads the real reservation/stair core downstream, so
 * no consumer needs the hardcoded room name.</p>
 */
public final class SpecialRoomHandler {

    /** The only host merge target: the LIVING annex semantics of batch D. */
    private static final String HOST_ROOM_ID = "living";
    private SpecialRoomHandler() {
    }

    /**
     * Validates one loaded template: the kind must be registered and a stair
     * template's fixed size must match one real stair room shape.
     */
    public static void validateTemplate(SpecialRoomTemplate template) {
        Objects.requireNonNull(template, "template");
        if (!SpecialRoomPlan.KIND_STAIR.equals(template.kind())) {
            throw new ConfigException("unknown special room kind '" + template.kind()
                    + "'; supported: " + SpecialRoomPlan.KIND_STAIR);
        }
        StairKind kind = stairKindOf(template);
        if (kind == null) {
            throw new ConfigException("special room template '" + template.id()
                    + "' size " + template.width() + "x" + template.depth()
                    + " fits neither the straight " + straightSize()
                    + " nor the spiral " + spiralSize() + " stair room");
        }
        RoomType expected = kind == StairKind.SPIRAL
                ? RoomType.SPIRAL_STAIR_ROOM : RoomType.STAIR_ROOM;
        if (template.roomType() != null && template.roomType() != expected) {
            throw new ConfigException("special room template '" + template.id()
                    + "' roomType " + template.roomType() + " does not match " + expected);
        }
    }

    /** The stair variant a template's fixed size serves, or null when neither. */
    public static StairKind stairKindOf(SpecialRoomTemplate template) {
        if (template.isSize(straightWidth(), straightDepth())) {
            return StairKind.STRAIGHT;
        }
        if (template.isSize(spiralWidth(), spiralDepth())) {
            return StairKind.SPIRAL;
        }
        return null;
    }

    /** Straight room world size: two cells deep, one tread per storey row plus landings. */
    public static int straightWidth() {
        return SpecialRoomPlan.STRAIGHT_TREADS + 4;
    }

    public static int straightDepth() {
        return 2;
    }

    public static int spiralWidth() {
        return 3;
    }

    public static int spiralDepth() {
        return 5;
    }

    private static String straightSize() {
        return straightDepth() + "x" + straightWidth();
    }

    private static String spiralSize() {
        return spiralWidth() + "x" + spiralDepth();
    }

    /**
     * Resolves the building config's special-room rules against the current
     * style pack. Rules whose chance roll fails are skipped; the template must
     * exist in that pack (unknown ids and cross-pack references fail hard).
     */
    public static List<SpecialRoomPlan> select(
            long seed, StylePack style, Map<String, BuildingConfig.SpecialRoomRule> rules) {
        Objects.requireNonNull(style, "style");
        Objects.requireNonNull(rules, "rules");
        List<SpecialRoomPlan> plans = new ArrayList<>();
        for (Map.Entry<String, BuildingConfig.SpecialRoomRule> entry : rules.entrySet()) {
            BuildingConfig.SpecialRoomRule rule = entry.getValue();
            SpecialRoomTemplate template = style.specialRooms().get(rule.template());
            if (template == null) {
                throw new ConfigException("special room rule '" + entry.getKey()
                        + "' references unknown template '" + rule.template()
                        + "' of style '" + style.id() + "'");
            }
            validateTemplate(template);
            if (!chanceHit(seed, entry.getKey(), rule.chance())) {
                continue;
            }
            StairKind kind = stairKindOf(template);
            plans.add(new SpecialRoomPlan(
                    entry.getKey(), template, kind,
                    SpecialRoomPlan.roomIdFor(template.kind()), rule.count()));
        }
        return plans;
    }

    /** The default lookup used by tests and direct planner calls: every stair variant at 100%. */
    public static List<SpecialRoomPlan> defaultPlans() {
        return defaultPlans(StylePackRegistry.defaultPack());
    }

    public static List<SpecialRoomPlan> defaultPlans(StylePack style) {
        Objects.requireNonNull(style, "style");
        List<SpecialRoomPlan> plans = new ArrayList<>();
        for (Map.Entry<String, SpecialRoomTemplate> entry : style.specialRooms().entrySet()) {
            SpecialRoomTemplate template = entry.getValue();
            if (!SpecialRoomPlan.KIND_STAIR.equals(template.kind())) {
                continue;
            }
            plans.add(new SpecialRoomPlan(
                    entry.getKey(), template, stairKindOf(template),
                    SpecialRoomPlan.roomIdFor(template.kind()), 1));
        }
        return plans;
    }

    private static boolean chanceHit(long seed, String ruleId, int chance) {
        if (chance >= 100) {
            return true;
        }
        if (chance <= 0) {
            return false;
        }
        long value = SeedResolver.derive(seed, "ground.special." + ruleId);
        return Math.floorMod(value, 100L) < chance;
    }

    /**
     * Plans the ground-floor stair annex for one selected template. Returns empty
     * when the template cannot host the current stair kind or no candidate
     * passes the hard checks; the caller then retries the other kind or falls
     * back to a single storey.
     */
    public static Optional<StairPlacement> placeStair(
            FloorPlan floor, RoomProgram program, CellSet site, long attemptSeed,
            SpecialRoomPlan plan, Side skewSide) {
        return placeStair(floor, program, site, attemptSeed, plan, skewSide, java.util.Set.of());
    }

    static Optional<StairPlacement> placeStair(
            FloorPlan floor, RoomProgram program, CellSet site, long attemptSeed,
            SpecialRoomPlan plan, Side skewSide, java.util.Set<Side> occupied) {
        Objects.requireNonNull(floor, "floor");
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(site, "site");
        Objects.requireNonNull(plan, "plan");
        if (!plan.isStair() || plan.stairKind() == null || !plan.canJoin()) {
            return Optional.empty();
        }
        RoomPlan host = floor.roomById(HOST_ROOM_ID).orElse(null);
        if (host == null) {
            return Optional.empty();
        }
        int treads = plan.stairKind() == StairKind.STRAIGHT
                ? SpecialRoomPlan.STRAIGHT_TREADS
                : SpecialRoomPlan.SPIRAL_TREADS;
        RectInt hostBounds = host.bounds().orElseThrow();
        boolean distributed = !plan.template().hostSides().isEmpty();
        List<Side> sides = new ArrayList<>(distributed ? plan.template().hostSides() : List.of(Side.values()));
        new StableRandom(SeedResolver.derive(attemptSeed, "ground.stair.sides."
                + plan.stairKind())).shuffle(sides);
        for (Side placementSide : sides) {
            if (placementSide == skewSide || occupied.contains(placementSide)) {
                continue;
            }
            int run = hostRunLength(hostBounds, placementSide);
            int along = plan.joinRunLength();
            if (run < along) {
                continue;
            }
            // Set back from corners. On a lateral wall the first candidates are at the rear,
            // beyond the main shelf runs, leaving the vestibule and gallery approaches intact.
            int first = distributed ? 1 : 0, last = run - along - first;
            boolean reverse = distributed && (placementSide == Side.WEST || placementSide == Side.EAST
                    || (SeedResolver.derive(attemptSeed, "ground.stair.offset") & 1) == 1);
            for (int index = first; index <= last; index++) {
                int offset = reverse ? last - (index - first) : index;
                RectInt rect = plan.worldRect(hostBounds, placementSide, offset);
                CellSet cells = plan.roomCells(rect, placementSide);
                if (!cells.intersection(host.cells()).isEmpty()
                        || !cells.difference(site).isEmpty()
                        || !ShellBuilder.dilate(cells).difference(site).isEmpty()
                        || !cells.intersection(floor.protectedCells()).isEmpty()
                        || !ShellBuilder.dilate(cells).intersection(floor.protectedCells()).isEmpty()) {
                    continue;
                }
                CellSet contact = plan.contactCells(cells, host.cells(), placementSide);
                if (contact.isEmpty()) {
                    continue;
                }
                StairReservation reservation = reservation(plan, cells, rect, host,
                        placementSide, treads, attemptSeed);
                if (reservation == null) {
                    continue;
                }
                StairPlacement placement = commit(floor, plan, cells, reservation, host,
                        placementSide);
                if (placement != null) {
                    return Optional.of(placement);
                }
            }
        }
        return Optional.empty();
    }

    private static int hostRunLength(RectInt hostBounds, Side placementSide) {
        return placementSide == Side.NORTH || placementSide == Side.SOUTH
                ? hostBounds.width()
                : hostBounds.height();
    }

    /**
     * Builds the reservation from real geometry. The template rectangle has to
     * survive {@link StairReservation}'s own shape validation, so a stale or
     * wrong template size simply yields no reservation.
     */
    private static StairReservation reservation(
            SpecialRoomPlan plan, CellSet cells, RectInt rect, RoomPlan host,
            Side placementSide, int treads, long attemptSeed) {
        Side join = plan.joinWorldSide(placementSide);
        try {
            if (plan.stairKind() == StairKind.STRAIGHT) {
                return straightReservation(cells, rect, host, join, treads);
            }
            return spiralReservation(cells, rect, host, join, treads, attemptSeed,
                    !plan.template().hostSides().isEmpty());
        } catch (IllegalArgumentException rejected) {
            return null;
        }
    }

    private static StairReservation straightReservation(
            CellSet cells, RectInt rect, RoomPlan host, Side join, int treads) {
        if (rect.area() != cells.size()) {
            throw new IllegalArgumentException("straight stair room must fill its template rectangle");
        }
        boolean horizontal = rect.width() > rect.height();
        int doorDepth = horizontal
                ? (join == Side.NORTH ? rect.z0() : rect.z1() - 1)
                : (join == Side.WEST ? rect.x0() : rect.x1() - 1);
        int[] ends = horizontal
                ? new int[] {rect.x0(), rect.x1() - 1}
                : new int[] {rect.z0(), rect.z1() - 1};
        for (int entryEnd : ends) {
            int start = horizontal ? rect.x0() : rect.z0();
            int run = entryEnd == start ? 1 : -1;
            int exitEnd = entryEnd + run * (treads + 3);
            int limit = horizontal ? rect.x1() - 1 : rect.z1() - 1;
            if (exitEnd < start || exitEnd > limit) {
                continue;
            }
            BoundaryEdge entry = horizontal
                    ? new BoundaryEdge(entryEnd, doorDepth, join)
                    : new BoundaryEdge(doorDepth, entryEnd, join);
            BoundaryEdge upper = horizontal
                    ? new BoundaryEdge(exitEnd, doorDepth, join)
                    : new BoundaryEdge(doorDepth, exitEnd, join);
            if (!insideHost(host, cells, entry) || !insideHost(host, cells, upper)) {
                continue;
            }
            return new StairReservation(
                    StairKind.STRAIGHT, host.id(), cells, entry, upper,
                    Optional.empty(), Optional.of(orientationAlong(horizontal, run)), treads);
        }
        throw new IllegalArgumentException("no straight stair entry/exit pair in the template");
    }

    private static StairReservation spiralReservation(
            CellSet cells, RectInt rect, RoomPlan host, Side join, int treads, long attemptSeed,
            boolean directed) {
        RectInt well = switch (join) {
            case NORTH -> new RectInt(rect.x0(), rect.x1(), rect.z1() - spiralWidth(), rect.z1());
            case SOUTH -> new RectInt(rect.x0(), rect.x1(), rect.z0(), rect.z0() + spiralWidth());
            case WEST -> new RectInt(rect.x1() - spiralWidth(), rect.x1(), rect.z0(), rect.z1());
            case EAST -> new RectInt(rect.x0(), rect.x0() + spiralWidth(), rect.z0(), rect.z1());
        };
        CellSet ring = StairFlightPlanner.ringOf(well);
        CellSet strip = cells.difference(ring);
        List<BoundaryEdge> edges = new ArrayList<>(3);
        for (CellSet.Cell cell : strip) {
            if (stripRow(join, rect, cell.x(), cell.z())) {
                edges.add(new BoundaryEdge(cell.x(), cell.z(), join));
            }
        }
        if (edges.size() < 2) {
            throw new IllegalArgumentException("spiral stair room needs two join-side landing cells");
        }
        BoundaryEdge entry;
        BoundaryEdge upper;
        if (!directed) {
            edges.sort(java.util.Comparator.comparingInt(edge -> edge.x() * 31 + edge.z()));
            entry = edges.get(0);
            upper = edges.get(edges.size() - 1);
        } else {
            // Directed templates align entry/exit columns with the actual winding endpoints.
            var orderedRing = StairFlightPlanner.spiralRing(well);
            var turn = StairFlightPlanner.turnFromSeed(attemptSeed);
            int first = StairFlightPlanner.middleRingIndex(join);
            int sign = turn == TurnDirection.CLOCKWISE ? 1 : -1;
            entry = stripEdge(orderedRing.get(first), join, strip);
            upper = stripEdge(orderedRing.get(Math.floorMod(first + sign * 9, 8)), join, strip);
        }
        if (!insideHost(host, cells, entry) || !insideHost(host, cells, upper)) {
            throw new IllegalArgumentException("spiral doors must open into the host");
        }
        return new StairReservation(
                StairKind.SPIRAL, host.id(), cells, entry, upper,
                Optional.of(StairFlightPlanner.turnFromSeed(attemptSeed)),
                Optional.empty(), treads);
    }

    private static BoundaryEdge stripEdge(RectInt ringCell, Side join, CellSet strip) {
        var bounds = strip.bounds().orElseThrow();
        int x = join.dx() < 0 ? bounds.x0() : join.dx() > 0 ? bounds.x1() - 1 : ringCell.x0();
        int z = join.dz() < 0 ? bounds.z0() : join.dz() > 0 ? bounds.z1() - 1 : ringCell.z0();
        return new BoundaryEdge(x, z, join);
    }

    private static boolean stripRow(Side side, RectInt rect, int x, int z) {
        return switch (side) {
            case NORTH -> z == rect.z0();
            case SOUTH -> z == rect.z1() - 1;
            case WEST -> x == rect.x0();
            case EAST -> x == rect.x1() - 1;
        };
    }

    private static Orientation orientationAlong(boolean horizontal, int run) {
        if (horizontal) {
            return Orientation.of(run > 0 ? net.minecraft.core.Direction.EAST
                    : net.minecraft.core.Direction.WEST);
        }
        return Orientation.of(run > 0 ? net.minecraft.core.Direction.SOUTH
                : net.minecraft.core.Direction.NORTH);
    }

    /** True when the edge is an open stair edge whose outward cell is host floor. */
    private static boolean insideHost(RoomPlan host, CellSet stairCells, BoundaryEdge edge) {
        if (!stairCells.contains(edge.x(), edge.z())) {
            return false;
        }
        int x = edge.x() + edge.side().dx();
        int z = edge.z() + edge.side().dz();
        return !stairCells.contains(x, z) && host.cells().contains(x, z);
    }

    private static StairPlacement commit(
            FloorPlan floor, SpecialRoomPlan plan, CellSet cells,
            StairReservation reservation, RoomPlan host, Side placementSide) {
        RoomPlan stairRoom = new RoomPlan(
                plan.roomId(), new RoomSpec(plan.roomType(), 1, 1), false,
                cells, CellSet.of(), Set.of(),
                CellSet.of(), Set.of(host.id()), RoomCeilingPlan.of(cells),
                plan.roomId(), 0, plan.roomStructure());
        CommitResult result = RoomCommitter.tryCommit(
                floor, stairRoom, null,
                new RoomCommitter.Limits(1, Integer.MAX_VALUE, 1, 100, 0));
        if (!result.accepted()) {
            return null;
        }
        RoomPlan committed = result.plan().roomById(plan.roomId()).orElseThrow();
        return new StairPlacement(result.plan(), reservation, committed.cells(), placementSide, plan);
    }

    /** One committed stair annex plus the real reservation and its host side. */
    public record StairPlacement(
            FloorPlan floor,
            StairReservation reservation,
            CellSet stairCells,
            Side placementSide,
            SpecialRoomPlan plan) {
    }
}
