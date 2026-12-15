package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.Side;
import com.buildgen.plan.ComponentPlacement.StoreySpan;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/** Selects exterior-wall sites; the shared renderer supplies all layer and block semantics. */
public final class ChimneyComponent extends ProfiledHouseComponent {
    public static final String ID = "chimney";

    @Override
    public String id() {
        return ID;
    }

    @Override
    protected ComponentProfile profile(ComponentContext context) {
        return context.style().component(ID);
    }

    @Override
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        List<RoomPlan> rooms = new ArrayList<>(context.ground().floor().rooms());
        rooms.sort(Comparator.comparing(RoomPlan::id));
        List<ComponentPlacement> placements = new ArrayList<>();
        for (RoomPlan room : rooms) {
            ComponentRuleResolver.ResolvedRule rule = context.rule(room, ID, 1);
            if (!rule.enabled() || rule.chance() <= 0) {
                continue;
            }
            StableRandom random = new StableRandom(
                    SeedResolver.derive(context.seed(), "components.chimney." + room.id()));
            if (!ComponentRuleResolver.roll(rule.chance(), random)) {
                continue;
            }
            int count = ComponentRuleResolver.chooseCount(rule.count(), random);
            Set<Long> usedWalls = new HashSet<>();
            for (int i = 0; i < count; i++) {
                ComponentPlacement placement = findPlacement(context, room, world, usedWalls);
                if (placement == null) {
                    break;
                }
                usedWalls.add(columnKey(placement.x(), placement.z()));
                placements.add(placement);
            }
        }
        return List.copyOf(placements);
    }

    private static ComponentPlacement findPlacement(
            ComponentContext context, RoomPlan room, ComponentWorld world, Set<Long> usedWalls) {
        BuildingShell shell = context.groundShell();
        ComponentProfile profile = context.style().component(ID);
        int wallRow = profile.requireWallLine() - 1;
        List<GridPos> walls = new ArrayList<>(shell.walls().keySet());
        walls.sort(Comparator.comparingInt(GridPos::x).thenComparingInt(GridPos::z));
        for (GridPos wall : walls) {
            if (usedWalls.contains(columnKey(wall.x(), wall.z()))) {
                continue;
            }
            WallInfo info = shell.walls().get(wall);
            if (!info.exterior() || !info.roomIds().equals(Set.of(room.id()))) {
                continue;
            }
            Side outside = outsideSide(shell, wall.x(), wall.z());
            if (outside == null) {
                continue;
            }
            for (ComponentProfile.WidthProfile variant
                    : context.style().component(ID).widths()) {
                ComponentPlacement placement = placement(
                        context, profile, room, wall, outside, variant.width());
                if (fits(context, placement, variant, world, wallRow)) {
                    return placement;
                }
            }
        }
        return null;
    }

    private static ComponentPlacement placement(
            ComponentContext context, ComponentProfile profile, RoomPlan room,
            GridPos wall, Side outside, int width) {
        List<StoreySpan> storeys = new ArrayList<>();
        storeys.add(new StoreySpan(ComponentProfile.Anchor.STOREY_1,
                context.floorY(), context.twoStorey() ? context.upperY() : context.roofY()));
        if (context.twoStorey()) {
            storeys.add(new StoreySpan(ComponentProfile.Anchor.STOREY_2,
                    context.upperY(), context.roofY()));
        }
        Direction inward = directionOf(outside.opposite());
        return ComponentPlacement.atWall(room, wall.x(), wall.z(), inward,
                directionOf(tangentOf(outside)), directionOf(outside), width,
                storeys, false, ComponentPlacement.DEFAULT_PROFILE, "", profile);
    }

    /** A candidate is accepted only when its actual expanded storey rows fit. */
    private static boolean fits(
            ComponentContext context,
            ComponentPlacement placement,
            ComponentProfile.WidthProfile variant,
            ComponentWorld world,
            int wallRow) {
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
                            if (!cellAllowed(context, placement, depth, cell, wallRow)) {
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
            ComponentContext context, ComponentPlacement placement, int depth, int[] cell,
            int wallRow) {
        BuildingShell shell = context.groundShell();
        if (depth == wallRow) {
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
        if (depth < wallRow) {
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
