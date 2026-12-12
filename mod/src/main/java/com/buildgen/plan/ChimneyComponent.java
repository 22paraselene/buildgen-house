package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Fireplace chimney bound to room types by the building config. A room type may
 * carry a percent chance per component; every eligible ground room rolls its own
 * subseed, so a house can end up with none, one, or several chimneys.
 *
 * <p>Geometry: the flue is a 3x3 cross-section whose middle depth row is the
 * room's exterior wall (one cell inside, the wall, one cell outside). The base
 * is wider (5 or 3) and four rows deep: two inside rows, the wall, one outside
 * row. Section grids, the hearth campfire/hay and the cap ring come from
 * {@code buildgen/configs/component/chimney.json}.</p>
 */
public final class ChimneyComponent implements HouseComponent {
    public static final String ID = "chimney";
    private static final ComponentProfile PROFILE = ConfigLoader.loadBundledComponentProfile(ID);
    private static final String OWNER = "component.chimney";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out) {
        Map<RoomType, Integer> chances = roomChances(setting);
        if (chances.isEmpty()) {
            return;
        }
        Map<LocalPos, BlockIntent> existing = byPosition(out);
        List<RoomPlan> rooms = new ArrayList<>(context.ground().floor().rooms());
        rooms.sort(Comparator.comparing(RoomPlan::id));
        for (RoomPlan room : rooms) {
            Integer chance = chances.get(room.spec().type());
            if (chance == null || chance <= 0) {
                continue;
            }
            StableRandom random = new StableRandom(
                    SeedResolver.derive(context.seed(), "components.chimney." + room.id()));
            if (random.nextInt(100) >= chance) {
                continue;
            }
            Placement placement = findPlacement(context, room, existing);
            if (placement != null) {
                place(context, placement, existing, out);
            }
        }
    }

    private static Map<RoomType, Integer> roomChances(ComponentSetting setting) {
        Map<RoomType, Integer> chances = new java.util.EnumMap<>(RoomType.class);
        for (Map.Entry<String, String> entry : setting.parameters().entrySet()) {
            if (!entry.getKey().startsWith("room.")) {
                continue;
            }
            try {
                RoomType type = RoomType.valueOf(
                        entry.getKey().substring("room.".length()).toUpperCase(Locale.ROOT));
                chances.put(type, Integer.parseInt(entry.getValue()));
            } catch (IllegalArgumentException ignored) {
                // An unknown room key is simply not an eligible room type.
            }
        }
        return chances;
    }

    private record Placement(
            RoomPlan room, int wallX, int wallZ, Side outside, Side tangent,
            int width, int height, int floorY) {
    }

    /** A single-storey house has no clear row to spare: shorten the hearth by one. */
    private static int baseHeight(ComponentContext context) {
        return context.twoStorey()
                ? PROFILE.baseHeight()
                : Math.max(1, Math.min(PROFILE.baseHeight(), context.storey() - 3));
    }

    private static Placement findPlacement(
            ComponentContext context, RoomPlan room, Map<LocalPos, BlockIntent> existing) {
        BuildingShell shell = context.groundShell();
        List<GridPos> walls = new ArrayList<>(shell.walls().keySet());
        walls.sort(Comparator.comparingInt(GridPos::x).thenComparingInt(GridPos::z));
        int floorY = context.floorY();
        for (GridPos wall : walls) {
            WallInfo info = shell.walls().get(wall);
            if (!info.exterior() || !info.roomIds().equals(Set.of(room.id()))) {
                continue;
            }
            Side outside = outsideSide(shell, wall.x(), wall.z());
            if (outside == null) {
                continue;
            }
            Side tangent = tangentOf(outside);
            for (int width : PROFILE.baseWidths()) {
                Placement placement = new Placement(room, wall.x(), wall.z(), outside,
                        tangent, width, baseHeight(context), floorY);
                if (fits(context, placement, shell, existing)) {
                    return placement;
                }
            }
        }
        return null;
    }

    private static boolean fits(
            ComponentContext context,
            Placement placement,
            BuildingShell shell,
            Map<LocalPos, BlockIntent> existing) {
        int half = placement.width() / 2;
        int transitionY = placement.floorY() + placement.height() + 1;
        int limit = context.twoStorey() ? context.upperY() : context.roofY();
        if (transitionY >= limit) {
            return false;
        }
        Set<LocalPos> footprint = new HashSet<>();
        for (int depth = 0; depth < 4; depth++) {
            for (int t = -half; t <= half; t++) {
                int[] cell = cell(placement, depth, t);
                LocalPos pos = local(cell[0], placement.floorY(), cell[1], context);
                if (existing.containsKey(pos)
                        && existing.get(pos).priority() >= HouseBlockPlanner.COMPONENT_PRIORITY) {
                    return false;
                }
                footprint.add(pos);
            }
        }
        // Wall run must be one straight exterior facade of this room.
        for (int t = -half; t <= half; t++) {
            int[] cell = cell(placement, 1, t);
            if (!shell.wallCells().contains(cell[0], cell[1])) {
                return false;
            }
            WallInfo info = shell.wallAt(new GridPos(cell[0], placement.floorY(), cell[1]))
                    .orElse(null);
            if (info == null || !info.exterior()
                    || !info.roomIds().equals(Set.of(placement.room().id()))) {
                return false;
            }
            if (outsideSide(shell, cell[0], cell[1]) != placement.outside()) {
                return false;
            }
        }
        // Inside rows must stay inside the room clear cells.
        for (int depth : List.of(2, 3)) {
            for (int t = -half; t <= half; t++) {
                int[] cell = cell(placement, depth, t);
                if (!placement.room().cells().contains(cell[0], cell[1])) {
                    return false;
                }
                for (LocalPos blocked : doorAndWindowCells(context, cell[0], cell[1])) {
                    if (existing.containsKey(blocked)
                            && existing.get(blocked).priority() >= HouseBlockPlanner.OPENING_PRIORITY) {
                        return false;
                    }
                }
            }
        }
        // Outside row must be open air, untouched by any shell.
        for (int t = -half; t <= half; t++) {
            int[] cell = cell(placement, 0, t);
            if (shell.structuralCells().contains(cell[0], cell[1])) {
                return false;
            }
            LocalPos pos = local(cell[0], placement.floorY() + 1, cell[1], context);
            if (existing.containsKey(pos)) {
                return false;
            }
        }
        return true;
    }

    private static Iterable<LocalPos> doorAndWindowCells(
            ComponentContext context, int x, int z) {
        List<LocalPos> cells = new ArrayList<>();
        for (int y = context.floorY() + 1; y <= context.floorY() + 4; y++) {
            cells.add(local(x, y, z, context));
        }
        return cells;
    }

    private static void place(
            ComponentContext context,
            Placement placement,
            Map<LocalPos, BlockIntent> existing,
            List<BlockIntent> out) {
        int half = placement.width() / 2;
        int floorY = placement.floorY();
        List<String> base = baseGrid(placement.width());
        char campfireToken = 'C';

        // Hearth floor: stone under the two inside rows, hay under the campfire.
        for (int depth : List.of(2, 3)) {
            for (int t = -half; t <= half; t++) {
                char token = PROFILE.token(baseGrid(placement.width()), depth, t + half);
                int[] cell = cell(placement, depth, t);
                LocalPos at = local(cell[0], floorY, cell[1], context);
                BlockSpec state = token == campfireToken
                        ? context.materials().hay()
                        : context.materials().chimneyFloor();
                add(out, at, state, HouseBlockPlanner.COMPONENT_PRIORITY);
            }
        }
        // Hearth body.
        for (int y = floorY + 1; y <= floorY + placement.height(); y++) {
            for (int depth = 0; depth < 4; depth++) {
                for (int t = -half; t <= half; t++) {
                    char token = PROFILE.token(base, depth, t + half);
                    int[] cell = cell(placement, depth, t);
                    LocalPos at = local(cell[0], y, cell[1], context);
                    if (token == '#') {
                        add(out, at, context.materials().chimneyBrick(),
                                HouseBlockPlanner.COMPONENT_PRIORITY);
                    } else if (token == campfireToken && y == floorY + 1) {
                        add(out, at, context.materials().campfire(),
                                HouseBlockPlanner.COMPONENT_PRIORITY);
                    }
                }
            }
        }
        // Transition row: close the 5x4 hearth onto the 3x3 flue with stairs.
        int transitionY = floorY + placement.height() + 1;
        for (int depth = 0; depth < 4; depth++) {
            for (int t = -half; t <= half; t++) {
                if (isFlueCell(depth, t)) {
                    char token = PROFILE.token(PROFILE.flueGrid(), depth, t + 1);
                    if (token == '#') {
                        int[] cell = cell(placement, depth, t);
                        add(out, local(cell[0], transitionY, cell[1], context),
                                context.materials().chimneyBrick(),
                                HouseBlockPlanner.COMPONENT_PRIORITY);
                    }
                    continue;
                }
                int[] cell = cell(placement, depth, t);
                Direction facing = stairFacing(placement, cell[0], cell[1]);
                add(out, local(cell[0], transitionY, cell[1], context),
                        BlockSpec.stair(context.materials().chimneyStairs().id(),
                                context.orientation().toWorldDirection(facing), true),
                        HouseBlockPlanner.COMPONENT_PRIORITY);
            }
        }
        // Flue: ring through the storeys, plum section on the upper storey.
        int roofTop = roofTop(context, placement, existing);
        int capY = roofTop + 1;
        for (int y = transitionY + 1; y < capY; y++) {
            boolean plum = context.twoStorey() && y > context.upperY();
            List<String> grid = plum ? PROFILE.plumGrid() : PROFILE.flueGrid();
            for (int depth = 0; depth < 3; depth++) {
                for (int t = -1; t <= 1; t++) {
                    int[] cell = cell(placement, depth, t);
                    LocalPos at = local(cell[0], y, cell[1], context);
                    char token = PROFILE.token(grid, depth, t + 1);
                    if (token == '#') {
                        add(out, at, context.materials().chimneyBrick(),
                                HouseBlockPlanner.COMPONENT_PRIORITY);
                    } else if (existing.containsKey(at)) {
                        // Open the smoke channel through floors, ceilings and roof.
                        add(out, at, BlockSpec.AIR, HouseBlockPlanner.COMPONENT_PRIORITY);
                    }
                }
            }
        }
        for (int depth = 0; depth < 3; depth++) {
            for (int t = -1; t <= 1; t++) {
                char token = PROFILE.token(PROFILE.capGrid(), depth, t + 1);
                if (token != 'L') {
                    continue;
                }
                int[] cell = cell(placement, depth, t);
                add(out, local(cell[0], capY, cell[1], context),
                        BlockSpec.slab(context.materials().roofSlab().id(), false),
                        HouseBlockPlanner.COMPONENT_PRIORITY);
            }
        }
    }

    private static List<String> baseGrid(int width) {
        List<String> full = PROFILE.baseGrid();
        if (full.isEmpty() || full.get(0).length() == width) {
            return full;
        }
        int trim = (full.get(0).length() - width) / 2;
        List<String> trimmed = new ArrayList<>();
        for (String row : full) {
            trimmed.add(row.substring(trim, trim + width));
        }
        return trimmed;
    }

    private static boolean isFlueCell(int depth, int t) {
        return depth <= 2 && t >= -1 && t <= 1;
    }

    /** Direction from a hearth cell toward the flue center, for transition stairs. */
    private static Direction stairFacing(Placement placement, int x, int z) {
        int[] center = cell(placement, 1, 0);
        int dx = center[0] - x;
        int dz = center[1] - z;
        if (Math.abs(dx) >= Math.abs(dz)) {
            return dx > 0 ? Direction.EAST : dx < 0 ? Direction.WEST : Direction.NORTH;
        }
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static int roofTop(
            ComponentContext context, Placement placement, Map<LocalPos, BlockIntent> existing) {
        int top = context.roofY();
        for (Map.Entry<LocalPos, BlockIntent> entry : existing.entrySet()) {
            if (!entry.getValue().owner().startsWith("roof")) {
                continue;
            }
            LocalPos pos = entry.getKey();
            int x = pos.right();
            int z = pos.forward() - HouseBlockPlanner.FORWARD_OFFSET;
            for (int depth = 0; depth < 3; depth++) {
                for (int t = -1; t <= 1; t++) {
                    int[] cell = cell(placement, depth, t);
                    if (cell[0] == x && cell[1] == z) {
                        top = Math.max(top, pos.y() + context.floorY());
                    }
                }
            }
        }
        return top;
    }

    private static int[] cell(Placement placement, int depth, int tangentIndex) {
        int depthOffset = 1 - depth;
        return new int[] {
                placement.wallX() + placement.outside().dx() * depthOffset
                        + placement.tangent().dx() * tangentIndex,
                placement.wallZ() + placement.outside().dz() * depthOffset
                        + placement.tangent().dz() * tangentIndex};
    }

    private static LocalPos local(int x, int y, int z, ComponentContext context) {
        return new LocalPos(x, y - context.floorY(), z + HouseBlockPlanner.FORWARD_OFFSET);
    }

    private static void add(List<BlockIntent> out, LocalPos pos, BlockSpec state, int priority) {
        out.add(new BlockIntent(pos, state, OWNER, priority));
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

    private static Side outsideSide(BuildingShell shell, int x, int z) {
        for (Side side : Side.values()) {
            int nx = x + side.dx();
            int nz = z + side.dz();
            if (!shell.floorCells().contains(nx, nz) && !shell.wallCells().contains(nx, nz)) {
                return side;
            }
        }
        return null;
    }

    private static Side tangentOf(Side outside) {
        return switch (outside) {
            case NORTH, SOUTH -> Side.EAST;
            case EAST, WEST -> Side.SOUTH;
        };
    }
}