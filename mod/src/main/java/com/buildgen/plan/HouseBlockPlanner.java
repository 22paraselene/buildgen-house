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
        int roofY = floorY + storey;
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
        addRoofPlan(out, topRoofPlanRectangular(solid, ground.floor().rooms(), roofY, CellSet.of(),
                ground.rootSeed()), palette, orientation, "roof", floorY);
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
        int roofY = upperY + storey;

        List<BlockIntent> out = new ArrayList<>();

        Set<Long> groundDoorColumns = doorColumnKeys(groundDoors.doorWallCells(),
                groundDoors.doorHeadCells());
        Set<Long> passageColumns = passageColumns(groundDoors);
        Set<Long> upperDoorWalls = addUpperDoors(out, upper, upperShell, flight, floorY,
                palette.door(), orientation);
        Outdoor outdoor = outdoorArea(ground, groundShell, upperShell, upper);

        // Posts are not derived from either outline: each committed room wrote the
        // four corners of its own rectangle, and the 2F posts come from the 2F rooms
        // alone. Whether a 2F post has a ground column under it is a support
        // question handled separately, so nothing here moves a post to gain support.
        CellSet groundDoorCells = groundDoors.doorWallCells().union(groundDoors.doorHeadCells());
        CellSet groundPosts = usableCornerPosts(ground.floor(), groundDoorCells);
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
        CellSet groundSolid = CsgBuilding.of(ground.floor()).solidXZ();
        CellSet upperSolid = CsgBuilding.ofUpper(upper).solidXZ();
        // D1 supported overhang: the upper shell may sit one cell outside the
        // ground ring. Each such cell gets an outdoor column and a beam under the
        // upper slab, so the overhang rests on a continuous load path to the
        // foundation instead of floating. Columns stand outside every room's
        // clear cells; corner posts are planned from room corners and never
        // double as support.
        CellSet overhang = supportedOverhang(groundShell, upperShell);
        CellSet supportColumns = supportColumns(upper, groundShell);
        // A support column is a load path, so it also carries the upper post
        // above the beam. Without this union a column that is not a planned 2F
        // room corner ends at the beam and the 2F post above it is missing.
        // A column that lands on the terrace stops at the beam: the deck slab
        // caps it, and a post there would stand in the middle of the walkway.
        CellSet supportPosts = outdoor == null
                ? supportColumns
                : supportColumns.difference(outdoor.deck());
        upperPosts = upperPosts.union(supportPosts);
        if (!overhang.intersection(groundShell.floorCells()).isEmpty()) {
            throw new PlanValidationException("block_plan",
                    "overhang support enters a ground room clear cell at "
                            + describeFirst(overhang.intersection(groundShell.floorCells())));
        }
        addFoundation(out, groundShell.structuralCells().union(groundPosts)
                .union(supportColumns).union(overhang),
                ground.entryLanding(), floorY, palette);
        addLayer(out, groundShell.floorCells(), floorY, palette.floor(), "floor.ground",
                FLOOR_PRIORITY, floorY);
        addLayer(out, ground.entryLanding(), floorY, palette.floor(), "porch",
                FLOOR_PRIORITY, floorY);
        addWalls(out, groundShell.wallCells(), floorY, upperY, palette.wall(), floorY,
                passageColumns);
        addPostColumns(out, groundPosts, floorY, upperY, palette.cornerPost(), "corner.post", floorY);
        CellSet beams = supportBeams(groundShell, upperShell).union(supportColumns);
        addLayer(out, beams, upperY - 1, palette.cornerPost(),
                "support.beam", SUPPORT_BEAM_PRIORITY, floorY);
        // Every beam column needs its own post. Writing posts only for the deep
        // projection corners left the remaining beams standing in mid air with
        // an open hole underneath, which is the visible column gap.
        addSupportColumns(out, beams, floorY, upperY - 1,
                floorY, palette);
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

        // Lower roof: the ground CSG solid's bounding rectangle plus one eave
        // cell on each side. The 2F body is cut out only inside that rectangle;
        // the outer eave row is still written, so the upper floor cannot turn
        // the outline into a cross. The terrace deck is a rectangular hole and
        // keeps a wall-top eave under its rim.
        CellSet lowerBlocked = upperSolid.union(upperPosts);
        CellSet lowerDeck = outdoor == null ? CellSet.of() : outdoor.deck();
        RoofPlan lowerPlan = RoofGenerator.lowerRectPlan(groundSolid,
                lowerBlocked, lowerDeck, ground.floor().rooms(), upperY - 1,
                Math.max(1, roofY - 2 - (upperY - 1)));
        addRoofPlan(out, lowerPlan, palette, orientation, "roof.lower", floorY);
        if (outdoor != null) {
            addLayer(out, outdoor.deck(), upperY,
                    BlockSpec.slab(palette.slab().id(), true), "roof.terrace",
                    ROOF_PRIORITY, floorY);
            addZigzagRailing(out, outdoor, upperY + 1, floorY, palette, upperShell,
                    upperPosts);
            for (Map.Entry<Long, Direction> door : outdoor.doors().entrySet()) {
                long doorKey = door.getKey();
                addDoorHalves(out, (int) (doorKey >> 32), (int) doorKey,
                        door.getValue(), upperY, floorY, palette.door(), "door.terrace");
            }
            upperDoorWalls.addAll(outdoor.doors().keySet());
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
        // A window is only legal where its rows still face open air once the 1F apron
        // is in place: the apron climbs to the 2F wall and hides the lower wall
        // rows, so those columns are dropped instead of leaving panes buried
        // under the roof.
        addWindows(out, upperShell, upperDoorWalls,
                roofCoveredWallColumns(upperShell, lowerPlan, upperY + 2),
                upper.stairCoreCells(), keys(upperPosts), upperY, storey, floorY,
                palette.glass(), orientation, ground.rootSeed(), "upper",
                upper.rooms().rooms().size());
        addRoofPlan(out, topRoofPlanRectangular(upperSolid, upper.rooms().rooms(), roofY,
                upper.stairShaftOpeningCells().union(upper.centerColumn()),
                ground.rootSeed()), palette, orientation, "roof.upper", floorY);
        return List.copyOf(out);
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

    /** The beam under the overhang occupies the same ground cells as its column. */
    static CellSet supportBeams(BuildingShell groundShell, BuildingShell upperShell) {
        return supportedOverhang(groundShell, upperShell);
    }

    /**
     * Only a room that projects at least three cells beyond the ground structure
     * gets support columns. They stand on the room's own corner-post cells, i.e.
     * in the wall band, never in any floor's clear space.
     */
    static CellSet supportColumns(UpperFloorPlan upper, BuildingShell groundShell) {
        CellSet groundStructural = groundShell.structuralCells();
        CellSet columns = CellSet.builder().build();
        for (RoomPlan room : upper.rooms().rooms()) {
            CellSet outside = room.cells().difference(groundStructural);
            if (outside.isEmpty() || depth(outside, groundStructural) < 3) {
                continue;
            }
            CellSet usable = room.cornerPostCells()
                    .difference(upper.floorCells())
                    .difference(upper.rooms().floorCells())
                    .difference(groundShell.floorCells());
            columns = columns.union(usable);
        }
        return columns;
    }

    private record Outdoor(CellSet deck, CellSet railing, Map<Long, Direction> doors) {
    }

    /**
     * A terrace takes the largest exposed ground projection that still touches
     * the upper storey. Only when no such patch exists does the plan fall back
     * to a three-wide balcony cut from the allowed 125% ring.
     */
    private static Outdoor outdoorArea(
            GroundFloorPlan ground, BuildingShell groundShell, BuildingShell upperShell,
            UpperFloorPlan upper) {
        CellSet exposed = groundShell.structuralCells().difference(upperShell.structuralCells());
        // The deck is a rectangle, not the ragged exposed patch: a stair-step
        // deck edge leaves gaps against the roof and cannot carry a closed
        // railing. Try the largest merged exposed rectangles in order, keeping
        // the first one that still reaches a terrace door.
        List<RectInt> rectangles = new ArrayList<>(RoofGenerator.mergedRectangles(exposed));
        rectangles.sort(Comparator
                .comparingInt((RectInt rect) -> -rect.area())
                .thenComparingInt(RectInt::x0)
                .thenComparingInt(RectInt::z0));
        for (RectInt rect : rectangles) {
            CellSet patch = CellSet.of(rect);
            if (patch.size() < 4
                    || ShellBuilder.dilate(patch).intersection(upperShell.structuralCells())
                            .isEmpty()) {
                continue;
            }
            Outdoor terrace = terrace(patch, upperShell);
            if (terrace != null) {
                return terrace;
            }
        }
        CellSet allowed = groundShell.structuralCells()
                .union(UpperSupport.overhangCells(ground, groundShell));
        return balcony(allowed, upperShell);
    }

    /**
     * A terrace guard runs along the deck edge, one fence per edge cell, on top
     * of the deck block itself. Dropping cells that hold a wall or a post can
     * leave two runs that only touch diagonally; the guard is then bridged by a
     * straight walkable path on the deck instead of filling a corner elbow.
     * Cells in front of a terrace door stay open so the door keeps a walkable
     * way out.
     */
    private static void addZigzagRailing(
            List<BlockIntent> out, Outdoor outdoor, int planY,
            int floorY, MaterialPalette palette, BuildingShell upperShell,
            CellSet posts) {
        CellSet deck = outdoor.deck();
        CellSet blocked = upperShell.structuralCells()
                .union(upperShell.wallCells())
                .union(posts);
        Set<Long> occupied = new HashSet<>();
        for (BlockIntent intent : out) {
            if (intent.pos().y() == planY - floorY) {
                occupied.add(key(intent.pos().right(),
                        intent.pos().forward() - FORWARD_OFFSET));
            }
        }
        CellSet rails = connectedRailing(
                outdoor.railing(), deck, blocked, outdoor.doors(), occupied);
        for (CellSet.Cell cell : rails) {
            out.add(intent(cell.x(), planY, cell.z(), palette.fence(),
                    "roof.terrace.railing", ROOF_PRIORITY, floorY));
        }
    }

    /**
     * Keeps every usable edge cell and closes the gaps between them with a
     * shortest 4-connected path on the deck. A vanilla fence connects only
     * orthogonally, so a diagonal copy of the deck outline reads as holes.
     */
    private static CellSet connectedRailing(
            CellSet boundary, CellSet deck, CellSet blocked,
            Map<Long, Direction> doors, Set<Long> occupied) {
        Set<Long> allowed = new HashSet<>();
        for (CellSet.Cell cell : deck) {
            long column = key(cell.x(), cell.z());
            if (!blocked.contains(cell.x(), cell.z())
                    && !nearDoor(doors, cell.x(), cell.z())
                    && !occupied.contains(column)) {
                allowed.add(column);
            }
        }
        Set<Long> rails = new HashSet<>();
        for (CellSet.Cell cell : boundary) {
            long column = key(cell.x(), cell.z());
            if (allowed.contains(column)) {
                rails.add(column);
            }
        }
        while (true) {
            List<Set<Long>> runs = runs(rails);
            if (runs.size() <= 1) {
                break;
            }
            List<Long> bridge = null;
            List<Set<Long>> order = new ArrayList<>(runs);
            order.sort(Comparator.comparingInt((Set<Long> run) -> -run.size())
                    .thenComparingLong(run -> run.stream().mapToLong(Long::longValue).min()
                            .orElse(Long.MAX_VALUE)));
            Set<Long> main = order.get(0);
            for (int i = 1; i < order.size() && bridge == null; i++) {
                bridge = bridge(main, order.get(i), allowed);
            }
            if (bridge == null) {
                break;
            }
            rails.addAll(bridge);
        }
        straighten(rails, allowed);
        CellSet.Builder builder = CellSet.builder();
        for (long column : rails) {
            builder.add(new RectInt(xOf(column), xOf(column) + 1,
                    zOf(column), zOf(column) + 1));
        }
        return builder.build();
    }

    /**
     * Removes diagonal-only contacts: two fence cells that share nothing but a
     * corner read as a broken guard because fences connect orthogonally only.
     * A free deck elbow closes the corner; where the deck has a one-cell notch
     * there is no elbow, so the shorter side of the step is dropped instead of
     * leaving a diagonal pair.
     */
    private static void straighten(Set<Long> rails, Set<Long> allowed) {
        int[][] diagonals = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (int pass = 0; pass < 8; pass++) {
            boolean changed = false;
            for (long column : new ArrayList<>(rails)) {
                for (int[] diagonal : diagonals) {
                    long other = key(xOf(column) + diagonal[0], zOf(column) + diagonal[1]);
                    if (!rails.contains(other)) {
                        continue;
                    }
                    long east = key(xOf(column) + diagonal[0], zOf(column));
                    long north = key(xOf(column), zOf(column) + diagonal[1]);
                    if (rails.contains(east) || rails.contains(north)) {
                        continue;
                    }
                    if (allowed.contains(east)) {
                        rails.add(east);
                        changed = true;
                    } else if (allowed.contains(north)) {
                        rails.add(north);
                        changed = true;
                    } else {
                        long victim = orthogonalNeighbours(rails, column)
                                        <= orthogonalNeighbours(rails, other)
                                ? column : other;
                        Set<Long> trial = new HashSet<>(rails);
                        trial.remove(victim);
                        if (runs(trial).size() == 1) {
                            rails.remove(victim);
                            changed = true;
                        }
                    }
                }
            }
            if (!changed) {
                return;
            }
        }
    }

    private static int orthogonalNeighbours(Set<Long> rails, long column) {
        int count = 0;
        for (Side side : Side.values()) {
            if (rails.contains(key(xOf(column) + side.dx(), zOf(column) + side.dz()))) {
                count++;
            }
        }
        return count;
    }

    private static List<Set<Long>> runs(Set<Long> cells) {
        Set<Long> remaining = new HashSet<>(cells);
        List<Set<Long>> runs = new ArrayList<>();
        while (!remaining.isEmpty()) {
            long start = remaining.iterator().next();
            Set<Long> run = new HashSet<>();
            List<Long> queue = new ArrayList<>();
            queue.add(start);
            remaining.remove(start);
            while (!queue.isEmpty()) {
                long column = queue.remove(queue.size() - 1);
                run.add(column);
                for (Side side : Side.values()) {
                    long next = key(xOf(column) + side.dx(), zOf(column) + side.dz());
                    if (remaining.remove(next)) {
                        queue.add(next);
                    }
                }
            }
            runs.add(run);
        }
        return runs;
    }

    /**
     * Shortest allowed deck path from {@code from} to {@code to}. The path
     * cells are the bridge, so every added fence still stands on the deck.
     */
    private static List<Long> bridge(Set<Long> from, Set<Long> to, Set<Long> allowed) {
        Map<Long, Long> parent = new HashMap<>();
        List<Long> queue = new ArrayList<>();
        for (long column : from) {
            parent.put(column, column);
            queue.add(column);
        }
        for (int index = 0; index < queue.size(); index++) {
            long column = queue.get(index);
            if (to.contains(column)) {
                List<Long> path = new ArrayList<>();
                long step = column;
                while (true) {
                    path.add(step);
                    long previous = parent.get(step);
                    if (previous == step) {
                        break;
                    }
                    step = previous;
                }
                return path;
            }
            for (Side side : Side.values()) {
                long next = key(xOf(column) + side.dx(), zOf(column) + side.dz());
                if (allowed.contains(next) && !parent.containsKey(next)) {
                    parent.put(next, column);
                    queue.add(next);
                }
            }
        }
        return null;
    }

    /** One cell of clearance around a terrace door keeps the exit walkable. */
    private static boolean nearDoor(Map<Long, Direction> doors, int x, int z) {
        for (long door : doors.keySet()) {
            if (Math.abs((int) (door >> 32) - x) <= 1
                    && Math.abs((int) door - z) <= 1) {
                return true;
            }
        }
        return false;
    }

    /**
     * Deck cells on the edge of the walkable surface: a side neighbour that is
     * neither deck nor upper structure means the guard belongs there. Stepped
     * deck outlines are not patched here; {@link #connectedRailing} bridges the
     * runs after walls and posts have been removed.
     */
    private static CellSet deckBoundary(CellSet deck, BuildingShell upperShell) {
        CellSet.Builder edge = CellSet.builder();
        for (CellSet.Cell cell : deck) {
            for (Side side : Side.values()) {
                int nx = cell.x() + side.dx();
                int nz = cell.z() + side.dz();
                if (!deck.contains(nx, nz)
                        && !upperShell.structuralCells().contains(nx, nz)) {
                    edge.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
                    break;
                }
            }
        }
        return edge.build();
    }

    private static Outdoor terrace(CellSet deck, BuildingShell upperShell) {
        CellSet doorWalls = upperShell.wallCells().intersection(ShellBuilder.dilate(deck));
        if (doorWalls.isEmpty()) {
            return null;
        }
        /*
         * A terrace door needs a straight run of wall and at least two deck
         * cells in front of it. It also has to sit in the middle of the long
         * deck edge, not on a corner: a corner door has deck on only one
         * lateral side, so the guard closes the other side and the exit reads
         * as a gap in a wall instead of a door onto the terrace.
         */
        CellSet.Cell door = null;
        Direction facing = null;
        int best = Integer.MIN_VALUE;
        for (CellSet.Cell wall : doorWalls) {
            for (Side side : Side.values()) {
                int depth = 0;
                while (deck.contains(wall.x() + side.dx() * (depth + 1),
                        wall.z() + side.dz() * (depth + 1))) {
                    depth++;
                }
                if (depth < MIN_TERRACE_DEPTH) {
                    continue;
                }
                Side lateral = side == Side.NORTH || side == Side.SOUTH ? Side.EAST : Side.NORTH;
                boolean wallRun = upperShell.wallCells()
                                .contains(wall.x() + lateral.dx(), wall.z() + lateral.dz())
                        && upperShell.wallCells()
                                .contains(wall.x() - lateral.dx(), wall.z() - lateral.dz());
                boolean deckRun = deck.contains(wall.x() + lateral.dx() + side.dx(),
                        wall.z() + lateral.dz() + side.dz())
                        && deck.contains(wall.x() - lateral.dx() + side.dx(),
                                wall.z() - lateral.dz() + side.dz());
                int before = runLength(deck, wall.x() + side.dx(),
                        wall.z() + side.dz(), lateral.dx(), lateral.dz(), -1);
                int after = runLength(deck, wall.x() + side.dx(),
                        wall.z() + side.dz(), lateral.dx(), lateral.dz(), 1);
                if (before < 1 || after < 1) {
                    continue;
                }
                int edgeRun = before + after + 1;
                int score = depth * 40 + edgeRun * 80
                        + (wallRun ? 100 : 0) + (deckRun ? 60 : 0);
                boolean better = score > best
                        || (score == best && door != null
                                && (wall.x() < door.x()
                                        || (wall.x() == door.x() && wall.z() < door.z())));
                if (better) {
                    door = wall;
                    facing = directionOf(side);
                    best = score;
                }
            }
        }
        if (door == null || facing == null) {
            return null;
        }
        CellSet railing = deckBoundary(deck, upperShell);
        return new Outdoor(deck, railing, Map.of(key(door.x(), door.z()), facing));
    }

    /** Contiguous deck cells from {@code (x, z)} in one lateral direction. */
    private static int runLength(
            CellSet deck, int x, int z, int dx, int dz, int direction) {
        int length = 0;
        while (deck.contains(x + dx * direction * (length + 1),
                z + dz * direction * (length + 1))) {
            length++;
        }
        return length;
    }

    private static Outdoor balcony(CellSet allowed, BuildingShell upperShell) {
        List<GridPos> walls = new ArrayList<>(upperShell.walls().keySet());
        walls.sort(Comparator.comparingInt(GridPos::x).thenComparingInt(GridPos::z));
        for (GridPos wall : walls) {
            if (!upperShell.walls().get(wall).exterior()) {
                continue;
            }
            for (Side side : Side.values()) {
                int outX = wall.x() + side.dx();
                int outZ = wall.z() + side.dz();
                if (upperShell.structuralCells().contains(outX, outZ)
                        || !allowed.contains(outX, outZ)) {
                    continue;
                }
                int px = side.dz();
                int pz = side.dx();
                for (int offset : new int[] {-1, 0}) {
                    int ax = outX + px * offset;
                    int az = outZ + pz * offset;
                    int bx = ax + px * 3;
                    int bz = az + pz * 3;
                    CellSet deck = CellSet.of(new RectInt(
                            Math.min(ax, bx), Math.max(ax, bx),
                            Math.min(az, bz), Math.max(az, bz)));
                    if (deck.difference(allowed).isEmpty()
                            && deck.intersection(upperShell.structuralCells()).isEmpty()) {
                        CellSet railing = deckBoundary(deck, upperShell);
                        return new Outdoor(deck, railing,
                                Map.of(key(wall.x(), wall.z()), directionOf(side)));
                    }
                }
            }
        }
        return null;
    }

    private static List<CellSet> components(CellSet cells) {
        Set<Long> seen = new HashSet<>();
        List<CellSet> result = new ArrayList<>();
        for (CellSet.Cell start : cells) {
            if (!seen.add(key(start.x(), start.z()))) {
                continue;
            }
            CellSet component = CellSet.builder().build();
            List<CellSet.Cell> queue = new ArrayList<>();
            queue.add(start);
            for (int index = 0; index < queue.size(); index++) {
                CellSet.Cell cell = queue.get(index);
                component = component.union(CellSet.of(
                        new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1)));
                for (Side side : Side.values()) {
                    int x = cell.x() + side.dx();
                    int z = cell.z() + side.dz();
                    if (cells.contains(x, z) && seen.add(key(x, z))) {
                        queue.add(new CellSet.Cell(x, z));
                    }
                }
            }
            result.add(component);
        }
        return result;
    }

    private static int depth(CellSet cells, CellSet structural) {
        CellSet reachable = structural;
        for (int depth = 1; depth <= 6; depth++) {
            reachable = reachable.union(ShellBuilder.dilate(reachable));
            if (cells.difference(reachable).isEmpty()) {
                return depth;
            }
        }
        return 7;
    }

    /**
     * A support column runs from the foundation to the beam below the upper
     * slab. It is a street-side/outdoor member, never a room column, and it
     * never reaches into the upper storey.
     */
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

    /**
     * Places the top gable roof over one storey.
     *
     * <p>The footprint is the structural ring plus the planned corner posts, so
     * free-standing posts are covered by the eave. The roof surface itself never
     * fills the attic: only the outer eave, the boundary gables and the covered
     * top cells receive blocks.</p>
     */
    /** Package-visible plan so tests can check the exact production geometry. */
    static RoofPlan topRoofPlan(CellSet structural, CellSet posts, int roofY, CellSet atticHoles) {
        return topRoofPlan(structural, posts, roofY, atticHoles, 0L);
    }

    static RoofPlan topRoofPlan(
            CellSet structural, CellSet posts, int roofY, CellSet atticHoles,
            long rootSeed) {
        return RoofGenerator.generate(structural.union(posts), roofY - 1,
                structural, atticHoles, rootSeed);
    }

    /** Production top roof: one piece per room/CSG segment of this storey. */
    static RoofPlan topRoofPlanRectangular(
            CellSet structural, List<RoomPlan> rooms, int roofY, CellSet atticHoles,
            long rootSeed) {
        return RoofGenerator.generateRectangular(
                structural, rooms, structural, atticHoles, roofY - 1, rootSeed);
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
        addRoofPlan(out, topRoofPlan(structural, posts, roofY, atticHoles, rootSeed),
                palette, orientation, owner, floorY);
    }

    /**
     * Writes one roof plan. Both roof paths share this writer so a plan's attic
     * slab, surface and gable fills can never be placed by two competing
     * implementations.
     */
    static void addRoofPlan(
            List<BlockIntent> out, RoofPlan plan, MaterialPalette palette,
            Orientation orientation, String owner, int floorY) {
        int atticY = plan.baseY();
        Map<LocalPos, BlockIntent> cells = new LinkedHashMap<>();
        // Floor first, roof surface second and gable wall last: a later put
        // replaces the same position, so a wall gable always closes the row and
        // a roof tile always covers the attic slab where they coincide.
        for (CellSet.Cell cell : plan.atticFloor()) {
            BlockIntent floor = intent(cell.x(), atticY, cell.z(),
                    BlockSpec.slab(palette.roofSlab().id(), false),
                    owner + ".attic", ROOF_PRIORITY, floorY);
            cells.put(floor.pos(), floor);
        }
        for (Map.Entry<RoofPlan.Column, List<RoofPlan.RoofCell>> entry
                : plan.extraCells().entrySet()) {
            for (RoofPlan.RoofCell cell : entry.getValue()) {
                BlockSpec state = roofState(plan, entry.getKey(), cell,
                        palette, orientation);
                BlockIntent extra = intent(entry.getKey().x(), cell.y(),
                        entry.getKey().z(), state, owner, ROOF_PRIORITY, floorY);
                cells.put(extra.pos(), extra);
            }
        }
        for (RoofPlan.Column column : plan.cells().keySet()) {
            RoofPlan.RoofCell cell = plan.cells().get(column);
            BlockSpec state = roofState(plan, column, cell, palette, orientation);
            BlockIntent roof = intent(column.x(), cell.y(), column.z(), state,
                    owner, ROOF_PRIORITY, floorY);
            cells.put(roof.pos(), roof);
        }
        for (RoofPlan.GableFill fill : plan.gableFills()) {
            for (int y = fill.fromY(); y <= fill.toY(); y++) {
                RoofPlan.GableWindow window = plan.windowAt(fill.column(), y)
                        .orElse(null);
                BlockSpec state = window != null
                        ? gableWindowState(window)
                        : palette.wall();
                BlockIntent gable = intent(fill.column().x(), y, fill.column().z(),
                        state, owner, ROOF_PRIORITY, floorY);
                cells.put(gable.pos(), gable);
            }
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
            RoofPlan plan, RoofPlan.Column column, RoofPlan.RoofCell cell,
            MaterialPalette palette, Orientation orientation) {
        if (cell.role() == RoofPlan.Role.EAVE
                && plan.flatEaveCells().contains(column.x(), column.z())) {
            return BlockSpec.stair(palette.roofStairs().id(),
                    orientation.toWorldDirection(flatEaveFacing(plan.footprint(),
                            column.x(), column.z())), false);
        }
        return switch (cell.role()) {
            case SLOPE, EAVE, VALLEY, GABLE_OVERHANG -> BlockSpec.stair(
                    palette.roofStairs().id(),
                    orientation.toWorldDirection(cell.facing()), false);
            case RIDGE, RIDGE_OVERHANG -> ridgeEdgeState(cell, palette, orientation);
            case FLAT_COVER -> BlockSpec.slab(palette.roofSlab().id(), false);
        };
    }

    private static boolean isRoofStair(RoofPlan.Role role) {
        return role == RoofPlan.Role.SLOPE || role == RoofPlan.Role.EAVE
                || role == RoofPlan.Role.VALLEY
                || role == RoofPlan.Role.GABLE_OVERHANG;
    }

    /**
     * The flat eave stair's high side must face the flat surface. The ring cell
     * sits outside the footprint, so the first footprint neighbour is inward.
     */
    private static Direction flatEaveFacing(CellSet footprint, int x, int z) {
        return RoofGenerator.flatEaveFacing(footprint, x, z);
    }

    /**
     * Odd ridge widths use a bottom slab on the ridge and on the whole gable-end
     * overhang. Even widths keep two stair columns, each facing its own slope,
     * and the end overhang keeps the same stair shape.
     */
    private static BlockSpec ridgeEdgeState(
            RoofPlan.RoofCell cell, MaterialPalette palette, Orientation orientation) {
        if (cell.owner() != null && cell.owner().ridgeWidth() == 1) {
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
     * Exterior windows are sparse: a seeded roll decides per straight wall
     * segment whether it gets one, a floor never exceeds one window per room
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
            if (floorRng.nextInt(100) >= 30) {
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
     * Wall columns whose window row would sit at or under the 1F apron.
     *
     * <p>A wall column qualifies only when one of its four neighbours is
     * outside the upper structure and that neighbour's apron block reaches the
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