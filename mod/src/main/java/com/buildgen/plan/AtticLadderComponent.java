package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Data-driven layout around the attic ladder. Placement rules stay in
 * {@link AtticLadderPlanner}; this component only decorates the small window the
 * planner allows, layer by layer.
 *
 * <p>The profile grid is 3x3 around the ladder column: row 0 is the wall side,
 * row 1 is the ladder column row, row 2 is the room side; columns are left,
 * centre, right as seen while facing the wall. A section's {@code FLOOR} offset
 * is the row above the storey floor: 1..storey are the ladder layers, storey+1
 * is the single cell above the attic floor (the "+1" row). The centre of a
 * ladder layer is ignored (the ladder itself stays a ladder); only clear cells
 * of the ladder's own room, without any existing planned block, accept decor.</p>
 */
public final class AtticLadderComponent implements HouseComponent {
    public static final String ID = "attic_ladder";
    private static final String OWNER = "component.attic_ladder";
    private static final int WIDTH = 3;
    private static final int CENTRE = 1;
    private static final ComponentProfile PROFILE =
            ConfigLoader.loadBundledComponentProfile(ID);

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
        Set<Long> doorColumns = doorColumns(existing);
        int storeyFloor = context.twoStorey() ? context.upperY() : context.floorY();
        int ceiling = context.roofY();
        List<RoomPlan> rooms = context.twoStorey()
                ? context.upper().orElseThrow().rooms().rooms()
                : context.ground().floor().rooms();
        for (AtticLadderPlanner.Ladder ladder : plan.orElseThrow().ladders()) {
            RoomPlan room = roomById(rooms, ladder.roomId());
            if (room == null) {
                continue;
            }
            Direction wall = ladder.wall();
            Direction tangent = wall.getClockWise();
            for (ComponentProfile.SectionSpec section : variant.sections()) {
                if (section.anchor() != ComponentProfile.Anchor.FLOOR) {
                    continue;
                }
                int rowY = storeyFloor + section.offset();
                if (rowY < storeyFloor + 1 || rowY > ceiling + 1) {
                    continue;
                }
                boolean aboveAttic = rowY == ceiling + 1;
                List<String> grid = section.grid();
                for (int depth = 0; depth < grid.size(); depth++) {
                    String row = grid.get(depth);
                    int depthOffset = CENTRE - depth;
                    for (int column = 0; column < row.length(); column++) {
                        int tangentIndex = column - (row.length() - 1) / 2;
                        boolean centre = depth == CENTRE && tangentIndex == 0;
                        if (aboveAttic ? !centre : centre) {
                            continue;
                        }
                        int x = ladder.x() + wall.getStepX() * depthOffset
                                + tangent.getStepX() * tangentIndex;
                        int z = ladder.z() + wall.getStepZ() * depthOffset
                                + tangent.getStepZ() * tangentIndex;
                        if (!aboveAttic && !room.cells().contains(x, z)) {
                            continue;
                        }
                        if (nearDoor(doorColumns, x, z)) {
                            continue;
                        }
                        LocalPos pos = new LocalPos(x, rowY - context.floorY(),
                                z + HouseBlockPlanner.FORWARD_OFFSET);
                        if (existing.containsKey(pos)) {
                            continue;
                        }
                        emit(context, profile, row.charAt(column), ladder, tangent, pos, out);
                    }
                }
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
            ComponentContext context, ComponentProfile profile, char token,
            AtticLadderPlanner.Ladder ladder, Direction tangent, LocalPos pos,
            List<BlockIntent> out) {
        ComponentProfile.TokenAction action = profile.actionAt(token);
        switch (action.kind()) {
            case NONE -> {
            }
            case AIR -> out.add(new BlockIntent(pos, BlockSpec.AIR, OWNER,
                    HouseBlockPlanner.COMPONENT_PRIORITY));
            case MATERIAL -> out.add(new BlockIntent(pos,
                    context.materials().require(action.slot()), OWNER,
                    HouseBlockPlanner.COMPONENT_PRIORITY));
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
                out.add(new BlockIntent(pos,
                        BlockSpec.stair(context.materials().require(action.slot()).id(),
                                facing, action.top()),
                        OWNER, HouseBlockPlanner.COMPONENT_PRIORITY));
            }
            case SLAB -> out.add(new BlockIntent(pos,
                    BlockSpec.slab(context.materials().require(action.slot()).id(), action.top()),
                    OWNER, HouseBlockPlanner.COMPONENT_PRIORITY));
        }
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