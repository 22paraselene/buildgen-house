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

    /**
     * B1 plan z=-3 is the outermost stoop row. Mapping it to forward=1 keeps the
     * whole house in front of the player, so no floor block lands at the
     * player's feet.
     */
    static final int FORWARD_OFFSET = 4;
    /** Deck depth in front of a terrace door; a shallower strip is a sill, not an exit. */
    static final int MIN_TERRACE_DEPTH = 2;
    static final String UPPER_CORRIDOR_ID = "upper_corridor";
    static final String GABLE_WINDOW_BLOCK = "minecraft:glass_pane";

    private HouseBlockPlanner() {
    }

    static List<BlockIntent> singleFloor(
            GroundFloorPlan ground,
            BuildingShell shell,
            DoorPlan doors,
            MaterialPalette palette,
            Orientation orientation) {
        Objects.requireNonNull(ground, "ground");
        Objects.requireNonNull(shell, "shell");
        Objects.requireNonNull(doors, "doors");
        Objects.requireNonNull(palette, "palette");
        Objects.requireNonNull(orientation, "orientation");
        int floorY = ground.floor().floorY();
        int storey = ground.program().storeyHeight();
        StoreyLevels levels = StoreyLevels.singleStorey(floorY, storey);
        int roofY = levels.roofBaseY();
        Set<Long> doorColumns = doorColumnKeys(doors.doorWallCells(), doors.doorHeadCells());
        Set<Long> passageColumns = passageColumns(doors);
        CellSet posts = usableCornerPosts(ground.floor(),
                doors.doorWallCells().union(doors.doorHeadCells()));

        List<BlockIntent> out = new ArrayList<>();
        addFoundation(out, shell.structuralCells().union(posts), ground.entryLanding(),
                floorY, palette);
        addLayer(out, shell.floorCells(), floorY, palette.floor(), "floor.ground",
                FLOOR_PRIORITY, floorY);
        addLayer(out, ground.entryLanding(), floorY, palette.floor(), "porch",
                FLOOR_PRIORITY, floorY);
        addWalls(out, shell.wallCells(), floorY, roofY, palette.wall(), floorY, passageColumns);
        addPostColumns(out, posts, floorY, roofY, palette.cornerPost(), "corner.post", floorY);
        addGroundDoors(out, doors, floorY, palette.door(), orientation);
        addWindows(out, shell, doorColumns, passageColumns,
                stairCells(ground),
                keys(posts), floorY, storey, floorY, palette.glass(), orientation,
                ground.rootSeed(), "ground", ground.floor().rooms().size());
        CellSet solid = CsgBuilding.of(ground.floor()).solidXZ();
        addRoofPlan(out, RoofGenerator.generateRectangular(
                ground.floor().rooms(), solid, CellSet.of(), roofY - 1,
                ground.rootSeed(), null, shell.wallCells()),
                palette, orientation, "roof", floorY);
        addRoomCeilings(out, ground.floor().rooms(), CellSet.of(), roofY, floorY,
                palette, orientation);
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

        Set<Long> groundDoorColumns = doorColumnKeys(groundDoors.doorWallCells(),
                groundDoors.doorHeadCells());
        Set<Long> passageColumns = passageColumns(groundDoors);
        Set<Long> upperDoorWalls = addUpperDoors(out, upper, upperShell, flight, floorY,
                palette.door(), orientation);
        LowerPlatformPlanner.PlatformPlan platform = LowerPlatformPlanner.plan(
                ground, upper, upperShell, upperY, roofY, ground.rootSeed());

        // Posts are not derived from either outline: each committed room wrote the
        // four corners of its own rectangle, and the 2F posts come from the 2F rooms
        // alone. Whether a 2F post has a ground column under it is a support
        // question handled separately, so nothing here moves a post to gain support.
        CellSet groundDoorCells = groundDoors.doorWallCells().union(groundDoors.doorHeadCells());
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
                .union(supportColumns),
                ground.entryLanding(), floorY, palette);
        addLayer(out, groundShell.floorCells(), floorY, palette.floor(), "floor.ground",
                FLOOR_PRIORITY, floorY);
        addLayer(out, ground.entryLanding(), floorY, palette.floor(), "porch",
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
        // Lowest roof row per column in local Y, including the eave row that
        // lands exactly on the ceiling row. Columns are keyed in the intent
        // frame (forward already carries FORWARD_OFFSET); keying them in plan z
        // shifted the lookup one row and matched nothing, so the ceiling frame
        // survived above a dropped roof as a horizontal log.
        Map<Long, Integer> lowerRoofFoot = new HashMap<>();
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry
                : lowerPlan.cells().entrySet()) {
            lowerRoofFoot.merge(key(entry.getKey().x(),
                    entry.getKey().z() + FORWARD_OFFSET),
                    entry.getValue().y() - floorY, Math::min);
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
        // must eat the wall/log row instead of losing to the ceiling frame, both
        // where the roof descends one row below the ceiling (narrow pieces) and
        // where its eave row sits exactly on it (wide pieces).
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry
                : lowerPlan.cells().entrySet()) {
            RoofPlan.RoofCell cell = entry.getValue();
            if (cell.y() > upperY) {
                continue;
            }
            out.add(intent(entry.getKey().x(), cell.y(), entry.getKey().z(),
                    roofState(cell, palette, orientation), "roof.lower",
                    ROOF_PRIORITY + 3, floorY));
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
        // A flat eave cover leaves a walkable surface on the roof, which is a
        // spawn pad. One wire on top closes it. The wire is decoration: it takes
        // a cell only if nothing else wants it, and any future roof decoration
        // may still replace it.
        for (CellSet.Cell cell : lowerPlan.flatCovers()) {
            RoofPlan.RoofCell cover = lowerPlan.cellAt(cell.x(), cell.z())
                    .filter(c -> c.role() == RoofPlan.Role.FLAT_COVER)
                    .orElse(null);
            if (cover == null) {
                continue;
            }
            out.add(intent(cell.x(), cover.y() + 1, cell.z(),
                    BlockSpec.of("minecraft:tripwire"), "roof.lower.eave-string", 0, floorY)
                    .airOnly());
        }
        for (Map.Entry<RoofPlan.Column, Direction> stair : platform.eaveStairs().entrySet()) {
            RoofPlan.Column column = stair.getKey();
            out.add(intent(column.x(), upperY, column.z(),
                    BlockSpec.stair(palette.roofStairs().id(),
                            orientation.toWorldDirection(stair.getValue()), false),
                    "roof.terrace.eave", ROOF_PRIORITY + 2, floorY));
        }
        addLayer(out, platform.railing(), upperY + 1, palette.fence(),
                "roof.terrace.railing", ROOF_PRIORITY, floorY);
        for (Map.Entry<RoofPlan.Column, Direction> door : platform.doors().entrySet()) {
            addDoorHalves(out, door.getKey().x(), door.getKey().z(),
                    orientation.toWorldDirection(door.getValue()), upperY, floorY,
                    palette.door(), "door.terrace");
            upperDoorWalls.add(key(door.getKey().x(), door.getKey().z()));
        }

        addWalls(out, upperShell.wallCells(), upperY, roofY, palette.wall(), floorY, Set.of());
        addUpperPostColumns(out, upperPosts, upper.floorCells(), upperShell.wallCells(),
                upperY, roofY, palette.cornerPost(), floorY);
        addStairs(out, flight, palette, floorY, orientation);
        addGroundDoors(out, groundDoors, floorY, palette.door(), orientation);

        addWindows(out, groundShell, groundDoorColumns, passageColumns,
                stairCells(ground), keys(groundPosts), floorY, storey, floorY,
                palette.glass(), orientation, ground.rootSeed(), "ground",
                ground.floor().rooms().size());
        // A window is only legal where its rows still face open air once the 1F lower roof
        // is in place: the lower roof climbs to the 2F wall and hides the lower wall
        // rows, so those columns are dropped instead of leaving panes buried
        // under the roof.
        addWindows(out, upperShell, upperDoorWalls,
                roofCoveredWallColumns(upperShell, lowerPlan, upperY + 2),
                upper.stairCoreCells(), keys(upperPosts), upperY, storey, floorY,
                palette.glass(), orientation, ground.rootSeed(), "upper",
                upper.rooms().rooms().size());
        RectInt stairEnvelope = ground.floor().roomById("stair_room")
                .flatMap(RoomPlan::envelopeBounds).orElse(null);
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
        // The wire above a flat cover is decoration, not structure: if any other
        // intent already owns that local cell the wire is dropped here, so the
        // plan never holds two blocks for one cell and the "only on air" rule
        // does not have to be relied on at compile time.
        Set<LocalPos> occupied = new HashSet<>();
        for (BlockIntent intent : out) {
            if (!intent.owner().equals("roof.lower.eave-string")) {
                occupied.add(intent.pos());
            }
        }
        List<BlockIntent> kept = new ArrayList<>(out.size());
        for (BlockIntent intent : out) {
            if (intent.owner().equals("roof.lower.eave-string")
                    && occupied.contains(intent.pos())) {
                continue;
            }
            kept.add(intent);
        }
        return List.copyOf(kept);
    }

    private static void addFoundation(
            List<BlockIntent> out, CellSet structural, CellSet landing, int floorY,
            MaterialPalette palette) {
        addLayer(out, structural, floorY - 1, palette.foundation(), "foundation",
                FOUNDATION_PRIORITY, floorY);
        addLayer(out, landing, floorY - 1, palette.foundation(), "foundation.porch",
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
                roof = intent(column.x(), cell.y(), column.z(), palette.roof(),
                        owner, ROOF_PRIORITY + 1, floorY);
                cells.put(roof.pos(), roof);
                placedRoof.put(roof.pos(), roof);
                BlockSpec string = BlockSpec.with("minecraft:tripwire", Map.of(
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
                        ? gableWindowState(window)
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
            BlockSpec state = BlockSpec.with("minecraft:tripwire", Map.of(
                    "attached", "false", "disarmed", "false", "powered", "false",
                    "north", "false", "east", "false", "south", "false",
                    "west", "false"));
            out.add(intent(cell.x(), surface.y() + 1, cell.z(), state,
                    "roof.line", ROOF_PRIORITY + 4, floorY));
        }
        out.addAll(cells.values());
    }

    /**
     * A pane placed as a plain block has every connection off, so it renders as
     * a post until a neighbour update. Set the two directions along the gable
     * wall explicitly; the perpendicular directions stay open.
     */
    private static BlockSpec gableWindowState(RoofPlan.GableWindow window) {
        Map<String, String> connections = window.wallAxis() == RoofPlan.RidgeAxis.X
                ? Map.of("north", "true", "south", "true",
                        "east", "false", "west", "false", "waterlogged", "false")
                : Map.of("east", "true", "west", "true",
                        "north", "false", "south", "false", "waterlogged", "false");
        return BlockSpec.with(GABLE_WINDOW_BLOCK, connections);
    }

    private static BlockSpec roofState(
            RoofPlan.RoofCell cell, MaterialPalette palette, Orientation orientation) {
        return switch (cell.role()) {
            case SLOPE, EAVE, VALLEY, GABLE_OVERHANG -> BlockSpec.stair(
                    palette.roofStairs().id(),
                    orientation.toWorldDirection(requireFacing(cell)), false);
            case RIDGE, RIDGE_OVERHANG -> ridgeEdgeState(cell, palette, orientation);
            case FLAT_COVER -> BlockSpec.slab(palette.roofSlab().id(), false);
            case SOLID -> palette.roof();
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
     * Odd ridge widths use a bottom slab on the ridge and on the whole gable-end
     * overhang. Even widths keep two stair columns, each facing its own slope,
     * and the end overhang keeps the same stair shape.
     */
    private static BlockSpec ridgeEdgeState(
            RoofPlan.RoofCell cell, MaterialPalette palette, Orientation orientation) {
        if (cell.facing() == null) {
            return BlockSpec.slab(palette.roofSlab().id(), false);
        }
        // A one-column ridge has no slope to face: an odd-width gable and a
        // lean-to whose high edge lies on its own rectangle boundary both land
        // here. The slab is the only stable shape for such a ridge.
        if (cell.owner() != null
                && (cell.owner().ridgeWidth() == 1 || cell.facing() == null)) {
            return BlockSpec.slab(palette.roofSlab().id(), false);
        }
        return BlockSpec.stair(palette.roofStairs().id(),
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
            Orientation orientation) {
        for (Door door : doors.doors()) {
            Direction facing = orientation.toWorldDirection(directionOf(door.axis()));
            addDoorHalves(out, door.wallCell().x(), door.wallCell().z(), facing, floorY, floorY,
                    doorBlock, "door." + door.kind().name().toLowerCase(Locale.ROOT));
        }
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
            Orientation orientation) {
        Set<Long> consumed = new HashSet<>();
        // The stair is a sub-region of the ground living room and the upper
        // corridor starts on the first cell beyond the exit landing: that edge
        // is an open floor edge, so no stair door or wall block is placed here.
        BoundaryEdge edge = flight.upperDoorEdge();
        int stairWallX = edge.x() + edge.side().dx();
        int stairWallZ = edge.z() + edge.side().dz();
        consumed.add(key(stairWallX, stairWallZ));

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
        for (RoomPlan room : rooms) {
            if (UPPER_CORRIDOR_ID.equals(room.id())
                    || room.openRoomIds().contains(UPPER_CORRIDOR_ID)) {
                continue;
            }
            UpperDoorLocation location = findUpperDoor(
                    shell, owners, publicIds, room.id(), true);
            if (location == null) {
                // A corner contact still lets the player walk corridor -> door
                // cell -> room, so accept it only after no straight wall exists.
                location = findUpperDoor(shell, owners, publicIds, room.id(), false);
            }
            if (location == null) {
                throw new PlanValidationException("upper_doors",
                        "上层房间 " + room.id() + " 找不到与走廊或楼梯间相对的可开门共墙");
            }
            Direction facing = orientation.toWorldDirection(location.facing());
            addDoorHalves(out, location.x(), location.z(), facing, upper.floorY(), floorY,
                    doorBlock, "door." + room.id());
            consumed.add(key(location.x(), location.z()));
        }
        return consumed;
    }

    private record UpperDoorLocation(int x, int z, Direction facing) {
    }

    private static UpperDoorLocation findUpperDoor(
            BuildingShell shell, Map<Long, Set<String>> owners, Set<String> publicIds,
            String roomId, boolean straightOnly) {
        List<GridPos> walls = new ArrayList<>(shell.walls().keySet());
        walls.sort(Comparator.comparingInt(GridPos::x).thenComparingInt(GridPos::z));
        for (GridPos pos : walls) {
            WallInfo info = shell.walls().get(pos);
            if (info.exterior() || info.shaftAdjacent() || !info.roomIds().contains(roomId)) {
                continue;
            }
            boolean touchesPublicNode = info.roomIds().stream().anyMatch(publicIds::contains);
            if (!touchesPublicNode) {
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
                if (publicSide == null
                        && (near.stream().anyMatch(publicIds::contains)
                                || far.stream().anyMatch(publicIds::contains))) {
                    publicSide = side;
                }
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
            String owner) {
        // The wall cell at wallY stays a wall block; the door fills the two open
        // cells above it, so the frame is one lintel above and never hollow.
        out.add(intent(x, wallY + 1, z, BlockSpec.door(doorBlock.id(), facing, false), owner,
                OPENING_PRIORITY, floorY));
        out.add(intent(x, wallY + 2, z, BlockSpec.door(doorBlock.id(), facing, true), owner,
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
            BlockSpec glass,
            Orientation orientation,
            long seed,
            String floorLabel,
            int roomCount) {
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
            for (int i = 0; i < placement.width(); i++) {
                int coord = placement.from() + i;
                int x = placement.alongX() ? coord : placement.fixed();
                int z = placement.alongX() ? placement.fixed() : coord;
                Map<String, String> props = paneConnections(
                        orientation, x, z, windowCells, shell.wallCells(), doorCells);
                BlockSpec pane = BlockSpec.with("minecraft:glass_pane", props);
                for (int y = sill; y < sill + placement.height(); y++) {
                    out.add(intent(x, y, z, pane, "window", OPENING_PRIORITY, floorY));
                }
            }
        }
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

    private static BlockIntent intent(
            int x, int planY, int z, BlockSpec state, String owner, int priority, int floorY) {
        return new BlockIntent(
                new LocalPos(x, planY - floorY, z + FORWARD_OFFSET), state, owner, priority);
    }
}