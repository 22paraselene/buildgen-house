package com.buildgen.plan;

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
    static final String UPPER_CORRIDOR_ID = "upper_corridor";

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
        addPitchedRoof(out, shell.structuralCells(), posts, roofY, floorY, palette,
                orientation, "roof");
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
        CellSet stairPosts = ground.floor().roomById("stair_room")
                .map(RoomPlan::cornerPostCells)
                .orElse(CellSet.of());
        upperPosts = upperPosts.union(stairPosts
                .difference(upperShell.floorCells())
                .difference(stairOpen));

        CellSet lowerExposed = groundShell.structuralCells().difference(upperShell.structuralCells());
        // The deck follows the exposed ground projection and every eave cell,
        // including the cells over ground posts: a post that stops one row short
        // of the deck reads as a floating column top, and the deck cell above it
        // is exactly the cap that makes the column end under a cover. Only the
        // upper shell is cut out, so the deck never overwrites upper floor.
        CellSet lowerRoof = ShellBuilder.dilate(lowerExposed)
                .difference(upperShell.structuralCells());

        // D1 supported overhang: the upper shell may sit one cell outside the
        // ground ring. Each such cell gets an outdoor column and a beam under the
        // upper slab, so the overhang rests on a continuous load path to the
        // foundation instead of floating. Columns stand outside every room's
        // clear cells; corner posts are planned from room corners and never
        // double as support.
        CellSet overhang = supportedOverhang(groundShell, upperShell);
        if (!overhang.intersection(groundShell.floorCells()).isEmpty()) {
            throw new PlanValidationException("block_plan",
                    "overhang support enters a ground room clear cell at "
                            + describeFirst(overhang.intersection(groundShell.floorCells())));
        }
        addFoundation(out, groundShell.structuralCells().union(groundPosts).union(overhang),
                ground.entryLanding(), floorY, palette);
        addLayer(out, groundShell.floorCells(), floorY, palette.floor(), "floor.ground",
                FLOOR_PRIORITY, floorY);
        addLayer(out, ground.entryLanding(), floorY, palette.floor(), "porch",
                FLOOR_PRIORITY, floorY);
        addWalls(out, groundShell.wallCells(), floorY, upperY, palette.wall(), floorY,
                passageColumns);
        addPostColumns(out, groundPosts, floorY, upperY, palette.cornerPost(), "corner.post", floorY);
        addLayer(out, supportBeams(groundShell, upperShell), upperY - 1, palette.cornerPost(),
                "support.beam", SUPPORT_BEAM_PRIORITY, floorY);
        addSupportColumns(out, supportColumns(groundShell, upperShell), floorY, upperY - 1,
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

        // Lower exposed projection: every ground structural cell without an upper
        // storey above it gets a flat deck at the upper floor level, plus a one-cell
        // eave. The upper shell is cut out so the deck does not overwrite its floor.
        addLayer(out, lowerRoof, upperY, palette.roof(), "roof.lower",
                ROOF_PRIORITY, floorY);

        addWalls(out, upperShell.wallCells(), upperY, roofY, palette.wall(), floorY, Set.of());
        addUpperPostColumns(out, upperPosts, upperY, roofY, palette.cornerPost(), floorY);
        addStairs(out, flight, palette, floorY, orientation);
        addGroundDoors(out, groundDoors, floorY, palette.door(), orientation);

        addWindows(out, groundShell, groundDoorColumns, passageColumns,
                stairCells(ground), keys(groundPosts), floorY, storey, floorY,
                palette.glass(), orientation, ground.rootSeed(), "ground",
                ground.floor().rooms().size());
        addWindows(out, upperShell, upperDoorWalls, Set.of(), upper.stairCoreCells(),
                keys(upperPosts), upperY, storey, floorY, palette.glass(), orientation,
                ground.rootSeed(), "upper", upper.rooms().rooms().size());
        addPitchedRoof(out, upperShell.structuralCells(), upperPosts, roofY, floorY,
                palette, orientation, "roof.upper");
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
     * Upper corner posts start on the upper floor level and run to the roof. The
     * lower deck never covers a post column, so the log column is continuous from
     * the ground storey to the roof instead of restarting one block higher.
     */
    private static void addUpperPostColumns(
            List<BlockIntent> out, CellSet posts, int upperY, int roofY,
            BlockSpec material, int floorY) {
        for (CellSet.Cell cell : posts) {
            for (int y = upperY; y < roofY; y++) {
                out.add(intent(cell.x(), y, cell.z(), material, "corner.post.upper",
                        CORNER_POST_PRIORITY, floorY));
            }
        }
    }

    /** Upper cells that sit one cell beyond the ground structure. */
    static CellSet supportedOverhang(BuildingShell groundShell, BuildingShell upperShell) {
        return upperShell.structuralCells()
                .difference(groundShell.structuralCells())
                .intersection(ShellBuilder.dilate(groundShell.structuralCells()));
    }

    /** The beam under the overhang occupies the same ground cells as its column. */
    static CellSet supportBeams(BuildingShell groundShell, BuildingShell upperShell) {
        return supportedOverhang(groundShell, upperShell);
    }

    static CellSet supportColumns(BuildingShell groundShell, BuildingShell upperShell) {
        return supportedOverhang(groundShell, upperShell);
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
     * Shell roof over one top storey.
     *
     * <p>The projection is split into rectangles first ({@link RoofSections}) so a
     * cross or L-shaped plan does not get bridged by its bounding box. Each section
     * slopes from its two eave sides toward its own ridge: eave rows extend one cell
     * past the section on the two slope sides only, the gable ends stay flush with
     * the wall plane, and the volume under the surface is air so the roof interior
     * is one connected attic. Gable ends that face another section are left open
     * instead of walled, so the attic stays connected across the junction.</p>
     *
     * <p>Every surface block carries an explicit state: slope stairs face the ridge
     * with {@code half=bottom}, ridge rows alternate between a same-facing stair on
     * even rows and a bottom slab on odd rows (both materials from the style), and
     * the eave rows are bottom stairs as well. Nothing is filled block by block from
     * {@code roofY} to the surface.</p>
     */
    private static void addPitchedRoof(
            List<BlockIntent> out, CellSet structural, CellSet posts, int roofY, int floorY,
            MaterialPalette palette, Orientation orientation, String owner) {
        CellSet footprint = structural.union(posts);
        // The attic needs a floor to stand on: the top row under the roof shell is
        // laid flat across the projection. The sloped surface starts one row above
        // it, so a room's clear height stays exactly four rows below this ceiling.
        for (CellSet.Cell cell : footprint) {
            out.add(intent(cell.x(), roofY, cell.z(), palette.roof(), "attic.floor",
                    FLOOR_PRIORITY, floorY));
        }
        List<RoofSections.Section> sections = RoofSections.partition(footprint);
        Set<Long> claimed = new HashSet<>();
        for (RoofSections.Section section : sections) {
            addSectionRoof(out, section, footprint, roofY, floorY, palette, orientation,
                    owner, claimed);
        }
    }

    private static void addSectionRoof(
            List<BlockIntent> out, RoofSections.Section section, CellSet footprint,
            int roofY, int floorY, MaterialPalette palette, Orientation orientation,
            String owner, Set<Long> claimed) {
        RectInt rect = section.rect();
        boolean ridgeAlongX = section.ridge() == RoofSections.Axis.X;
        int slopeLow = ridgeAlongX ? rect.z0() : rect.x0();
        int slopeExtent = ridgeAlongX ? rect.height() : rect.width();
        int ridge = (slopeExtent - 1) / 2;
        double centre = slopeLow + (slopeExtent - 1) / 2.0;
        for (int x = rect.x0(); x < rect.x1(); x++) {
            for (int z = rect.z0(); z < rect.z1(); z++) {
                int along = ridgeAlongX ? z : x;
                int rise = Math.min(along - slopeLow, slopeLow + slopeExtent - 1 - along);
                int y = roofY + 1 + rise;
                BlockSpec surface;
                if (rise == ridge) {
                    int row = ridgeAlongX ? x - rect.x0() : z - rect.z0();
                    surface = row % 2 == 0
                            ? BlockSpec.stair(palette.roofStairs().id(),
                                    orientation.toWorldDirection(ridgeAlongX
                                            ? Direction.SOUTH : Direction.EAST), false)
                            : BlockSpec.slab(palette.roofSlab().id(), false);
                } else {
                    Direction facing = ridgeAlongX
                            ? (along < centre ? Direction.SOUTH : Direction.NORTH)
                            : (along < centre ? Direction.EAST : Direction.WEST);
                    surface = BlockSpec.stair(palette.roofStairs().id(),
                            orientation.toWorldDirection(facing), false);
                }
                placeRoof(out, claimed, x, y, z, surface, owner, floorY);
            }
        }
        addEaveRows(out, rect, ridgeAlongX, footprint, roofY, floorY, palette, orientation,
                owner, claimed);
        addGableEnds(out, rect, ridgeAlongX, footprint, roofY, floorY, palette, owner,
                claimed);
    }

    /**
     * One eave row on each slope side. The gable ends never extend, and a row that
     * would land on a neighbouring section is skipped because that section owns the
     * cell.
     */
    private static void addEaveRows(
            List<BlockIntent> out, RectInt rect, boolean ridgeAlongX, CellSet footprint,
            int roofY, int floorY, MaterialPalette palette, Orientation orientation,
            String owner, Set<Long> claimed) {
        if (ridgeAlongX) {
            for (int x = rect.x0(); x < rect.x1(); x++) {
                for (int z : new int[] {rect.z0() - 1, rect.z1()}) {
                    if (footprint.contains(x, z)) {
                        continue;
                    }
                    Direction facing = z < rect.z0() ? Direction.SOUTH : Direction.NORTH;
                    placeRoof(out, claimed, x, roofY + 1, z,
                            BlockSpec.stair(palette.roofStairs().id(),
                                    orientation.toWorldDirection(facing), false),
                            owner, floorY);
                }
            }
            return;
        }
        for (int z = rect.z0(); z < rect.z1(); z++) {
            for (int x : new int[] {rect.x0() - 1, rect.x1()}) {
                if (footprint.contains(x, z)) {
                    continue;
                }
                Direction facing = x < rect.x0() ? Direction.EAST : Direction.WEST;
                placeRoof(out, claimed, x, roofY + 1, z,
                        BlockSpec.stair(palette.roofStairs().id(),
                                orientation.toWorldDirection(facing), false),
                        owner, floorY);
            }
        }
    }

    /**
     * The triangular gable face under the surface, at the section's own end plane.
     * It is skipped when the cell beyond the end belongs to the footprint, because
     * the roof continues into the next section and the attic must stay open.
     */
    private static void addGableEnds(
            List<BlockIntent> out, RectInt rect, boolean ridgeAlongX, CellSet footprint,
            int roofY, int floorY, MaterialPalette palette, String owner, Set<Long> claimed) {
        int slopeLow = ridgeAlongX ? rect.z0() : rect.x0();
        int slopeExtent = ridgeAlongX ? rect.height() : rect.width();
        for (int end = 0; end < 2; end++) {
            boolean lowEnd = end == 0;
            int fixed = ridgeAlongX
                    ? (lowEnd ? rect.x0() : rect.x1() - 1)
                    : (lowEnd ? rect.z0() : rect.z1() - 1);
            int outside = lowEnd ? fixed - 1 : fixed + 1;
            for (int step = 0; step < slopeExtent; step++) {
                int along = slopeLow + step;
                int rise = Math.min(step, slopeExtent - 1 - step);
                int x = ridgeAlongX ? fixed : along;
                int z = ridgeAlongX ? along : fixed;
                if (footprint.contains(ridgeAlongX ? outside : x, ridgeAlongX ? z : outside)) {
                    continue;
                }
                for (int y = roofY + 1; y < roofY + 1 + rise; y++) {
                    placeRoof(out, claimed, x, y, z, palette.roof(), owner, floorY);
                }
            }
        }
    }

    private static void placeRoof(
            List<BlockIntent> out, Set<Long> claimed, int x, int y, int z, BlockSpec state,
            String owner, int floorY) {
        long key = ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
        if (claimed.add(key)) {
            out.add(intent(x, y, z, state, owner, ROOF_PRIORITY, floorY));
        }
    }

    /** Eight-neighbour dilation; a roof eave must cover diagonal corners too. */
    static CellSet dilate8(CellSet cells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    builder.add(new com.buildgen.geom.RectInt(
                            cell.x() + dx, cell.x() + dx + 1,
                            cell.z() + dz, cell.z() + dz + 1));
                }
            }
        }
        return builder.build();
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
        List<RoomPlan> rooms = new ArrayList<>(upper.rooms().rooms());
        rooms.sort(Comparator.comparing(RoomPlan::id));
        for (RoomPlan room : rooms) {
            if (UPPER_CORRIDOR_ID.equals(room.id())) {
                continue;
            }
            UpperDoorLocation location = findUpperDoor(shell, owners, room.id(), true);
            if (location == null) {
                // A corner contact still lets the player walk corridor -> door
                // cell -> room, so accept it only after no straight wall exists.
                location = findUpperDoor(shell, owners, room.id(), false);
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
            BuildingShell shell, Map<Long, Set<String>> owners, String roomId,
            boolean straightOnly) {
        List<GridPos> walls = new ArrayList<>(shell.walls().keySet());
        walls.sort(Comparator.comparingInt(GridPos::x).thenComparingInt(GridPos::z));
        for (GridPos pos : walls) {
            WallInfo info = shell.walls().get(pos);
            if (info.exterior() || info.shaftAdjacent() || !info.roomIds().contains(roomId)) {
                continue;
            }
            boolean touchesPublicNode = info.roomIds().contains(UPPER_CORRIDOR_ID);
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
                if (publicSide == null && (touchesPublicNode(near) || touchesPublicNode(far))) {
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
            if (floorRng.nextInt(100) >= 40) {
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