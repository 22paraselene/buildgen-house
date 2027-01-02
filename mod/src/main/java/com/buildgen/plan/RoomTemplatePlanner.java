package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.TokenConnection;
import com.buildgen.config.TokenFacing;
import com.buildgen.config.WallSpec;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialSlot;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Room-scoped template placement ({@code placement.type: "room"}): furniture
 * and other room-placed pieces such as wall torches or wall-mounted items.
 *
 * <p>All room templates share this one mechanism; the template's {@code wall}
 * decides free versus wall-anchored placement (and optional corner contact),
 * its sections anchor the grid layers at storey rows (standing layer or above),
 * and standing blocks and private clearance exclude public paths. Rooms are processed
 * smallest first within each placement type and priority; templates in the same
 * tier follow the room {@code components} order. Every placement keeps the
 * room's doors, stair landings, attic ladder and open
 * public edges mutually reachable.</p>
 */
final class RoomTemplatePlanner implements TemplatePlacements.Strategy {
    private final String type;
    private static final Direction[] HORIZONTAL = {
        Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };
    /** Standing row offset above a storey floor: only these cells block walking. */
    private static final int STANDING_OFFSET = RoomInteriorSupport.STANDING_OFFSET;

    enum Pass { REQUIRED, PREFERRED, NORMAL }

    private static final ThreadLocal<FurnitureMetrics> FURNITURE_METRICS = new ThreadLocal<>();

    record FurnitureCounts(long attempts, long placed, long noFit, long narrowed) {
    }

    /** Counts one triggered rule per room/storey; a narrower candidate counts only after commit. */
    static final class FurnitureMetrics implements AutoCloseable {
        private final FurnitureMetrics previous = FURNITURE_METRICS.get();
        private final Map<Pass, FurnitureCounts> counts = new EnumMap<>(Pass.class);

        FurnitureCounts snapshot(Pass pass) {
            return counts.getOrDefault(pass, new FurnitureCounts(0, 0, 0, 0));
        }

        private void record(Pass pass, int copies, boolean narrowed) {
            var current = snapshot(pass);
            counts.put(pass, new FurnitureCounts(current.attempts() + 1,
                    current.placed() + (copies > 0 ? 1 : 0), current.noFit() + (copies == 0 ? 1 : 0),
                    current.narrowed() + (narrowed ? 1 : 0)));
        }

        @Override
        public void close() {
            if (previous == null) FURNITURE_METRICS.remove();
            else FURNITURE_METRICS.set(previous);
        }
    }

    static FurnitureMetrics measureFurniture() {
        var metrics = new FurnitureMetrics();
        FURNITURE_METRICS.set(metrics);
        return metrics;
    }

    private record FurnitureTask(RoomInteriorSupport.StoreyView view, RoomPlan room,
            ComponentProfile template, ComponentRuleResolver.ResolvedRule rule) {
    }

    private record FurnitureGroup(TemplatePlacements.Strategy strategy, List<ComponentSetting> settings,
            Map<Pass, List<FurnitureTask>> tasks) {
    }

    private record Orientation(int x, int z, Direction wallDir, Direction tangent, int score) {
    }

    private record TokenCell(char glyph, int row, int column, int offset, boolean upperDoor) {
        TokenCell(char glyph, int row, int column, int offset) {
            this(glyph, row, column, offset, false);
        }
    }

    /** Per room and storey. Trial cabinet rows work on copies, never on committed claims. */
    static final class Reservations {
        final Set<Long> solid = new HashSet<>();
        final Set<Long> clear = new HashSet<>();
        final Set<Long> blocked = new HashSet<>();
        CellSet access = CellSet.of();
        AtticSpace attic;
        CellSet low = CellSet.of();
        int usableArea;
        boolean narrowed;

        void include(Reservations part) {
            solid.addAll(part.solid);
            clear.addAll(part.clear);
            blocked.addAll(part.blocked);
            access = access.union(part.access);
        }

        boolean occupied(long xyz) {
            return solid.contains(xyz) || clear.contains(xyz);
        }

        boolean accepts(long xyz, boolean clearance) {
            return !solid.contains(xyz) && (clearance || !clear.contains(xyz));
        }

        boolean reachable(RoomPlan room, CellSet terminals, Reservations part) {
            var targets = terminals.union(access).union(part.access);
            if (terminals.isEmpty()) return targets.isEmpty();
            var remaining = CellSet.builder();
            for (var c : room.cells()) {
                long column = key(c.x(), c.z());
                if (!blocked.contains(column) && !part.blocked.contains(column)) {
                    remaining.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1));
                }
            }
            return terminalsReachable(room, remaining.build(), targets);
        }
    }

    private record LayoutResult(
            List<BlockIntent> intents, Reservations claims,
            int startX, int startZ, int width, Direction inward, Direction tangent) {
        LayoutResult narrowedFrom(int earlierWidth) {
            claims.narrowed |= width < earlierWidth;
            return this;
        }
    }

    /** One committed cabinet run: module tiles plus an optional corner placeholder. */
    private record CabinetRow(List<LayoutResult> parts, int length, int corners,
            boolean turned) {
    }

    RoomTemplatePlanner() {
        this("room");
    }

    RoomTemplatePlanner(String type) {
        this.type = type;
    }

    @Override
    public String type() {
        return type;
    }

    @Override
    public void plan(
            ComponentContext context, List<ComponentSetting> settings, List<BlockIntent> out) {
        planInterior(context, Map.of(type, settings), out);
    }

    static ComponentWorld planInterior(ComponentContext context, Map<String, List<ComponentSetting>> groups,
            List<BlockIntent> out) {
        ComponentWorld world = ComponentWorld.of(out, context.floorY());
        Map<RoomPlan, Reservations> rooms = new IdentityHashMap<>();
        var ordered = new LinkedHashMap<String, FurnitureGroup>();
        for (var group : groups.entrySet()) {
            String type = group.getKey();
            ordered.put(type, new FurnitureGroup(TemplatePlacements.require(type), group.getValue(),
                    new EnumMap<>(Pass.class)));
        }
        collect(context, world, ordered);
        var metrics = FURNITURE_METRICS.get();
        for (Pass pass : Pass.values()) {
            for (var group : ordered.values()) {
                if (group.strategy() instanceof RoomTemplatePlanner planner) {
                    var tasks = group.tasks().get(pass);
                    if (tasks != null) planner.place(context, world, rooms, out, pass, tasks, metrics);
                } else if (pass == Pass.NORMAL) {
                    group.strategy().plan(context, group.settings(), out);
                }
            }
        }
        for (Reservations state : rooms.values()) world.reserveInterior(state.clear);
        return world;
    }

    static boolean requiresFurniture(ComponentContext context, String id) {
        for (int storey = 1; storey <= context.storeyCount(); storey++) {
            var rooms = storey == 1 ? context.ground().floor() : context.upperForLevel(storey).rooms();
            for (RoomPlan room : rooms.rooms()) if (context.rule(room, id, storey).required()) return true;
        }
        return false;
    }

    private static void collect(ComponentContext context, ComponentWorld world, Map<String, FurnitureGroup> groups) {
        Map<String, ComponentProfile> templates = new HashMap<>();
        for (var entry : groups.entrySet()) {
            if (!(entry.getValue().strategy() instanceof RoomTemplatePlanner)) continue;
            String type = entry.getKey();
            var catalog = "cabinet".equals(type)
                    ? context.style().cabinetTemplates() : context.style().furnitureTemplates();
            for (var setting : entry.getValue().settings()) {
                var template = catalog.get(setting.id());
                if (template != null && type.equals(template.placement())) templates.put(setting.id(), template);
            }
        }
        if (templates.isEmpty()) return;
        Map<ComponentProfile, Boolean> legacyBed = new IdentityHashMap<>();
        for (int storey = 1; storey <= context.storeyCount(); storey++) {
            var view = RoomInteriorSupport.storeyView(context, world, storey);
            for (RoomPlan room : view.rooms()) {
                for (String templateId : RoomInteriorSupport.orderedTemplates(context, room, templates::containsKey)) {
                    var rule = context.rule(room, templateId, storey);
                    if (!rule.required() && (!rule.enabled() || rule.chance() == 0 || rule.count().max() == 0)) continue;
                    ComponentProfile template = templates.get(templateId);
                    Pass pass = passFor(template, rule, legacyBed);
                    groups.get(template.placement()).tasks().computeIfAbsent(pass, ignored -> new ArrayList<>())
                            .add(new FurnitureTask(view, room, template, rule));
                }
            }
        }
    }

    private static Pass passFor(ComponentProfile template, ComponentRuleResolver.ResolvedRule rule,
            Map<ComponentProfile, Boolean> legacyBed) {
        if (rule.required()) return Pass.REQUIRED;
        if (rule.preferred()) return Pass.PREFERRED;
        // Only a rule with no declared priority can inherit the bed-pair default.
        if (!rule.priorityExplicit() && "room".equals(template.placement())
                && legacyBed.computeIfAbsent(template, RoomInteriorSupport::hasStandingBedPair)) return Pass.PREFERRED;
        return Pass.NORMAL;
    }

    private void place(ComponentContext context, ComponentWorld world,
            Map<RoomPlan, Reservations> rooms, List<BlockIntent> out, Pass pass,
            List<FurnitureTask> tasks, FurnitureMetrics metrics) {
        RoomPlan previousRoom = null;
        RoomInteriorSupport.StoreyView previousView = null;
        Reservations state = null;
        for (var task : tasks) {
            var view = task.view();
            var room = task.room();
            var template = task.template();
            var rule = task.rule();
            int maxCopies = RoomInteriorSupport.maxCopiesIfTriggered(context, room, template.id(), view.storey(), rule);
            if (maxCopies == 0 && !rule.required()) continue;
            if (room != previousRoom || view != previousView) {
                state = rooms.computeIfAbsent(room, ignored -> new Reservations());
                RoomInteriorSupport.addStandingBlockers(context, world, room, view, state.blocked);
                previousRoom = room;
                previousView = view;
            }
            state.narrowed = false;
            int copies = placeCopies(context, world, out, room, template, view, state, maxCopies);
            if (metrics != null && maxCopies > 0) metrics.record(pass, copies, state.narrowed);
            if (rule.required() && copies < rule.count().min()) {
                throw new PlanValidationException("required_furniture", "room " + room.configRoomId()
                        + " on storey " + view.storey() + " placed " + copies + "/" + rule.count().min()
                        + " required '" + template.id() + "'");
            }
        }
    }

    private int placeCopies(ComponentContext context, ComponentWorld world, List<BlockIntent> out,
            RoomPlan room, ComponentProfile template, RoomInteriorSupport.StoreyView view,
            Reservations state, int limit) {
        if (limit == 0) return 0;
        return switch (type) {
            case "axial_rows" -> placeAxialRows(context, world, out, room, template, view, state, limit);
            case "side_bookwall", "axial_stacks" -> placeShelfBands(context, world, out, room, template,
                    view, state, limit, "side_bookwall".equals(type));
            default -> {
                int copies = 0;
                while (copies < limit && ("axial_front".equals(type)
                        ? placeAxialFront(context, world, out, room, template, view, state)
                        : placeLayout(context, world, out, room, template, view.storeyAnchor(), view.storeyFloor(),
                                view.ceiling(), view.wallCells(), view.terminals().get(room), state))) copies++;
                yield copies;
            }
        };
    }

    private static int placeShelfBands(ComponentContext context, ComponentWorld world, List<BlockIntent> out,
            RoomPlan room, ComponentProfile template, RoomInteriorSupport.StoreyView view, Reservations state,
            int limit, boolean alongWalls) {
        var bounds = room.bounds().orElseThrow();
        int mid = bounds.x0() + bounds.width() / 2;
        int count = 0;
        int first = bounds.z0() + 2;
        int last = bounds.z1() - (alongWalls ? 2 : 3);
        for (int z = first; z < last && count < limit; z++) {
            if (alongWalls && view.storey() >= 2 && (z < bounds.z0() + 3 || z >= bounds.z1() - 3)) continue;
            for (int side : new int[]{-1, 1}) {
                int x = alongWalls ? (side < 0 ? bounds.x0() : bounds.x1() - 1) : mid + side * 2;
                Direction facing = (side < 0) == alongWalls ? Direction.EAST : Direction.WEST;
                if (alongWalls && !solidLowWall(world, context, view, x - facing.getStepX(), z, 2)) continue;
                var target = axialCandidate(context, world, room, template, view, state, x, z,
                        facing, Direction.SOUTH, alongWalls ? 1 : 2);
                if (target != null) {
                    commitResult(target, out, world, state);
                    if (alongWalls && ++count == limit) return count;
                    if (!alongWalls) count = 1;
                }
            }
            if (!alongWalls && count > 0) return count;
        }
        return count;
    }

    private static int placeAxialRows(ComponentContext context, ComponentWorld world, List<BlockIntent> out,
            RoomPlan room, ComponentProfile template, RoomInteriorSupport.StoreyView view, Reservations state, int limit) {
        var r = room.bounds().orElseThrow();
        if (r.width() % 2 == 0 || r.width() < 7) return 0;
        int mid = r.x0() + r.width() / 2;
        int width = (r.width() - 5) / 2;
        var terminals = view.terminals().get(room);
        // A transverse route at a side arch must reach the center aisle without weaving between seats.
        var crossAisles = new HashSet<Integer>();
        for (var p : terminals) if (p.x() == r.x0() || p.x() == r.x1() - 1) crossAisles.add(p.z());
        int first = r.z0() + 2, end = r.z1() - 5;
        long even = java.util.stream.IntStream.iterate(first, z -> z < end, z -> z + 2)
                .filter(z -> !crossAisles.contains(z)).count();
        long odd = java.util.stream.IntStream.iterate(first + 1, z -> z < end, z -> z + 2)
                .filter(z -> !crossAisles.contains(z)).count();
        int count = 0;
        for (int z = first + (odd > even ? 1 : 0); z < end && count < limit; z += 2) {
            if (crossAisles.contains(z)) continue;
            var trial = new Reservations();
            trial.include(state);
            var left = axialCandidate(context, world, room, template, view, trial, mid - 1 - width, z, Direction.SOUTH, width);
            if (left == null || left.width() != width) continue;
            trial.include(left.claims());
            var right = axialCandidate(context, world, room, template, view, trial, mid + 2, z, Direction.SOUTH, width);
            if (right == null || right.width() != width) continue;
            commitResult(left, out, world, state);
            commitResult(right, out, world, state);
            count++;
        }
        return count;
    }

    private static boolean placeAxialFront(ComponentContext context, ComponentWorld world, List<BlockIntent> out,
            RoomPlan room, ComponentProfile template, RoomInteriorSupport.StoreyView view, Reservations state) {
        var r = room.bounds().orElseThrow();
        int mid = r.x0() + r.width() / 2;
        List<Orientation> positions = new ArrayList<>();
        if (template.wall() != null && template.wall().anchored()) {
            for (int z = r.z1() - 4; z >= Math.max(r.z0(), r.z1() - 7); z--) {
                for (Direction facing : List.of(Direction.WEST, Direction.EAST)) {
                    int x = facing == Direction.WEST ? r.x1() - 1 : r.x0();
                    positions.add(new Orientation(x, z, facing, Direction.SOUTH, 0));
                }
            }
        } else {
            for (int z = r.z1() - 2; z >= Math.max(r.z0(), r.z1() - 5); z--) {
                for (int x : new int[]{mid + 2, mid - 3}) {
                    positions.add(new Orientation(x, z, Direction.SOUTH, Direction.EAST, 0));
                }
            }
        }
        // Exhaust the normal positions for a complete layout before trying a smaller one.
        int earlierWidth = 0;
        for (var width : orderedVariants(context, room, template, view.storeyAnchor(),
                view.storeyFloor(), room.cells().size(), false, 0)) {
            if (width.width() > 2) continue;
            for (var position : positions) {
                var result = placeTemplate(context, world, room, template, view.storeyAnchor(), view.storeyFloor(),
                        view.ceiling(), view.wallCells(), view.terminals().get(room), state, position, true,
                        List.of(width));
                if (result == null) continue;
                commitResult(result.narrowedFrom(earlierWidth), out, world, state);
                return true;
            }
            earlierWidth = Math.max(earlierWidth, width.width());
        }
        return false;
    }

    private static LayoutResult axialCandidate(ComponentContext context, ComponentWorld world, RoomPlan room,
            ComponentProfile template, RoomInteriorSupport.StoreyView view, Reservations state,
            int x, int z, Direction facing, int width) {
        return axialCandidate(context, world, room, template, view, state, x, z, facing, Direction.EAST, width);
    }

    private static LayoutResult axialCandidate(ComponentContext context, ComponentWorld world, RoomPlan room,
            ComponentProfile template, RoomInteriorSupport.StoreyView view, Reservations state,
            int x, int z, Direction facing, Direction tangent, int width) {
        return placeTemplate(context, world, room, template, view.storeyAnchor(), view.storeyFloor(), view.ceiling(),
                view.wallCells(), view.terminals().get(room), state, new Orientation(x, z, facing,
                        tangent, 0), true, 0, width);
    }

    private static void commitResult(
            LayoutResult result, List<BlockIntent> out, ComponentWorld world,
            Reservations state) {
        for (BlockIntent intent : result.intents()) {
            out.add(intent);
            world.put(intent);
        }
        state.include(result.claims());
        state.narrowed |= result.claims().narrowed;
    }

    /**
     * Current modular cabinets are one-row tiles: distance 0 on a plain wall
     * without corner predicates. Other cabinet layouts keep single-candidate
     * placement.
     */
    private static boolean tilesCabinetRow(ComponentProfile template) {
        if (!"cabinet".equals(template.placement())) {
            return false;
        }
        WallSpec wall = template.wall();
        return wall != null && wall.anchored()
                && wall.distanceCandidates().equals(List.of(0))
                && wall.corner().isEmpty();
    }

    /**
     * Plans a bounded modular cabinet run. Eligible wall-run starts are tried
     * as candidates; the chosen row keeps adding tiles until the next tile no
     * longer fits or {@code length.max} is reached. At a convex room corner
     * that is still below the cap the run turns onto the next wall, with an
     * optional reserved placeholder column at the shared corner.
     */
    private static CabinetRow planCabinetRow(
            ComponentContext context, ComponentWorld world, RoomPlan room,
            ComponentProfile template, ComponentProfile.Anchor storeyAnchor,
            int storeyFloor, int ceiling, CellSet wallCells, CellSet terminals,
            Reservations state) {
        ColorPlan colorPlan = context.colorPlan();
        ColorPlan.Snapshot base = colorPlan.snapshot();
        CabinetRow best = null;
        ColorPlan.Snapshot bestColors = null;
        for (Orientation start : cabinetStarts(context, world, room, wallCells,
                storeyFloor, ceiling, state, template)) {
            boolean placeholder = !template.length().perpendicular() && template.cornerTurn()
                    && template.cornerPlaceholder() != null;
            boolean[] modes = placeholder ? new boolean[] {false, true}
                    : new boolean[] {false};
            for (boolean reserveCorner : modes) {
                CabinetRow row = buildCabinetRow(context, world, room, template,
                        storeyAnchor, storeyFloor, ceiling, wallCells, terminals,
                        state, start, reserveCorner, base);
                if (row != null) {
                    // A straight divider cannot turn or touch a wall at its reserved tip.
                    // No equal-length candidate can contain more than one module per column.
                    if (template.length().perpendicular() && row.length() == template.length().max()
                            && row.parts().size() == row.length()) return row;
                    if (betterCabinetRow(row, best)) {
                        best = row;
                        bestColors = colorPlan.snapshot();
                    }
                    colorPlan.restore(base);
                }
            }
        }
        if (best == null) {
            colorPlan.restore(base);
            return null;
        }
        colorPlan.restore(bestColors);
        return best;
    }

    private static boolean betterCabinetRow(CabinetRow candidate, CabinetRow current) {
        if (current == null) {
            return true;
        }
        if (candidate.length() != current.length()) {
            return candidate.length() > current.length();
        }
        if (candidate.corners() != current.corners()) {
            return candidate.corners() > current.corners();
        }
        if (candidate.turned() != current.turned()) {
            return candidate.turned();
        }
        return candidate.parts().size() > current.parts().size();
    }

    /**
     * Start candidates are the available beginnings of straight wall runs in
     * both tangent directions. Starting in the middle would only produce a
     * shorter suffix, so the previous same-wall column must be unavailable.
     */
    private static List<Orientation> cabinetStarts(
            ComponentContext context, ComponentWorld world, RoomPlan room,
            CellSet wallCells, int storeyFloor, int ceiling, Reservations state,
            ComponentProfile template) {
        List<Orientation> starts = new ArrayList<>();
        for (CellSet.Cell cell : room.cells()) {
            for (Direction wallDir : HORIZONTAL) {
                int behindX = cell.x() - wallDir.getStepX();
                int behindZ = cell.z() - wallDir.getStepZ();
                if (!wallCells.contains(behindX, behindZ)) {
                    continue;
                }
                if (template.length().perpendicular()) {
                    Direction side = wallDir.getClockWise();
                    // A divider leaves the wall between two sides of the room.
                    if (!room.cells().contains(cell.x() + side.getStepX(), cell.z() + side.getStepZ())
                            || !room.cells().contains(cell.x() - side.getStepX(), cell.z() - side.getStepZ())
                            || (template.windowPolicy() == ComponentProfile.WindowPolicy.AVOID
                                && windowAt(world, behindX, behindZ, storeyFloor, ceiling))) continue;
                    starts.add(new Orientation(cell.x(), cell.z(), side, wallDir, 0));
                    starts.add(new Orientation(cell.x(), cell.z(), side.getOpposite(), wallDir, 0));
                    continue;
                }
                for (Direction tangent : new Direction[] {
                        wallDir.getClockWise(), wallDir.getCounterClockWise()}) {
                    int px = cell.x() - tangent.getStepX();
                    int pz = cell.z() - tangent.getStepZ();
                    boolean previousWall = room.cells().contains(px, pz)
                            && wallCells.contains(px - wallDir.getStepX(),
                                    pz - wallDir.getStepZ());
                    boolean previousFree = previousWall
                            && world.get(local(context, px, storeyFloor + 1, pz)) == null
                            && !state.occupied(key3(px, storeyFloor + 1, pz));
                    if (previousFree) {
                        continue;
                    }
                    starts.add(new Orientation(cell.x(), cell.z(), wallDir, tangent, 0));
                }
            }
        }
        return starts;
    }

    private static CabinetRow buildCabinetRow(
            ComponentContext context, ComponentWorld world, RoomPlan room,
            ComponentProfile template, ComponentProfile.Anchor storeyAnchor,
            int storeyFloor, int ceiling, CellSet wallCells, CellSet terminals,
            Reservations state, Orientation start,
            boolean reserveCorner, ColorPlan.Snapshot base) {
        ColorPlan colorPlan = context.colorPlan();
        boolean divider = template.length().perpendicular();
        int[] corner = divider ? null : wallRunEnd(room, wallCells, start);
        boolean turnEligible = !divider && template.cornerTurn()
                && canTurn(room, wallCells, start, corner);
        if (reserveCorner && !turnEligible) {
            colorPlan.restore(base);
            return null;
        }
        boolean reserve = reserveCorner && turnEligible;
        int minLength = template.length().min();
        int maxLength = template.length().max();
        String owner = "component." + template.id();
        List<ComponentPlacement.StoreySpan> spans = List.of(
                new ComponentPlacement.StoreySpan(storeyAnchor, storeyFloor, ceiling));
        Reservations trial = new Reservations();
        trial.include(state);
        trial.attic = state.attic;
        trial.low = state.low;
        trial.usableArea = state.usableArea;
        if (reserve) {
            for (int y = storeyFloor + 1; y < ceiling; y++) {
                long position = key3(corner[0], y, corner[1]);
                if (trial.occupied(position)) {
                    colorPlan.restore(base);
                    return null;
                }
                trial.solid.add(position);
            }
            // The placeholder always writes at least the standing row.
            trial.blocked.add(key(corner[0], corner[1]));
        }
        List<LayoutResult> modules = new ArrayList<>();
        Direction startInward = start.wallDir();
        Direction startTangent = start.tangent();
        Direction frameInward = startInward;
        Direction frameTangent = startTangent;
        LayoutResult previous = null;
        int moduleColumns = 0;
        int step = 0;
        boolean turned = false;
        boolean placeholderWritten = false;
        boolean immediateTurn = reserve && start.x() == corner[0]
                && start.z() == corner[1];
        if (!immediateTurn) {
            int remaining = maxLength - (reserve ? 1 : 0);
            LayoutResult first = placeTemplate(context, world, room, template,
                    storeyAnchor, storeyFloor, ceiling, wallCells, terminals,
                    trial, start, divider || state.attic != null, 0, remaining);
            if (first == null) {
                colorPlan.restore(base);
                return null;
            }
            modules.add(first);
            trial.include(first.claims());
            previous = first;
            moduleColumns += first.width();
            step = 1;
        }
        while (true) {
            int remaining = maxLength - (moduleColumns + (reserve ? 1 : 0));
            if (remaining <= 0) {
                break;
            }
            if (previous != null) {
                int cursorX = previous.startX()
                        + previous.tangent().getStepX() * previous.width();
                int cursorZ = previous.startZ()
                        + previous.tangent().getStepZ() * previous.width();
                Orientation cursor = new Orientation(cursorX, cursorZ,
                        frameInward, frameTangent, 0);
                LayoutResult straight = placeTemplate(context, world, room, template,
                        storeyAnchor, storeyFloor, ceiling, wallCells, terminals,
                        trial, cursor, true, step, remaining);
                if (straight != null) {
                    modules.add(straight);
                    trial.include(straight.claims());
                    previous = straight;
                    moduleColumns += straight.width();
                    step++;
                    continue;
                }
            }
            // Straight extension stopped. It may turn only when the row has
            // reached the wall corner, still has budget and has not turned yet.
            if (!template.cornerTurn() || turned || !turnEligible) {
                break;
            }
            boolean atCorner;
            if (reserve) {
                if (previous == null) {
                    atCorner = start.x() == corner[0] && start.z() == corner[1];
                } else {
                    int nextX = previous.startX()
                            + startTangent.getStepX() * previous.width();
                    int nextZ = previous.startZ()
                            + startTangent.getStepZ() * previous.width();
                    atCorner = nextX == corner[0] && nextZ == corner[1];
                }
            } else {
                if (previous == null) {
                    break;
                }
                int endX = previous.startX()
                        + startTangent.getStepX() * (previous.width() - 1);
                int endZ = previous.startZ()
                        + startTangent.getStepZ() * (previous.width() - 1);
                atCorner = endX == corner[0] && endZ == corner[1];
            }
            if (!atCorner) {
                break;
            }
            Direction nextInward = startTangent.getOpposite();
            Direction nextTangent = startInward;
            if (reserve) {
                placeholderWritten = true;
            }
            int afterX = corner[0] + nextTangent.getStepX();
            int afterZ = corner[1] + nextTangent.getStepZ();
            Orientation afterCursor = new Orientation(afterX, afterZ,
                    nextInward, nextTangent, 0);
            int afterRemaining = maxLength - (moduleColumns + (reserve ? 1 : 0));
            LayoutResult after = placeTemplate(context, world, room, template,
                    storeyAnchor, storeyFloor, ceiling, wallCells, terminals,
                    trial, afterCursor, true, step, afterRemaining);
            if (after == null) {
                if (reserve) {
                    colorPlan.restore(base);
                    return null;
                }
                break;
            }
            modules.add(after);
            trial.include(after.claims());
            previous = after;
            moduleColumns += after.width();
            step++;
            turned = true;
            frameInward = nextInward;
            frameTangent = nextTangent;
        }
        if (modules.isEmpty()) {
            colorPlan.restore(base);
            return null;
        }
        int totalLength = moduleColumns + (placeholderWritten ? 1 : 0);
        if (totalLength < minLength || totalLength > maxLength) {
            colorPlan.restore(base);
            return null;
        }
        LayoutResult placeholder = null;
        if (placeholderWritten) {
            placeholder = cornerPlaceholderResult(context, world, template, room, corner,
                    startInward, startTangent, modules, storeyAnchor, storeyFloor,
                    storeyFloor + 1 + columnHeight(state, corner[0], corner[1],
                            ceiling - storeyFloor - 1, template.length().stack()), spans, owner);
            if (placeholder == null) {
                colorPlan.restore(base);
                return null;
            }
        }
        int corners = turned ? 1 : 0;
        if (wallCells.contains(start.x() - startTangent.getStepX(),
                start.z() - startTangent.getStepZ())) {
            corners++;
        }
        if (previous != null) {
            int endX = previous.startX()
                    + previous.tangent().getStepX() * (previous.width() - 1);
            int endZ = previous.startZ()
                    + previous.tangent().getStepZ() * (previous.width() - 1);
            if (wallCells.contains(endX + previous.tangent().getStepX(),
                    endZ + previous.tangent().getStepZ())) {
                corners++;
            }
        }
        if (divider) {
            int x = start.x() + startTangent.getStepX() * moduleColumns;
            int z = start.z() + startTangent.getStepZ() * moduleColumns;
            var passage = modules.getLast().claims();
            passage.clear.add(key3(x, storeyFloor + 1, z));
            passage.clear.add(key3(x, storeyFloor + 2, z));
            if (!terminals.isEmpty()) passage.access = passage.access.union(unit(x, z));
        }
        List<LayoutResult> parts = new ArrayList<>(modules);
        if (placeholder != null) {
            parts.add(placeholder);
        }
        return new CabinetRow(List.copyOf(parts), totalLength, corners, turned);
    }

    private static int[] wallRunEnd(
            RoomPlan room, CellSet wallCells, Orientation start) {
        int x = start.x();
        int z = start.z();
        while (true) {
            int nx = x + start.tangent().getStepX();
            int nz = z + start.tangent().getStepZ();
            if (!room.cells().contains(nx, nz)
                    || !wallCells.contains(nx - start.wallDir().getStepX(),
                            nz - start.wallDir().getStepZ())) {
                return new int[] {x, z};
            }
            x = nx;
            z = nz;
        }
    }

    /** A turn needs a convex corner and at least one cell along the next wall. */
    private static boolean canTurn(
            RoomPlan room, CellSet wallCells, Orientation start, int[] corner) {
        Direction nextInward = start.tangent().getOpposite();
        Direction nextTangent = start.wallDir();
        int nx = corner[0] + nextTangent.getStepX();
        int nz = corner[1] + nextTangent.getStepZ();
        return room.cells().contains(nx, nz)
                && wallCells.contains(corner[0] - nextInward.getStepX(),
                        corner[1] - nextInward.getStepZ())
                && wallCells.contains(nx - nextInward.getStepX(),
                        nz - nextInward.getStepZ());
    }

    private static LayoutResult cornerPlaceholderResult(
            ComponentContext context, ComponentWorld world, ComponentProfile template, RoomPlan room,
            int[] corner, Direction inward, Direction tangent,
            List<LayoutResult> modules, ComponentProfile.Anchor storeyAnchor,
            int storeyFloor, int ceiling, List<ComponentPlacement.StoreySpan> spans,
            String owner) {
        if (ceiling <= storeyFloor + 1) return null;
        java.util.TreeSet<Integer> rows = new java.util.TreeSet<>();
        rows.add(storeyFloor + 1);
        if (template.cornerFill()) {
            for (LayoutResult module : modules) {
                for (BlockIntent intent : module.intents()) {
                    if ("minecraft:air".equals(intent.state().id())) {
                        continue;
                    }
                    int y = intent.pos().y() + context.floorY();
                    if (y >= storeyFloor + 1 && y < ceiling) {
                        rows.add(y);
                    }
                }
            }
        }
        char glyph = template.cornerPlaceholder();
        ComponentPlacement placement = new ComponentPlacement(room,
                corner[0], corner[1], inward, tangent, inward.getOpposite(), 1,
                spans, false, "", owner);
        TokenStateResolver resolver = new TokenStateResolver(context, template);
        List<BlockIntent> intents = new ArrayList<>();
        Reservations claims = new Reservations();
        if (!room.cells().contains(corner[0], corner[1])) {
            return null;
        }
        if (template.windowPolicy() == ComponentProfile.WindowPolicy.AVOID) {
            // The placeholder writes the shared corner cell; it must keep clear
            // of window columns on either wall meeting at the corner as well as
            // any interior curtain/glass cell occupying that corner.
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (Math.abs(dx) + Math.abs(dz) > 1) {
                        continue;
                    }
                    if (windowAt(world, corner[0] + dx, corner[1] + dz,
                            storeyFloor, ceiling)) {
                        return null;
                    }
                }
            }
        }
        for (int y : rows) {
            // The placeholder is written after module validation, so it must
            // re-check the shared world: an earlier component (e.g. chimney AIR
            // shafts) already owning this corner column makes the whole row
            // candidate invalid instead of writing an equal-priority conflict.
            if (world.get(local(context, corner[0], y, corner[1])) != null) {
                return null;
            }
            BlockSpec state = resolver.state(template.actionAt(glyph), glyph,
                    placement, Map.of(), "corner." + corner[0] + "." + corner[1] + "." + y);
            if (state == null || "minecraft:air".equals(state.id())) {
                return null;
            }
            String lootTable = containerLoot(context, template, state);
            intents.add(new BlockIntent(local(context, corner[0], y, corner[1]),
                    state, owner, HouseBlockPlanner.COMPONENT_PRIORITY, false, lootTable));
            claims.solid.add(key3(corner[0], y, corner[1]));
            if (y == storeyFloor + STANDING_OFFSET) {
                claims.blocked.add(key(corner[0], corner[1]));
            }
        }
        return new LayoutResult(intents, claims,
                corner[0], corner[1], 1, inward, tangent);
    }

    /** Pick the first fitting purpose, then share all access and clearance claims with its extras. */
    static void furnishAttic(ComponentContext context, ComponentWorld world, List<BlockIntent> out,
            AtticSpace space, CellSet region, CellSet landings, int ceilingLimit) {
        CellSet.Cell start = region.iterator().next();
        String name = "attic_" + start.x() + "_" + start.z();
        RoomSpec spec = new RoomSpec(RoomType.STORAGE, 1, 1);
        RoomPlan room = new RoomPlan(name, spec, false, region, landings, Set.of(), CellSet.of());
        Reservations state = new Reservations();
        state.attic = space;
        state.usableArea = region.size() - landings.size();
        for (var cell : region) {
            if (space.columns().get(new RoofPlan.Column(cell.x(), cell.z())).step()
                    && !landings.contains(cell.x(), cell.z())) state.usableArea--;
        }
        var anchor = context.twoStorey() ? ComponentProfile.Anchor.STOREY_2 : ComponentProfile.Anchor.STOREY_1;
        for (var purpose : context.config().roof().atticRooms()) {
            var template = atticTemplate(context, purpose.template());
            if (!placeLayout(context, world, out, room, template, anchor, context.roofY(),
                    ceilingLimit, CellSet.of(), landings, state)) continue;
            if (purpose.furniture().isEmpty()) break;

            // The one-high fringe can hold objects but must never join the walking graph.
            CellSet.Builder low = CellSet.builder();
            for (var cell : region.ring4()) {
                var column = space.columns().get(new RoofPlan.Column(cell.x(), cell.z()));
                if (column != null && column.clearance() == 1) {
                    low.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
                    state.blocked.add(key(cell.x(), cell.z()));
                }
            }
            state.low = low.build();
            RoomPlan expanded = new RoomPlan(name, spec, false, region.union(state.low),
                    landings, Set.of(), CellSet.of());
            for (var extra : purpose.furniture()) {
                int copies = Math.min(extra.count(), state.usableArea / extra.areaPerCopy());
                if (copies == 0 || !RoomInteriorSupport.rollTokenChance(context, extra.chance(),
                        name + "." + purpose.template() + "." + extra.template())) continue;
                var profile = atticTemplate(context, extra.template());
                for (int i = 0; i < copies; i++) {
                    if (!placeLayout(context, world, out, extra.allowLow() ? expanded : room,
                            profile, anchor, context.roofY(), ceilingLimit, CellSet.of(), landings, state)) break;
                }
            }
            break;
        }
        world.reserveInterior(state.clear);
    }

    private static ComponentProfile atticTemplate(ComponentContext context, String id) {
        var profile = context.style().furnitureTemplates().get(id);
        if (profile == null) profile = context.style().cabinetTemplates().get(id);
        if (profile == null) {
            throw new com.buildgen.config.ConfigException("missing roof.atticRooms template: " + id);
        }
        return profile;
    }

    private static boolean placeLayout(ComponentContext context, ComponentWorld world,
            List<BlockIntent> out, RoomPlan room, ComponentProfile template,
            ComponentProfile.Anchor anchor, int floor, int ceiling, CellSet walls,
            CellSet terminals, Reservations state) {
        if (template.length() == null) {
            LayoutResult result = placeTemplate(context, world, room, template, anchor, floor,
                    ceiling, walls, terminals, state, null, false, 0, Integer.MAX_VALUE);
            if (result == null) return false;
            commitResult(result, out, world, state);
            if (tilesCabinetRow(template)) {
                LayoutResult previous = result;
                for (int step = 1; ; step++) {
                    int nextX = previous.startX()
                            + previous.tangent().getStepX() * previous.width();
                    int nextZ = previous.startZ()
                            + previous.tangent().getStepZ() * previous.width();
                    Orientation cursor = new Orientation(nextX, nextZ,
                            previous.inward(), previous.tangent(), 0);
                    LayoutResult next = placeTemplate(context, world, room, template,
                            anchor, floor, ceiling,
                            walls, terminals,
                            state, cursor, true, step,
                            Integer.MAX_VALUE);
                    if (next == null) {
                        break;
                    }
                    commitResult(next, out, world, state);
                    previous = next;
                }
            }
            return true;
        }
        if (state.attic != null) {
            // A region can also end at a hatch, chimney or void. Only anchor to real roof blocks.
            var boundary = CellSet.builder();
            for (var cell : room.cells().ring4()) {
                int x = cell.x(), z = cell.z();
                for (int dy = 1; dy <= 2; dy++) {
                    var block = world.get(local(context, x, floor + dy, z));
                    if (block != null && (block.owner().equals("roof") || block.owner().equals("roof.upper"))) {
                        boundary.add(new RectInt(x, x + 1, z, z + 1));
                        break;
                    }
                }
            }
            walls = boundary.build();
        }
        CabinetRow row = planCabinetRow(context, world, room, template, anchor, floor,
                ceiling, walls, terminals, state);
        if (row == null) return false;
        for (LayoutResult part : row.parts()) commitResult(part, out, world, state);
        return true;
    }

    private static LayoutResult placeTemplate(
            ComponentContext context, ComponentWorld world, RoomPlan room,
            ComponentProfile template, ComponentProfile.Anchor storeyAnchor,
            int storeyFloor, int ceilingLimit, CellSet wallCells, CellSet terminals,
            Reservations state, Orientation forcedOrientation,
            boolean alignToCursor, int variantRoundOffset, int maxWidth) {
        boolean cabinet = "cabinet".equals(template.placement());
        int roomArea = state.attic == null ? room.cells().size() : state.usableArea;
        var variants = orderedVariants(context, room, template, storeyAnchor, storeyFloor, roomArea,
                cabinet, variantRoundOffset);
        if (maxWidth < Integer.MAX_VALUE) variants = variants.stream().filter(v -> v.width() <= maxWidth).toList();
        return placeTemplate(context, world, room, template, storeyAnchor, storeyFloor, ceilingLimit, wallCells,
                terminals, state, forcedOrientation, alignToCursor, variants);
    }

    private static LayoutResult placeTemplate(
            ComponentContext context, ComponentWorld world, RoomPlan room,
            ComponentProfile template, ComponentProfile.Anchor storeyAnchor,
            int storeyFloor, int ceilingLimit, CellSet wallCells, CellSet terminals,
            Reservations state, Orientation forcedOrientation,
            boolean alignToCursor, List<ComponentProfile.WidthProfile> variants) {
        int standingY = storeyFloor + STANDING_OFFSET;
        CellSet doorColumns = world.doorColumns(storeyFloor, ceilingLimit);
        String owner = "component." + template.id();
        WallSpec wall = template.wall();
        boolean divider = template.length() != null && template.length().perpendicular();
        boolean anchored = !divider && wall != null && wall.anchored();
        List<Integer> distances = anchored ? wall.distanceCandidates() : List.of(0);
        List<WallSpec.CornerGap> corners = anchored ? wall.corner() : List.of();
        List<Orientation> orientations = forcedOrientation == null
                ? orientations(room) : List.of(forcedOrientation);
        List<ComponentPlacement.StoreySpan> stateSpans = List.of(
                new ComponentPlacement.StoreySpan(storeyAnchor, storeyFloor, ceilingLimit));
        int roomArea = state.attic == null ? room.cells().size() : state.usableArea;
        if (!state.low.isEmpty() && forcedOrientation == null) {
            orientations.sort(Comparator.comparing(o -> !state.low.contains(o.x(), o.z())));
        }
        ColorPlan colorPlan = context.colorPlan();
        ColorPlan.Snapshot colorStart = colorPlan.snapshot();
        colorPlan.beginGroup();
        boolean cabinet = "cabinet".equals(template.placement());
        int earlierWidth = 0;
        for (ComponentProfile.WidthProfile width : variants) {
            int precedingWidth = earlierWidth;
            earlierWidth = Math.max(earlierWidth, width.width());
            // Area gating turns the ordered width fallback into a size tier:
            // a large layout can be limited to large rooms while a smaller
            // layout stays available as the fallback for the rest.
            if (!width.acceptsArea(roomArea)) {
                continue;
            }
            // Color choices made while trying one size variant are rolled back
            // unless that variant actually places, so a failed big tier never
            // consumes the house color budget.
            ColorPlan.Snapshot widthStart = colorPlan.snapshot();
            int originCol = template.originColumn() == null
                    ? (width.width() - 1) / 2
                    : Math.min(template.originColumn(), width.width() - 1);
            TokenStateResolver resolver = new TokenStateResolver(context, template);
            List<ComponentProfile.SectionSpec> sections =
                    storeySections(width, storeyAnchor);
            if (sections.isEmpty() || ComponentProfileRenderer.hasAbortingToken(sections, resolver)) {
                colorPlan.restore(widthStart);
                continue;
            }
            List<TokenCell> cells = new ArrayList<>();
            for (Map.Entry<Integer, List<ComponentProfile.SectionSpec>> authored
                    : ComponentProfileRenderer.furnitureRows(width, storeyAnchor).entrySet()) {
                for (ComponentProfile.SectionSpec section : authored.getValue()) {
                    for (int row = 0; row < section.grid().size(); row++) {
                        String line = section.grid().get(row);
                        for (int col = 0; col < line.length(); col++) {
                            char glyph = line.charAt(col);
                            if (glyph == '.' || glyph == ' ') {
                                continue;
                            }
                            ComponentProfile.TokenAction action = template.actionAt(glyph);
                            if (action.kind() == ComponentProfile.TokenKind.NONE
                                    || !resolver.available(action, action.required())) {
                                continue;
                            }
                            cells.add(new TokenCell(glyph, row, col, authored.getKey()));
                        }
                    }
                }
            }
            if (cabinet) {
                // A door token without a half occupies y and y+1 of the same
                // grid cell. Add the upper cell to the footprint so clearance,
                // reserved cells and written intents all cover both halves.
                List<TokenCell> original = new ArrayList<>(cells);
                boolean roomForUpper = true;
                for (TokenCell cell : original) {
                    ComponentProfile.TokenAction action = template.actionAt(cell.glyph());
                    if (action.kind() == ComponentProfile.TokenKind.DOOR
                            && action.half() == null) {
                        if (storeyFloor + cell.offset() + 1 >= ceilingLimit) {
                            roomForUpper = false;
                            break;
                        }
                        cells.add(new TokenCell(cell.glyph(), cell.row(), cell.column(),
                                cell.offset() + 1, true));
                    }
                }
                if (!roomForUpper) {
                    colorPlan.restore(widthStart);
                    continue;
                }
            }
            if (cells.isEmpty()) {
                colorPlan.restore(widthStart);
                continue;
            }
            int[] tangentRange = tangentRange(cells, originCol);
            // Necessary-condition prefilter: skip a variant whose footprint
            // cannot fit in the room's bounding box at all, so an oversized
            // fallback tier costs O(cells) instead of a full candidate sweep.
            boolean bboxFits = bboxCanFit(room, anchored, wall, cells, originCol);
            if (!bboxFits) {
                colorPlan.restore(widthStart);
                continue;
            }
            Map<Long, ComponentProfile.BoxShape> boxShapes = boxShapes(cells);
            List<AutoBlockProperties.Cell> autoCells = new ArrayList<>();
            for (TokenCell cell : cells) {
                if (cell.upperDoor()) {
                    continue;
                }
                autoCells.add(new AutoBlockProperties.Cell(cell.offset(), cell.row(),
                        cell.column(), template.actionAt(cell.glyph()),
                        resolver.blockId(cell.glyph())));
            }
            Map<Long, Map<String, String>> autoProps = AutoBlockProperties.resolve(autoCells);
            int cornerChoices = corners.isEmpty() ? 1 : corners.size();
            for (int gap : distances) {
                for (int ci = 0; ci < cornerChoices; ci++) {
                    WallSpec.CornerGap cornerNeed = corners.isEmpty() ? null : corners.get(ci);
                    for (Orientation orientation : orientations) {
                        Orientation target = orientation;
                        if (alignToCursor) {
                            int shift = -tangentRange[0];
                            target = new Orientation(
                                    orientation.x() + orientation.tangent().getStepX() * shift,
                                    orientation.z() + orientation.tangent().getStepZ() * shift,
                                    orientation.wallDir(), orientation.tangent(),
                                    orientation.score());
                        }
                        LayoutResult result = tryCandidate(context, world, room, template,
                                width, cells, tangentRange, originCol, target, gap,
                                cornerNeed, anchored ? wall.cornerSide() : WallSpec.CornerSide.EITHER,
                                anchored, storeyAnchor,
                                storeyFloor, standingY, ceilingLimit, wallCells, terminals, state,
                                doorColumns, resolver, boxShapes, autoProps,
                                stateSpans, owner);
                        if (result != null) {
                            return result.narrowedFrom(precedingWidth);
                        }
                    }
                }
            }
            colorPlan.restore(widthStart);
        }
        colorPlan.restore(colorStart);
        return null;
    }

    private static List<ComponentProfile.WidthProfile> orderedVariants(
            ComponentContext context, RoomPlan room, ComponentProfile template,
            ComponentProfile.Anchor anchor, int storeyFloor, int roomArea, boolean cabinet,
            int roundOffset) {
        if (!cabinet) {
            int storey = anchor == ComponentProfile.Anchor.STOREY_2 ? 2 : 1;
            List<Integer> priority = context.rule(room, template.id(), storey).widthPriority();
            if (!priority.isEmpty()) {
                return template.widths().stream()
                        .filter(width -> priority.contains(width.width())).toList();
            }
            return template.widths();
        }
        TokenStateResolver resolver = new TokenStateResolver(context, template);
        java.util.function.Predicate<ComponentProfile.WidthProfile> usable = width -> {
            if (!width.acceptsArea(roomArea)) {
                return false;
            }
            List<ComponentProfile.SectionSpec> sections = storeySections(width, anchor);
            return !sections.isEmpty() && !ComponentProfileRenderer.hasAbortingToken(sections, resolver);
        };
        List<ComponentProfile.WidthProfile> normal = template.widths().stream()
                .filter(width -> !width.fallback()).filter(usable).toList();
        List<ComponentProfile.WidthProfile> pool = !normal.isEmpty() ? normal
                : template.widths().stream().filter(ComponentProfile.WidthProfile::fallback)
                        .filter(usable).toList();
        if (pool.size() < 2) {
            return pool;
        }
        List<ComponentProfile.WidthProfile> remaining = new ArrayList<>(pool);
        List<ComponentProfile.WidthProfile> ordered = new ArrayList<>();
        String prefix = "cabinets.variant." + template.id() + "." + room.id() + "."
                + storeyFloor + ".";
        int round = roundOffset;
        while (!remaining.isEmpty()) {
            long total = remaining.stream().mapToLong(ComponentProfile.WidthProfile::weight).sum();
            long roll = Math.floorMod(com.buildgen.seed.SeedResolver.derive(
                    context.seed(), prefix + round), total);
            int chosen = 0;
            for (int i = 0; i < remaining.size(); i++) {
                if (roll < remaining.get(i).weight()) {
                    chosen = i;
                    break;
                }
                roll -= remaining.get(i).weight();
            }
            ordered.add(remaining.remove(chosen));
            round++;
        }
        return ordered;
    }

    /**
     * Resolves box-glyph cells of one width variant with neighbour detection:
     */
    private static Map<Long, ComponentProfile.BoxShape> boxShapes(List<TokenCell> cells) {
        Map<Long, Character> glyphs = new HashMap<>();
        for (TokenCell cell : cells) {
            if (ComponentProfile.isBoxGlyph(cell.glyph())) {
                glyphs.put(ComponentProfile.boxCellKey(cell.offset(), cell.row(), cell.column()),
                        cell.glyph());
            }
        }
        return glyphs.isEmpty() ? Map.of() : ComponentProfile.resolveBoxShapes(glyphs);
    }

    private static int columnHeight(Reservations state, int x, int z, int height,
            ComponentProfile.CabinetStack stack) {
        if (state.attic != null) {
            var column = state.attic.columns().get(new RoofPlan.Column(x, z));
            if (column == null || column.step()) return 0;
            height = Math.min(height, column.clearance());
        }
        return stack == null || stack.maxHeight() == null ? height : Math.min(height, stack.maxHeight());
    }

    private static LayoutResult tryCandidate(
            ComponentContext context, ComponentWorld world, RoomPlan room,
            ComponentProfile template, ComponentProfile.WidthProfile width,
            List<TokenCell> cells, int[] tangentRange, int originCol,
            Orientation orientation, int gap, WallSpec.CornerGap cornerNeed,
            WallSpec.CornerSide cornerSide, boolean anchored,
            ComponentProfile.Anchor storeyAnchor, int storeyFloor, int standingY,
            int ceilingLimit, CellSet wallCells, CellSet terminals, Reservations previous,
            CellSet doorColumns, TokenStateResolver resolver,
            Map<Long, ComponentProfile.BoxShape> boxShapes,
            Map<Long, Map<String, String>> autoProps,
            List<ComponentPlacement.StoreySpan> stateSpans, String owner) {
        int anchorX = orientation.x();
        int anchorZ = orientation.z();
        Direction inward = orientation.wallDir();
        Direction tangent = orientation.tangent();
        // Quick wall checks: the back edge needs a real wall cell behind the gap,
        // and the gap cells themselves must be empty, free floor cells.
        Set<Long> gapKeys = new HashSet<>();
        if (anchored) {
            for (int c = tangentRange[0]; c <= tangentRange[1]; c++) {
                int wx = anchorX + tangent.getStepX() * c
                        - inward.getStepX() * (gap + 1);
                int wz = anchorZ + tangent.getStepZ() * c
                        - inward.getStepZ() * (gap + 1);
                if (!wallCells.contains(wx, wz)) {
                    return null;
                }
            }
            for (int k = 1; k <= gap; k++) {
                for (int c = tangentRange[0]; c <= tangentRange[1]; c++) {
                    int x = anchorX + tangent.getStepX() * c - inward.getStepX() * k;
                    int z = anchorZ + tangent.getStepZ() * c - inward.getStepZ() * k;
                    long key3 = key3(x, standingY, z);
                    if (!room.cells().contains(x, z) || previous.solid.contains(key3)
                            || !gapKeys.add(key3) || nearDoor(doorColumns, x, z)
                            || world.get(local(context, x, standingY, z)) != null) {
                        return null;
                    }
                }
            }
            if (template.windowPolicy() == ComponentProfile.WindowPolicy.AVOID) {
                // Avoidance uses the already-selected window intents in the shared
                // world: a candidate may neither stand in front of a window's wall
                // column nor on an interior curtain/glass cell. Rejecting the whole
                // candidate makes the caller try another wall segment/orientation,
                // width fallback or shorter cabinet run.
                for (int c = tangentRange[0]; c <= tangentRange[1]; c++) {
                    int ax = anchorX + tangent.getStepX() * c;
                    int az = anchorZ + tangent.getStepZ() * c;
                    int wx = ax - inward.getStepX() * (gap + 1);
                    int wz = az - inward.getStepZ() * (gap + 1);
                    if (windowAt(world, wx, wz, storeyFloor, ceilingLimit)
                            || windowAt(world, ax, az, storeyFloor, ceilingLimit)) {
                        return null;
                    }
                    if ("axial_front".equals(template.placement())) {
                        // Authored hall windows belong to wall/roof rather than component.windows.
                        if (!solidLowWall(world, context, storeyFloor, wx, wz, 3)) return null;
                    }
                    for (int k = 1; k <= gap; k++) {
                        if (windowAt(world, ax - inward.getStepX() * k,
                                az - inward.getStepZ() * k, storeyFloor, ceilingLimit)) {
                            return null;
                        }
                    }
                }
            }
        }
        List<int[]> placed = new ArrayList<>();
        Set<Long> placedKeys = new HashSet<>();
        Reservations claims = new Reservations();
        var length = template.length();
        var stack = length == null ? null : length.stack();
        List<TokenCell> placedCells = new ArrayList<>();
        for (TokenCell cell : cells) {
            int tangentOffset = cell.column() - originCol;
            int depth = cell.row();
            int x = anchorX + tangent.getStepX() * tangentOffset + inward.getStepX() * depth;
            int z = anchorZ + tangent.getStepZ() * tangentOffset + inward.getStepZ() * depth;
            int y = storeyFloor + cell.offset();
            if (previous.attic != null || stack != null) {
                int height = columnHeight(previous, x, z, ceilingLimit - storeyFloor - 1, stack);
                if (height < 1 || cell.offset() < 1) return null;
                if (cell.offset() > height) {
                    var kind = template.actionAt(cell.glyph()).kind();
                    if (length == null || kind == ComponentProfile.TokenKind.DOOR
                            || kind == ComponentProfile.TokenKind.AIR) return null;
                    continue;
                }
            }
            int rollY = cell.upperDoor() ? y - 1 : y;
            if (!rollTokenChance(context, room, template, cell, x, rollY, z)) {
                if (template.actionAt(cell.glyph()).required()) return null;
                continue;
            }
            long key3 = key3(x, y, z);
            boolean clearance = template.actionAt(cell.glyph()).kind() == ComponentProfile.TokenKind.AIR;
            if (!room.cells().contains(x, z) || !previous.accepts(key3, clearance)
                    || !claims.accepts(key3, clearance)
                    || gapKeys.contains(key3) || !placedKeys.add(key3)
                    || world.get(local(context, x, y, z)) != null
                    || (template.windowPolicy() == ComponentProfile.WindowPolicy.AVOID
                            && windowAt(world, x, z, storeyFloor, ceilingLimit))) {
                return null;
            }
            if (clearance) {
                claims.clear.add(key3);
                if (cell.glyph() == '@' && y == standingY) {
                    long head = key3(x, standingY + 1, z);
                    if (previous.solid.contains(head) || claims.solid.contains(head)
                            || world.get(local(context, x, standingY + 1, z)) != null) return null;
                    claims.clear.add(head);
                    claims.access = claims.access.union(unit(x, z));
                } else if (cell.glyph() == '!' && y == standingY) {
                    claims.blocked.add(key(x, z));
                }
            } else {
                claims.solid.add(key3);
                if (y == standingY || (previous.attic != null && y == standingY + 1)) {
                    if (terminals.contains(x, z) || nearDoor(doorColumns, x, z)) return null;
                    claims.blocked.add(key(x, z));
                }
            }
            placed.add(new int[] {x, y, z});
            placedCells.add(cell);
        }
        if (cornerNeed != null
                && !cornerMatches(room, wallCells, placed, tangent, cornerNeed, cornerSide)) {
            return null;
        }
        if (previous.attic != null && length == null && claims.access.isEmpty()
                && placed.stream().anyMatch(p -> previous.low.contains(p[0], p[2]))) return null;
        if (length != null && length.perpendicular()) {
            // Test the passage after each module, reserve only the final one.
            int end = tangentRange[0] + width.width();
            int x = anchorX + tangent.getStepX() * end;
            int z = anchorZ + tangent.getStepZ() * end;
            if (!room.cells().contains(x, z) || previous.blocked.contains(key(x, z))
                    || columnHeight(previous, x, z, ceilingLimit - storeyFloor - 1, null) < 2) return null;
            for (int y = standingY; y <= standingY + 1; y++) {
                if (previous.solid.contains(key3(x, y, z))
                        || world.get(local(context, x, y, z)) != null) return null;
            }
            CellSet targets = terminals.isEmpty() ? terminals : terminals.union(unit(x, z));
            if (!previous.reachable(room, targets, claims)) return null;
        } else if (!previous.reachable(room, terminals, claims)) return null;
        ComponentPlacement placement = new ComponentPlacement(room, anchorX, anchorZ,
                inward, tangent, inward.getOpposite(), width.width(), stateSpans,
                false, "", owner);
        List<BlockIntent> intents = new ArrayList<>();
        int index = 0;
        for (TokenCell cell : placedCells) {
            int[] xyz = placed.get(index++);
            if (template.actionAt(cell.glyph()).kind() == ComponentProfile.TokenKind.AIR) continue;
            long cellKey = ComponentProfile.boxCellKey(
                    cell.offset(), cell.row(), cell.column());
            Map<String, String> auto = autoProps.getOrDefault(cellKey, Map.of());
            Object stateKey = xyz[0] + "," + xyz[1] + "," + xyz[2];
            BlockSpec state;
            if (ComponentProfile.isBoxGlyph(cell.glyph())) {
                ComponentProfile.BoxShape shape = boxShapes.get(cellKey);
                state = resolver.state(ComponentProfile.boxAction(
                        cell.glyph(), template.glyphSlots(), shape),
                        cell.glyph(), placement, auto, stateKey);
            } else {
                ComponentProfile.TokenAction action = template.actionAt(cell.glyph());
                if (cell.upperDoor()) {
                    action = new ComponentProfile.TokenAction(
                            ComponentProfile.TokenKind.DOOR, action.slot(), action.block(),
                            action.facing(), "UPPER", action.shape(), action.connection(),
                            action.properties(), action.required(), action.choices(),
                            action.chance(), action.scope());
                }
                state = resolver.state(action, cell.glyph(), placement, auto, stateKey);
            }
            if (state != null && "minecraft:air".equals(state.id())) {
                state = null;
            }
            if (state == null) {
                if (template.actionAt(cell.glyph()).required()) return null;
                continue;
            }
            String lootTable = containerLoot(context, template, state);
            intents.add(new BlockIntent(
                    local(context, xyz[0], xyz[1], xyz[2]), state, owner,
                    HouseBlockPlanner.COMPONENT_PRIORITY, false, lootTable));
            if (stack != null && cell.glyph() == stack.token()
                    && placedCells.stream().noneMatch(other -> other.column() == cell.column()
                            && other.row() == cell.row() && other.offset() > cell.offset())) {
                int x = xyz[0], z = xyz[2];
                int height = columnHeight(previous, x, z, ceilingLimit - storeyFloor - 1, stack);
                for (int y = xyz[1] + 1; y <= storeyFloor + height; y++) {
                    long pos = key3(x, y, z);
                    if (previous.occupied(pos) || claims.occupied(pos) || gapKeys.contains(pos)
                            || world.get(local(context, x, y, z)) != null) break;
                    claims.solid.add(pos);
                    intents.add(new BlockIntent(local(context, x, y, z), state, owner,
                            HouseBlockPlanner.COMPONENT_PRIORITY, false, lootTable));
                }
            }
        }
        if (intents.isEmpty()) return null;
        if (previous.attic == null && "room".equals(template.placement())
                && !reserveBedApproaches(context, world, room, standingY, ceilingLimit,
                        terminals, previous, claims, intents)) return null;
        if ("cabinet".equals(template.placement())) {
            connectShelves(context, intents, owner);
        }
        claims.clear.addAll(gapKeys);
        return new LayoutResult(intents, claims,
                anchorX + tangent.getStepX() * tangentRange[0],
                anchorZ + tangent.getStepZ() * tangentRange[0],
                width.width(), inward, tangent);
    }

    private static boolean reserveBedApproaches(ComponentContext context, ComponentWorld world,
            RoomPlan room, int standingY, int ceiling, CellSet terminals, Reservations previous,
            Reservations claims, List<BlockIntent> intents) {
        for (var foot : intents) {
            var block = foot.state();
            if (context.planY(foot.pos()) != standingY || !block.id().endsWith("_bed")
                    || !"foot".equals(block.properties().get("part"))) continue;
            var worldFacing = Direction.byName(block.properties().getOrDefault("facing", ""));
            var facing = java.util.Arrays.stream(HORIZONTAL)
                    .filter(d -> context.orientation().toWorldDirection(d) == worldFacing).findFirst().orElse(null);
            if (facing == null || standingY + 1 >= ceiling) return false;
            int fx = context.planX(foot.pos()), fz = context.planZ(foot.pos());
            int hx = fx + facing.getStepX(), hz = fz + facing.getStepZ();
            var head = context.toLocal(hx, standingY, hz);
            if (intents.stream().noneMatch(b -> b.pos().equals(head) && b.state().id().equals(block.id())
                    && "head".equals(b.state().properties().get("part"))
                    && worldFacing.getSerializedName().equals(b.state().properties().get("facing")))) return false;
            var side = facing.getClockWise();
            int dx = side.getStepX(), dz = side.getStepZ();
            var approaches = List.of(new CellSet.Cell(fx - facing.getStepX(), fz - facing.getStepZ()),
                    new CellSet.Cell(fx + dx, fz + dz), new CellSet.Cell(fx - dx, fz - dz),
                    new CellSet.Cell(hx + dx, hz + dz), new CellSet.Cell(hx - dx, hz - dz));
            // A route already reserved for a door or another operation needs no extra floor space.
            var preferred = terminals.union(previous.access).union(claims.access);
            var approach = approaches.stream().sorted(Comparator.comparing(
                    c -> !preferred.contains(c.x(), c.z()))).filter(c -> {
                        int x = c.x(), z = c.z();
                        if (!room.cells().contains(x, z) || previous.blocked.contains(key(x, z))
                                || claims.blocked.contains(key(x, z))) return false;
                        for (int y = standingY; y <= standingY + 1; y++) {
                            if (previous.solid.contains(key3(x, y, z)) || claims.solid.contains(key3(x, y, z))) return false;
                            var occupied = world.get(context.toLocal(x, y, z));
                            if (occupied != null && !BlockSpec.AIR.equals(occupied.state())) return false;
                        }
                        return previous.reachable(room, terminals.union(unit(x, z)), claims);
                    }).findFirst().orElse(null);
            if (approach == null) return false;
            int x = approach.x(), z = approach.z();
            claims.access = claims.access.union(unit(x, z));
            claims.clear.add(key3(x, standingY, z));
            claims.clear.add(key3(x, standingY + 1, z));
        }
        return true;
    }

    /**
     * AF-style shelves sample {@code horizontal: auto} in the shared token
     * table; after the complete candidate is written, adjacent shelves of the
     * same cabinet, storey, block and facing resolve to left/middle/right.
     */
    private static void connectShelves(
            ComponentContext context, List<BlockIntent> intents, String owner) {
        List<BlockSpec> replacements = new ArrayList<>();
        for (BlockIntent intent : intents) {
            BlockSpec state = intent.state();
            if (!"auto".equals(state.property("horizontal").orElse(null))) {
                continue;
            }
            Direction facing = Direction.byName(state.property("facing").orElse(""));
            if (facing == null) {
                continue;
            }
            boolean left = hasShelfNeighbour(context, intents, intent, owner, state,
                    facing.getCounterClockWise());
            boolean right = hasShelfNeighbour(context, intents, intent, owner, state,
                    facing.getClockWise());
            Map<String, String> props = new LinkedHashMap<>(state.properties());
            props.put("horizontal", left && right ? "middle" : left ? "left"
                    : right ? "right" : "single");
            replacements.add(BlockSpec.with(state.id(), props));
        }
        int next = 0;
        for (int i = 0; i < intents.size(); i++) {
            if ("auto".equals(intents.get(i).state().property("horizontal").orElse(null))) {
                BlockIntent old = intents.get(i);
                intents.set(i, new BlockIntent(old.pos(), replacements.get(next++),
                        old.owner(), old.priority(), old.onlyIfReplaceable(), old.lootTable()));
            }
        }
    }

    /**
     * Loot comes only from the style's template-id mapping and only for cells
     * whose resolved block is a randomizable container in the live catalog.
     * Non-container blocks of a mapped template and all cells of unmapped
     * templates keep an empty table.
     */
    private static String containerLoot(ComponentContext context, ComponentProfile template,
            BlockSpec state) {
        String table = context.style().lootTables().get(template.id());
        if (table == null || table.isEmpty()
                || !context.runtime().blocks().randomizableContainer(state)) {
            return "";
        }
        return table;
    }

    private static boolean hasShelfNeighbour(ComponentContext context,
            List<BlockIntent> intents, BlockIntent origin, String owner,
            BlockSpec state, Direction step) {
        Direction planStep;
        com.buildgen.plan.Orientation orientation = context.orientation();
        if (step == orientation.right()) {
            planStep = Direction.EAST;
        } else if (step == orientation.right().getOpposite()) {
            planStep = Direction.WEST;
        } else if (step == orientation.facing()) {
            planStep = Direction.SOUTH;
        } else {
            planStep = Direction.NORTH;
        }
        int x = context.planX(origin.pos()) + planStep.getStepX();
        int z = context.planZ(origin.pos()) + planStep.getStepZ();
        for (BlockIntent other : intents) {
            if (other == origin || !other.owner().equals(owner)) {
                continue;
            }
            if (context.planX(other.pos()) != x || other.pos().y() != origin.pos().y()
                    || context.planZ(other.pos()) != z) {
                continue;
            }
            BlockSpec candidate = other.state();
            if (candidate.id().equals(state.id())
                    && state.property("facing").orElse("")
                            .equals(candidate.property("facing").orElse(""))
                    && candidate.property("horizontal").orElse("").equals("auto")) {
                return true;
            }
        }
        return false;
    }

    /** Optional furniture tokens are rolled per cell, independently of placement orientation. */
    private static boolean rollTokenChance(
            ComponentContext context, RoomPlan room, ComponentProfile template,
            TokenCell cell, int x, int y, int z) {
        return RoomInteriorSupport.rollTokenChance(
                context, template.actionAt(cell.glyph()).chance(),
                template.id() + "." + room.id() + "." + x + "." + y + "."
                        + z + "." + cell.glyph());
    }

    private static List<ComponentProfile.SectionSpec> storeySections(
            ComponentProfile.WidthProfile width, ComponentProfile.Anchor anchor) {
        List<ComponentProfile.SectionSpec> sections = new ArrayList<>();
        for (ComponentProfile.SectionSpec section : width.sections()) {
            if (section.appliesTo(anchor)) {
                sections.add(section);
            }
        }
        return sections;
    }

    private static int[] tangentRange(List<TokenCell> cells, int originCol) {
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (TokenCell cell : cells) {
            int tangent = cell.column() - originCol;
            min = Math.min(min, tangent);
            max = Math.max(max, tangent);
        }
        return new int[] {min, max};
    }

    /**
     * Necessary-condition footprint check against the room's bounding box.
     *
     * <p>A wall-anchored variant needs {@code gap + 1 + maxRow} cells along its
     * inward axis (the wall cell, the gap cells and the depth rows) and a
     * {@code span} wide tangent run; a free variant needs {@code maxRow + 1}
     * cells along its inward axis. The inward axis can be either box axis and
     * the tangent the other, so one of the two pairings must fit. Irregular
     * (L/T) rooms may still fail later; this only rejects variants that cannot
     * fit anywhere in the box.</p>
     */
    private static boolean bboxCanFit(
            RoomPlan room, boolean anchored, WallSpec wall, List<TokenCell> cells,
            int originCol) {
        RectInt bounds = room.bounds().orElseThrow();
        int boxX = bounds.x1() - bounds.x0();
        int boxZ = bounds.z1() - bounds.z0();
        int maxRow = 0;
        int minCol = Integer.MAX_VALUE;
        int maxCol = Integer.MIN_VALUE;
        for (TokenCell cell : cells) {
            maxRow = Math.max(maxRow, cell.row());
            minCol = Math.min(minCol, cell.column());
            maxCol = Math.max(maxCol, cell.column());
        }
        int span = maxCol - minCol + 1;
        int minGap = Integer.MAX_VALUE;
        if (anchored && wall != null) {
            for (int gap : wall.distanceCandidates()) {
                minGap = Math.min(minGap, gap);
            }
        }
        if (minGap == Integer.MAX_VALUE) {
            minGap = 0;
        }
        int extent = anchored ? minGap + 1 + maxRow : maxRow + 1;
        return (extent <= boxX && span <= boxZ) || (extent <= boxZ && span <= boxX);
    }

    /**
     * Corner contact: the nearest occupied cell on the requested tangent side
     * must sit {@code need} empty cells away from a real perpendicular wall.
     * {@code START} measures the grid's col 0 side ({@code -tangent}) only, so
     * an asymmetric L layout cannot pass the check from its far top-row end.
     */
    private static boolean cornerMatches(
            RoomPlan room, CellSet wallCells, List<int[]> placed, Direction tangent,
            WallSpec.CornerGap need, WallSpec.CornerSide cornerSide) {
        // START/END measure the grid's first/last column only (the placed cells
        // with the smallest/largest tangent coordinate). Measuring every cell
        // lets a notch in an irregular room satisfy the check from a column
        // that is not on the requested side.
        int minT = Integer.MAX_VALUE;
        int maxT = Integer.MIN_VALUE;
        for (int[] xyz : placed) {
            int t = xyz[0] * tangent.getStepX() + xyz[2] * tangent.getStepZ();
            minT = Math.min(minT, t);
            maxT = Math.max(maxT, t);
        }
        Direction[] sides = switch (cornerSide) {
            case START -> new Direction[] {tangent.getOpposite()};
            case END -> new Direction[] {tangent};
            case EITHER -> new Direction[] {tangent, tangent.getOpposite()};
        };
        for (Direction side : sides) {
            int best = Integer.MAX_VALUE;
            for (int[] xyz : placed) {
                int x = xyz[0];
                int z = xyz[2];
                int t = x * tangent.getStepX() + z * tangent.getStepZ();
                if ((cornerSide == WallSpec.CornerSide.START && t != minT)
                        || (cornerSide == WallSpec.CornerSide.END && t != maxT)) {
                    continue;
                }
                int gap = 0;
                int nx = x + side.getStepX();
                int nz = z + side.getStepZ();
                while (room.cells().contains(nx, nz)) {
                    gap++;
                    nx += side.getStepX();
                    nz += side.getStepZ();
                }
                if (wallCells.contains(nx, nz)) {
                    best = Math.min(best, gap);
                }
            }
            if (best != Integer.MAX_VALUE && need.matches(best)) {
                return true;
            }
        }
        return false;
    }

    static CellSet terminals(
            ComponentContext context, RoomPlan room, int storey, int ceiling,
            ComponentWorld world, Map<String, RoomPlan> roomsById) {
        int storeyFloor = storey == 1 ? context.floorY() : context.upperForLevel(storey).floorY();
        CellSet terminals = CellSet.of();
        for (BlockIntent intent : world.values()) {
            String owner = intent.owner();
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            int intentY = intent.pos().y() + context.floorY();
            if (intentY <= storeyFloor || intentY > ceiling) {
                continue;
            }
            if (owner.startsWith("door.")
                    && intent.state().property("hinge").isPresent()) {
                // Every built door leaf, including terrace doors that carry no
                // DoorSite, keeps the cells on this room's side of its wall.
                for (Direction side : HORIZONTAL) {
                    int nx = x + side.getStepX();
                    int nz = z + side.getStepZ();
                    if (room.cells().contains(nx, nz)) {
                        terminals = terminals.union(unit(nx, nz));
                    }
                }
            } else if (owner.startsWith("component.attic_ladder")
                    || owner.startsWith("ladder.")) {
                if (room.cells().contains(x, z)) {
                    terminals = terminals.union(unit(x, z));
                }
            }
        }
        if (storey == 1 && !context.flights().isEmpty()) {
            for (var flight : context.ground().flights(context.flights().getFirst())) {
                terminals = addCells(terminals, room, flight.entryLanding());
                terminals = addCells(terminals, room, flight.treadCells());
            }
        } else if (storey >= 2) {
            UpperFloorPlan upper = context.upperForLevel(storey);
            var flight = context.flightForLevel(storey);
            terminals = addCells(terminals, room, flight.exitLanding());
            terminals = addCells(terminals, room, flight.exitApproach());
            terminals = addCells(terminals, room, upper.entryLanding());
        }
        // Public rooms that share a clean edge have no wall band between them,
        // so the room's side of that open edge must stay passable too.
        for (String openId : room.openRoomIds()) {
            RoomPlan open = roomsById.get(openId);
            if (open != null) {
                terminals = terminals.union(openBoundary(room.cells(), open.cells()));
            }
        }
        if (storey == 1) {
            for (BayPlan bay : context.ground().bayPlans()) terminals = terminals.union(bay.terminals(room));
            for (HallOpening opening : context.doors().hallOpenings()) terminals = terminals.union(opening.approaches(room));
            if (context.ground().towers() != null) for (var site : context.ground().towers().sites()) {
                if (site.kind() == TowerPlan.Kind.WALL && site.host().equals(room.configRoomId())) {
                    terminals = terminals.union(CellSet.of(site.entranceCell(3)).intersection(room.cells()));
                }
            }
        }
        return terminals;
    }

    private static CellSet openBoundary(CellSet roomCells, CellSet openCells) {
        CellSet.Builder boundary = CellSet.builder();
        for (CellSet.Cell cell : roomCells) {
            for (Direction side : HORIZONTAL) {
                if (openCells.contains(cell.x() + side.getStepX(),
                        cell.z() + side.getStepZ())) {
                    boundary.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
                    break;
                }
            }
        }
        return boundary.build();
    }

    private static CellSet addCells(CellSet out, RoomPlan room, CellSet cells) {
        for (CellSet.Cell cell : cells) {
            if (room.cells().contains(cell.x(), cell.z())) {
                out = out.union(unit(cell.x(), cell.z()));
            }
        }
        return out;
    }

    static boolean terminalsReachable(
            RoomPlan room, CellSet remaining, CellSet terminals) {
        List<CellSet.Cell> targets = new ArrayList<>();
        for (CellSet.Cell cell : terminals) {
            if (room.cells().contains(cell.x(), cell.z())) {
                targets.add(cell);
            }
        }
        if (targets.isEmpty()) {
            return true;
        }
        CellSet.Cell start = targets.get(0);
        if (!remaining.contains(start.x(), start.z())) {
            return false;
        }
        Set<Long> visited = RoomInteriorSupport.flood4(remaining, List.of(start));
        for (CellSet.Cell target : targets) {
            if (!visited.contains(key(target.x(), target.z()))) {
                return false;
            }
        }
        return true;
    }

    static boolean nearDoor(CellSet doorColumns, int x, int z) {
        for (CellSet.Cell door : doorColumns) {
            if (Math.max(Math.abs(x - door.x()), Math.abs(z - door.z())) < 2) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when the shared world already carries a selected window/glass/curtain
     * intent on this plan column for the given storey. WindowPolicy.ALLOW skips
     * this check entirely; only the generic exact-cell occupancy check still
     * applies to allow templates.
     */
    private static boolean windowAt(ComponentWorld world, int x, int z,
            int storeyFloor, int ceiling) {
        return world.windowColumns(storeyFloor, ceiling)
                .contains(CellSet.columnKey(x, z));
    }

    private static boolean solidLowWall(ComponentWorld world, ComponentContext context,
            RoomInteriorSupport.StoreyView view, int x, int z, int height) {
        return solidLowWall(world, context, view.storeyFloor(), x, z, height);
    }

    private static boolean solidLowWall(ComponentWorld world, ComponentContext context,
            int floor, int x, int z, int height) {
        for (int dy = 1; dy <= height; dy++) {
            var backing = world.get(context.toLocal(x, floor + dy, z));
            if (backing == null || backing.state().equals(BlockSpec.AIR) || backing.state().id().contains("glass")) return false;
        }
        return true;
    }

    /** Cell ordering: wall/corner cells first, then coordinates and frame directions. */
    private static List<Orientation> orientations(RoomPlan room) {
        RectInt bounds = room.bounds().orElseThrow();
        List<Orientation> out = new ArrayList<>();
        for (CellSet.Cell cell : room.cells()) {
            for (Direction wallDir : HORIZONTAL) {
                int score = Math.min(
                        Math.min(Math.abs(cell.x() - bounds.x0()),
                                Math.abs(cell.x() - (bounds.x1() - 1))),
                        Math.min(Math.abs(cell.z() - bounds.z0()),
                                Math.abs(cell.z() - (bounds.z1() - 1))));
                out.add(new Orientation(cell.x(), cell.z(), wallDir,
                        wallDir.getClockWise(), score));
                out.add(new Orientation(cell.x(), cell.z(), wallDir,
                        wallDir.getCounterClockWise(), score));
            }
        }
        out.sort(Comparator.comparingInt(Orientation::score)
                .thenComparingInt(Orientation::x)
                .thenComparingInt(Orientation::z)
                .thenComparingInt(o -> o.wallDir().ordinal())
                // Preferred tangent is the plan counter-clockwise side of
                // inward; that is the frame templates are authored in. The
                // clockwise tangent is the mirrored fallback, and
                // TokenStateResolver swaps authored left/right connections
                // there so LEFT/RIGHT and inner/outer stay correct.
                .thenComparingInt(o -> o.tangent() == o.wallDir().getCounterClockWise()
                        ? 0 : 1)
                .thenComparingInt(o -> o.tangent().ordinal()));
        return out;
    }

    private static CellSet unit(int x, int z) {
        return CellSet.of(new RectInt(x, x + 1, z, z + 1));
    }

    static LocalPos local(ComponentContext context, int x, int y, int z) {
        return context.toLocal(x, y, z);
    }

    static long key(int x, int z) {
        return CellSet.columnKey(x, z);
    }

    static long key3(int x, int y, int z) {
        long k = x + 100000L;
        k = (k << 21) | (z + 100000L);
        return (k << 17) | (y + 1000L);
    }
}
