package com.buildgen.plan;

import com.buildgen.csg.CsgShellPlan;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialPalette;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Turns validated plan geometry into local {@link BlockIntent}s: foundation,
 * floor slabs, walls, corner posts, windows, doors, stair treads and the
 * pitched top roof.
 *
 * <p>Two invariants drive the priorities: every wall cell of every row is laid
 * first, then openings (doors, windows) overwrite exactly the cells they occupy
 * at a higher priority, so no doorway or window can leave a hollow frame. Roof
 * layers sit above the walls and never overwrite a wall row.</p>
 *
 * <p>Level heights follow the room program's storey height (five rows), and the
 * stair rise must equal it. Horizontal block states (stairs, doors, panes) are
 * authored in house-local directions and converted to world directions through
 * {@link Orientation}, so four player facings produce four correct rotations.</p>
 */
public final class HouseBlockPlanner {
    static final int FOUNDATION_PRIORITY = 0;
    static final int FLOOR_PRIORITY = 10;
    static final int WALL_PRIORITY = 20;
    static final int CORNER_POST_PRIORITY = 21;
    static final int SUPPORT_POST_PRIORITY = 22;
    static final int SUPPORT_BEAM_PRIORITY = 23;
    static final int STAIR_COLUMN_PRIORITY = 25;
    static final int STAIR_TREAD_PRIORITY = 30;
    static final int OPENING_PRIORITY = 40;
    static final int ROOF_PRIORITY = 50;
    /** Attached components own their cells above roofs; a blocked cell is skipped first. */
    static final int COMPONENT_PRIORITY = 60;

    /**
     * B1 plan z=-3 is the outermost stoop row. Mapping it to forward=1 keeps the
     * whole house in front of the player, so no floor block lands at the
     * player's feet.
     */
    static final int FORWARD_OFFSET = 4;
    /** Deck depth in front of a terrace door; a shallower strip is a sill, not an exit. */
    static final int MIN_TERRACE_DEPTH = 2;
    static final String UPPER_CORRIDOR_ID = "upper_corridor";
    /**
     * A widened door is two mirrored leaves in adjacent wall cells. The entry
     * door is usually wide; interior doors only widen when the shared wall run
     * leaves a full second cell.
     */
    private static final double ENTRY_WIDE_CHANCE = 0.8;
    private static final double ROOM_WIDE_CHANCE = 0.25;
    private static final double UPPER_WIDE_CHANCE = 0.25;

    /**
     * Second leaf of a widened door. {@code primaryRightHinge} says the original
     * wall cell is the right-hand leaf as the door is viewed from the side it
     * faces: the left leaf takes {@code hinge=left}, the right one
     * {@code hinge=right}, so the two handles meet and the hinges stay outside.
     */
    record WideDoor(GridPos second, boolean primaryRightHinge) {
    }

    private HouseBlockPlanner() {
    }

    static List<BlockIntent> singleFloor(
            GroundFloorPlan ground,
            BuildingShell shell,
            DoorPlan doors,
            MaterialPalette palette,
            Orientation orientation) {
        return singleFloor(ground, shell, doors, palette, orientation, List.of());
    }

    static List<BlockIntent> singleFloor(
            GroundFloorPlan ground,
            BuildingShell shell,
            DoorPlan doors,
            MaterialPalette palette,
            Orientation orientation,
            List<ComponentSetting> components) {
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(ground, "ground");
        Objects.requireNonNull(shell, "shell");
        Objects.requireNonNull(doors, "doors");
        Objects.requireNonNull(palette, "palette");
        Objects.requireNonNull(orientation, "orientation");
        int floorY = ground.floor().floorY();
        int storey = ground.program().storeyHeight();
        StoreyLevels levels = StoreyLevels.singleStorey(floorY, storey);
        int roofY = levels.roofBaseY();
        Set<Long> passageColumns = passageColumns(doors);
        CellSet posts = usableCornerPosts(ground.floor(),
                doors.doorWallCells().union(doors.doorHeadCells()));
        Map<Long, WideDoor> wide = planWideDoors(ground.floor(), shell, doors,
                ground.rootSeed(), posts);
        Set<Long> doorColumns = doorColumnKeys(
                doors.doorWallCells().union(wideDoorCells(wide)),
                doors.doorHeadCells().union(wideDoorCells(wide)));

        List<BlockIntent> out = new ArrayList<>();
        List<PlacedWindowRun> windows = new ArrayList<>();
        addFoundation(out, shell.structuralCells().union(posts), floorY, palette);
        addLayer(out, shell.floorCells(), floorY, palette.floor(), "floor.ground",
                FLOOR_PRIORITY, floorY);
        // The entry landing stays a plan-only reserved area: no floor blocks are
        // written outside the walls. Road/path material will decide that surface
        // later, so the generator leaves the outer cell untouched.

        addWalls(out, shell.wallCells(), floorY, roofY, palette.wall(), floorY, passageColumns);
        addPostColumns(out, posts, floorY, roofY, palette.cornerPost(), "corner.post", floorY);
        CellSet solid = CsgBuilding.of(ground.floor()).solidXZ();
        RoofPlan topRoof = RoofGenerator.generateRectangular(
                ground.floor().rooms(), solid, CellSet.of(), roofY - 1,
                ground.rootSeed(), null, shell.wallCells());
        addRoofPlan(out, topRoof, palette, orientation, "roof", floorY);
        addRoomCeilings(out, ground.floor().rooms(), CellSet.of(), roofY, floorY,
                palette, orientation);
        ComponentContext context = new ComponentContext(
                ground, shell, doors, Optional.empty(), Optional.empty(), Optional.empty(),
                palette, orientation, ground.rootSeed(), floorY, storey, -1, roofY,
                windows, List.of(), Optional.empty());
        // Structural components come first; openings then keep clear of them.
        HouseComponents.applyAll(context, components, out, HouseComponent.Phase.BEFORE_OPENINGS);
        Set<Long> componentRing = componentRing(out);
        addGroundDoors(out, doors, floorY, palette.door(), orientation, wide);
        addWindows(out, shell, doorColumns, passageColumns,
                stairCells(ground),
                keys(posts), floorY, storey, floorY, palette, orientation,
                ground.rootSeed(), "ground", ground.floor().rooms().size(), windows,
                componentRing);
        ComponentContext afterContext = new ComponentContext(
                ground, shell, doors, Optional.empty(), Optional.empty(), Optional.empty(),
                palette, orientation, ground.rootSeed(), floorY, storey, -1, roofY,
                windows, List.of(), Optional.empty());
        HouseComponents.applyAll(afterContext, components, out,
                HouseComponent.Phase.AFTER_OPENINGS);
        Map<GridPos, String> topOwners = winningOwners(out, floorY);
        AtticLadderPlanner.LadderPlan ladders = AtticLadderPlanner.plan(
                ground.floor().rooms(), topRoof, topOwners,
                doors.doorWallCells().union(wideDoorCells(wide)),
                floorY, roofY, ground.rootSeed());
        addAtticLadders(out, ladders,
                topOwners, palette, orientation, floorY, roofY, floorY);
        ComponentContext ladderContext = new ComponentContext(
                ground, shell, doors, Optional.empty(), Optional.empty(), Optional.empty(),
                palette, orientation, ground.rootSeed(), floorY, storey, -1, roofY,
                windows, List.of(), Optional.of(ladders));
        HouseComponents.applyAll(ladderContext, components, out,
                HouseComponent.Phase.AFTER_LADDERS);
        return List.copyOf(out);
    }

    static List<BlockIntent> twoFloors(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan groundDoors,
            UpperFloorPlan upper,
            BuildingShell upperShell,
            StairFlight flight,
            MaterialPalette palette,
            Orientation orientation) {
        return twoFloors(ground, groundShell, groundDoors, upper, upperShell, flight,
                palette, orientation, List.of());
    }

    static List<BlockIntent> twoFloors(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan groundDoors,
            UpperFloorPlan upper,
            BuildingShell upperShell,
            StairFlight flight,
            MaterialPalette palette,
            Orientation orientation,
            List<ComponentSetting> components) {
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(ground, "ground");
        Objects.requireNonNull(groundShell, "groundShell");
        Objects.requireNonNull(groundDoors, "groundDoors");
        Objects.requireNonNull(upper, "upper");
        Objects.requireNonNull(upperShell, "upperShell");
        Objects.requireNonNull(flight, "flight");
        Objects.requireNonNull(palette, "palette");
        Objects.requireNonNull(orientation, "orientation");
        int floorY = ground.floor().floorY();
        int storey = ground.program().storeyHeight();
        int upperY = flight.upperY();
        if (upper.floorY() != upperY) {
            throw new PlanValidationException("block_plan",
                    "上层楼板高度 " + upper.floorY() + " 与楼梯上层高度 " + upperY + " 不一致");
        }
        if (flight.floorRise() != storey) {
            throw new PlanValidationException("block_plan",
                    "楼梯层高 " + flight.floorRise() + " 与楼层高度 " + storey + " 不一致");
        }
        StoreyLevels levels = StoreyLevels.twoStorey(floorY, upperY, storey);
        int roofY = levels.roofBaseY();

        List<BlockIntent> out = new ArrayList<>();
        List<PlacedWindowRun> groundWindows = new ArrayList<>();
        List<PlacedWindowRun> upperWindows = new ArrayList<>();

        Set<Long> passageColumns = passageColumns(groundDoors);
        CellSet baseDoorCells = groundDoors.doorWallCells().union(groundDoors.doorHeadCells());
        Map<Long, WideDoor> groundWide = planWideDoors(ground.floor(), groundShell, groundDoors,
                ground.rootSeed(), plannedCornerPosts(ground.floor()).difference(baseDoorCells));
        Set<Long> groundDoorColumns = doorColumnKeys(
                groundDoors.doorWallCells().union(wideDoorCells(groundWide)),
                groundDoors.doorHeadCells().union(wideDoorCells(groundWide)));
        LowerPlatformPlanner.PlatformPlan platform = LowerPlatformPlanner.plan(
                ground, upper, upperShell, upperY, roofY, ground.rootSeed());
        Set<Long> terraceDoorColumns = new HashSet<>();
        for (RoofPlan.Column column : platform.doors().keySet()) {
            terraceDoorColumns.add(key(column.x(), column.z()));
        }

        // Posts are not derived from either outline: each committed room wrote the
        // four corners of its own rectangle, and the 2F posts come from the 2F rooms
        // alone. Whether a 2F post has a ground column under it is a support
        // question handled separately, so nothing here moves a post to gain support.
        CellSet groundDoorCells = baseDoorCells
                .union(wideDoorCells(groundWide));
        // A small room that opens into the living room must keep its own corner
        // posts; the shell wall ownership already bites into the mother room, and
        // the ceiling frame uses the same rule. Do not drop them just because the
        // mother room's floor covers the same column.
        CellSet groundPosts = plannedCornerPosts(ground.floor())
                .difference(groundDoorCells);
        // A 2F post may not stand on the stair opening, the newel or a landing
        // cell: those cells are open to the storey below.
        CellSet stairOpen = flight.openingCells()
                .union(flight.centerColumn())
                .union(flight.entryLanding())
                .union(flight.exitLanding());
        CellSet upperPosts = usableCornerPosts(upper.rooms(), stairOpen);
        // The stair room is a ground room with no upper room above it, so its own
        // outer corners would stop at the ground roof. Its outer corners stand
        // one cell diagonally outside the upper structural ring, so they are not
        // part of the upper structure; carry them to the 2F roof anyway unless a
        // 2F floor or the stair void already owns the cell.
        upperPosts = upperPosts.union(CsgShellPlan.stairCornerPosts(ground, upper, flight));

        // The deck follows the exposed ground projection and every eave cell,
        // including the cells over ground posts: a post that stops one row short
        // of the deck reads as a floating column top, and the deck cell above it
        // is exactly the cap that makes the column end under a cover. Only the
        // upper shell is cut out, so the deck never overwrites upper floor.
        CellSet upperSolid = CsgBuilding.ofUpper(upper).solidXZ();
        // D1 supported overhang: the upper shell may sit one cell outside the
        // ground ring. Each such cell gets an outdoor column and a beam under the
        // upper slab, so the overhang rests on a continuous load path to the
        // foundation instead of floating. Columns stand outside every room's
        // clear cells; corner posts are planned from room corners and never
        // double as support.
        CellSet groundSolid = CsgBuilding.of(ground.floor()).solidXZ();
        CellSet overhang = upperSolid.difference(groundSolid);
        if (!overhang.intersection(groundShell.floorCells()).isEmpty()) {
            throw new PlanValidationException("block_plan",
                    "overhang support enters a ground room clear cell at "
                            + describeFirst(overhang.intersection(groundShell.floorCells())));
        }
        // Corner posts, brackets and corbels for the projection: one planner so
        // the block writer and the tests share the same rules. The region is the
        // solid projection difference, not the wall band.
        OverhangSupport.Plan support = OverhangSupport.plan(groundShell.structuralCells(),
                upperSolid);
        CellSet supportColumns = support.posts();
        addFoundation(out, groundShell.structuralCells().union(groundPosts)
                .union(supportColumns), floorY, palette);
        addLayer(out, groundShell.floorCells(), floorY, palette.floor(), "floor.ground",
                FLOOR_PRIORITY, floorY);
        addWalls(out, groundShell.wallCells(), floorY, upperY, palette.wall(), floorY,
                passageColumns);
        // The ground post must own the ceiling row too. The cap ring skips the
        // four corners; without this row the post stops one block below the
        // ceiling and the floor slab shows as the post top.
        addPostColumns(out, groundPosts, floorY, upperY + 1,
                palette.cornerPost(), "corner.post", floorY);
        // A post runs from the foundation to the row under the 2F floor. The
        // bracket band sits on that same row: no beam covers the whole overhang
        // any more, so the inverted stairs lean directly under the slab.
        addSupportColumns(out, supportColumns, floorY, upperY, floorY, palette);
        addOverhangDecor(out, support, supportColumns, overhang, upperY, floorY,
                palette, orientation);
        addLayer(out, upperShell.floorCells(), upperY, palette.floor(), "floor.upper",
                FLOOR_PRIORITY, floorY);
        // The stair room is one open shaft in plan terms, but only the tread
        // footprint actually has to stay open. Everything else in the shaft is
        // floored so the upper storey has a slab around the stair mouth; treads,
        // the opening and the centre column are subtracted so no slab covers them.
        CellSet stairInfill = upperShell.shaftCells()
                .difference(flight.openingCells())
                .difference(flight.centerColumn());
        addLayer(out, stairInfill, upperY, palette.floor(), "floor.upper.infill",
                FLOOR_PRIORITY, floorY);
        addRoomCeilings(out, ground, flight, upperY, floorY, palette, orientation);
        // The ceiling is written after the posts and owns the same row. Re-assert
        // the corner columns at the ceiling row so a beam/trim cell cannot hide
        // the post top; this row is the visible column end inside the room.
        for (CellSet.Cell cell : groundPosts) {
            out.add(intent(cell.x(), upperY, cell.z(), palette.cornerPost(),
                    "corner.post.ceiling", 60, floorY));
        }

        // Lower roof: only the weather-required 1F cells and the one-cell ring
        // on their real open-air or deck edges. The upper floor, stair shaft,
        // and deck are cut out; no building-wide rectangle is added, so no
        // floating frame can survive where the ground outline has no weather.
        RoofPlan lowerPlan = platform.lowerRoof();
        // Lowest roof row per column in local Y across both surface layers,
        // including the eave row that lands exactly on the ceiling row. Columns
        // are keyed in the intent frame (forward carries FORWARD_OFFSET).
        Map<Long, Integer> lowerRoofFoot = new HashMap<>();
        for (Map<RoofPlan.Column, RoofPlan.RoofCell> layer
                : List.of(lowerPlan.cells(), lowerPlan.underRoofs())) {
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : layer.entrySet()) {
                lowerRoofFoot.merge(key(entry.getKey().x(),
                        entry.getKey().z() + FORWARD_OFFSET),
                        entry.getValue().y() - floorY, Math::min);
            }
        }
        // A ceiling cell strictly above the roof surface is not a ceiling: the
        // roof is the visible skin there, so the cell would read as a log
        // floating over the eave. A ceiling below the surface is the room's own
        // ceiling and stays. Walls and corner posts follow the same rule: a
        // column that pokes out over the shipped roof is a stray block on it.
        out.removeIf(intent -> {
            Integer foot = lowerRoofFoot.get(key(intent.pos().right(), intent.pos().forward()));
            if (foot == null || !isAboveRoofSkin(intent.owner())) {
                return false;
            }
            return intent.pos().y() > foot;
        });
        addLayer(out, platform.floor(), upperY,
                BlockSpec.slab(palette.slab().id(), true), "roof.terrace",
                FLOOR_PRIORITY, floorY);
        addRoofPlan(out, lowerPlan, palette, orientation, "roof.lower", floorY);
        // A lower roof owns the ceiling row in its own columns: its stairs/slabs
        // must eat the wall/log row instead of losing to the ceiling frame. The
        // lower layer of a two-wide protrusion needs the same priority: its top
        // eave is above the ceiling while its dropped eave shares the beam row.
        for (Map<RoofPlan.Column, RoofPlan.RoofCell> layer
                : List.of(lowerPlan.cells(), lowerPlan.underRoofs())) {
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : layer.entrySet()) {
                RoofPlan.RoofCell cell = entry.getValue();
                if (cell.y() > upperY) {
                    continue;
                }
                out.add(intent(entry.getKey().x(), cell.y(), entry.getKey().z(),
                        roofState(cell, palette, orientation), "roof.lower",
                        ROOF_PRIORITY + 3, floorY));
            }
        }
        for (RoofPlan.GableFill fill : lowerPlan.gableFills()) {
            // The gable wall stands in the storey above the deck floor: its
            // triangle spans the whole fill, not just the row under the floor.
            // Above the floor it must still lose to an opening, so a door in
            // that face stays a door.
            for (int y = fill.fromY(); y <= fill.toY(); y++) {
                out.add(intent(fill.column().x(), y, fill.column().z(),
                        fill.cornerPost() ? palette.cornerPost() : palette.wall(),
                        "roof.lower",
                        y <= upperY ? ROOF_PRIORITY + 3 : WALL_PRIORITY,
                        floorY));
            }
        }
        for (Map.Entry<RoofPlan.Column, Direction> stair : platform.eaveStairs().entrySet()) {
            RoofPlan.Column column = stair.getKey();
            out.add(intent(column.x(), upperY, column.z(),
                    BlockSpec.stair(palette.roofEaveStairs().id(),
                            orientation.toWorldDirection(stair.getValue()), false),
                    "roof.terrace.eave", ROOF_PRIORITY + 2, floorY));
        }
        addLayer(out, platform.railing(), upperY + 1, palette.fence(),
                "roof.terrace.railing", ROOF_PRIORITY, floorY);
        List<Map.Entry<RoofPlan.Column, Direction>> terraceDoors =
                new ArrayList<>(platform.doors().entrySet());
        for (Map.Entry<RoofPlan.Column, Direction> door : terraceDoors) {
            addDoorHalves(out, door.getKey().x(), door.getKey().z(),
                    orientation.toWorldDirection(door.getValue()), upperY, floorY,
                    palette.door(), "door.terrace", false);
        }

        addWalls(out, upperShell.wallCells(), upperY, roofY, palette.wall(), floorY, Set.of());
        addUpperPostColumns(out, upperPosts, upper.floorCells(), upperShell.wallCells(),
                upperY, roofY, palette.cornerPost(), floorY);
        addStairs(out, flight, palette, floorY, orientation);
        RectInt stairEnvelope = ground.floor().roomById("stair_room")
                .flatMap(RoomPlan::bounds).orElse(null);
        RoofPlan upperPlan = RoofGenerator.generateRectangular(
                upper.rooms().rooms(), upperSolid,
                upper.stairShaftOpeningCells().union(upper.centerColumn()),
                roofY - 1, ground.rootSeed(), stairEnvelope,
                upperShell.wallCells());
        addRoofPlan(out, upperPlan, palette, orientation, "roof.upper", floorY);
        // The upper storey uses the ground floor's ceiling cap instead of an
        // attic slab: same beams/trim/fill, at the row where the roof starts.
        addRoomCeilings(out, upper.rooms().rooms(),
                upper.stairShaftOpeningCells().union(upper.centerColumn()),
                roofY, floorY, palette, orientation);
        ComponentContext componentContext = new ComponentContext(
                ground, groundShell, groundDoors, Optional.of(upper), Optional.of(upperShell),
                Optional.of(flight), palette, orientation, ground.rootSeed(),
                floorY, storey, upperY, roofY, groundWindows, upperWindows, Optional.empty());
        // Chimney before the ground openings; upper doors/terrace doors already
        // exist and the component keeps its distance from every opening intent.
        HouseComponents.applyAll(componentContext, components, out,
                HouseComponent.Phase.BEFORE_OPENINGS);
        Set<Long> componentRing = componentRing(out);
        // Upper doors are chosen now so they can yield to a chimney; when no wall
        // remains, the doors win and the chimney placement is dropped whole.
        int beforeUpperDoors = out.size();
        Set<Long> upperDoorWalls;
        try {
            upperDoorWalls = addUpperDoors(out, upper, upperShell, flight, floorY,
                    palette.door(), orientation, ground.rootSeed(), terraceDoorColumns,
                    componentRing);
        } catch (PlanValidationException noUpperDoor) {
            out.subList(beforeUpperDoors, out.size()).clear();
            out.removeIf(intent -> intent.owner().startsWith("component."));
            componentRing = new HashSet<>();
            upperDoorWalls = addUpperDoors(out, upper, upperShell, flight, floorY,
                    palette.door(), orientation, ground.rootSeed(), terraceDoorColumns,
                    componentRing);
        }
        upperDoorWalls.addAll(terraceDoorColumns);
        addGroundDoors(out, groundDoors, floorY, palette.door(), orientation, groundWide);
        addWindows(out, groundShell, groundDoorColumns, passageColumns,
                stairCells(ground), keys(groundPosts), floorY, storey, floorY,
                palette, orientation, ground.rootSeed(), "ground",
                ground.floor().rooms().size(), groundWindows, componentRing);
        // A window is only legal where its rows still face open air once the 1F lower roof
        // is in place: the lower roof climbs to the 2F wall and hides the lower wall
        // rows, so those columns are dropped instead of leaving panes buried
        // under the roof.
        addWindows(out, upperShell, upperDoorWalls,
                roofCoveredWallColumns(upperShell, lowerPlan, upperY + 2),
                upper.stairCoreCells(), keys(upperPosts), upperY, storey, floorY,
                palette, orientation, ground.rootSeed(), "upper",
                upper.rooms().rooms().size(), upperWindows, componentRing);
        ComponentContext afterContext = new ComponentContext(
                ground, groundShell, groundDoors, Optional.of(upper), Optional.of(upperShell),
                Optional.of(flight), palette, orientation, ground.rootSeed(),
                floorY, storey, upperY, roofY, groundWindows, upperWindows, Optional.empty());
        HouseComponents.applyAll(afterContext, components, out,
                HouseComponent.Phase.AFTER_OPENINGS);
        Map<GridPos, String> topOwners = winningOwners(out, floorY);
        AtticLadderPlanner.LadderPlan ladders = AtticLadderPlanner.plan(
                upper.rooms().rooms(), upperPlan, topOwners,
                doorColumnsOf(upperDoorWalls), upperY, roofY, ground.rootSeed());
        addAtticLadders(out, ladders,
                topOwners, palette, orientation, upperY, roofY, floorY);
        ComponentContext ladderContext = new ComponentContext(
                ground, groundShell, groundDoors, Optional.of(upper), Optional.of(upperShell),
                Optional.of(flight), palette, orientation, ground.rootSeed(),
                floorY, storey, upperY, roofY, groundWindows, upperWindows,
                Optional.of(ladders));
        HouseComponents.applyAll(ladderContext, components, out,
                HouseComponent.Phase.AFTER_LADDERS);
        return List.copyOf(out);
    }

    private static void addFoundation(
            List<BlockIntent> out, CellSet structural, int floorY,
            MaterialPalette palette) {
        addLayer(out, structural, floorY - 1, palette.foundation(), "foundation",
                FOUNDATION_PRIORITY, floorY);
    }

    private static void addLayer(
            List<BlockIntent> out, CellSet cells, int planY, BlockSpec state, String owner,
            int priority, int floorY) {
        for (CellSet.Cell cell : cells) {
            out.add(intent(cell.x(), planY, cell.z(), state, owner, priority, floorY));
        }
    }

    private static void addWalls(
            List<BlockIntent> out, CellSet wallCells, int baseY, int topExclusive,
            BlockSpec wall, int floorY, Set<Long> passageColumns) {
        for (CellSet.Cell cell : wallCells) {
            boolean passage = passageColumns.contains(key(cell.x(), cell.z()));
            for (int y = baseY; y < topExclusive; y++) {
                // A passage keeps its sill block but leaves the two head cells
                // empty. It never grows a door block: the opening is a wall hole,
                // not a doorway with a leaf.
                if (passage && (y == baseY + 1 || y == baseY + 2)) {
                    continue;
                }
                out.add(intent(cell.x(), y, cell.z(), wall, "wall", WALL_PRIORITY, floorY));
            }
        }
    }

    /**
     * A corner post is one column of the storey it belongs to; it never reaches
     * into the next floor slab, or the slab and the post would fight for a cell.
     */
    private static void addPostColumns(
            List<BlockIntent> out, CellSet posts, int baseY, int topExclusive,
            BlockSpec material, String owner, int floorY) {
        for (CellSet.Cell cell : posts) {
            for (int y = baseY; y < topExclusive; y++) {
                out.add(intent(cell.x(), y, cell.z(), material, owner,
                        CORNER_POST_PRIORITY, floorY));
            }
        }
    }

    /**
     * An upper post on a room or wall column starts one row above the 2F slab;
     * the slab itself owns that row, so the post never punches a hole in it. An
     * overhang post has no slab under it: its lower end is the upper storey
     * floor row, otherwise the 1F support ends and leaves an air gap at that row.
     */
    private static void addUpperPostColumns(
            List<BlockIntent> out, CellSet posts, CellSet upperFloor, CellSet upperWalls,
            int upperY, int roofY, BlockSpec material, int floorY) {
        for (CellSet.Cell cell : posts) {
            boolean onSlab = upperFloor.contains(cell.x(), cell.z())
                    || upperWalls.contains(cell.x(), cell.z());
            for (int y = onSlab ? upperY + 1 : upperY; y < roofY; y++) {
                out.add(intent(cell.x(), y, cell.z(), material, "corner.post.upper",
                        CORNER_POST_PRIORITY, floorY));
            }
        }
    }

    /** Upper cells that sit one cell beyond the ground structure. */
    static CellSet supportedOverhang(BuildingShell groundShell, BuildingShell upperShell) {
        return upperShell.structuralCells()
                .difference(groundShell.structuralCells());
    }

    /**
     * Brackets (inverted stairs) and corner corbels (short horizontal logs) for
     * the overhang: written on the row under the 2F floor.
     */
    private static void addOverhangDecor(
            List<BlockIntent> out, OverhangSupport.Plan support, CellSet posts,
            CellSet overhang, int floorRow, int floorY, MaterialPalette palette,
            Orientation orientation) {
        // The bracket band sits directly under the floor-and-beam row, one cell
        // below the upper slab.
        int row = floorRow - 1;
        for (Map.Entry<CellSet.Cell, Direction> brace : support.braces().entrySet()) {
            CellSet.Cell cell = brace.getKey();
            out.add(intent(cell.x(), row, cell.z(),
                    BlockSpec.stair(palette.stairs().id(),
                            orientation.toWorldDirection(brace.getValue()), true),
                    "support.brace", SUPPORT_BEAM_PRIORITY, floorY));
        }
        // The floor row carries one horizontal log ring around the projection,
        // the same rule the room ceiling uses: a beam runs along the edge it
        // closes, and the wall-adjacent cells stay free.
        for (CellSet.Cell cell : overhang) {
            boolean xSide = !overhang.contains(cell.x() - 1, cell.z())
                    || !overhang.contains(cell.x() + 1, cell.z());
            boolean zSide = !overhang.contains(cell.x(), cell.z() - 1)
                    || !overhang.contains(cell.x(), cell.z() + 1);
            if (!xSide && !zSide) {
                continue;
            }
            Direction localAxis = xSide ? Direction.SOUTH : Direction.EAST;
            Direction worldAxis = orientation.toWorldDirection(localAxis);
            out.add(intent(cell.x(), floorRow, cell.z(),
                    BlockSpec.with(palette.cornerPost().id(),
                            Map.of("axis", worldAxis.getAxis().getName())),
                    "support.beam", SUPPORT_BEAM_PRIORITY, floorY));
        }
    }

    private static void addSupportColumns(
            List<BlockIntent> out, CellSet columns, int baseY, int topExclusive, int floorY,
            MaterialPalette palette) {
        for (CellSet.Cell cell : columns) {
            for (int y = baseY; y < topExclusive; y++) {
                out.add(intent(cell.x(), y, cell.z(), palette.cornerPost(), "support.post",
                        SUPPORT_POST_PRIORITY, floorY));
            }
        }
    }

    private static String describeFirst(CellSet cells) {
        CellSet.Cell first = cells.iterator().next();
        return "(" + first.x() + ", " + first.z() + ")";
    }

    /** Fixture adapter: projects only the wall cells, not the room rectangles. */
    static RoofPlan topRoofPlanRectangular(
            CellSet structural, int roofY, CellSet atticHoles,
            long rootSeed) {
        return RoofGenerator.generateRectangular(
                structural, atticHoles, roofY - 1, rootSeed);
    }

    static void addTopRoof(
            List<BlockIntent> out, CellSet structural, CellSet posts, int roofY, int floorY,
            MaterialPalette palette, Orientation orientation, String owner,
            CellSet atticHoles) {
        addTopRoof(out, structural, posts, roofY, floorY, palette, orientation, owner,
                atticHoles, 0L);
    }

    static void addTopRoof(
            List<BlockIntent> out, CellSet structural, CellSet posts, int roofY, int floorY,
            MaterialPalette palette, Orientation orientation, String owner,
            CellSet atticHoles, long rootSeed) {
        addRoofPlan(out, topRoofPlanRectangular(structural.union(posts), roofY,
                        atticHoles, rootSeed),
                palette, orientation, owner, floorY);
    }

    /**
     * Writes one roof plan. Both roof paths share this writer so a plan's
     * surface and gable fills can never be placed by two competing
     * implementations. The attic slab is gone: the storey below gets the same
     * room-ceiling cap the ground floor uses.
     */
    static void addRoofPlan(
            List<BlockIntent> out, RoofPlan plan, MaterialPalette palette,
            Orientation orientation, String owner, int floorY) {
        Map<LocalPos, BlockIntent> cells = new LinkedHashMap<>();
        // Placed roof blocks from earlier plans (the lower roof is written
        // before the upper one). The crossing rule looks here for the cell.
        Map<LocalPos, BlockIntent> placedRoof = new HashMap<>();
        for (BlockIntent earlier : out) {
            if (earlier.owner().startsWith("roof")) {
                placedRoof.put(earlier.pos(), earlier);
            }
        }
        // Roof surface first, gable wall second, attic floor last: the roof
        // and the wall own the attic row where they close it, and the slab is
        // only laid on columns no final roof cell uses. A flat cover is an
        // ordinary roof cell, so it replaces the slab by being written first
        // and by being the only cell on that column.
        for (RoofPlan.Column column : plan.cells().keySet()) {
            RoofPlan.RoofCell cell = plan.cells().get(column);
            BlockSpec state = roofState(cell, palette, orientation);
            BlockIntent roof = intent(column.x(), cell.y(), column.z(), state,
                    owner, ROOF_PRIORITY, floorY);
            BlockIntent crossing = oppositeEaveAt(placedRoof, cell, roof);
            if (crossing != null) {
                // Rule 2: an eave landing on an opposite-facing eave at the
                // same cell becomes one full roof block, and the row above
                // carries a string so the crossing never spawns mobs.
                roof = intent(column.x(), cell.y(), column.z(), palette.roofSeamBlock(),
                        owner, ROOF_PRIORITY + 1, floorY);
                cells.put(roof.pos(), roof);
                placedRoof.put(roof.pos(), roof);
                BlockSpec string = BlockSpec.with(palette.valleyMarker().id(), Map.of(
                        "attached", "false", "disarmed", "false", "powered", "false",
                        "north", "false", "east", "false", "south", "false",
                        "west", "false"));
                BlockIntent line = intent(column.x(), cell.y() + 1, column.z(), string,
                        "roof.line", ROOF_PRIORITY + 4, floorY);
                cells.put(line.pos(), line);
                placedRoof.put(line.pos(), line);
                continue;
            }
            cells.put(roof.pos(), roof);
            placedRoof.put(roof.pos(), roof);
        }
        for (RoofPlan.Column column : plan.underRoofs().keySet()) {
            RoofPlan.RoofCell cell = plan.underRoofs().get(column);
            BlockSpec state = roofState(cell, palette, orientation);
            BlockIntent roof = intent(column.x(), cell.y(), column.z(), state,
                    owner, ROOF_PRIORITY, floorY);
            cells.putIfAbsent(roof.pos(), roof);
            placedRoof.putIfAbsent(roof.pos(), roof);
        }
        for (RoofPlan.GableFill fill : plan.gableFills()) {
            for (int y = fill.fromY(); y <= fill.toY(); y++) {
                RoofPlan.GableWindow window = plan.windowAt(fill.column(), y)
                        .orElse(null);
                BlockSpec state = window != null
                        ? gableWindowState(window, palette)
                        : fill.cornerPost() ? palette.cornerPost() : palette.wall();
                BlockIntent gable = intent(fill.column().x(), y, fill.column().z(),
                        state, owner, ROOF_PRIORITY, floorY);
                cells.put(gable.pos(), gable);
            }
        }
        for (CellSet.Cell cell : plan.tripwires()) {
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            RoofPlan.RoofCell surface = plan.cells().get(column);
            if (surface == null || surface.role() != RoofPlan.Role.SOLID) {
                // A valley formed by the lower eave layer has its solid seam
                // in the under layer, not in the visible top surface.
                surface = plan.underRoofs().get(column);
            }
            if (surface == null || surface.role() != RoofPlan.Role.SOLID) {
                continue;
            }
            int lineY = surface.y() + 1;
            boolean insideGable = plan.gableFills().stream().anyMatch(fill ->
                    fill.column().equals(column)
                            && fill.fromY() <= lineY && lineY <= fill.toY());
            if (insideGable) {
                // A lower valley may be covered by the gable, but its marker
                // must not replace the wall block at the same position.
                continue;
            }
            BlockSpec state = BlockSpec.with(palette.valleyMarker().id(), Map.of(
                    "attached", "false", "disarmed", "false", "powered", "false",
                    "north", "false", "east", "false", "south", "false",
                    "west", "false"));
            out.add(intent(cell.x(), lineY, cell.z(), state,
                    "roof.line", ROOF_PRIORITY + 4, floorY));
        }
        out.addAll(cells.values());
    }

    /**
     * A pane placed as a plain block has every connection off, so it renders as
     * a post until a neighbour update. Set the two directions along the gable
     * wall explicitly; the perpendicular directions stay open.
     */
    private static BlockSpec gableWindowState(RoofPlan.GableWindow window, MaterialPalette palette) {
        Map<String, String> connections = window.wallAxis() == RoofPlan.RidgeAxis.X
                ? Map.of("north", "true", "south", "true",
                        "east", "false", "west", "false", "waterlogged", "false")
                : Map.of("east", "true", "west", "true",
                        "north", "false", "south", "false", "waterlogged", "false");
        return BlockSpec.with(palette.glassPane().id(), connections);
    }

    private static BlockSpec roofState(
            RoofPlan.RoofCell cell, MaterialPalette palette, Orientation orientation) {
        return switch (cell.role()) {
            case SLOPE, VALLEY, GABLE_OVERHANG -> BlockSpec.stair(
                    palette.roofStairs().id(),
                    orientation.toWorldDirection(requireFacing(cell)), false);
            case EAVE -> BlockSpec.stair(
                    palette.roofEaveStairs().id(),
                    orientation.toWorldDirection(requireFacing(cell)), false);
            case RIDGE, RIDGE_OVERHANG -> ridgeEdgeState(cell, palette, orientation);
            case FLAT_COVER -> BlockSpec.slab(palette.roofFlatSlab().id(), false);
            case SOLID -> palette.roofSeamBlock();
        };
    }

    private static Direction requireFacing(RoofPlan.RoofCell cell) {
        if (cell.facing() == null) {
            throw new IllegalStateException("roof stair without facing: " + cell);
        }
        return cell.facing();
    }

    /**
     * Rule 2 lookup: an eave cell about to be written where an earlier roof
     * already placed the opposite-facing eave stair at the same block.
     */
    private static BlockIntent oppositeEaveAt(
            Map<LocalPos, BlockIntent> placedRoof, RoofPlan.RoofCell cell,
            BlockIntent roof) {
        if (!isRoofStair(cell.role())) {
            return null;
        }
        BlockIntent earlier = placedRoof.get(roof.pos());
        if (earlier == null || !earlier.owner().startsWith("roof")) {
            return null;
        }
        String mine = roof.state().property("facing").orElse(null);
        String theirs = earlier.state().property("facing").orElse(null);
        if (mine == null || theirs == null) {
            return null;
        }
        boolean opposite = (mine.equals("north") && theirs.equals("south"))
                || (mine.equals("south") && theirs.equals("north"))
                || (mine.equals("east") && theirs.equals("west"))
                || (mine.equals("west") && theirs.equals("east"));
        return opposite ? earlier : null;
    }

    private static boolean isRoofStair(RoofPlan.Role role) {
        return role == RoofPlan.Role.SLOPE || role == RoofPlan.Role.EAVE
                || role == RoofPlan.Role.VALLEY
                || role == RoofPlan.Role.GABLE_OVERHANG;
    }

    /**
     * Odd ridge widths use a bottom slab on the ridge and its two end
     * overhangs. Even widths keep two stair columns, each facing its own slope,
     * and the end overhang keeps the same stair shape.
     */
    private static BlockSpec ridgeEdgeState(
            RoofPlan.RoofCell cell, MaterialPalette palette, Orientation orientation) {
        if (cell.facing() == null) {
            return BlockSpec.slab(palette.roofRidgeSlab().id(), false);
        }
        // A one-column ridge has no slope to face: an odd-width gable and a
        // lean-to whose high edge lies on its own rectangle boundary both land
        // here. The slab is the only stable shape for such a ridge.
        if (cell.owner() != null
                && (cell.owner().ridgeWidth() == 1 || cell.facing() == null)) {
            return BlockSpec.slab(palette.roofRidgeSlab().id(), false);
        }
        return BlockSpec.stair(palette.roofRidgeStairs().id(),
                orientation.toWorldDirection(cell.facing()), false);
    }



    /**
     * Reads the corner posts the rooms already carry. Each room wrote the four
     * corners of its own rectangle when it was committed; this method only
     * unions those cells, it never inspects the building outline.
     */
    static CellSet plannedCornerPosts(FloorPlan floor) {
        CellSet.Builder builder = CellSet.builder();
        for (RoomPlan room : floor.rooms()) {
            for (CellSet.Cell cell : room.cornerPostCells()) {
                builder.add(new com.buildgen.geom.RectInt(
                        cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
        }
        return builder.build();
    }

    /**
     * Corner posts that still make sense after the whole floor is carved.
     *
     * <p>A room writes its outer corner cells when it is committed, but a later
     * room may claim the same cell as indoor floor, and a door may open on one.
     * Such a post is dropped here; it is never moved to another cell, because
     * the plan owns the position and support is a separate question.
     */
    private static CellSet usableCornerPosts(FloorPlan floor, CellSet blockedColumns) {
        return plannedCornerPosts(floor)
                .difference(floor.floorCells())
                .difference(blockedColumns);
    }

    /**
     * Blocks that must give way when a lower roof is the visible skin of their
     * column: a ceiling, wall or corner post above the roof row would be a
     * block sticking out of the roof. Below the row the room keeps its own
     * structure.
     */
    private static boolean isAboveRoofSkin(String owner) {
        return owner.startsWith("ceiling.") || owner.equals("wall")
                || owner.startsWith("corner.post");
    }

    private static void addGroundDoors(
            List<BlockIntent> out, DoorPlan doors, int floorY, BlockSpec doorBlock,
            Orientation orientation, Map<Long, WideDoor> wide) {
        for (Door door : doors.doors()) {
            Direction facing = orientation.toWorldDirection(directionOf(door.axis()));
            String owner = "door." + door.kind().name().toLowerCase(Locale.ROOT);
            GridPos wall = door.wallCell();
            WideDoor leaf = wide.get(key(wall.x(), wall.z()));
            if (leaf == null) {
                addDoorHalves(out, wall.x(), wall.z(), facing, floorY, floorY, doorBlock, owner,
                        false);
            } else {
                addDoorPair(out, wall, leaf, facing, floorY, floorY, doorBlock, owner);
            }
        }
    }

    /**
     * A widened door is two leaves in adjacent cells with the same facing and
     * opposite hinges; their handles meet on the middle seam and both hinges sit
     * on the outside edges, so the pair opens symmetrically instead of both
     * leaves swinging the same way.
     */
    private static void addDoorPair(
            List<BlockIntent> out, GridPos wall, WideDoor leaf, Direction facing,
            int wallY, int floorY, BlockSpec doorBlock, String owner) {
        addDoorHalves(out, wall.x(), wall.z(), facing, wallY, floorY, doorBlock, owner,
                leaf.primaryRightHinge());
        addDoorHalves(out, leaf.second().x(), leaf.second().z(), facing, wallY, floorY,
                doorBlock, owner, !leaf.primaryRightHinge());
    }

    /**
     * Decides which doors widen. The seed is derived from the house seed, so a
     * widened pair is reproducible; the decision is made before windows and
     * posts so the extra leaf column is reserved like any other door column.
     */
    /** Columns owned by any attached component plus one cell of clearance. */
    private static Set<Long> componentRing(List<BlockIntent> out) {
        Set<Long> ring = new HashSet<>();
        for (BlockIntent intent : out) {
            if (!intent.owner().startsWith("component.")) {
                continue;
            }
            int x = intent.pos().right();
            int z = intent.pos().forward() - FORWARD_OFFSET;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    ring.add(key(x + dx, z + dz));
                }
            }
        }
        return ring;
    }

    static Map<Long, WideDoor> planWideDoors(
            FloorPlan floor, BuildingShell shell, DoorPlan plan, long seed, CellSet posts) {
        StableRandom random = new StableRandom(SeedResolver.derive(seed, "doors.wide"));
        Set<Long> reserved = keys(plan.doorWallCells());
        reserved.addAll(keys(plan.doorHeadCells()));
        reserved.addAll(keys(plan.passageWallCells()));
        reserved.addAll(keys(plan.passageHeadCells()));
        Set<Long> postKeys = keys(posts);
        Map<Long, WideDoor> wide = new HashMap<>();
        for (Door door : plan.doors()) {
            double chance = door.kind() == DoorKind.ENTRY
                    ? ENTRY_WIDE_CHANCE
                    : ROOM_WIDE_CHANCE;
            if (random.nextDouble() >= chance) {
                continue;
            }
            Direction facing = directionOf(door.axis());
            GridPos wall = door.wallCell();
            GridPos second = secondLeaf(
                    door.kind(), floor, shell, wall, facing, door.roomA(), door.roomB(),
                    postKeys, reserved);
            if (second == null) {
                continue;
            }
            // The viewer-left leaf takes hinge=left; the other leaf mirrors it
            // so the two handles meet on the seam and the hinges sit outside.
            boolean secondIsLeft = second.equals(leftCell(wall, facing));
            wide.put(key(wall.x(), wall.z()), new WideDoor(second, secondIsLeft));
            reserved.add(key(second.x(), second.z()));
        }
        return wide;
    }

    private static GridPos secondLeaf(
            DoorKind kind, FloorPlan floor, BuildingShell shell, GridPos wall, Direction facing,
            String roomA, String roomB, Set<Long> postKeys, Set<Long> reserved) {
        for (GridPos candidate : new GridPos[] {
                leftCell(wall, facing), rightCell(wall, facing)}) {
            long candidateKey = key(candidate.x(), candidate.z());
            GridPos beyond = new GridPos(
                    2 * candidate.x() - wall.x(), candidate.y(),
                    2 * candidate.z() - wall.z());
            if (postKeys.contains(candidateKey) || reserved.contains(candidateKey)
                    || reserved.contains(key(beyond.x(), beyond.z()))
                    || postKeys.contains(key(beyond.x(), beyond.z()))) {
                continue;
            }
            WallInfo info = shell.wallAt(candidate).orElse(null);
            if (info == null || info.shaftAdjacent()) {
                continue;
            }
            if (kind == DoorKind.ENTRY) {
                if (!info.exterior() || info.entryDoorWall()) {
                    continue;
                }
            } else {
                if (info.exterior()
                        || floor.protectedCells().contains(candidate.x(), candidate.z())) {
                    continue;
                }
            }
            if (!sameWallRun(floor, candidate, facing, kind, roomA, roomB)) {
                continue;
            }
            return candidate;
        }
        return null;
    }

    /**
     * A second leaf may only continue the same straight wall run: the two rooms
     * must still sit on the same sides of the candidate cell. This rejects wall
     * corners where the shared boundary turns, even when both cells touch the
     * same room pair.
     */
    private static boolean sameWallRun(
            FloorPlan floor, GridPos wall, Direction facing, DoorKind kind,
            String roomA, String roomB) {
        int dx = facing.getStepX();
        int dz = facing.getStepZ();
        if (kind == DoorKind.ENTRY) {
            RoomPlan outsideRoom = floor.roomById(roomA).orElse(null);
            return outsideRoom != null
                    && outsideRoom.cells().contains(wall.x() - dx, wall.z() - dz)
                    && !outsideRoom.cells().contains(wall.x() + dx, wall.z() + dz);
        }
        RoomPlan parent = floor.roomById(roomA).orElse(null);
        RoomPlan child = floor.roomById(roomB).orElse(null);
        return parent != null && child != null
                && parent.cells().contains(wall.x() - dx, wall.z() - dz)
                && child.cells().contains(wall.x() + dx, wall.z() + dz);
    }

    /**
     * Cell on the leaf that takes {@code hinge=left}. In game the authored
     * facing reads as the direction the door front points, so the left jamb is
     * on the {@code (-dz, dx)} side; the 2026-12-12 in-game check showed the
     * mirrored assignment from the placing-player reading, so this side is the
     * one that matches vanilla's default double-door look.
     */
    private static GridPos leftCell(GridPos wall, Direction facing) {
        return new GridPos(wall.x() - facing.getStepZ(), wall.y(),
                wall.z() + facing.getStepX());
    }

    private static GridPos rightCell(GridPos wall, Direction facing) {
        return new GridPos(wall.x() + facing.getStepZ(), wall.y(),
                wall.z() - facing.getStepX());
    }

    private static CellSet wideDoorCells(Map<Long, WideDoor> wide) {
        CellSet.Builder builder = CellSet.builder();
        for (WideDoor leaf : wide.values()) {
            GridPos second = leaf.second();
            builder.add(new RectInt(second.x(), second.x() + 1, second.z(), second.z() + 1));
        }
        return builder.build();
    }

    /**
     * The upper storey has no DoorPlan; it needs the stair exit door plus one
     * door for every private room so the upper floor is reachable. Returns the
     * wall cells it consumed so windows do not overwrite them.
     */
    private static Set<Long> addUpperDoors(
            List<BlockIntent> out,
            UpperFloorPlan upper,
            BuildingShell shell,
            StairFlight flight,
            int floorY,
            BlockSpec doorBlock,
            Orientation orientation,
            long seed,
            Set<Long> reservedColumns,
            Set<Long> blockedColumns) {
        Set<Long> consumed = new HashSet<>();
        StableRandom random = new StableRandom(SeedResolver.derive(seed, "doors.wide.upper"));
        CellSet upperPosts = plannedCornerPosts(upper.rooms());
        // The stair is a sub-region of the ground living room and the upper
        // corridor starts on the first cell beyond the exit landing: that edge
        // is an open floor edge, so no stair door or wall block is placed here.
        BoundaryEdge edge = flight.upperDoorEdge();
        int stairWallX = edge.x() + edge.side().dx();
        int stairWallZ = edge.z() + edge.side().dz();
        // Every primary door column is fixed before any door widens: a second
        // leaf must never land on the wall cell of another room's door. Terrace
        // doors and the stair edge are reserved the same way.
        Set<Long> reserved = new HashSet<>(reservedColumns);
        reserved.add(key(stairWallX, stairWallZ));

        Map<Long, Set<String>> owners = upperRoomOwners(upper);
        Set<String> publicIds = new HashSet<>();
        publicIds.add(UPPER_CORRIDOR_ID);
        // The copied upper living room is open circulation as well; a private
        // room may take its door from the living room when the ground floor had
        // no corridor extension.
        publicIds.add("upper_living");
        for (RoomPlan room : upper.rooms().rooms()) {
            if (room.openRoomIds().contains(UPPER_CORRIDOR_ID)) {
                publicIds.add(room.id());
            }
        }
        List<RoomPlan> rooms = new ArrayList<>(upper.rooms().rooms());
        rooms.sort(Comparator.comparing(RoomPlan::id));
        Map<String, UpperDoorLocation> locations = new HashMap<>();
        for (RoomPlan room : rooms) {
            // Only private rooms need a leaf on the upper floor: the corridor,
            // the stair edge and the copied living room are open circulation,
            // and a public room must not grow a door on some other room's wall.
            if (publicIds.contains(room.id())
                    || room.openRoomIds().contains(UPPER_CORRIDOR_ID)) {
                continue;
            }
            UpperDoorLocation location = findUpperDoor(
                    shell, owners, publicIds, room.id(), true, blockedColumns);
            if (location == null) {
                // A corner contact still lets the player walk corridor -> door
                // cell -> room, so accept it only after no straight wall exists.
                location = findUpperDoor(shell, owners, publicIds, room.id(), false,
                        blockedColumns);
            }
            if (location == null) {
                throw new PlanValidationException("upper_doors",
                        "上层房间 " + room.id() + " 找不到与走廊或楼梯间相对的可开门共墙");
            }
            locations.put(room.id(), location);
            reserved.add(key(location.x(), location.z()));
        }
        for (RoomPlan room : rooms) {
            UpperDoorLocation location = locations.get(room.id());
            if (location == null) {
                continue;
            }
            Direction facing = orientation.toWorldDirection(location.facing());
            String owner = "door." + room.id();
            GridPos wall = new GridPos(location.x(), upper.floorY(), location.z());
            GridPos second = random.nextDouble() < UPPER_WIDE_CHANCE
                    ? secondUpperLeaf(shell, owners, publicIds, location, room.id(), reserved,
                            upperPosts, upper.floorY())
                    : null;
            if (second == null) {
                addDoorHalves(out, wall.x(), wall.z(), facing, upper.floorY(), floorY,
                        doorBlock, owner, false);
                consumed.add(key(wall.x(), wall.z()));
            } else {
                boolean secondIsLeft = second.equals(leftCell(wall, location.facing()));
                addDoorPair(out, wall, new WideDoor(second, secondIsLeft), facing,
                        upper.floorY(), floorY, doorBlock, owner);
                consumed.add(key(wall.x(), wall.z()));
                consumed.add(key(second.x(), second.z()));
                reserved.add(key(second.x(), second.z()));
            }
        }
        return consumed;
    }

    /**
     * A 2F room door may take the neighbouring wall cell when the corridor/room
     * pair still occupies the same sides there. {@code facing} points at the
     * public side, so the room sits behind it.
     */
    private static GridPos secondUpperLeaf(
            BuildingShell shell, Map<Long, Set<String>> owners, Set<String> publicIds,
            UpperDoorLocation location, String roomId, Set<Long> reserved, CellSet posts,
            int wallY) {
        Direction facing = location.facing();
        GridPos wall = new GridPos(location.x(), wallY, location.z());
        for (GridPos candidate : new GridPos[] {
                leftCell(wall, facing), rightCell(wall, facing)}) {
            if (reserved.contains(key(candidate.x(), candidate.z()))
                    || posts.contains(candidate.x(), candidate.z())) {
                continue;
            }
            WallInfo info = shell.wallAt(candidate).orElse(null);
            if (info == null || info.exterior() || info.shaftAdjacent()) {
                continue;
            }
            int dx = facing.getStepX();
            int dz = facing.getStepZ();
            Set<String> roomSide = ownersAt(
                    owners, candidate.x() - dx, candidate.z() - dz);
            Set<String> publicSide = ownersAt(
                    owners, candidate.x() + dx, candidate.z() + dz);
            if (!roomSide.contains(roomId)
                    || publicSide.stream().noneMatch(publicIds::contains)) {
                continue;
            }
            GridPos beyond = new GridPos(
                    2 * candidate.x() - wall.x(), wallY, 2 * candidate.z() - wall.z());
            if (reserved.contains(key(beyond.x(), beyond.z()))) {
                continue;
            }
            return candidate;
        }
        return null;
    }

    private record UpperDoorLocation(int x, int z, Direction facing) {
    }

    private static UpperDoorLocation findUpperDoor(
            BuildingShell shell, Map<Long, Set<String>> owners, Set<String> publicIds,
            String roomId, boolean straightOnly, Set<Long> blockedColumns) {
        List<GridPos> walls = new ArrayList<>(shell.walls().keySet());
        walls.sort(Comparator.comparingInt(GridPos::x).thenComparingInt(GridPos::z));
        for (GridPos pos : walls) {
            if (blockedColumns.contains(key(pos.x(), pos.z()))) {
                continue;
            }
            WallInfo info = shell.walls().get(pos);
            if (info.exterior() || info.shaftAdjacent() || !info.roomIds().contains(roomId)) {
                continue;
            }
            Side roomSide = null;
            Side publicSide = null;
            for (Side side : Side.values()) {
                Set<String> near = ownersAt(owners, pos.x() + side.dx(), pos.z() + side.dz());
                Set<String> far = ownersAt(owners, pos.x() - side.dx(), pos.z() - side.dz());
                if (roomSide == null && (near.contains(roomId) || far.contains(roomId))) {
                    roomSide = side;
                }
                // The door must open into a public room other than the room
                // itself: a public room's own wall must not count as its public
                // side, or two rooms can claim the same wall cell as a door.
                if (publicSide == null
                        && (near.stream().anyMatch(id -> isOtherPublic(id, publicIds, roomId))
                                || far.stream().anyMatch(
                                        id -> isOtherPublic(id, publicIds, roomId)))) {
                    publicSide = side;
                }
            }
            if (roomSide == null || publicSide == null) {
                continue;
            }
            if (roomSide == null || publicSide == null) {
                continue;
            }
            if (straightOnly && roomSide != publicSide.opposite()) {
                continue;
            }
            // Face the door toward the corridor side; the hinge is cosmetic.
            return new UpperDoorLocation(pos.x(), pos.z(), directionOf(publicSide));
        }
        return null;
    }

    private static boolean isOtherPublic(
            String candidate, Set<String> publicIds, String roomId) {
        return publicIds.contains(candidate) && !candidate.equals(roomId);
    }

    private static boolean touchesPublicNode(Set<String> roomIds) {
        return roomIds.contains(UPPER_CORRIDOR_ID);
    }

    private static Map<Long, Set<String>> upperRoomOwners(UpperFloorPlan upper) {
        Map<Long, Set<String>> owners = new HashMap<>();
        for (RoomPlan room : upper.rooms().rooms()) {
            for (CellSet.Cell cell : room.cells()) {
                owners.computeIfAbsent(key(cell.x(), cell.z()), ignored -> new HashSet<>())
                        .add(room.id());
            }
        }
        return owners;
    }

    private static Set<String> ownersAt(Map<Long, Set<String>> owners, int x, int z) {
        return owners.getOrDefault(key(x, z), Set.of());
    }

    private static void addDoorHalves(
            List<BlockIntent> out,
            int x,
            int z,
            Direction facing,
            int wallY,
            int floorY,
            BlockSpec doorBlock,
            String owner,
            boolean rightHinge) {
        // The wall cell at wallY stays a wall block; the door fills the two open
        // cells above it, so the frame is one lintel above and never hollow.
        out.add(intent(x, wallY + 1, z,
                BlockSpec.door(doorBlock.id(), facing, false, rightHinge), owner,
                OPENING_PRIORITY, floorY));
        out.add(intent(x, wallY + 2, z,
                BlockSpec.door(doorBlock.id(), facing, true, rightHinge), owner,
                OPENING_PRIORITY, floorY));
    }

    private static void addStairs(
            List<BlockIntent> out, StairFlight flight, MaterialPalette palette, int floorY,
            Orientation orientation) {
        for (StairTread tread : flight.treads()) {
            // The straight step onto the spiral landing strip is a real stair
            // block; the half treads of the wind use half slabs.
            boolean stairBlock = flight.kind() == StairKind.STRAIGHT;
            Direction facing = orientation.toWorldDirection(tread.facing().facing());
            BlockSpec state = stairBlock
                    ? BlockSpec.stair(palette.stairs().id(), facing,
                            tread.half() == TreadHalf.TOP)
                    : BlockSpec.slab(palette.slab().id(), tread.half() == TreadHalf.TOP);
            // Only the straight flight pairs each step with an inverted block:
            // opposite facing and top half close the ◢◤ edge. A spiral winds
            // around the newel, where a mirrored block lands on the wrong cell,
            // so its half treads stay single blocks.
            BlockSpec fill = stairBlock
                    ? BlockSpec.stair(palette.stairs().id(), facing.getOpposite(), true)
                    : null;
            for (CellSet.Cell cell : tread.cells()) {
                out.add(intent(cell.x(), tread.blockY(), cell.z(), state,
                        "stair.tread", STAIR_TREAD_PRIORITY, floorY));
                if (fill != null && tread.blockY() - 1 >= floorY + 1
                        && !occupied(flight.treads(), cell.x(), cell.z(), tread.blockY() - 1)) {
                    out.add(intent(cell.x(), tread.blockY() - 1, cell.z(), fill,
                            "stair.tread.fill", STAIR_TREAD_PRIORITY, floorY));
                }
            }
        }
        for (CellSet.Cell cell : flight.centerColumn()) {
            for (int y = floorY + 1; y <= flight.upperY(); y++) {
                out.add(intent(cell.x(), y, cell.z(), palette.wall(),
                        "stair.column", STAIR_COLUMN_PRIORITY, floorY));
            }
        }
    }

    /** True when another tread already owns the same cell at that height. */
    private static boolean occupied(List<StairTread> treads, int x, int z, int y) {
        for (StairTread other : treads) {
            if (other.blockY() == y && other.cells().contains(x, z)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Exterior windows are frequent: a seeded roll gives a straight wall
     * segment a window with 75% probability, a floor never exceeds one window per room
     * plus one, and neighbours on the same facade line keep at least three
     * cells between them. A segment without a window is legal.
     *
     * <p>The sill sits two blocks above the slab ({@code baseFloorY + 2}): the
     * slab is the floor block itself and {@code +1} is the standing row, so a
     * window starting at {@code +1} would read as touching the ground.</p>
     *
     * <p>Windows never touch a doorway. Any cell within Chebyshev distance one of
     * a door column is blocked, a segment that contains a door is skipped whole,
     * and a finished window is dropped unless every one of its cells is at least
     * two cells away from every door cell. This is enforced by geometry, not by
     * leaving it to pane neighbour updates.</p>
     */
    private static void addWindows(
            List<BlockIntent> out,
            BuildingShell shell,
            Set<Long> doorCells,
            Set<Long> exactBlockedCells,
            CellSet stairGuardCells,
            Set<Long> postKeys,
            int baseFloorY,
            int storey,
            int floorY,
            MaterialPalette palette,
            Orientation orientation,
            long seed,
            String floorLabel,
            int roomCount,
            List<PlacedWindowRun> windowSink,
            Set<Long> extraBlocked) {
        CellSet guard = stairGuardCells.isEmpty()
                ? stairGuardCells
                : ShellBuilder.dilate(stairGuardCells);
        int sill = baseFloorY + 2;
        StableRandom floorRng = new StableRandom(SeedResolver.derive(seed, "windows." + floorLabel));
        int maxHeight = Math.min(3, storey - 3);
        Set<Long> doorNeighbourhood = new HashSet<>();
        for (long key : doorCells) {
            int x = (int) (key >> 32);
            int z = (int) key;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    doorNeighbourhood.add(key(x + dx, z + dz));
                }
            }
        }
        // A post is a corner column: windows keep two cells of clearance around it,
        // so no pane ever shares a column with a log or sits right next to one.
        Set<Long> blocked = new HashSet<>(doorNeighbourhood);
        blocked.addAll(extraBlocked);
        // A passage only rules out the cells it occupies; a window two cells away
        // from a stair opening is fine, unlike a doorway that needs a frame.
        blocked.addAll(exactBlockedCells);
        for (long postKey : postKeys) {
            int x = (int) (postKey >> 32);
            int z = (int) postKey;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    blocked.add(key(x + dx, z + dz));
                }
            }
        }
        for (CellSet.Cell cell : guard) {
            blocked.add(key(cell.x(), cell.z()));
        }
        // Only a real outer wall qualifies: one room inside, open air outside on
        // the room's opposite side, and open enough that a one-cell recess or the
        // inside of a corner does not count as a facade.
        Set<Long> extents = new HashSet<>();
        List<CellSet.Cell> candidates = new ArrayList<>();
        for (Map.Entry<GridPos, WallInfo> entry : shell.walls().entrySet()) {
            GridPos pos = entry.getKey();
            if (windowWall(shell, entry.getValue(), pos.x(), pos.z())) {
                candidates.add(new CellSet.Cell(pos.x(), pos.z()));
                extents.add(key(pos.x(), pos.z()));
            }
        }
        candidates.sort(Comparator.comparingInt(CellSet.Cell::x)
                .thenComparingInt(CellSet.Cell::z));
        int limit = Math.max(1, roomCount + 1);
        int placed = 0;
        Map<String, List<int[]>> lineWindows = new HashMap<>();
        Set<Long> used = new HashSet<>();
        List<WindowPlacement> chosenWindows = new ArrayList<>();
        for (WindowSegment segment : segments(extents, candidates, used)) {
            if (placed >= limit) {
                break;
            }
            // A door does not close the whole wall: a window may sit further along
            // the same facade as long as it keeps two cells of clearance, which
            // leaves at least one solid cell between the pane and the doorway.
            if (floorRng.nextInt(100) >= 75) {
                continue;
            }
            int width = segment.length() >= 2
                    ? (segment.length() >= 3 && floorRng.nextInt(4) == 0 ? 3 : 2)
                    : 1;
            int height = maxHeight >= 3 && floorRng.nextInt(4) == 0 ? 3 : Math.min(2, maxHeight);
            int span = segment.length() - width;
            int start = span <= 0 ? 0 : floorRng.nextInt(span + 1);
            int[] chosen = null;
            for (int attempt = 0; attempt <= span; attempt++) {
                int offset = span <= 0 ? 0 : (start + attempt) % (span + 1);
                int from = segment.start() + offset;
                int[] candidate = {from, from + width - 1};
                if (!segment.clear(blocked, candidate)) {
                    continue;
                }
                if (isolated(lineWindows, segment.lineKey(), candidate, 3)) {
                    chosen = candidate;
                    break;
                }
            }
            if (chosen == null) {
                continue;
            }
            WindowPlacement placement = segment.placement(chosen, width, height, doorCells);
            if (placement == null) {
                continue;
            }
            lineWindows.computeIfAbsent(segment.lineKey(), ignored -> new ArrayList<>()).add(chosen);
            chosenWindows.add(placement);
            placed++;
        }
        if (placed == 0) {
            // A storey with no window at all reads as a solid box. If the seeded
            // roll rejected every segment, fall back to one narrow window on the
            // first wall that has a legal cell left; the door and post clearance
            // still applies, so this never squeezes a pane next to a frame.
            int height = Math.min(2, maxHeight);
            for (WindowSegment segment : segments(extents, candidates, new HashSet<>())) {
                for (int offset = 0; offset < segment.length(); offset++) {
                    int from = segment.start() + offset;
                    int[] candidate = {from, from};
                    if (!segment.clear(blocked, candidate)) {
                        continue;
                    }
                    WindowPlacement placement = segment.placement(candidate, 1, height, doorCells);
                    if (placement == null) {
                        continue;
                    }
                    chosenWindows.add(placement);
                    placed = 1;
                    break;
                }
                if (placed > 0) {
                    break;
                }
            }
        }

        Set<Long> windowCells = new HashSet<>();
        for (WindowPlacement placement : chosenWindows) {
            for (int i = 0; i < placement.width(); i++) {
                int coord = placement.from() + i;
                int x = placement.alongX() ? coord : placement.fixed();
                int z = placement.alongX() ? placement.fixed() : coord;
                windowCells.add(key(x, z));
            }
        }
        for (WindowPlacement placement : chosenWindows) {
            int startX = placement.alongX() ? placement.from() : placement.fixed();
            int startZ = placement.alongX() ? placement.fixed() : placement.from();
            Side outside = outsideSide(shell, startX, startZ);
            if (outside == null) {
                outside = outsideSide(shell, placement.alongX()
                        ? placement.from() + placement.width() - 1 : placement.fixed(),
                        placement.alongX() ? placement.fixed()
                                : placement.from() + placement.width() - 1);
            }
            if (outside != null) {
                windowSink.add(new PlacedWindowRun(startX, startZ, placement.alongX(),
                        placement.width(), sill, outside));
            }
        }
        for (WindowPlacement placement : chosenWindows) {
            for (int i = 0; i < placement.width(); i++) {
                int coord = placement.from() + i;
                int x = placement.alongX() ? coord : placement.fixed();
                int z = placement.alongX() ? placement.fixed() : coord;
                Map<String, String> props = paneConnections(
                        orientation, x, z, windowCells, shell.wallCells(), doorCells);
                BlockSpec pane = BlockSpec.with(palette.glassPane().id(), props);
                for (int y = sill; y < sill + placement.height(); y++) {
                    out.add(intent(x, y, z, pane, "window", OPENING_PRIORITY, floorY));
                }
            }
        }
    }

    /** The first horizontal side of a wall cell that is open air on this shell. */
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

    /**
     * Wall columns whose window row would sit at or under the 1F lower roof.
     *
     * <p>A wall column qualifies only when one of its four neighbours is
     * outside the upper structure and that neighbour's lower roof block reaches the
     * sill row: the pane would look into a roof block instead of open air.</p>
     */
    private static Set<Long> roofCoveredWallColumns(
            BuildingShell upperShell, RoofPlan lowerPlan, int sill) {
        Set<Long> covered = new HashSet<>();
        CellSet structural = upperShell.structuralCells();
        Map<RoofPlan.Column, RoofPlan.RoofCell> roof = lowerPlan.cells();
        for (CellSet.Cell cell : upperShell.wallCells()) {
            for (Side side : Side.values()) {
                int nx = cell.x() + side.dx();
                int nz = cell.z() + side.dz();
                if (structural.contains(nx, nz)) {
                    continue;
                }
                RoofPlan.RoofCell outside = roof.get(new RoofPlan.Column(nx, nz));
                if (outside != null && outside.y() >= sill) {
                    covered.add(key(cell.x(), cell.z()));
                    break;
                }
            }
        }
        return covered;
    }

    /** Splits the exterior wall cells into maximal straight runs along x, then along z. */
    private static List<WindowSegment> segments(
            Set<Long> extents, List<CellSet.Cell> candidates, Set<Long> used) {
        List<WindowSegment> out = new ArrayList<>();
        for (CellSet.Cell cell : candidates) {
            long start = key(cell.x(), cell.z());
            if (used.contains(start)) {
                continue;
            }
            int xRun = 1;
            while (extents.contains(key(cell.x() + xRun, cell.z()))
                    && !used.contains(key(cell.x() + xRun, cell.z()))) {
                xRun++;
            }
            if (xRun > 1) {
                List<Integer> coords = new ArrayList<>();
                for (int i = 0; i < xRun; i++) {
                    used.add(key(cell.x() + i, cell.z()));
                    coords.add(cell.x() + i);
                }
                out.add(new WindowSegment(true, cell.z(), cell.x(), xRun, coords));
                continue;
            }
            int zRun = 1;
            while (extents.contains(key(cell.x(), cell.z() + zRun))
                    && !used.contains(key(cell.x(), cell.z() + zRun))) {
                zRun++;
            }
            List<Integer> coords = new ArrayList<>();
            for (int i = 0; i < zRun; i++) {
                used.add(key(cell.x(), cell.z() + i));
                coords.add(cell.z() + i);
            }
            out.add(new WindowSegment(false, cell.x(), cell.z(), zRun, coords));
        }
        return out;
    }

    private static boolean isolated(
            Map<String, List<int[]>> lineWindows, String line, int[] interval, int spacing) {
        for (int[] existing : lineWindows.getOrDefault(line, List.of())) {
            if (interval[0] <= existing[1] + spacing && existing[0] <= interval[1] + spacing) {
                return false;
            }
        }
        return true;
    }

    private record WindowSegment(
            boolean alongX, int fixed, int start, int length, List<Integer> coords) {
        String lineKey() {
            return (alongX ? "x@" : "z@") + fixed;
        }

        boolean containsDoor(Set<Long> doorCells) {
            for (int coord : coords) {
                if (doorCells.contains(key(alongX ? coord : fixed, alongX ? fixed : coord))) {
                    return true;
                }
            }
            return false;
        }

        boolean clear(Set<Long> blocked, int[] interval) {
            for (int coord = interval[0]; coord <= interval[1]; coord++) {
                if (blocked.contains(key(alongX ? coord : fixed, alongX ? fixed : coord))) {
                    return false;
                }
            }
            return true;
        }

        WindowPlacement placement(int[] interval, int width, int height, Set<Long> doorCells) {
            for (int coord = interval[0]; coord <= interval[1]; coord++) {
                int x = alongX ? coord : fixed;
                int z = alongX ? fixed : coord;
                if (minDoorDistance(x, z, doorCells) < 2) {
                    return null;
                }
            }
            return new WindowPlacement(alongX, fixed, interval[0], width, height);
        }
    }

    private record WindowPlacement(
            boolean alongX, int fixed, int from, int width, int height) {
    }

    private static Map<String, String> paneConnections(
            Orientation orientation,
            int x,
            int z,
            Set<Long> windowCells,
            CellSet wallCells,
            Set<Long> doorCells) {
        Map<String, String> props = new LinkedHashMap<>();
        props.put("waterlogged", "false");
        for (Side side : Side.values()) {
            int nx = x + side.dx();
            int nz = z + side.dz();
            boolean connected = windowCells.contains(key(nx, nz))
                    || (wallCells.contains(nx, nz) && !doorCells.contains(key(nx, nz)));
            props.put(orientation.toWorldDirection(directionOf(side)).getSerializedName(),
                    connected ? "true" : "false");
        }
        return props;
    }

    /**
     * A window needs a real outer face: exactly one room touching the wall, that
     * room on one side, open outdoor cells on the opposite side, and an outdoor
     * cell with at most one structural neighbour. The last test removes the
     * inside of one-cell recesses and the far side of a corner, where the pane
     * would look like it sits indoors.
     */
    private static boolean windowWall(BuildingShell shell, WallInfo info, int x, int z) {
        if (!info.exterior() || info.roomIds().size() != 1) {
            return false;
        }
        Side roomSide = null;
        int roomSides = 0;
        for (Side side : Side.values()) {
            if (shell.floorCells().contains(x + side.dx(), z + side.dz())) {
                roomSides++;
                roomSide = side;
            }
        }
        if (roomSides != 1 || roomSide == null) {
            return false;
        }
        Side outward = roomSide.opposite();
        int ox = x + outward.dx();
        int oz = z + outward.dz();
        if (!shell.openOutdoorCells().contains(ox, oz)) {
            return false;
        }
        int solidNeighbours = 0;
        for (Side side : Side.values()) {
            if (shell.structuralCells().contains(ox + side.dx(), oz + side.dz())) {
                solidNeighbours++;
            }
        }
        return solidNeighbours <= 1;
    }

    private static int minDoorDistance(int x, int z, Set<Long> doorCells) {
        int best = Integer.MAX_VALUE;
        for (long door : doorCells) {
            int dx = Math.abs(x - (int) (door >> 32));
            int dz = Math.abs(z - (int) door);
            best = Math.min(best, Math.max(dx, dz));
        }
        return best;
    }

    private static CellSet stairCells(GroundFloorPlan ground) {
        return ground.stair().map(StairReservation::cells).orElse(CellSet.of());
    }

    /** Door columns, both halves share one column; windows keep two cells away. */
    private static Set<Long> doorColumnKeys(CellSet... groups) {
        Set<Long> keys = new HashSet<>();
        for (CellSet group : groups) {
            for (CellSet.Cell cell : group) {
                keys.add(key(cell.x(), cell.z()));
            }
        }
        return keys;
    }

    /** Wall columns that carry a no-door passage; nothing may seal them. */
    private static Set<Long> passageColumns(DoorPlan doors) {
        Set<Long> keys = new HashSet<>();
        for (Passage passage : doors.passages()) {
            keys.add(key(passage.wallCell().x(), passage.wallCell().z()));
        }
        return keys;
    }

    private static Set<Long> keys(CellSet cells) {
        Set<Long> keys = new HashSet<>();
        for (CellSet.Cell cell : cells) {
            keys.add(key(cell.x(), cell.z()));
        }
        return keys;
    }

    /**
     * Adds the room's own ceiling cap at the upper floor row. The cap is the
     * room envelope, not the upper shell: a room with no upper room above it
     * still gets a full 2F floor, and the stair mouth stays open. The outer ring
     * is horizontal log beams; the ring under it is the hanging ceiling trim.
     * The cap floor uses a priority above the terrace slab so a real room floor
     * wins over the slab fallback without changing the shell floor path.
     */
    private static void addRoomCeilings(
            List<BlockIntent> out,
            GroundFloorPlan ground,
            StairFlight flight,
            int upperY,
            int floorY,
            MaterialPalette palette,
            Orientation orientation) {
        addRoomCeilings(out, ground.floor().rooms(),
                flight.openingCells().union(flight.centerColumn()),
                upperY, floorY, palette, orientation);
    }

    /**
     * The same ceiling cap for any storey's rooms at {@code ceilingY}: the outer
     * ring is horizontal log beams, the ring under it is the hanging trim, the
     * rest is a top slab; {@code stairOpen} keeps the stair mouth clear.
     */
    private static void addRoomCeilings(
            List<BlockIntent> out,
            List<RoomPlan> rooms,
            CellSet stairOpen,
            int ceilingY,
            int floorY,
            MaterialPalette palette,
            Orientation orientation) {
        Set<Long> ceilingSeen = new HashSet<>();
        List<RoomPlan> ceilingRooms = new java.util.ArrayList<>(rooms);
        ceilingRooms.sort((a, b) -> Integer.compare(a.area(), b.area()));
        for (RoomPlan room : ceilingRooms) {
            RoomCeilingPlan ceiling = room.ceilingPlan();
            for (RoomCeilingPlan.Beam beam : ceiling.beams()) {
                if (stairOpen.contains(beam.column().x(), beam.column().z())) {
                    continue;
                }
                if (!ceilingSeen.add(key(beam.column().x(), beam.column().z()))) {
                    continue;
                }
                Direction axis = orientation.toWorldDirection(toMinecraft(beam.axis()));
                out.add(intent(beam.column().x(), ceilingY, beam.column().z(),
                        BlockSpec.with(palette.cornerPost().id(),
                                Map.of("axis", axis.getAxis().getName())),
                        "ceiling.beam", ROOF_PRIORITY + 1, floorY));
            }
            for (CellSet.Cell cell : ceiling.trim()) {
                if (stairOpen.contains(cell.x(), cell.z())) {
                    continue;
                }
                if (!ceilingSeen.add(key(cell.x(), cell.z()))) {
                    continue;
                }
                RoomCeilingPlan.Direction local = ceiling.trimFacing()
                        .get(new RoomCeilingPlan.Column(cell.x(), cell.z()));
                out.add(intent(cell.x(), ceilingY, cell.z(),
                        BlockSpec.stair(palette.stairs().id(),
                                orientation.toWorldDirection(toMinecraft(local)).getOpposite(), true),
                        "ceiling.trim", ROOF_PRIORITY + 2, floorY));
            }
            for (CellSet.Cell cell : ceiling.fill()) {
                if (stairOpen.contains(cell.x(), cell.z())) {
                    continue;
                }
                if (!ceilingSeen.add(key(cell.x(), cell.z()))) {
                    continue;
                }
                out.add(intent(cell.x(), ceilingY, cell.z(),
                        BlockSpec.slab(palette.slab().id(), true),
                        "ceiling.fill", ROOF_PRIORITY + 2, floorY));
            }
        }
    }

    private static Direction toMinecraft(RoomCeilingPlan.Direction direction) {
        return switch (direction) {
            case NORTH -> Direction.NORTH;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
            case EAST -> Direction.EAST;
        };
    }

    private static CellSet ring(CellSet cells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            boolean edge = !cells.contains(cell.x() + 1, cell.z())
                    || !cells.contains(cell.x() - 1, cell.z())
                    || !cells.contains(cell.x(), cell.z() + 1)
                    || !cells.contains(cell.x(), cell.z() - 1);
            if (edge) {
                builder.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
        }
        return builder.build();
    }

    private static Direction outward(CellSet.Cell cell, RectInt bounds) {
        int west = cell.x() - bounds.x0();
        int east = bounds.x1() - 1 - cell.x();
        int north = cell.z() - bounds.z0();
        int south = bounds.z1() - 1 - cell.z();
        int min = Math.min(Math.min(west, east), Math.min(north, south));
        if (west == min) {
            return Direction.EAST;
        }
        if (east == min) {
            return Direction.WEST;
        }
        if (north == min) {
            return Direction.SOUTH;
        }
        return Direction.NORTH;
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

    private static Direction directionOf(Side side) {
        return switch (side) {
            case NORTH -> Direction.NORTH;
            case EAST -> Direction.EAST;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
        };
    }

    /** Owner of every planned cell after priority resolution, in plan coordinates. */
    private static Map<GridPos, String> winningOwners(List<BlockIntent> out, int floorY) {
        Map<LocalPos, BlockIntent> byPos = new HashMap<>();
        for (BlockIntent intent : out) {
            BlockIntent previous = byPos.get(intent.pos());
            if (previous == null || previous.priority() <= intent.priority()) {
                byPos.put(intent.pos(), intent);
            }
        }
        Map<GridPos, String> owners = new HashMap<>();
        for (BlockIntent intent : byPos.values()) {
            owners.put(new GridPos(intent.pos().right(), intent.pos().y() + floorY,
                    intent.pos().forward() - FORWARD_OFFSET), intent.owner());
        }
        return owners;
    }

    private static CellSet doorColumnsOf(Set<Long> columns) {
        CellSet.Builder builder = CellSet.builder();
        for (long column : columns) {
            builder.add(new RectInt(
                    xOf(column), xOf(column) + 1, zOf(column), zOf(column) + 1));
        }
        return builder.build();
    }

    /**
     * Writes the attic ladders. The ceiling cell on the ladder column is removed
     * first (the ladder itself is the opening), then the ladder column runs from
     * the storey floor to the ceiling row and the wall-top support cell behind
     * the top ladder block is added: the wall ends one row below the ceiling.
     */
    private static void addAtticLadders(
            List<BlockIntent> out, AtticLadderPlanner.LadderPlan ladders,
            Map<GridPos, String> owners, MaterialPalette palette, Orientation orientation,
            int storeyFloorY, int ceilingY, int intentFloorY) {
        for (AtticLadderPlanner.Ladder ladder : ladders.ladders()) {
            LocalPos top = new LocalPos(ladder.x(), ceilingY - intentFloorY,
                    ladder.z() + FORWARD_OFFSET);
            out.removeIf(intent -> intent.pos().equals(top)
                    && intent.owner().startsWith("ceiling."));
            Direction facing = orientation.toWorldDirection(ladder.wall().getOpposite());
            BlockSpec ladderBlock = BlockSpec.with(palette.ladder().id(),
                    Map.of("facing", facing.getName()));
            for (int y = storeyFloorY + 1; y <= ceilingY; y++) {
                out.add(intent(ladder.x(), y, ladder.z(), ladderBlock,
                        "ladder.attic", OPENING_PRIORITY, intentFloorY));
            }
            int wallX = ladder.x() + ladder.wall().getStepX();
            int wallZ = ladder.z() + ladder.wall().getStepZ();
            if (owners.get(new GridPos(wallX, ceilingY, wallZ)) == null) {
                out.add(intent(wallX, ceilingY, wallZ, palette.wall(),
                        "ladder.support", WALL_PRIORITY, intentFloorY));
            }
        }
    }

    private static BlockIntent intent(
            int x, int planY, int z, BlockSpec state, String owner, int priority, int floorY) {
        return new BlockIntent(
                new LocalPos(x, planY - floorY, z + FORWARD_OFFSET), state, owner, priority);
    }
}
