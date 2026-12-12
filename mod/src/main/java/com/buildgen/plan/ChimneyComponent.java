package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.seed.SeedResolver;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.Side;
import com.buildgen.style.MaterialSlot;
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
 * Component driven entirely by {@code component/chimney.json}: width variants,
 * section anchors, token grids and section priority all come from the file.
 *
 * <p>The component itself only supplies the things data cannot know: which
 * rooms may host it (percent chance per room type from the building config),
 * where a straight exterior wall of that room is, how a depth row maps to
 * inside/wall/outside, and how section anchors map to this house's levels.</p>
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
                // Not a room type this component understands.
            }
        }
        return chances;
    }

    private record Placement(
            RoomPlan room, int wallX, int wallZ, Side outside, Side tangent, int width) {
    }

    private static Placement findPlacement(
            ComponentContext context, RoomPlan room, Map<LocalPos, BlockIntent> existing) {
        var shell = context.groundShell();
        List<GridPos> walls = new ArrayList<>(shell.walls().keySet());
        walls.sort(Comparator.comparingInt(GridPos::x).thenComparingInt(GridPos::z));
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
            for (ComponentProfile.WidthProfile variant : PROFILE.widths()) {
                Placement placement = new Placement(room, wall.x(), wall.z(), outside, tangent,
                        variant.width());
                if (fits(context, placement, variant, existing)) {
                    return placement;
                }
            }
        }
        return null;
    }

    /** Horizontal checks plus "the anchor rows this house has must be usable". */
    private static boolean fits(
            ComponentContext context,
            Placement placement,
            ComponentProfile.WidthProfile variant,
            Map<LocalPos, BlockIntent> existing) {
        int floorY = context.floorY();
        var shell = context.groundShell();
        int ceiling1 = context.twoStorey() ? context.upperY() : context.roofY();
        if (!keepsClearOfOpenings(context, placement, variant, existing)) {
            return false;
        }
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            List<Integer> rows = anchoredRows(section, context, floorY, ceiling1);
            if (rows.isEmpty()) {
                continue;
            }
            List<String> grid = section.grid();
            for (int y : rows) {
                for (int depth = 0; depth < grid.size(); depth++) {
                    String row = grid.get(depth);
                    for (int column = 0; column < row.length(); column++) {
                        int t = column - (row.length() - 1) / 2;
                        int[] cell = cell(placement, depth, t);
                        if (!cellAllowed(context, placement, depth, cell, existing)) {
                            return false;
                        }
                        LocalPos pos = local(cell[0], y, cell[1], context);
                        if (existing.containsKey(pos)
                                && existing.get(pos).priority()
                                        >= HouseBlockPlanner.COMPONENT_PRIORITY) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private static boolean cellAllowed(
            ComponentContext context,
            Placement placement,
            int depth,
            int[] cell,
            Map<LocalPos, BlockIntent> existing) {
        var shell = context.groundShell();
        if (depth == 1) {
            if (!shell.wallCells().contains(cell[0], cell[1])) {
                return false;
            }
            WallInfo info = shell.wallAt(new GridPos(cell[0], context.floorY(), cell[1]))
                    .orElse(null);
            if (info != null && !info.exterior()) {
                return false;
            }
            if (info != null && !info.roomIds().equals(Set.of(placement.room().id()))) {
                return false;
            }
            if (outsideSide(shell, cell[0], cell[1]) != placement.outside()) {
                return false;
            }
            return true;
        }
        if (depth == 0) {
            return !shell.structuralCells().contains(cell[0], cell[1]);
        }
        return placement.room().cells().contains(cell[0], cell[1]);
    }

    /**
     * Two rules for openings: the chimney never sits on the entry facade, and no
     * door or already-placed window may be within one cell of it. Openings that
     * are placed later (ground doors/windows) keep this distance through the
     * planner's component ring; doors already in the plan are checked here.
     */
    private static boolean keepsClearOfOpenings(
            ComponentContext context,
            Placement placement,
            ComponentProfile.WidthProfile variant,
            Map<LocalPos, BlockIntent> existing) {
        GridPos entry = context.doors().entryWallCell();
        Side entryOutside = outsideSide(context.groundShell(), entry.x(), entry.z());
        if (entryOutside == placement.outside()) {
            return false;
        }
        Set<Long> footprint = new HashSet<>();
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            for (int depth = 0; depth < section.grid().size(); depth++) {
                String row = section.grid().get(depth);
                for (int column = 0; column < row.length(); column++) {
                    int t = column - (row.length() - 1) / 2;
                    int[] cell = cell(placement, depth, t);
                    footprint.add(columnKey(cell[0], cell[1]));
                }
            }
        }
        for (CellSet.Cell door : context.doors().doorWallCells()) {
            if (tooClose(footprint, door.x(), door.z())) {
                return false;
            }
        }
        for (CellSet.Cell head : context.doors().doorHeadCells()) {
            if (tooClose(footprint, head.x(), head.z())) {
                return false;
            }
        }
        for (BlockIntent intent : existing.values()) {
            if (!intent.owner().startsWith("door.") && !intent.owner().equals("window")) {
                continue;
            }
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            if (tooClose(footprint, x, z)) {
                return false;
            }
        }
        return true;
    }

    private static boolean tooClose(Set<Long> footprint, int x, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (footprint.contains(columnKey(x + dx, z + dz))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static long columnKey(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private static void place(
            ComponentContext context,
            Placement placement,
            Map<LocalPos, BlockIntent> existing,
            List<BlockIntent> out) {
        Set<LocalPos> claimed = new HashSet<>();
        int floorY = context.floorY();
        int ceiling1 = context.twoStorey() ? context.upperY() : context.roofY();
        ComponentProfile.WidthProfile variant = null;
        for (ComponentProfile.WidthProfile candidate : PROFILE.widths()) {
            if (candidate.width() == placement.width()) {
                variant = candidate;
                break;
            }
        }
        if (variant == null) {
            return;
        }
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            if (section.anchor() == ComponentProfile.Anchor.ROOF
                    || section.anchor() == ComponentProfile.Anchor.ROOF_PLUS) {
                placeRoofSection(context, placement, section, existing, claimed, out);
                continue;
            }
            List<Integer> rows = anchoredRows(section, context, floorY, ceiling1);
            for (int y : rows) {
                placeRow(context, placement, section.grid(), y, claimed, out);
            }
        }
    }

    private static void placeRoofSection(
            ComponentContext context,
            Placement placement,
            ComponentProfile.SectionSpec section,
            Map<LocalPos, BlockIntent> existing,
            Set<LocalPos> claimed,
            List<BlockIntent> out) {
        List<String> grid = section.grid();
        // One cap plane for the whole footprint: the highest roof row under the
        // section, not each column's own row.
        int roofTop = Integer.MIN_VALUE;
        for (int depth = 0; depth < grid.size(); depth++) {
            String row = grid.get(depth);
            for (int column = 0; column < row.length(); column++) {
                int t = column - (row.length() - 1) / 2;
                int[] cell = cell(placement, depth, t);
                roofTop = Math.max(roofTop, roofTop(context, cell[0], cell[1], existing));
            }
        }
        for (int depth = 0; depth < grid.size(); depth++) {
            String row = grid.get(depth);
            for (int column = 0; column < row.length(); column++) {
                int t = column - (row.length() - 1) / 2;
                int[] cell = cell(placement, depth, t);
                int from;
                int to;
                if (section.anchor() == ComponentProfile.Anchor.ROOF_PLUS) {
                    from = roofTop + section.offset();
                    to = from;
                } else {
                    from = context.roofY() - 1;
                    to = roofTop;
                }
                for (int y = from; y <= to; y++) {
                    LocalPos pos = local(cell[0], y, cell[1], context);
                    if (!claimed.add(pos)) {
                        continue;
                    }
                    char token = row.charAt(column);
                    emit(context, token, placement, cell, pos, out);
                }
            }
        }
    }

    private static int roofTop(
            ComponentContext context, int x, int z, Map<LocalPos, BlockIntent> existing) {
        int top = context.roofY() - 1;
        for (Map.Entry<LocalPos, BlockIntent> entry : existing.entrySet()) {
            if (!entry.getValue().owner().startsWith("roof")) {
                continue;
            }
            LocalPos pos = entry.getKey();
            if (pos.right() == x
                    && pos.forward() - HouseBlockPlanner.FORWARD_OFFSET == z) {
                top = Math.max(top, pos.y() + context.floorY());
            }
        }
        return top;
    }

    private static void placeRow(
            ComponentContext context,
            Placement placement,
            List<String> grid,
            int y,
            Set<LocalPos> claimed,
            List<BlockIntent> out) {
        for (int depth = 0; depth < grid.size(); depth++) {
            String row = grid.get(depth);
            for (int column = 0; column < row.length(); column++) {
                int t = column - (row.length() - 1) / 2;
                int[] cell = cell(placement, depth, t);
                LocalPos pos = local(cell[0], y, cell[1], context);
                if (!claimed.add(pos)) {
                    continue;
                }
                emit(context, row.charAt(column), placement, cell, pos, out);
            }
        }
    }

    private static void emit(
            ComponentContext context,
            char token,
            Placement placement,
            int[] cell,
            LocalPos pos,
            List<BlockIntent> out) {
        ComponentProfile.TokenAction action = PROFILE.actionAt(token);
        switch (action.kind()) {
            case NONE -> {
            }
            case AIR -> out.add(new BlockIntent(pos, BlockSpec.AIR, OWNER,
                    HouseBlockPlanner.COMPONENT_PRIORITY));
            case MATERIAL -> out.add(new BlockIntent(pos,
                    context.materials().require(action.slot()), OWNER,
                    HouseBlockPlanner.COMPONENT_PRIORITY));
            case STAIR -> {
                Side planSide = switch (action.facing()) {
                    case NORTH -> placement.outside();
                    case SOUTH -> placement.outside().opposite();
                    case EAST -> placement.tangent();
                    case WEST -> placement.tangent().opposite();
                    default -> placement.outside();
                };
                // Glyph arrows are read as the viewer sees the stair; the block
                // state facing points the opposite way, so mirror it here.
                Direction facing = context.orientation()
                        .toWorldDirection(directionOf(planSide).getOpposite());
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


    /** Empty list means this anchor has no rows in this house. */
    private static List<Integer> anchoredRows(
            ComponentProfile.SectionSpec section,
            ComponentContext context,
            int floorY,
            int ceiling1) {
        List<Integer> rows = new ArrayList<>();
        switch (section.anchor()) {
            case FLOOR -> {
                int y = floorY + section.offset();
                if (y >= floorY - 3 && y < ceiling1) {
                    rows.add(y);
                }
            }
            case STOREY_1 -> {
                if (section.offset() == 0) {
                    for (int y = floorY + 1; y < ceiling1; y++) {
                        rows.add(y);
                    }
                } else {
                    int y = ceiling1 - 1 + section.offset();
                    if (y > floorY && y < ceiling1) {
                        rows.add(y);
                    }
                }
            }
            case CEILING_1 -> rows.add(ceiling1);
            case STOREY_2 -> {
                if (context.twoStorey()) {
                    if (section.offset() == 0) {
                        for (int y = context.upperY() + 1; y < context.roofY(); y++) {
                            rows.add(y);
                        }
                    } else {
                        // A non-zero offset addresses one row relative to the top
                        // clear row of this storey, so a "top row" section can be
                        // listed before the full-storey section and claim it.
                        int y = context.roofY() - 1 + section.offset();
                        if (y > context.upperY() && y < context.roofY()) {
                            rows.add(y);
                        }
                    }
                }
            }
            case CEILING_2 -> {
                if (context.twoStorey()) {
                    rows.add(context.roofY());
                }
            }
            case ROOF, ROOF_PLUS -> {
            }
        }
        return rows;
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

    private static Direction directionOf(Side side) {
        return switch (side) {
            case NORTH -> Direction.NORTH;
            case EAST -> Direction.EAST;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
        };
    }

    private static Side tangentOf(Side outside) {
        return switch (outside) {
            case NORTH, SOUTH -> Side.EAST;
            case EAST, WEST -> Side.SOUTH;
        };
    }
}