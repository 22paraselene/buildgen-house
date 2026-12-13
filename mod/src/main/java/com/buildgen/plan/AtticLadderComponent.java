package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.style.MaterialSlot;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.Direction;

/**
 * Data-driven layout around the attic ladder. Placement rules stay in
 * {@link AtticLadderPlanner}; this component decorates the small window the
 * planner allows, layer by layer, and may replace floor, wall and ceiling
 * blocks when the profile asks for it.
 *
 * <p>The profile grid is 3x3 around the ladder column: row 0 is the wall side,
 * row 1 is the ladder column row, row 2 is the room side; columns are left,
 * centre, right as seen while facing the wall. Sections use the same anchors as
 * the chimney profile: {@code FLOOR} is one row relative to the storey floor,
 * {@code STOREY_1}/{@code STOREY_2} repeat on every clear row of the top storey,
 * and {@code CEILING_1}/{@code CEILING_2} address its ceiling row. A {@code '.'}
 * token is a placeholder and leaves the existing block untouched; any other
 * token replaces the target cell.</p>
 *
 * <p>Only floor, wall and ceiling blocks may be replaced. Doors, windows, roof
 * layers, stairs, corner posts and the ladder/support blocks stay protected. The
 * ladder column itself keeps its ladder on every ladder layer, and the wall
 * behind a ladder layer can only be replaced by a full solid material so the
 * ladder never loses its support.</p>
 */
public final class AtticLadderComponent implements HouseComponent {
    public static final String ID = "attic_ladder";
    private static final String OWNER = "component.attic_ladder";
    private static final String SUPPORT_OWNER = "component.attic_ladder.support";
    private static final int WIDTH = 3;
    private static final int CENTRE = 1;
    private static final ComponentProfile PROFILE =
            ConfigLoader.loadBundledComponentProfile(ID);

    /** Owners the profile may replace inside the local window. */
    private static final Set<String> REPLACEABLE = Set.of(
            "wall", "floor.ground", "floor.upper",
            "ceiling.beam", "ceiling.trim", "ceiling.fill");
    /** Full solid materials allowed as the wall behind a ladder layer. */
    private static final Set<MaterialSlot> SOLID_MATERIALS = Set.of(
            MaterialSlot.FOUNDATION, MaterialSlot.FLOOR, MaterialSlot.WALL,
            MaterialSlot.CORNER_POST, MaterialSlot.ROOF_SURFACE, MaterialSlot.GLASS,
            MaterialSlot.CHIMNEY_BRICK, MaterialSlot.CHIMNEY_FLOOR,
            MaterialSlot.ATTIC_TRIM);

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        return Phase.AFTER_LADDERS;
    }

    @Override
    public void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out) {
        attachWithProfile(context, PROFILE, out);
    }

    /** Package-private entry so tests can drive a custom profile. */
    static void attachWithProfile(
            ComponentContext context, ComponentProfile profile, List<BlockIntent> out) {
        Optional<AtticLadderPlanner.LadderPlan> plan = context.atticLadders();
        if (plan.isEmpty()) {
            return;
        }
        ComponentProfile.WidthProfile variant = widthVariant(profile);
        if (variant == null) {
            return;
        }
        Map<LocalPos, BlockIntent> existing = byPosition(out);
        Set<LocalPos> added = new HashSet<>();
        Set<Long> doorColumns = doorColumns(existing);
        int storeyFloor = context.twoStorey() ? context.upperY() : context.floorY();
        int ceiling = context.roofY();
        List<RoomPlan> rooms = context.twoStorey()
                ? context.upper().orElseThrow().rooms().rooms()
                : context.ground().floor().rooms();
        Map<Integer, List<ComponentProfile.SectionSpec>> layers =
                layersByRow(variant, context, storeyFloor, ceiling);
        for (AtticLadderPlanner.Ladder ladder : plan.orElseThrow().ladders()) {
            RoomPlan room = roomById(rooms, ladder.roomId());
            if (room == null) {
                continue;
            }
            Direction wall = ladder.wall();
            Direction tangent = wall.getClockWise();
            for (Map.Entry<Integer, List<ComponentProfile.SectionSpec>> layer
                    : layers.entrySet()) {
                int rowY = layer.getKey();
                for (ComponentProfile.SectionSpec section : layer.getValue()) {
                    boolean aboveAttic = rowY == ceiling + 1;
                    boolean ladderLayer = rowY >= storeyFloor + 1 && rowY <= ceiling;
                    List<String> grid = section.grid();
                    for (int depth = 0; depth < grid.size(); depth++) {
                        String row = grid.get(depth);
                        int depthOffset = CENTRE - depth;
                        for (int column = 0; column < row.length(); column++) {
                            int tangentIndex = column - (row.length() - 1) / 2;
                            boolean centre = depth == CENTRE && tangentIndex == 0;
                            if (aboveAttic ? !centre : ladderLayer && centre) {
                                continue;
                            }
                            int x = ladder.x() + wall.getStepX() * depthOffset
                                    + tangent.getStepX() * tangentIndex;
                            int z = ladder.z() + wall.getStepZ() * depthOffset
                                    + tangent.getStepZ() * tangentIndex;
                            LocalPos pos = new LocalPos(x, rowY - context.floorY(),
                                    z + HouseBlockPlanner.FORWARD_OFFSET);
                            BlockIntent current = existing.get(pos);
                            if (aboveAttic) {
                                if (current != null && !REPLACEABLE.contains(current.owner())) {
                                    continue;
                                }
                            } else if (current == null) {
                                if (!room.cells().contains(x, z)) {
                                    // Nothing to replace and outside the room: never
                                    // build a block through the wall or under the house.
                                    continue;
                                }
                            } else if (!REPLACEABLE.contains(current.owner())) {
                                continue;
                            }
                            if (nearDoor(doorColumns, x, z)) {
                                continue;
                            }
                            ComponentProfile.TokenAction action =
                                    profile.actionAt(row.charAt(column));
                            if (action.kind() == ComponentProfile.TokenKind.NONE) {
                                continue;
                            }
                            boolean wallBehindLadder = !aboveAttic && depth == 0
                                    && tangentIndex == 0 && ladderLayer;
                            if (wallBehindLadder && (action.kind()
                                    != ComponentProfile.TokenKind.MATERIAL
                                    || !SOLID_MATERIALS.contains(action.slot()))) {
                                // The ladder top and body need a full solid block
                                // behind them; an air/fence/slab would break it.
                                continue;
                            }
                            emit(context, ladder, tangent, action, pos,
                                    existing, added, out);
                        }
                    }
                }
            }
        }
    }

    /**
     * Rows addressed by the profile, plus the chimney rule that a row without a
     * section copies the previous row within the placeable vertical range
     * (storey floor through one row above the attic floor).
     */
    private static Map<Integer, List<ComponentProfile.SectionSpec>> layersByRow(
            ComponentProfile.WidthProfile variant, ComponentContext context,
            int storeyFloor, int ceiling) {
        TreeMap<Integer, List<ComponentProfile.SectionSpec>> byRow = new TreeMap<>();
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            for (int rowY : anchoredRows(section, context, storeyFloor, ceiling)) {
                byRow.computeIfAbsent(rowY, ignored -> new ArrayList<>()).add(section);
            }
        }
        List<ComponentProfile.SectionSpec> previous = null;
        for (int rowY = storeyFloor; rowY <= ceiling + 1; rowY++) {
            List<ComponentProfile.SectionSpec> at = byRow.get(rowY);
            if (at != null) {
                previous = at;
            } else if (previous != null) {
                byRow.put(rowY, previous);
            }
        }
        return byRow;
    }

    private static List<Integer> anchoredRows(
            ComponentProfile.SectionSpec section, ComponentContext context,
            int storeyFloor, int ceiling) {
        List<Integer> rows = new ArrayList<>();
        switch (section.anchor()) {
            case FLOOR -> {
                int y = storeyFloor + section.offset();
                if (y >= storeyFloor && y <= ceiling + 1) {
                    rows.add(y);
                }
            }
            case STOREY_1 -> {
                if (!context.twoStorey()) {
                    storeyRows(rows, section, storeyFloor, ceiling);
                }
            }
            case STOREY_2 -> {
                if (context.twoStorey()) {
                    storeyRows(rows, section, storeyFloor, ceiling);
                }
            }
            case CEILING_1 -> {
                if (!context.twoStorey()) {
                    rows.add(ceiling);
                }
            }
            case CEILING_2 -> {
                if (context.twoStorey()) {
                    rows.add(ceiling);
                }
            }
            case ROOF, ROOF_PLUS -> {
            }
        }
        return rows;
    }

    /** Every clear row for offset 0; a row relative to the top clear row otherwise. */
    private static void storeyRows(
            List<Integer> rows, ComponentProfile.SectionSpec section,
            int storeyFloor, int ceiling) {
        if (section.offset() == 0) {
            for (int y = storeyFloor + 1; y < ceiling; y++) {
                rows.add(y);
            }
        } else {
            int y = ceiling - 1 + section.offset();
            if (y > storeyFloor && y < ceiling) {
                rows.add(y);
            }
        }
    }

    private static ComponentProfile.WidthProfile widthVariant(ComponentProfile profile) {
        for (ComponentProfile.WidthProfile variant : profile.widths()) {
            if (variant.width() == WIDTH) {
                return variant;
            }
        }
        return null;
    }

    private static void emit(
            ComponentContext context, AtticLadderPlanner.Ladder ladder,
            Direction tangent, ComponentProfile.TokenAction action, LocalPos pos,
            Map<LocalPos, BlockIntent> existing, Set<LocalPos> added,
            List<BlockIntent> out) {
        if (!added.add(pos)) {
            return;
        }
        BlockIntent intent = switch (action.kind()) {
            case NONE -> null;
            case AIR -> new BlockIntent(pos, BlockSpec.AIR, OWNER,
                    HouseBlockPlanner.COMPONENT_PRIORITY);
            case MATERIAL -> {
                BlockSpec state = context.materials().require(action.slot());
                if (action.slot() == MaterialSlot.LADDER) {
                    Direction facing = context.orientation()
                            .toWorldDirection(ladder.wall().getOpposite());
                    state = BlockSpec.with(state.id(),
                            Map.of("facing", facing.getName()));
                }
                yield new BlockIntent(pos, state, OWNER,
                        HouseBlockPlanner.COMPONENT_PRIORITY);
            }
            case STAIR -> {
                Direction planSide = switch (action.facing()) {
                    case NORTH -> ladder.wall().getOpposite();
                    case SOUTH -> ladder.wall();
                    case EAST -> tangent;
                    case WEST -> tangent.getOpposite();
                    default -> ladder.wall().getOpposite();
                };
                Direction facing = context.orientation()
                        .toWorldDirection(planSide.getOpposite());
                yield new BlockIntent(pos,
                        BlockSpec.stair(context.materials().require(action.slot()).id(),
                                facing, action.top()),
                        OWNER, HouseBlockPlanner.COMPONENT_PRIORITY);
            }
            case SLAB -> new BlockIntent(pos,
                    BlockSpec.slab(context.materials().require(action.slot()).id(),
                            action.top()),
                    OWNER, HouseBlockPlanner.COMPONENT_PRIORITY);
        };
        if (intent == null) {
            return;
        }
        out.add(intent);
        if (action.kind() == ComponentProfile.TokenKind.MATERIAL
                && action.slot() == MaterialSlot.LADDER) {
            addLadderSupport(context, ladder, pos, existing, added, out);
        }
    }

    /** A ladder block needs a solid block on the wall side; add one when absent. */
    private static void addLadderSupport(
            ComponentContext context, AtticLadderPlanner.Ladder ladder, LocalPos pos,
            Map<LocalPos, BlockIntent> existing, Set<LocalPos> added,
            List<BlockIntent> out) {
        int x = pos.right() + ladder.wall().getStepX();
        int z = pos.forward() - HouseBlockPlanner.FORWARD_OFFSET
                + ladder.wall().getStepZ();
        LocalPos support = new LocalPos(x, pos.y(), z + HouseBlockPlanner.FORWARD_OFFSET);
        if (existing.containsKey(support) || !added.add(support)) {
            return;
        }
        out.add(new BlockIntent(support, context.materials().wall(),
                SUPPORT_OWNER, HouseBlockPlanner.COMPONENT_PRIORITY));
    }

    private static RoomPlan roomById(List<RoomPlan> rooms, String id) {
        for (RoomPlan room : rooms) {
            if (room.id().equals(id)) {
                return room;
            }
        }
        return null;
    }

    private static boolean nearDoor(Set<Long> doorColumns, int x, int z) {
        for (long column : doorColumns) {
            int dx = Math.abs(x - xOf(column));
            int dz = Math.abs(z - zOf(column));
            if (Math.max(dx, dz) <= 1) {
                return true;
            }
        }
        return false;
    }

    private static Set<Long> doorColumns(Map<LocalPos, BlockIntent> existing) {
        Set<Long> columns = new HashSet<>();
        for (BlockIntent intent : existing.values()) {
            if (intent.owner().startsWith("door.")) {
                columns.add(key(intent.pos().right(),
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
            }
        }
        return columns;
    }

    private static Map<LocalPos, BlockIntent> byPosition(List<BlockIntent> intents) {
        Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
        for (BlockIntent intent : intents) {
            BlockIntent previous = byPosition.get(intent.pos());
            if (previous == null || previous.priority() <= intent.priority()) {
                byPosition.put(intent.pos(), intent);
            }
        }
        return byPosition;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private static int xOf(long column) {
        return (int) (column >> 32);
    }

    private static int zOf(long column) {
        return (int) column;
    }
}
