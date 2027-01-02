package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ComponentRule;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePack;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.Direction;

/**
 * Shared storey/room iteration, rule ordering, standing-row occupancy and
 * per-cell token chance rolling for the shared room/cabinet template planner
 * ({@link RoomTemplatePlanner}).
 */
final class RoomInteriorSupport {
    /** Standing row offset above a storey floor: only these cells block walking. */
    static final int STANDING_OFFSET = 1;
    private static final MaterialSlot BED_SLOT = MaterialSlot.of("BED");

    record StoreyView(
            int storey,
            int storeyFloor,
            int ceiling,
            ComponentProfile.Anchor storeyAnchor,
            CellSet wallCells,
            List<RoomPlan> rooms,
            Map<RoomPlan, CellSet> terminals) {
    }

    private RoomInteriorSupport() {
    }

    static Set<String> requiredGroundBeds(BuildingConfig config, StylePack style, RoomProgram program) {
        var doorRule = ComponentRuleResolver.resolve(config, DoorComponent.ID, 1);
        if (!doorRule.enabled() || doorRule.chance() != 100 || doorRule.count().min() == 0) return Set.of();
        var rooms = new HashSet<String>();
        for (RoomRequest request : program.required()) {
            if (request.spec().publicSpace()) continue;
            for (var template : style.furnitureTemplates().values()) {
                if (!"room".equals(template.placement())) continue;
                var rule = ComponentRuleResolver.resolve(config, template.id(),
                        request.configRoomId(), request.copyIndex(), 1);
                if (!rule.required() || rule.count().min() == 0) continue;
                var variants = template.widths().stream()
                        .filter(width -> rule.widthPriority().isEmpty() || rule.widthPriority().contains(width.width()))
                        .toList();
                if (!variants.isEmpty() && variants.stream().allMatch(
                        width -> standingBedPair(template, width, ComponentProfile.Anchor.STOREY_1))) {
                    rooms.add(request.configRoomId());
                    break;
                }
            }
        }
        return rooms;
    }

    static boolean hasStandingBedPair(ComponentProfile template) {
        return template.widths().stream().anyMatch(width ->
                standingBedPair(template, width, ComponentProfile.Anchor.STOREY_1)
                        || standingBedPair(template, width, ComponentProfile.Anchor.STOREY_2));
    }

    private static boolean standingBedPair(ComponentProfile template, ComponentProfile.WidthProfile width,
            ComponentProfile.Anchor storey) {
        var sections = ComponentProfileRenderer.furnitureRows(width, storey)
                .getOrDefault(STANDING_OFFSET, List.of());
        for (var section : sections) {
            var grid = section.grid();
            for (int row = 1; row < grid.size(); row++) {
                String head = grid.get(row - 1), foot = grid.get(row);
                for (int col = 0; col < Math.min(head.length(), foot.length()); col++) {
                    if (template.actionAt(head.charAt(col)).slot() == BED_SLOT
                            && template.actionAt(foot.charAt(col)).slot() == BED_SLOT) return true;
                }
            }
        }
        return false;
    }

    /** Primary door walls are already fixed; extra leaves and furniture can only reduce this space. */
    static boolean hasBedSpace(RoomPlan room, DoorPlan doors) {
        return hasBedSpace(room,doors,doors.doorWallCells());
    }

    static boolean hasBedSpace(RoomPlan room, DoorPlan doors,CellSet doorColumns) {
        var approaches = CellSet.builder();
        for (Door door : doors.doors()) {
            GridPos approach = room.id().equals(door.roomA()) ? door.parentCell()
                    : room.id().equals(door.roomB()) ? door.childCell() : null;
            if (approach != null && room.cells().contains(approach.x(), approach.z())) {
                approaches.add(unit(approach.x(), approach.z()));
            }
        }
        CellSet starts = approaches.build();
        if (starts.isEmpty()) return true;
        CellSet cells = room.cells();
        for (var head : cells) {
            if (RoomTemplatePlanner.nearDoor(doorColumns, head.x(), head.z())) continue;
            for (Side axis : Side.values()) {
                int x = head.x() + axis.dx(), z = head.z() + axis.dz();
                if (!cells.contains(x, z) || RoomTemplatePlanner.nearDoor(doorColumns, x, z)) continue;
                // The renderer still chooses the template/anchor. This only checks a bed pair and
                // a room-side route to its foot or side, without predicting any furniture layout.
                var open = cells.difference(CellSet.of(unit(head.x(), head.z()))).difference(CellSet.of(unit(x, z)));
                var reachable = flood4(open, starts);
                if (reachable.contains(CellSet.columnKey(x + axis.dx(), z + axis.dz()))) return true;
                for (Side side : Side.values()) {
                    if ((axis.dx() == 0) == (side.dx() == 0)) continue;
                    if (reachable.contains(CellSet.columnKey(head.x() + side.dx(), head.z() + side.dz()))
                            || reachable.contains(CellSet.columnKey(x + side.dx(), z + side.dz()))) return true;
                }
            }
        }
        return false;
    }

    private static RectInt unit(int x, int z) {
        return new RectInt(x, x + 1, z, z + 1);
    }

    /**
     * Collects rooms (smallest first), wall cells and room terminals for one
     * storey so every interior planner reads the same room order and terminals.
     */
    static StoreyView storeyView(ComponentContext context, ComponentWorld world, int storey) {
        int storeyFloor = storey == 1 ? context.floorY() : context.upperForLevel(storey).floorY();
        int ceiling = storey < context.storeyCount()
                ? context.upperForLevel(storey + 1).floorY() : context.roofY();
        ComponentProfile.Anchor storeyAnchor = storey == 1
                ? ComponentProfile.Anchor.STOREY_1 : ComponentProfile.Anchor.STOREY_2;
        BuildingShell shell = storey == 1
                ? context.groundShell() : context.upperShellForLevel(storey);
        List<RoomPlan> rooms = new ArrayList<>(storey == 1
                ? context.ground().floor().rooms()
                : context.upperForLevel(storey).rooms().rooms());
        Map<String, RoomPlan> roomsById = new HashMap<>();
        for (RoomPlan room : rooms) {
            roomsById.put(room.id(), room);
        }
        rooms.sort(Comparator.comparingInt((RoomPlan room) -> room.cells().size())
                .thenComparing(RoomPlan::id));
        Map<RoomPlan, CellSet> terminals = new HashMap<>();
        for (RoomPlan room : rooms) {
            terminals.put(room, RoomTemplatePlanner.terminals(
                    context, room, storey, ceiling, world, roomsById));
        }
        return new StoreyView(storey, storeyFloor, ceiling, storeyAnchor,
                shell.wallCells(), List.copyOf(rooms), terminals);
    }

    /**
     * Returns template ids ordered by room-level rules first, then building-level
     * rules, filtered by the caller's template predicate.
     */
    static List<String> orderedTemplates(
            ComponentContext context, RoomPlan room, Predicate<String> accepts) {
        List<String> order = new ArrayList<>();
        Map<String, ComponentRule> roomRules =
                context.config().roomRules(room.configRoomId());
        if (roomRules != null) {
            for (String id : roomRules.keySet()) {
                if (accepts.test(id) && !order.contains(id)) {
                    order.add(id);
                }
            }
        }
        for (String id : context.config().components().keySet()) {
            if (accepts.test(id) && !order.contains(id)) {
                order.add(id);
            }
        }
        return order;
    }

    static void addStandingBlockers(ComponentContext context, ComponentWorld world,
            RoomPlan room, StoreyView view, Set<Long> blocked) {
        int y = view.storeyFloor() + STANDING_OFFSET;
        var terminals = view.terminals().get(room);
        for (var cell : room.cells()) {
            if (terminals.contains(cell.x(), cell.z())) continue;
            var intent = world.get(context.toLocal(cell.x(), y, cell.z()));
            if (intent != null && !"minecraft:air".equals(intent.state().id())) {
                blocked.add(CellSet.columnKey(cell.x(), cell.z()));
            }
        }
    }

    /** Rolls a template rule chance for one room/storey; returns 0 when skipped. */
    static int maxCopiesIfTriggered(
            ComponentContext context, RoomPlan room, String templateId, int storey) {
        return maxCopiesIfTriggered(context, room, templateId, storey, context.rule(room, templateId, storey));
    }

    static int maxCopiesIfTriggered(ComponentContext context, RoomPlan room, String templateId, int storey,
            ComponentRuleResolver.ResolvedRule rule) {
        if (!rule.enabled() || rule.chance() <= 0 || rule.count().max() <= 0) {
            return 0;
        }
        StableRandom random = new StableRandom(SeedResolver.derive(
                context.seed(), "components." + templateId
                        + "." + room.id() + "." + storey));
        return ComponentRuleResolver.roll(rule.chance(), random) ? rule.count().max() : 0;
    }

    /** Deterministic per-cell roll for an optional token's {@code chance}. */
    static boolean rollTokenChance(ComponentContext context, int chance, String seedSuffix) {
        if (chance >= 100) {
            return true;
        }
        if (chance <= 0) {
            return false;
        }
        StableRandom random = new StableRandom(
                SeedResolver.derive(context.seed(), "tokens." + seedSuffix));
        return random.nextInt(100) < chance;
    }

    /**
     * 4-neighbour flood over one walkable cell set, seeded from one or more
     * cells that must themselves be walkable. Shared by room-template terminal
     * reachability and the blacksmith annex interior/open-edge connectivity.
     */
    static Set<Long> flood4(CellSet walkable, Iterable<CellSet.Cell> starts) {
        Set<Long> visited = new HashSet<>();
        ArrayDeque<CellSet.Cell> queue = new ArrayDeque<>();
        for (CellSet.Cell start : starts) {
            if (walkable.contains(start.x(), start.z())
                    && visited.add(CellSet.columnKey(start.x(), start.z()))) {
                queue.add(start);
            }
        }
        Direction[] horizontal = {
                Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
        };
        while (!queue.isEmpty()) {
            CellSet.Cell current = queue.poll();
            for (Direction side : horizontal) {
                int nx = current.x() + side.getStepX();
                int nz = current.z() + side.getStepZ();
                if (walkable.contains(nx, nz)
                        && visited.add(CellSet.columnKey(nx, nz))) {
                    queue.add(new CellSet.Cell(nx, nz));
                }
            }
        }
        return visited;
    }
}
