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
        return placements(new Geometry(context.ground(),context.groundShell(),context.doors(),context.upperFloors(),
                context.config(),context.style(),context.seed(),context.doorSites()),world);
    }

    private record Geometry(GroundFloorPlan ground,BuildingShell groundShell,DoorPlan doors,
            List<UpperFloorPlan> upperFloors,com.buildgen.config.BuildingConfig config,
            com.buildgen.style.StylePack style,long seed,List<DoorSite> sites){
        int floorY(){return ground.floor().floorY();}
        int roofY(){return (upperFloors.isEmpty()?floorY():upperFloors.getLast().floorY())+ground.program().storeyHeight();}
        boolean twoStorey(){return !upperFloors.isEmpty();}
    }

    static CellSet reserve(GroundFloorPlan ground,BuildingShell shell,DoorPlan doors,List<UpperFloorPlan> upper,
            com.buildgen.config.BuildingConfig config,com.buildgen.style.StylePack style,long seed,List<DoorSite> sites){
        var columns=CellSet.builder();
        var geometry=new Geometry(ground,shell,doors,upper,config,style,seed,sites);
        for(var placement:placements(geometry,null)){
            var profile=style.component(ID);
            for(var section:profile.widthVariant(placement.width()).sections()){
                for(int d=0;d<profile.requireWallLine()-1 && d<section.grid().size();d++){
                    int n=section.grid().get(d).length();
                    for(int k=0;k<n;k++){
                        int[] c=placement.cell(d,k-(n-1)/2);
                        columns.add(new com.buildgen.geom.RectInt(c[0],c[0]+1,c[1],c[1]+1));
                    }
                }
            }
        }
        return columns.build();
    }

    private static List<ComponentPlacement> placements(Geometry context,ComponentWorld world){
        List<RoomPlan> rooms = new ArrayList<>(context.ground().floor().rooms());
        rooms.sort(Comparator.comparing(RoomPlan::id));
        List<ComponentPlacement> placements = new ArrayList<>();
        Set<Long> usedColumns = new HashSet<>();
        for (RoomPlan room : rooms) {
            ComponentRuleResolver.ResolvedRule rule = ComponentRuleResolver.resolve(context.config(),ID,room.configRoomId(),room.copyIndex(),1);
            if (!rule.enabled() || rule.chance() <= 0) {
                continue;
            }
            StableRandom random = new StableRandom(
                    SeedResolver.derive(context.seed(), "components.chimney." + room.id()));
            if (!ComponentRuleResolver.roll(rule.chance(), random)) {
                continue;
            }
            int count = ComponentRuleResolver.chooseCount(rule.count(), random);
            int before = placements.size();
            for (int i = 0; i < count; i++) {
                ComponentPlacement placement = findPlacement(context, room, world, usedColumns);
                if (placement == null) {
                    break;
                }
                reserveChimneyColumns(context, placement, usedColumns);
                placements.add(placement);
            }
            if (world!=null && rule.required() && placements.size() != before + count) {
                GenerationReport.add("房间 " + room.configRoomId()
                        + " 的烟囱无可用外墙，已跳过生成");
            }
        }
        return List.copyOf(placements);
    }

    private static void reserveChimneyColumns(
            Geometry context, ComponentPlacement placement, Set<Long> usedColumns) {
        ComponentProfile profile = context.style().component(ID);
        ComponentProfile.WidthProfile variant = profile.widthVariant(placement.width());
        if (variant == null) {
            usedColumns.add(CellSet.columnKey(placement.x(), placement.z()));
            return;
        }
        int half = (placement.width() - 1) / 2;
        int maxDepth = 0;
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            maxDepth = Math.max(maxDepth, section.grid().size());
        }
        for (int depth = 0; depth < maxDepth; depth++) {
            for (int turn = -half; turn <= placement.width() - 1 - half; turn++) {
                int[] cell = placement.cell(depth, turn);
                usedColumns.add(CellSet.columnKey(cell[0], cell[1]));
            }
        }
    }

    private static boolean overlapsUsed(
            ComponentPlacement placement, ComponentProfile.WidthProfile variant, Set<Long> usedColumns) {
        if (usedColumns.isEmpty()) {
            return false;
        }
        int half = (placement.width() - 1) / 2;
        int maxDepth = 0;
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            maxDepth = Math.max(maxDepth, section.grid().size());
        }
        for (int depth = 0; depth < maxDepth; depth++) {
            for (int turn = -half; turn <= placement.width() - 1 - half; turn++) {
                int[] cell = placement.cell(depth, turn);
                if (usedColumns.contains(CellSet.columnKey(cell[0], cell[1]))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static ComponentPlacement findPlacement(
            Geometry context, RoomPlan room, ComponentWorld world, Set<Long> usedWalls) {
        BuildingShell shell = context.groundShell();
        ComponentProfile profile = context.style().component(ID);
        int wallRow = profile.requireWallLine() - 1;
        List<GridPos> walls = new ArrayList<>(shell.walls().keySet());
        walls.sort(Comparator.comparingInt(GridPos::x).thenComparingInt(GridPos::z));
        boolean keepOuterForUpperRooms = "blacksmith".equals(context.config().id());
        for (GridPos wall : walls) {
            if (usedWalls.contains(CellSet.columnKey(wall.x(), wall.z()))) {
                continue;
            }
            WallInfo info = shell.walls().get(wall);
            if (!info.exterior() || !info.roomIds().equals(Set.of(room.id()))) {
                continue;
            }
            Side outside = shell.outsideSide(wall.x(), wall.z());
            if (outside == null) {
                continue;
            }
            for (ComponentProfile.WidthProfile variant
                    : context.style().component(ID).widths()) {
                ComponentPlacement placement = placement(
                        context, profile, room, wall, outside, variant.width());
                if (!overlapsUsed(placement, variant, usedWalls)
                        && fits(context, placement, variant, world, wallRow)
                        && (!keepOuterForUpperRooms
                        || outerToUpperRooms(context, placement, variant))) {
                    return placement;
                }
            }
        }
        return null;
    }

    private static ComponentPlacement placement(
            Geometry context, ComponentProfile profile, RoomPlan room,
            GridPos wall, Side outside, int width) {
        List<StoreySpan> storeys = new ArrayList<>();
        storeys.add(new StoreySpan(ComponentProfile.Anchor.STOREY_1,
                context.floorY(), context.upperFloors().isEmpty()
                        ? context.roofY() : context.upperFloors().getFirst().floorY()));
        if (context.twoStorey()) {
            int previousY = context.upperFloors().getFirst().floorY();
            for (int index = 1; index < context.upperFloors().size(); index++) {
                UpperFloorPlan floor = context.upperFloors().get(index);
                storeys.add(new StoreySpan(ComponentProfile.Anchor.STOREY_2,
                        previousY, floor.floorY()));
                previousY = floor.floorY();
            }
            storeys.add(new StoreySpan(ComponentProfile.Anchor.STOREY_2,
                    previousY, context.roofY()));
        }
        Direction inward = Orientation.directionOf(outside.opposite());
        return ComponentPlacement.atWall(room, wall.x(), wall.z(), inward,
                Orientation.directionOf(tangentOf(outside)), Orientation.directionOf(outside), width,
                storeys, false, ComponentPlacement.DEFAULT_PROFILE, "", profile);
    }

    /** A candidate is accepted only when its actual expanded storey rows fit. */
    private static boolean fits(
            Geometry context,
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

    /**
     * A blacksmith chimney may pierce upper walls and roofs, but its footprint
     * must not occupy a clear cell of an upper room. Walls whose upward column
     * is blocked by indoor clear space are tried only after unobstructed ones.
     */
    private static boolean outerToUpperRooms(Geometry context,
            ComponentPlacement placement, ComponentProfile.WidthProfile variant) {
        if (context.upperFloors().isEmpty()) {
            return true;
        }
        List<RoomPlan> upperRooms = context.upperFloors().stream()
                .flatMap(floor -> floor.rooms().rooms().stream()).toList();
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            for (int depth = 0; depth < section.grid().size(); depth++) {
                String row = section.grid().get(depth);
                for (int column = 0; column < row.length(); column++) {
                    int[] cell = placement.cell(depth, column - (row.length() - 1) / 2);
                    for (RoomPlan room : upperRooms) {
                        if (room.cells().contains(cell[0], cell[1])) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private static boolean cellAllowed(
            Geometry context, ComponentPlacement placement, int depth, int[] cell,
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
            return shell.outsideSide(cell[0], cell[1])
                    == Orientation.sideOf(placement.inward().getOpposite());
        }
        if (depth < wallRow) {
            for(var annex:context.ground().floor().annexPlans()){
                if(annex.shack().reserved().contains(cell[0],cell[1]) || annex.room().cornerPostCells().contains(cell[0],cell[1]))return false;
            }
            return !shell.structuralCells().contains(cell[0], cell[1]);
        }
        return placement.room().cells().contains(cell[0], cell[1]);
    }

    /** The chimney avoids the entry facade and a one-cell Chebyshev opening ring. */
    private static boolean keepsClearOfOpenings(
            Geometry context,
            ComponentPlacement placement,
            ComponentProfile.WidthProfile variant,
            ComponentWorld world) {
        GridPos entry = context.doors().entryWallCell();
        Side entryOutside = context.groundShell().outsideSide(entry.x(), entry.z());
        Direction inward = placement.inward();
        Side outside = Orientation.sideOf(inward.getOpposite());
        if (entryOutside == outside) {
            return false;
        }
        Set<Long> footprint = new HashSet<>();
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            for (int depth = 0; depth < section.grid().size(); depth++) {
                String row = section.grid().get(depth);
                for (int column = 0; column < row.length(); column++) {
                    int[] cell = placement.cell(depth, column - (row.length() - 1) / 2);
                    footprint.add(CellSet.columnKey(cell[0], cell[1]));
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
        for (var site : context.sites()) for (var leaf : site.layout().leaves()) {
            if (tooClose(footprint, leaf.cell().x(), leaf.cell().z())) return false;
        }
        if(world==null)return true;
        for (BlockIntent intent : world.values()) {
            if (!intent.owner().startsWith("door.")
                    && !intent.owner().equals("component.windows")) {
                continue;
            }
            int x = intent.pos().right();
            int z = intent.pos().forward()-HouseBlockPlanner.FORWARD_OFFSET;
            if (tooClose(footprint, x, z)) {
                return false;
            }
        }
        return true;
    }

    private static boolean tooClose(Set<Long> footprint, int x, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (footprint.contains(CellSet.columnKey(x + dx, z + dz))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Side tangentOf(Side outside) {
        return switch (outside) {
            case NORTH, SOUTH -> Side.EAST;
            case EAST, WEST -> Side.SOUTH;
        };
    }
}
