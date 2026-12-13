package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.Side;
import com.buildgen.plan.ComponentPlacement.StoreySpan;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/** Selects exterior-wall sites; the shared renderer supplies all layer and block semantics. */
public final class ChimneyComponent extends ProfiledHouseComponent {
    public static final String ID = "chimney";
    private static final ComponentProfile PROFILE = ConfigLoader.loadBundledComponentProfile(ID);

    @Override
    public String id() {
        return ID;
    }

    @Override
    protected ComponentProfile profile() {
        return PROFILE;
    }

    @Override
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        Map<RoomType, Integer> chances = roomChances(setting);
        if (chances.isEmpty()) {
            return List.of();
        }
        List<RoomPlan> rooms = new ArrayList<>(context.ground().floor().rooms());
        rooms.sort(Comparator.comparing(RoomPlan::id));
        List<ComponentPlacement> placements = new ArrayList<>();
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
            ComponentPlacement placement = findPlacement(context, room, world);
            if (placement != null) {
                placements.add(placement);
            }
        }
        return List.copyOf(placements);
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
                // Room entries unknown to this component do not select a placement.
            }
        }
        return chances;
    }

    private static ComponentPlacement findPlacement(
            ComponentContext context, RoomPlan room, ComponentWorld world) {
        BuildingShell shell = context.groundShell();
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
            for (ComponentProfile.WidthProfile variant : PROFILE.widths()) {
                ComponentPlacement placement = placement(context, room, wall, outside, variant.width());
                if (fits(context, placement, variant, world)) {
                    return placement;
                }
            }
        }
        return null;
    }

    private static ComponentPlacement placement(
            ComponentContext context, RoomPlan room, GridPos wall, Side outside, int width) {
        List<StoreySpan> storeys = new ArrayList<>();
        storeys.add(new StoreySpan(ComponentProfile.Anchor.STOREY_1,
                context.floorY(), context.twoStorey() ? context.upperY() : context.roofY()));
        if (context.twoStorey()) {
            storeys.add(new StoreySpan(ComponentProfile.Anchor.STOREY_2,
                    context.upperY(), context.roofY()));
        }
        Direction inward = directionOf(outside.opposite());
        return new ComponentPlacement(room, wall.x(), wall.z(), inward,
                directionOf(tangentOf(outside)), directionOf(outside), width,
                storeys, false, false, true);
    }

    /** A candidate is accepted only when its actual expanded storey rows fit. */
    private static boolean fits(
            ComponentContext context,
            ComponentPlacement placement,
            ComponentProfile.WidthProfile variant,
            ComponentWorld world) {
        if (!keepsClearOfOpenings(context, placement, variant, world)) {
            return false;
        }
        for (StoreySpan span : placement.storeys()) {
            for (Map.Entry<Integer, List<ComponentProfile.SectionSpec>> row
                    : ComponentProfileRenderer.storeyRows(variant, span).entrySet()) {
                for (ComponentProfile.SectionSpec section : row.getValue()) {
                    List<String> grid = section.grid();
                    for (int depth = 0; depth < grid.size(); depth++) {
                        String line = grid.get(depth);
                        for (int column = 0; column < line.length(); column++) {
                            int[] cell = placement.cell(depth, column - (line.length() - 1) / 2);
                            if (!cellAllowed(context, placement, depth, cell)) {
                                return false;
                            }
                            BlockIntent existing = world.get(local(cell[0], row.getKey(), cell[1], context));
                            if (existing != null
                                    && existing.priority() >= HouseBlockPlanner.COMPONENT_PRIORITY) {
                                return false;
                            }
                        }
                    }
                }
            }
        }
        return true;
    }

    private static boolean cellAllowed(
            ComponentContext context, ComponentPlacement placement, int depth, int[] cell) {
        BuildingShell shell = context.groundShell();
        if (depth == 1) {
            if (!shell.wallCells().contains(cell[0], cell[1])) {
                return false;
            }
            WallInfo info = shell.wallAt(new GridPos(cell[0], context.floorY(), cell[1])).orElse(null);
            if (info != null && !info.exterior()) {
                return false;
            }
            if (info != null && !info.roomIds().equals(Set.of(placement.room().id()))) {
                return false;
            }
            return outsideSide(shell, cell[0], cell[1]) == sideOf(placement.inward().getOpposite());
        }
        if (depth == 0) {
            return !shell.structuralCells().contains(cell[0], cell[1]);
        }
        return placement.room().cells().contains(cell[0], cell[1]);
    }

    /** The chimney avoids the entry facade and a one-cell Chebyshev opening ring. */
    private static boolean keepsClearOfOpenings(
            ComponentContext context,
            ComponentPlacement placement,
            ComponentProfile.WidthProfile variant,
            ComponentWorld world) {
        GridPos entry = context.doors().entryWallCell();
        Side entryOutside = outsideSide(context.groundShell(), entry.x(), entry.z());
        Direction inward = placement.inward();
        Side outside = sideOf(inward.getOpposite());
        if (entryOutside == outside) {
            return false;
        }
        Set<Long> footprint = new HashSet<>();
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            for (int depth = 0; depth < section.grid().size(); depth++) {
                String row = section.grid().get(depth);
                for (int column = 0; column < row.length(); column++) {
                    int[] cell = placement.cell(depth, column - (row.length() - 1) / 2);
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
        for (BlockIntent intent : world.values()) {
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

    private static LocalPos local(int x, int y, int z, ComponentContext context) {
        return new LocalPos(x, y - context.floorY(), z + HouseBlockPlanner.FORWARD_OFFSET);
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

    private static Side sideOf(Direction direction) {
        return switch (direction) {
            case NORTH -> Side.NORTH;
            case EAST -> Side.EAST;
            case SOUTH -> Side.SOUTH;
            case WEST -> Side.WEST;
            default -> throw new IllegalArgumentException("vertical side: " + direction);
        };
    }

    private static Side tangentOf(Side outside) {
        return switch (outside) {
            case NORTH, SOUTH -> Side.EAST;
            case EAST, WEST -> Side.SOUTH;
        };
    }
}
