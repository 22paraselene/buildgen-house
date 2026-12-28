package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ComponentRule;
import com.buildgen.geom.CellSet;
import com.buildgen.seed.SeedResolver;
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

    /**
     * Standing-layer cells blocked before placing into {@code room}: takes the
     * current standing occupancy and keeps room terminals walkable.
     */
    static Set<Long> blockedForRoom(
            Set<Long> standingOccupied, RoomPlan room, CellSet roomTerminals) {
        Set<Long> blocked = new HashSet<>(standingOccupied);
        for (CellSet.Cell terminal : roomTerminals) {
            if (room.cells().contains(terminal.x(), terminal.z())) {
                blocked.remove(CellSet.columnKey(terminal.x(), terminal.z()));
            }
        }
        return blocked;
    }

    /** Rolls a template rule chance for one room/storey; returns 0 when skipped. */
    static int maxCopiesIfTriggered(
            ComponentContext context, RoomPlan room, String templateId, int storey) {
        ComponentRuleResolver.ResolvedRule rule = context.rule(room, templateId, storey);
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
