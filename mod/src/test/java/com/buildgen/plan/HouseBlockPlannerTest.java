package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Guards the visible body of a generated house: every room carries the four
 * corner posts of its own rectangle from the moment it is committed, windows sit
 * on real exterior walls of a single room two rows above the slab block, pane
 * connection states are authored explicitly, and a multi-turn spiral reaches the
 * upper slab. Whether a 2F post has a ground column below it is a support
 * question and is reported, not silently fixed by moving the post.
 */
class HouseBlockPlannerTest {
    private static final Orientation NORTH = Orientation.of(Direction.NORTH);
    private static final MaterialPalette PALETTE = new PlainsStyleProfile().palette();
    private static final int FLOOR_Y = 64;

    private static List<BlockIntent> singleStorey() {
        GroundFloorPlan ground = TestPlans.straight(7L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        return HouseBlockPlanner.singleFloor(ground, shell, doors, PALETTE, NORTH);
    }

    private static TwoStorey twoStorey(StairKind kind) {
        GroundFloorPlan ground = kind == StairKind.SPIRAL
                ? TestPlans.spiral(2L)
                : TestPlans.straight(4L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = UpperFloorPlanner.plan(ground, shell, ground.stair().orElseThrow(), flight);
        BuildingShell upperShell = ShellBuilder.buildUpper(upper);
        List<BlockIntent> intents = HouseBlockPlanner.twoFloors(
                ground, shell, doors, upper, upperShell, flight, PALETTE, NORTH);
        return new TwoStorey(ground, shell, doors, flight, upper, upperShell, intents);
    }

    private static Set<Long> columns(CellSet cells) {
        Set<Long> keys = new HashSet<>();
        for (CellSet.Cell cell : cells) {
            keys.add(key(cell.x(), cell.z()));
        }
        return keys;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private static int xOf(long key) {
        return (int) (key >> 32);
    }

    private static int zOf(long key) {
        return (int) key;
    }

    private static boolean columnIn(long column, RectInt rect) {
        int x = xOf(column);
        int z = zOf(column);
        return x >= rect.x0() && x < rect.x1() && z >= rect.z0() && z < rect.z1();
    }

    /** Plan-space cells (z without {@link HouseBlockPlanner#FORWARD_OFFSET}). */
    private static Set<Long> planCells(CellSet cells) {
        Set<Long> keys = new HashSet<>();
        for (CellSet.Cell cell : cells) {
            keys.add(key(cell.x(), cell.z()));
        }
        return keys;
    }

    /**
     * The outer corner cells of every room rectangle, recomputed from the
     * room bounds so the assertion does not trust the implementation under test.
     */
    private static Set<Long> outerCornerColumns(FloorPlan floor) {
        Set<Long> keys = new HashSet<>();
        for (RoomPlan room : floor.rooms()) {
            RectInt bounds = room.bounds().orElseThrow();
            keys.add(key(bounds.x0() - 1, bounds.z0() - 1));
            keys.add(key(bounds.x1(), bounds.z0() - 1));
            keys.add(key(bounds.x0() - 1, bounds.z1()));
            keys.add(key(bounds.x1(), bounds.z1()));
        }
        return keys;
    }

    /**
     * Cells a 2F corner post may not occupy: the stair opening, the newel and
     * the landings are open to the storey below, so a post there would float.
     */
    private static Set<Long> stairVoidColumns(GroundFloorPlan ground) {
        return ground.stair()
                .map(stair -> StairFlightPlanner.plan(ground))
                .map(flight -> planCells(flight.openingCells()
                        .union(flight.centerColumn())
                        .union(flight.entryLanding())
                        .union(flight.exitLanding())))
                .map(columns -> (Set<Long>) columns)
                .orElse(Set.of());
    }

    private static CellSet stairVoidCells(GroundFloorPlan ground) {
        return ground.stair()
                .map(stair -> StairFlightPlanner.plan(ground))
                .map(flight -> flight.openingCells()
                        .union(flight.centerColumn())
                        .union(flight.entryLanding())
                        .union(flight.exitLanding()))
                .orElse(CellSet.of());
    }

    /** The stair room has no upper room above it; its own corners reach the 2F roof. */
    private static Set<Long> stairRoomUpperCorners(GroundFloorPlan ground, BuildingShell upperShell) {
        CellSet stairVoid = stairVoidCells(ground);
        Set<Long> keys = new HashSet<>();
        ground.floor().roomById("stair_room").ifPresent(stair ->
                keys.addAll(planCells(stair.cornerPostCells()
                        .difference(upperShell.floorCells())
                        .difference(stairVoid))));
        return keys;
    }

    private static Set<Long> usableCornerColumns(FloorPlan floor, Set<Long> blocked) {
        Set<Long> expected = outerCornerColumns(floor);
        expected.removeAll(planCells(floor.floorCells()));
        expected.removeAll(blocked);
        return expected;
    }

    private static Set<Long> doorColumns(DoorPlan doors) {
        Set<Long> keys = new HashSet<>(planCells(doors.doorWallCells()));
        keys.addAll(planCells(doors.doorHeadCells()));
        return keys;
    }

    private static Set<Long> planColumnsOf(List<BlockIntent> intents, String owner) {
        Set<Long> keys = new HashSet<>();
        for (BlockIntent intent : owner(intents, owner)) {
            keys.add(key(intent.pos().right(),
                    intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
        }
        return keys;
    }

    private static List<BlockIntent> owner(List<BlockIntent> intents, String owner) {
        return intents.stream().filter(intent -> intent.owner().equals(owner)).toList();
    }

    /**
     * The 1F and 2F roofs are divided by the rooms of their own storey, not by
     * one building-wide bounding rectangle. Each room keeps its own footprint
     * plus one eave row; notches and L/T corners stay open. The upper body and
     * its posts cut columns out of the interior, and the deck keeps an eave
     * under its rim.
     */
    @Test
    void groundStoreyRoofIsDividedByRoomsWithAHip() {
        for (long seed : new long[] {3L, 12L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                    "residential", "plains", seed, new GridPos(0, 64, 0),
                    Direction.NORTH, new PlainsStyleProfile()));
            GroundFloorPlan ground = assembly.ground();
            UpperFloorPlan upper = assembly.upper().orElseThrow();
            int floorY = ground.floor().floorY();
            int relUpper = assembly.flight().orElseThrow().upperY() - floorY;
            int maxY = relUpper + ground.program().storeyHeight() - 2;
            List<BlockIntent> intents = assembly.plan().localIntents();
            CellSet groundSolid = CsgBuilding.of(ground.floor()).solidXZ();
            CellSet upperSolid = CsgBuilding.ofUpper(upper).solidXZ();
            RectInt envelope = groundSolid.bounds().orElseThrow();
            envelope = new RectInt(envelope.x0() - 1, envelope.x1() + 1,
                    envelope.z0() - 1, envelope.z1() + 1);

            Set<Long> roof = planColumnsOf(intents, "roof.lower");
            Set<Long> deck = planColumnsOf(intents, "roof.terrace");
            assertFalse(roof.isEmpty(), "seed " + seed + " has no 1F roof");
            assertFalse(deck.isEmpty(), "seed " + seed + " has no rectangular deck");

            Set<Long> upperPosts = new HashSet<>();
            upperPosts.addAll(planColumnsOf(intents, "corner.post.upper"));
            upperPosts.addAll(planColumnsOf(intents, "support.post"));
            Map<Long, Integer> roofY = new HashMap<>();
            Set<Integer> heights = new HashSet<>();
            for (BlockIntent intent : owner(intents, "roof.lower")) {
                long column = key(intent.pos().right(),
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
                assertTrue(columnIn(column, envelope),
                        "seed " + seed + " 1F roof leaves the envelope at "
                                + describeColumn(column));
                assertFalse(upperSolid.contains(xOf(column), zOf(column)),
                        "seed " + seed + " 1F roof grows through the upper body at "
                                + describeColumn(column));
                assertFalse(upperPosts.contains(column),
                        "seed " + seed + " 1F roof overwrites an upper post at "
                                + describeColumn(column));
                assertTrue(intent.state().id().equals(PALETTE.roofStairs().id())
                                || intent.state().id().equals(PALETTE.roofSlab().id()),
                        "seed " + seed + " uses a full block on the 1F roof at "
                                + describeColumn(column) + ": " + intent.state().id());
                assertTrue(intent.pos().y() >= relUpper - 1 && intent.pos().y() <= maxY,
                        "seed " + seed + " 1F roof leaves its band at "
                                + describeColumn(column) + ": y=" + intent.pos().y());
                roofY.put(column, intent.pos().y());
                heights.add(intent.pos().y());
            }
            assertTrue(heights.size() >= 2,
                    "seed " + seed + " lays a flat 1F roof: heights " + heights);

            RoofPlan top = HouseBlockPlanner.topRoofPlanRectangular(
                    upperSolid, relUpper + ground.program().storeyHeight(),
                    CellSet.of(), seed);
            assertTrue(top.pieces().size() >= 2,
                    "seed " + seed + " top collapsed into one roof piece: "
                            + top.pieces().size());
            for (CellSet.Cell cell : upperSolid) {
                assertTrue(top.cells().containsKey(
                                new RoofPlan.Column(cell.x(), cell.z())),
                        "seed " + seed + " top leaves the CSG solid uncovered at "
                                + cell.x() + "," + cell.z());
            }
            RectInt upperBounds = upperSolid.bounds().orElseThrow();
            long covered = top.cells().keySet().stream()
                    .filter(column -> column.x() >= upperBounds.x0() - 1
                            && column.x() < upperBounds.x1() + 1
                            && column.z() >= upperBounds.z0() - 1
                            && column.z() < upperBounds.z1() + 1)
                    .count();
            assertTrue(covered < (long) (upperBounds.x1() - upperBounds.x0() + 2)
                            * (upperBounds.z1() - upperBounds.z0() + 2),
                    "seed " + seed + " top is still one solid bounding rectangle");

            // The lower roof must not close the ground bounding rectangle with
            // an eave frame. Outer cells are roofed only where the ground storey
            // is actually open to the sky, so a full perimeter is a regression.
            int envelopePerimeter = 0;
            int roofedPerimeter = 0;
            for (int x = envelope.x0(); x < envelope.x1(); x++) {
                for (int z = envelope.z0(); z < envelope.z1(); z++) {
                    boolean perimeter = x == envelope.x0() || x == envelope.x1() - 1
                            || z == envelope.z0() || z == envelope.z1() - 1;
                    if (!perimeter || upperSolid.contains(x, z)
                            || !near(groundSolid, x, z)) {
                        continue;
                    }
                    envelopePerimeter++;
                    if (roof.contains(key(x, z))) {
                        roofedPerimeter++;
                    }
                }
            }
            assertTrue(roofedPerimeter < envelopePerimeter,
                    "seed " + seed + " closes the ground envelope with a lower-roof frame");

            // The deck is a rectangle closed by its slab and railing. A lower
            // eave row under the rim would hang with no wall to support it.
            for (long column : deck) {
                int x = xOf(column);
                int z = zOf(column);
                for (Side side : Side.values()) {
                    long outside = key(x + side.dx(), z + side.dz());
                    if (deck.contains(outside) || upperSolid.contains(
                            x + side.dx(), z + side.dz())
                            || near(groundSolid, x + side.dx(), z + side.dz())) {
                        continue;
                    }
                    assertFalse(roofY.containsKey(outside),
                            "seed " + seed + " deck rim has a hanging skirt under "
                                    + describeColumn(outside) + ": y=" + roofY.get(outside));
                }
            }
        }
    }

    /**
     * The terrace door opens onto walkable deck at least two cells deep and the
     * guard is one connected run, so no segment hangs free at a stepped corner.
     */
    @Test
    void terraceDoorKeepsItsDeckDepthAndTheRailingStaysContinuous() {
        for (long seed : new long[] {3L, 12L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                    "residential", "plains", seed, new GridPos(0, 64, 0),
                    Direction.NORTH, new PlainsStyleProfile()));
            List<BlockIntent> intents = assembly.plan().localIntents();
            Set<Long> deck = planColumnsOf(intents, "roof.terrace");
            Set<Long> railings = planColumnsOf(intents, "roof.terrace.railing");
            assertFalse(deck.isEmpty(), "seed " + seed + " has no deck");
            assertFalse(railings.isEmpty(), "seed " + seed + " has no guard");

            for (BlockIntent door : owner(intents, "door.terrace")) {
                long column = key(door.pos().right(),
                        door.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
                String facing = door.state().property("facing").orElse("");
                int dx = "east".equals(facing) ? 1 : "west".equals(facing) ? -1 : 0;
                int dz = "south".equals(facing) ? 1 : "north".equals(facing) ? -1 : 0;
                int depth = 0;
                while (depth < 8 && deck.contains(key(
                        xOf(column) + dx * (depth + 1), zOf(column) + dz * (depth + 1)))) {
                    depth++;
                }
                assertTrue(depth >= HouseBlockPlanner.MIN_TERRACE_DEPTH,
                        "seed " + seed + " terrace door at " + describeColumn(column)
                                + " opens onto only " + depth + " deck cell(s)");
                // The walk out of the door is a straight deck run with no guard
                // on it, and the door sits in the middle of the edge: the deck
                // continues on both lateral sides of the first row in front.
                for (int step = 1; step <= 2; step++) {
                    long path = key(xOf(column) + dx * step, zOf(column) + dz * step);
                    assertTrue(deck.contains(path) && !railings.contains(path),
                            "seed " + seed + " terrace door at " + describeColumn(column)
                                    + " has no clear deck path at " + describeColumn(path));
                }
                Side lateral = dx != 0 ? Side.NORTH : Side.EAST;
                for (int side = -1; side <= 1; side += 2) {
                    long run = key(xOf(column) + dx + lateral.dx() * side,
                            zOf(column) + dz + lateral.dz() * side);
                    assertTrue(deck.contains(run),
                            "seed " + seed + " terrace door at " + describeColumn(column)
                                    + " sits on the end of its deck edge");
                }
            }

            Set<Long> reached = new HashSet<>();
            List<Long> queue = new ArrayList<>();
            queue.add(railings.iterator().next());
            reached.add(queue.get(0));
            while (!queue.isEmpty()) {
                long column = queue.remove(queue.size() - 1);
                for (Side side : Side.values()) {
                    long neighbour = key(xOf(column) + side.dx(), zOf(column) + side.dz());
                    if (railings.contains(neighbour) && reached.add(neighbour)) {
                        queue.add(neighbour);
                    }
                }
            }
            assertEquals(railings, reached, "seed " + seed + " guard is not one run");
            for (long railing : railings) {
                assertTrue(deck.contains(railing),
                        "seed " + seed + " guard cell " + describeColumn(railing)
                                + " does not stand on the deck");
                boolean neighbour = false;
                for (Side side : Side.values()) {
                    neighbour |= railings.contains(key(xOf(railing) + side.dx(),
                            zOf(railing) + side.dz()));
                }
                assertTrue(neighbour, "seed " + seed + " guard has a free end at "
                        + describeColumn(railing));
                for (int dx = -1; dx <= 1; dx += 2) {
                    for (int dz = -1; dz <= 1; dz += 2) {
                        if (!railings.contains(key(xOf(railing) + dx, zOf(railing) + dz))) {
                            continue;
                        }
                        assertTrue(railings.contains(key(xOf(railing) + dx, zOf(railing)))
                                        || railings.contains(key(xOf(railing),
                                                zOf(railing) + dz)),
                                "seed " + seed + " guard corner at "
                                        + describeColumn(railing) + " is diagonal only");
                    }
                }
            }
        }
    }

    @Test
    void everyRoomRectangleCornerCarriesAPostFromThePlan() {
        for (int level = 0; level < 2; level++) {
            TwoStorey two = twoStorey(StairKind.STRAIGHT);
            FloorPlan floor = level == 0 ? two.ground().floor() : two.upper().rooms();
            Set<Long> placed = planColumnsOf(two.intents(),
                    level == 0 ? "corner.post" : "corner.post.upper");
            Set<Long> clear = planCells(floor.floorCells());
            assertFalse(placed.isEmpty(), "a house always has corner posts");
            assertTrue(java.util.Collections.disjoint(placed, clear),
                    (level == 0 ? "1F" : "2F") + " posts must never stand on indoor floor");
            Set<Long> expected = planCells(HouseBlockPlanner.plannedCornerPosts(floor));
            expected.removeAll(clear);
            expected.removeAll(level == 0 ? doorColumns(two.doors()) : Set.of());
            if (level == 1) {
                expected.removeAll(stairVoidColumns(two.ground()));
                CellSet stairVoid = stairVoidCells(two.ground());
                two.ground().floor().roomById("stair_room").ifPresent(stair ->
                        expected.addAll(planCells(stair.cornerPostCells()
                                .difference(two.upperShell().floorCells())
                                .difference(stairVoid))));
            }
            assertEquals(expected, placed,
                    (level == 0 ? "1F" : "2F") + " posts are the usable planned corners");
            for (RoomPlan room : floor.rooms()) {
                RectInt bounds = room.bounds().orElseThrow();
                if (room.cells().size() == bounds.width() * bounds.height()) {
                    assertTrue(planCells(room.cornerPostCells())
                                    .containsAll(outerCornersOf(bounds)),
                            "room " + room.id() + " must carry all four outer corners");
                }
            }
            for (RoomPlan room : floor.rooms()) {
                RectInt bounds = room.bounds().orElseThrow();
                for (CellSet.Cell corner : room.cornerPostCells()) {
                    int x = corner.x();
                    int z = corner.z();
                    assertTrue((x == bounds.x0() - 1 || x == bounds.x1())
                                    && (z == bounds.z0() - 1 || z == bounds.z1()),
                            "room " + room.id() + " wrote an inner post at " + x + "," + z);
                }
            }
        }
    }

    @Test
    void cornerPostYRangeStaysInsideItsOwnStorey() {
        TwoStorey two = twoStorey(StairKind.STRAIGHT);
        int floorY = two.ground().floor().floorY();
        int upperY = two.flight().upperY();
        // Block intents carry storey-relative y: floor slab = 0, foundation = -1.
        int foundationY = -1;
        int beamY = upperY - 1 - floorY;
        int storey = two.ground().program().storeyHeight();

        List<BlockIntent> groundPosts = owner(two.intents(), "corner.post");
        List<BlockIntent> upperPosts = owner(two.intents(), "corner.post.upper");
        assertFalse(groundPosts.isEmpty());
        assertFalse(upperPosts.isEmpty());

        int groundTop = Integer.MIN_VALUE;
        for (BlockIntent post : groundPosts) {
            int y = post.pos().y() + floorY;
            assertTrue(y >= floorY && y < upperY, "1F post at y=" + y + " leaves its storey");
            assertEquals(PALETTE.cornerPost(), post.state());
            groundTop = Math.max(groundTop, y);
        }
        assertEquals(upperY - 1, groundTop, "1F posts stop below the upper floor slab");

        int upperBottom = Integer.MAX_VALUE;
        for (BlockIntent post : upperPosts) {
            int y = post.pos().y() + floorY;
            int x = post.pos().right();
            int z = post.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            boolean onSlab = two.upperShell().floorCells().contains(x, z)
                    || two.upperShell().wallCells().contains(x, z);
            assertTrue(y >= (onSlab ? upperY + 1 : upperY) && y < upperY + storey,
                    "2F post at y=" + y + " leaves its storey");
            assertEquals(PALETTE.cornerPost(), post.state());
            upperBottom = Math.min(upperBottom, y);
        }
        int upperFloorBottom = Integer.MAX_VALUE;
        for (BlockIntent post : upperPosts) {
            int x = post.pos().right();
            int z = post.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            if (two.upperShell().floorCells().contains(x, z)
                    || two.upperShell().wallCells().contains(x, z)) {
                upperFloorBottom = Math.min(upperFloorBottom, post.pos().y() + floorY);
            }
        }
        assertEquals(upperY + 1, upperFloorBottom,
                "slab and wall posts start above the upper floor row so the slab stays whole");
        assertTrue(upperBottom >= upperY,
                "overhang posts may start on the upper floor row because no slab is there");
    }

    @Test
    void upperPostsFollowTheUpperRoomsAndAreNotMovedForSupport() {
        for (StairKind kind : StairKind.values()) {
            TwoStorey two = twoStorey(kind);
            Set<Long> upperPosts = planColumnsOf(two.intents(), "corner.post.upper");
            Set<Long> upperCorners = planCells(
                    HouseBlockPlanner.plannedCornerPosts(two.upper().rooms()));
            upperCorners.removeAll(planCells(two.upper().rooms().floorCells()));
            upperCorners.removeAll(stairVoidColumns(two.ground()));
            CellSet stairVoid = stairVoidCells(two.ground());
            two.ground().floor().roomById("stair_room").ifPresent(stair ->
                    upperCorners.addAll(planCells(stair.cornerPostCells()
                            .difference(two.upperShell().floorCells())
                            .difference(stairVoid))));
            assertEquals(upperCorners, upperPosts,
                    "2F posts are the 2F room's planned outer corners, not a supported subset");

            Set<Long> groundPosts = planColumnsOf(two.intents(), "corner.post");
            int unsupported = 0;
            for (long column : upperCorners) {
                if (!groundPosts.contains(column)) {
                    unsupported++;
                }
            }
            System.out.println("UNSUPPORTED_2F_POSTS " + kind + "=" + unsupported
                    + "/" + upperCorners.size());
        }
    }

    @Test
    void windowsStartAboveTheStandingRow() {
        List<BlockIntent> intents = singleStorey();
        List<BlockIntent> windows = owner(intents, "window");
        assertFalse(windows.isEmpty(), "the seeded roll must keep at least one window");

        Map<Long, List<Integer>> rows = new HashMap<>();
        for (BlockIntent window : windows) {
            assertEquals("minecraft:glass_pane", window.state().id());
            int y = window.pos().y() + FLOOR_Y;
            assertTrue(y >= FLOOR_Y + 2, "window starts above the standing row: y=" + y);
            rows.computeIfAbsent(key(window.pos().right(), window.pos().forward()),
                    ignored -> new ArrayList<>()).add(y);
        }
        for (List<Integer> column : rows.values()) {
            List<Integer> sorted = column.stream().sorted().toList();
            assertEquals(FLOOR_Y + 2, sorted.get(0),
                    "window sill must clear the slab and the standing row");
            assertTrue(sorted.size() == 2 || sorted.size() == 3,
                    "window height must be 2 (occasionally 3) rows");
            for (int i = 1; i < sorted.size(); i++) {
                assertEquals(sorted.get(i - 1) + 1, sorted.get(i), "window rows must be contiguous");
            }
        }

        HouseGenerator.HouseAssembly upperHouse = HouseGenerator.assemble(new GenerationContext(
                "residential", "plains", 11L, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile()));
        int upperY = upperHouse.upper().orElseThrow().floorY();
        List<BlockIntent> upperOnly = owner(upperHouse.plan().localIntents(), "window").stream()
                .filter(window -> window.pos().y() + FLOOR_Y >= upperY)
                .toList();
        assertFalse(upperOnly.isEmpty(), "the upper floor needs windows too");
        for (BlockIntent window : upperOnly) {
            assertTrue(window.pos().y() + FLOOR_Y >= upperY + 2,
                    "upper window starts above the upper standing row");
        }
    }

    @Test
    void windowsSitOnSingleRoomExteriorWalls() {
        TwoStorey two = twoStorey(StairKind.STRAIGHT);
        int upperY = two.flight().upperY();
        for (BlockIntent window : owner(two.intents(), "window")) {
            int y = window.pos().y() + FLOOR_Y;
            int x = window.pos().right();
            int z = window.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            BuildingShell shell = y < upperY ? two.groundShell() : two.upperShell();
            int wallY = y < upperY ? FLOOR_Y : upperY;
            WallInfo wall = shell.walls().get(new GridPos(x, wallY, z));
            assertNotNull(wall, "window at " + x + "," + y + "," + z + " is not on a wall cell");
            assertTrue(wall.exterior(), "window must face outside, not into another room");
            assertEquals(1, wall.roomIds().size(),
                    "window may only sit on a single room's exterior wall: " + wall.roomIds());
            assertTrue(shell.floorCells().contains(x, z) == false,
                    "the window wall cell itself must stay a wall cell in the plan");
        }
    }

    @Test
    void paneStatesAreExplicitOnEveryWindowCell() {
        List<BlockIntent> windows = owner(singleStorey(), "window");
        Map<Long, Map<String, String>> propsByColumn = new HashMap<>();
        for (BlockIntent window : windows) {
            Map<String, String> props = window.state().properties();
            assertEquals("false", props.get("waterlogged"));
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                String value = props.get(direction.getSerializedName());
                assertTrue(value != null, "pane state misses direction " + direction);
                assertTrue(value.equals("true") || value.equals("false"));
            }
            assertEquals(5, props.size(), "no pane state may rely on neighbour updates");
            long column = key(window.pos().right(), window.pos().forward());
            Map<String, String> previous = propsByColumn.putIfAbsent(column, props);
            if (previous != null) {
                assertEquals(previous, props, "both window rows share one explicit state");
            }
        }
    }

    @Test
    void windowsNeverTouchADoorwayOrACornerPost() {
        TwoStorey two = twoStorey(StairKind.STRAIGHT);
        int upperY = two.flight().upperY();
        Set<Long> groundDoors = new HashSet<>();
        groundDoors.addAll(columns(two.doors().doorWallCells()));
        Set<Long> upperDoors = new HashSet<>();
        for (BlockIntent door : two.intents()) {
            if (door.owner().startsWith("door") && door.pos().y() + FLOOR_Y >= upperY) {
                upperDoors.add(key(door.pos().right(), door.pos().forward()));
            }
        }
        Set<Long> groundPosts = columnsOf(two.intents(), "corner.post");
        Set<Long> upperPosts = columnsOf(two.intents(), "corner.post.upper");

        List<BlockIntent> windows = owner(two.intents(), "window");
        assertFalse(windows.isEmpty());
        for (BlockIntent window : windows) {
            int x = window.pos().right();
            int z = window.pos().forward();
            boolean upper = window.pos().y() + FLOOR_Y >= upperY;
            Set<Long> doors = upper ? upperDoors : groundDoors;
            Set<Long> posts = upper ? upperPosts : groundPosts;
            assertTrue(minChebyshev(x, z, doors) >= 2,
                    "window " + x + "," + z + " touches a doorway");
            assertTrue(minChebyshev(x, z, posts) >= 2,
                    "window " + x + "," + z + " touches a corner post");
        }
    }

    @Test
    void multiTurnSpiralMeetsTheUpperFloorSlab() {
        TwoStorey two = twoStorey(StairKind.SPIRAL);
        int lowerY = two.flight().lowerY();
        int upperY = two.flight().upperY();

        StairTread first = two.flight().tread(0);
        StairTread last = two.flight().tread(two.flight().treads().size() - 1);
        assertEquals(TreadHalf.BOTTOM, first.half());
        assertEquals(lowerY + 1, first.blockY(), "first half-slab sits above the lower floor");
        assertEquals(TreadHalf.TOP, last.half());
        assertEquals(upperY, last.blockY(),
                "the last half-slab closes the upper half of the slab row, flush with the 2F floor");
        StairTread beforeLast = two.flight().tread(two.flight().treads().size() - 2);
        assertEquals(TreadHalf.BOTTOM, beforeLast.half());
        assertEquals(upperY, beforeLast.blockY(),
                "the other half of the slab row closes the lower step");

        List<BlockIntent> slabs = owner(two.intents(), "stair.tread");
        for (BlockIntent slab : slabs) {
            int worldY = slab.pos().y() + FLOOR_Y;
            assertTrue(worldY >= lowerY + 1 && worldY <= upperY,
                    "spiral tread at y=" + worldY + " leaves the storey");
        }
    }

    @Test
    void concaveCornerBetweenTwoRoomsDoesNotGrowAPost() {
        CellSet site = CellSet.of(new RectInt(-2, 13, -2, 13));
        RoomPlan left = new RoomPlan("left", new RoomSpec(RoomType.LIVING, 1, 1), true,
                CellSet.of(new RectInt(0, 5, 0, 3)), CellSet.of(), Set.of());
        RoomPlan north = new RoomPlan("north", new RoomSpec(RoomType.BEDROOM, 1, 1), true,
                CellSet.of(new RectInt(0, 3, 3, 7)), CellSet.of(), Set.of());
        FloorPlan floor = new FloorPlan(0, FLOOR_Y, site, List.of(left, north), CellSet.of());

        CellSet usable = HouseBlockPlanner.plannedCornerPosts(floor)
                .difference(floor.floorCells());
        Set<Long> posts = planCells(usable);

        assertEquals(Set.of(key(-1, -1), key(5, -1), key(-1, 3), key(5, 3),
                        key(-1, 2), key(-1, 7), key(3, 7)),
                posts, "only the outer corners of the two room rectangles carry posts");
        assertFalse(posts.contains(key(3, 2)),
                "a corner that another room uses as indoor floor grows no post");
        assertFalse(posts.contains(key(0, 0)), "indoor clear corners never carry a post");
    }

    @Test
    void roomCornerPostsAreWrittenAtCommitAndSurviveCarving() {
        CellSet site = CellSet.of(new RectInt(-2, 13, -2, 13));
        FloorPlan empty = new FloorPlan(0, FLOOR_Y, site, List.of(), CellSet.of());
        RoomPlan candidate = new RoomPlan("living", new RoomSpec(RoomType.LIVING, 1, 1), true,
                CellSet.of(new RectInt(0, 5, 0, 5)), CellSet.of(), Set.of());
        CommitResult first = RoomCommitter.tryCommit(empty, candidate,
                new BoundaryEdge(2, 0, Side.NORTH), RoomCommitter.Limits.of(candidate.spec()));
        assertTrue(first.accepted(), "the first room must commit: " + first.detail());
        RoomPlan living = first.plan().roomById("living").orElseThrow();
        Set<Long> corners = Set.of(key(-1, -1), key(5, -1), key(-1, 5), key(5, 5));
        assertEquals(corners, planCells(living.cornerPostCells()),
                "commit writes the four outer corners of the room rectangle");

        RoomPlan bedroom = new RoomPlan("bedroom", new RoomSpec(RoomType.BEDROOM, 1, 1), false,
                CellSet.of(new RectInt(3, 8, 0, 2)), CellSet.of(), Set.of());
        CommitResult second = RoomCommitter.tryCommit(first.plan(), bedroom, null,
                new RoomCommitter.Limits(1, 1000, 1, 100, 0));
        assertTrue(second.accepted(), "the overlapping room must commit: " + second.detail());
        RoomPlan carved = second.plan().roomById("living").orElseThrow();
        assertEquals(corners, planCells(carved.cornerPostCells()),
                "carving must not recompute the corner posts");
        assertFalse(carved.cells().contains(4, 0),
                "the carved corner cell is reported as no longer part of the room");
    }

    @Test
    void generatedHousesCarryTheirRoomCornersIntoTheBlockPlan() {
        for (long seed : new long[] {0L, 4L, 12L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, FLOOR_Y, 0), Direction.NORTH,
                            new PlainsStyleProfile()));
            FloorPlan ground = assembly.ground().floor();
            Set<Long> groundCorners = usableCornerColumns(ground,
                    doorColumns(assembly.doors()));
            Set<Long> groundPosts = planColumnsOf(assembly.plan().localIntents(), "corner.post");
            assertEquals(groundCorners, groundPosts,
                    "seed " + seed + " must place every usable 1F room corner");
            assertTrue(java.util.Collections.disjoint(groundPosts, planCells(ground.floorCells())),
                    "seed " + seed + " 1F posts must never stand on indoor floor");
            for (RoomPlan room : ground.rooms()) {
                RectInt bounds = room.bounds().orElseThrow();
                if (room.cells().size() == bounds.width() * bounds.height()) {
                    for (long corner : outerCornersOf(bounds)) {
                        assertTrue(planCells(room.cornerPostCells()).contains(corner),
                                "seed " + seed + " room " + room.id()
                                        + " missed its outer corner");
                    }
                }
            }
            if (assembly.upper().isPresent()) {
                UpperFloorPlan upper = assembly.upper().orElseThrow();
                Set<Long> upperCorners = usableCornerColumns(upper.rooms(),
                        stairVoidColumns(assembly.ground()));
                upperCorners.addAll(stairRoomUpperCorners(assembly.ground(),
                        assembly.upperShell().orElseThrow()));
                Set<Long> upperPosts = planColumnsOf(assembly.plan().localIntents(),
                        "corner.post.upper");
                assertEquals(upperCorners, upperPosts,
                        "seed " + seed + " must place every usable 2F room corner");
                assertTrue(java.util.Collections.disjoint(upperPosts,
                                planCells(upper.rooms().floorCells())),
                        "seed " + seed + " 2F posts must never stand on indoor floor");
                for (RoomPlan room : upper.rooms().rooms()) {
                    RectInt bounds = room.bounds().orElseThrow();
                    if (room.cells().size() == bounds.width() * bounds.height()) {
                        for (long corner : outerCornersOf(bounds)) {
                            assertTrue(planCells(room.cornerPostCells()).contains(corner),
                                    "seed " + seed + " 2F room " + room.id()
                                            + " missed its outer corner");
                        }
                    }
                }
            }
        }
    }

    /** Column key -> row -> owner set, in plan space with storey-relative y. */
    private static Map<Long, Map<Integer, Set<String>>> ownersByColumn(List<BlockIntent> intents) {
        Map<Long, Map<Integer, Set<String>>> owners = new HashMap<>();
        for (BlockIntent intent : intents) {
            long column = key(intent.pos().right(),
                    intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
            owners.computeIfAbsent(column, ignored -> new HashMap<>())
                    .computeIfAbsent(intent.pos().y(), ignored -> new HashSet<>())
                    .add(intent.owner());
        }
        return owners;
    }

    @Test
    void cornerPostColumnsRunFromTheirFloorToTheirSlabWithoutGaps() {
        for (StairKind kind : StairKind.values()) {
            TwoStorey two = twoStorey(kind);
            int floorY = two.ground().floor().floorY();
            int relUpper = two.flight().upperY() - floorY;
            int relRoof = relUpper + two.ground().program().storeyHeight();
            Map<Long, Map<Integer, Set<String>>> owners = ownersByColumn(two.intents());
            int groundColumns = 0;
            int upperColumns = 0;
            for (Map.Entry<Long, Map<Integer, Set<String>>> entry : owners.entrySet()) {
                Map<Integer, Set<String>> rows = entry.getValue();
                boolean ground = rows.values().stream()
                        .anyMatch(found -> found.contains("corner.post"));
                boolean upper = rows.values().stream()
                        .anyMatch(found -> found.contains("corner.post.upper"));
                if (ground) {
                    groundColumns++;
                }
                if (upper) {
                    upperColumns++;
                }
                for (int y = 0; y < relUpper; y++) {
                    assertEquals(ground, rows.getOrDefault(y, Set.of()).contains("corner.post"),
                            kind + " 1F post has a gap at "
                                    + xOf(entry.getKey()) + "," + (y + floorY) + ","
                                    + zOf(entry.getKey()));
                }
                for (int y = relUpper + 1; y < relRoof; y++) {
                    assertEquals(upper,
                            rows.getOrDefault(y, Set.of()).contains("corner.post.upper"),
                            kind + " 2F post has a gap at "
                                    + xOf(entry.getKey()) + "," + (y + floorY) + ","
                                    + zOf(entry.getKey()));
                }
                int cx = xOf(entry.getKey());
                int cz = zOf(entry.getKey());
                boolean slab = two.upperShell().floorCells().contains(cx, cz)
                        || two.upperShell().wallCells().contains(cx, cz);
                if (upper && !slab) {
                    assertTrue(rows.getOrDefault(relUpper, Set.of())
                                    .contains("corner.post.upper"),
                            kind + " overhang 2F post has no lower end at "
                                    + cx + "," + (relUpper + floorY) + "," + cz);
                } else {
                    assertFalse(rows.getOrDefault(relUpper, Set.of())
                                    .contains("corner.post.upper"),
                            kind + " 2F post must not replace the floor slab");
                }
            }
            assertTrue(groundColumns > 0, kind + " needs 1F corner posts");
            assertTrue(upperColumns > 0, kind + " needs 2F corner posts");
        }
    }

    @Test
    void roofStairsAtPieceJunctionsFollowThePlannedSlope() {
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                "residential", "plains", 12L, new GridPos(0, FLOOR_Y, 0), Direction.NORTH,
                new PlainsStyleProfile()));
        UpperFloorPlan upper = assembly.upper().orElseThrow();
        BuildingShell upperShell = assembly.upperShell().orElseThrow();
        int floorY = assembly.ground().floor().floorY();
        int roofY = upper.floorY() + assembly.ground().program().storeyHeight();
        CellSet upperPosts = CellSet.builder().build();
        Map<LocalPos, BlockIntent> roofs = new HashMap<>();
        for (BlockIntent intent : assembly.plan().localIntents()) {
            if (intent.owner().startsWith("roof")) {
                roofs.put(intent.pos(), intent);
            }
            if (intent.owner().equals("corner.post.upper")) {
                int x = intent.pos().right();
                int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                upperPosts = upperPosts.union(CellSet.of(new RectInt(x, x + 1, z, z + 1)));
            }
        }
        // The placed stairs must keep the facing the plan chose for their own
        // slope cell. A second pass that flips one row of a ridge is caught here.
        RectInt stairEnvelope = assembly.ground().floor().roomById("stair_room")
                .flatMap(RoomPlan::bounds).orElse(null);
        RoofPlan plan = RoofGenerator.generateRectangular(
                upper.rooms().rooms(), CsgBuilding.ofUpper(upper).solidXZ(),
                upper.stairShaftOpeningCells().union(upper.centerColumn()),
                roofY - 1, 0L, stairEnvelope, upperShell.wallCells());
        List<String> problems = new ArrayList<>();
        for (Map.Entry<LocalPos, BlockIntent> entry : roofs.entrySet()) {
            LocalPos pos = entry.getKey();
            BlockIntent intent = entry.getValue();
            if (intent.state().property("half").isEmpty()
                    || intent.owner().startsWith("roof.terrace.railing")) {
                continue;
            }
            int z = pos.forward() - HouseBlockPlanner.FORWARD_OFFSET;
            RoofPlan.RoofCell cell = plan.cells().get(new RoofPlan.Column(pos.right(), z));
            if (cell != null && cell.facing() != null
                    && cell.role() != RoofPlan.Role.EAVE
                    && pos.y() == cell.y() - floorY) {
                String expected = NORTH.toWorldDirection(cell.facing()).getName();
                if (!expected.equals(intent.state().property("facing").orElse(""))) {
                    problems.add("stair facing " + pos.right() + "," + pos.y() + "," + z
                            + " is " + intent.state().property("facing").orElse("")
                            + " but the slope plans " + expected
                            + " (" + cell.role() + ")");
                }
            }
            // A stair of a slope stands on the step below it, touches the step beside
            // it or leans on the mass uphill, so a roof block within one row in any
            // of the eight directions keeps it anchored. The lookup has to vary the
            // row too: a stepped surface never shares a row with its neighbour.
            boolean supported = false;
            for (int dy = -1; dy <= 1 && !supported; dy++) {
                for (int dx = -1; dx <= 1 && !supported; dx++) {
                    for (int dz = -1; dz <= 1 && !supported; dz++) {
                        if (dx == 0 && dz == 0) {
                            continue;
                        }
                        // A hip corner touches the footprint only diagonally, so
                        // its row lands above the one it hangs from.
                        supported = roofs.containsKey(new LocalPos(
                                pos.right() + dx, pos.y() + dy, pos.forward() + dz));
                    }
                }
            }
            if (!supported) {
                problems.add("unsupported roof stair at " + pos.right() + "," + pos.y() + ","
                        + z);
            }
        }
        assertTrue(problems.isEmpty(), "roof junction is not continuous: " + problems);
    }

    @Test
    void thePitchedRoofAndSlabCoverTheUpperStorey() {
        for (long seed : new long[] {4L, 12L, 29L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, FLOOR_Y, 0), Direction.NORTH,
                            new PlainsStyleProfile()));
            UpperFloorPlan upper = assembly.upper().orElseThrow();
            BuildingShell upperShell = assembly.upperShell().orElseThrow();
            StairFlight flight = assembly.flight().orElseThrow();
            GroundFloorPlan ground = assembly.ground();
            int floorY = ground.floor().floorY();
            int relUpper = upper.floorY() - floorY;
            int relRoof = relUpper + ground.program().storeyHeight();
            Map<Long, Map<Integer, Set<String>>> owners = ownersByColumn(
                    assembly.plan().localIntents());

            // The slab row only opens over the stair treads, the newel and the
            // landings; every other structural cell is a floor, wall, post or infill.
            List<String> slabHoles = new ArrayList<>();
            for (CellSet.Cell cell : upperShell.structuralCells()) {
                if (owners.getOrDefault(key(cell.x(), cell.z()), Map.of())
                        .containsKey(relUpper)) {
                    continue;
                }
                boolean stairMouth = flight.openingCells().contains(cell.x(), cell.z())
                        || flight.centerColumn().contains(cell.x(), cell.z())
                        || flight.entryLanding().contains(cell.x(), cell.z());
                if (!stairMouth) {
                    slabHoles.add(cell.x() + "," + cell.z());
                }
            }
            assertTrue(slabHoles.isEmpty(),
                    "seed " + seed + " upper slab has holes at " + slabHoles);

            // The pitched roof covers the whole upper structure: every cell has a
            // roof block at or above the eave row, so no room stands under open sky.
            List<String> roofHoles = new ArrayList<>();
            for (CellSet.Cell cell : upperShell.structuralCells()) {
                if (!hasRoofAtOrAbove(owners, cell.x(), cell.z(), relRoof)) {
                    roofHoles.add(cell.x() + "," + cell.z());
                }
            }
            assertTrue(roofHoles.isEmpty(),
                    "seed " + seed + " roof has holes over " + roofHoles);

            // The lower deck follows the exposed projection including the top
            // cells of 1F-only posts: a post that stops below the deck row
            // without a cover is exactly the floating column top users report.
            CellSet deck = assembly.groundShell().structuralCells()
                    .difference(upperShell.structuralCells());
            List<String> deckHoles = new ArrayList<>();
            for (CellSet.Cell cell : deck) {
                if (!hasBlockAtOrAbove(owners, cell.x(), cell.z(), relUpper - 1)) {
                    deckHoles.add(cell.x() + "," + cell.z());
                }
            }
            assertTrue(deckHoles.isEmpty(),
                    "seed " + seed + " exposed projection stands open to the sky at " + deckHoles);
            List<String> terraceTops = new ArrayList<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                if (intent.owner().equals("roof.terrace") && intent.pos().y() != relUpper) {
                    terraceTops.add(intent.pos().right() + "," + intent.pos().y() + ","
                            + (intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
                }
            }
            assertTrue(terraceTops.isEmpty(),
                    "seed " + seed + " terrace deck left its row at " + terraceTops);
        }
    }

    private static Set<Long> outerCornersOf(RectInt bounds) {
        return Set.of(key(bounds.x0() - 1, bounds.z0() - 1),
                key(bounds.x1(), bounds.z0() - 1),
                key(bounds.x0() - 1, bounds.z1()),
                key(bounds.x1(), bounds.z1()));
    }

@Test
    void supportedOverhangRestsOnColumnsAndBeams() {
        TwoStorey two = twoStorey(StairKind.SPIRAL);
        CellSet overhang = HouseBlockPlanner.supportedOverhang(two.groundShell(), two.upperShell());
        assertFalse(overhang.isEmpty(), "spiral seed 2 grows a one-cell overhang");

        Map<Long, Map<Integer, Set<String>>> owners = new HashMap<>();
        for (BlockIntent intent : two.intents()) {
            long column = key(intent.pos().right(),
                    intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
            owners.computeIfAbsent(column, ignored -> new HashMap<>())
                    .computeIfAbsent(intent.pos().y(), ignored -> new HashSet<>())
                    .add(intent.owner());
        }
        int floorY = two.ground().floor().floorY();
        int upperY = two.flight().upperY();
        // Block intents carry storey-relative y: floor slab = 0, foundation = -1.
        int foundationY = -1;
        int beamY = upperY - 1 - floorY;
        CellSet support = HouseBlockPlanner.supportColumns(two.upper(), two.groundShell());
        assertFalse(support.isEmpty(), "a deep upper projection needs corner support columns");
        for (CellSet.Cell cell : overhang) {
            Map<Integer, Set<String>> column = owners.get(key(cell.x(), cell.z()));
            assertNotNull(column, "overhang cell has no blocks: " + cell.x() + "," + cell.z());
            assertTrue(column.getOrDefault(foundationY, Set.of()).contains("foundation"),
                    "overhang " + cell.x() + "," + cell.z() + " has no foundation below it");
            assertTrue(column.getOrDefault(beamY, Set.of()).contains("support.beam"),
                    "overhang " + cell.x() + "," + cell.z() + " has no support beam under the slab");
            assertFalse(two.groundShell().floorCells().contains(cell.x(), cell.z()),
                    "a support column never stands inside a ground room");
        }
        for (CellSet.Cell cell : support) {
            Map<Integer, Set<String>> column = owners.get(key(cell.x(), cell.z()));
            assertNotNull(column, "support column has no blocks: " + cell.x() + "," + cell.z());
            assertFalse(two.upperShell().floorCells().contains(cell.x(), cell.z()),
                    "a support column never stands inside the upper storey floor");
            assertFalse(two.groundShell().floorCells().contains(cell.x(), cell.z()),
                    "a support column never stands inside a ground room");
            for (int y = 0; y < beamY; y++) {
                assertTrue(column.getOrDefault(y, Set.of()).contains("support.post"),
                        "support column breaks at (" + cell.x() + ", " + (y + floorY) + ", "
                                + cell.z() + ")");
            }
            assertTrue(column.getOrDefault(beamY, Set.of()).contains("support.beam"),
                    "support column has no beam at (" + cell.x() + ", "
                            + (beamY + floorY) + ", " + cell.z() + ")");
        }
    }

    @Test
    void stairRoomIsFreeOfCornerPosts() {
        for (long seed : new long[] {0L, 4L, 12L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, FLOOR_Y, 0), Direction.NORTH,
                            new PlainsStyleProfile()));
            Set<Long> groundPosts = planColumnsOf(assembly.plan().localIntents(), "corner.post");
            assembly.ground().stair().ifPresent(stair -> assertTrue(
                    java.util.Collections.disjoint(groundPosts, planCells(stair.cells())),
                    "seed " + seed + " puts a corner post inside the stair room"));
            assembly.flight().ifPresent(flight -> {
                Set<Long> upperPosts = planColumnsOf(assembly.plan().localIntents(),
                        "corner.post.upper");
                for (CellSet cells : List.of(flight.openingCells(), flight.entryLanding(),
                        flight.exitLanding())) {
                    assertTrue(java.util.Collections.disjoint(upperPosts, planCells(cells)),
                            "seed " + seed + " puts a 2F corner post on a stair opening");
                }
            });
        }
    }

    private static boolean hasRoofAtOrAbove(
            Map<Long, Map<Integer, Set<String>>> owners, int x, int z, int relRoof) {
        Map<Integer, Set<String>> column = owners.getOrDefault(key(x, z), Map.of());
        return column.entrySet().stream()
                .anyMatch(row -> row.getKey() >= relRoof
                        && row.getValue().stream().anyMatch(owner -> owner.startsWith("roof")));
    }

    private static boolean hasBlockAtOrAbove(
            Map<Long, Map<Integer, Set<String>>> owners, int x, int z, int fromY) {
        return owners.getOrDefault(key(x, z), Map.of()).keySet().stream()
                .anyMatch(y -> y >= fromY);
    }

    private static Set<Long> columnsOf(List<BlockIntent> intents, String owner) {
        Set<Long> keys = new HashSet<>();
        for (BlockIntent intent : owner(intents, owner)) {
            keys.add(key(intent.pos().right(), intent.pos().forward()));
        }
        return keys;
    }

    @Test
    void stairPassagesLeaveAnOpenWallHole() {
        TwoStorey two = twoStorey(StairKind.SPIRAL);
        assertTrue(two.doors().passages().stream().noneMatch(passage ->
                        passage.roomA().equals("stair_room") || passage.roomB().equals("stair_room")),
                "the stair is a sub-region of the living room: it grows no passage");
        Set<Long> doorColumns = columns(two.doors().doorWallCells());
        for (Passage passage : two.doors().passages()) {
            int x = passage.wallCell().x();
            int z = passage.wallCell().z();
            assertFalse(doorColumns.contains(key(x, z)),
                    "a passage never shares a door wall");
            boolean sill = false;
            for (BlockIntent intent : two.intents()) {
                if (intent.pos().right() != x
                        || intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET != z) {
                    continue;
                }
                int y = intent.pos().y() + FLOOR_Y;
                if (y == FLOOR_Y) {
                    sill = intent.owner().equals("wall");
                }
                assertFalse(y == FLOOR_Y + 1 || y == FLOOR_Y + 2,
                        "passage column " + x + "," + z + " must stay open above the sill: "
                                + intent.owner() + " at y=" + y);
                assertFalse(intent.owner().startsWith("door"),
                        "a passage grows no door leaf at " + x + "," + z);
            }
            assertTrue(sill, "passage column " + x + "," + z + " keeps its wall sill");
        }
    }

    @Test
    void stairShaftIsFlooredExceptForTheRealOpenings() {
        TwoStorey two = twoStorey(StairKind.SPIRAL);
        int upperY = two.flight().upperY();
        CellSet openings = two.flight().openingCells();
        CellSet column = two.flight().centerColumn();
        for (CellSet.Cell cell : two.upperShell().shaftCells()) {
            boolean mustStayOpen = openings.contains(cell.x(), cell.z())
                    || column.contains(cell.x(), cell.z());
            List<String> ownersAtCell = new ArrayList<>();
            for (BlockIntent intent : two.intents()) {
                if (intent.pos().right() != cell.x()
                        || intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET != cell.z()) {
                    continue;
                }
                if (intent.pos().y() + FLOOR_Y == upperY) {
                    ownersAtCell.add(intent.owner());
                }
            }
            if (mustStayOpen) {
                assertFalse(ownersAtCell.contains("floor.upper")
                                || ownersAtCell.contains("floor.upper.infill"),
                        "slab covers the stair opening at " + cell.x() + "," + cell.z());
            } else {
                assertTrue(ownersAtCell.contains("floor.upper.infill"),
                        "shaft cell " + cell.x() + "," + cell.z() + " has no upper slab");
            }
        }
    }

    @Test
    void aStoreyKeepsOneClearRowFewerThanItsHeight() {
        for (long seed : new long[] {0L, 4L, 12L, 29L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
            int storey = assembly.ground().program().storeyHeight();
            Map<Long, Map<Integer, BlockIntent>> columns = new HashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                long key = columnKey(intent.pos().right(), intent.pos().forward());
                Map<Integer, BlockIntent> rows = columns.computeIfAbsent(key, k -> new HashMap<>());
                BlockIntent previous = rows.get(intent.pos().y());
                if (previous == null || previous.priority() <= intent.priority()) {
                    rows.put(intent.pos().y(), intent);
                }
            }
            int checked = 0;
            for (CellSet.Cell cell : assembly.ground().floor().roomById("living")
                    .orElseThrow().cells()) {
                Map<Integer, BlockIntent> rows = columns.get(columnKey(
                        cell.x(), cell.z() + HouseBlockPlanner.FORWARD_OFFSET));
                if (rows == null) {
                    continue;
                }
                for (Map.Entry<Integer, BlockIntent> slab : rows.entrySet()) {
                    if (!slab.getValue().owner().equals("floor.ground")
                            && !slab.getValue().owner().equals("floor.upper")) {
                        continue;
                    }
                    int slabY = slab.getKey();
                    int expected = slabY + storey;
                    BlockIntent above = rows.get(expected);
                    boolean roofOverTop = above == null && rows.entrySet().stream()
                            .anyMatch(entry -> entry.getKey() >= expected - 1
                                    && entry.getValue().owner().startsWith("roof"));
                    assertTrue(above != null || roofOverTop,
                            "storey height " + storey + " needs a ceiling or a roof at seed "
                                    + seed + " column " + cell.x() + "," + cell.z());
                    if (above != null) {
                        assertTrue(isCeiling(above.owner()),
                                "row " + expected + " above the floor is " + above.owner()
                                        + ", not a ceiling, at seed " + seed
                                        + " column " + cell.x() + "," + cell.z());
                    }
                    for (int y = slabY + 1; y < expected; y++) {
                        BlockIntent row = rows.get(y);
                        // A roof tile inside the storey is the sloping ceiling at
                        // the eave, not a second slab; only a floor row would eat
                        // the clear height. The eave row is the top wall row.
                        assertTrue(row == null
                                        || !row.owner().startsWith("floor.upper"),
                                "storey height " + storey + " leaves a slab at row " + y
                                        + " inside its clear height at seed " + seed
                                        + " column " + cell.x() + "," + cell.z());
                    }
                    checked++;
                }
            }
            assertTrue(checked > 0, "seed " + seed + " exposes no covered living column");
        }
    }

    private static boolean isCeiling(String owner) {
        return owner.startsWith("roof") || owner.startsWith("floor.upper")
                || owner.startsWith("wall") || owner.startsWith("window")
                || owner.startsWith("door") || owner.startsWith("corner.post.upper");
    }

    private static long columnKey(int right, int forward) {
        return ((long) right << 32) ^ (forward & 0xffffffffL);
    }

    private static int minChebyshev(int x, int z, Set<Long> keys) {
        int best = Integer.MAX_VALUE;
        for (long other : keys) {
            int dx = Math.abs(x - xOf(other));
            int dz = Math.abs(z - zOf(other));
            best = Math.min(best, Math.max(dx, dz));
        }
        return best;
    }

    /**
     * The user's in-game seed: the stair room is a ground-only annex, so its
     * outer corner posts have to run through the second storey to the roof.
     * Every storey is five rows including its slab, four of them clear.
     */
    @Test
    void userSeedCarriesStairRoomPostsToTheUpperRoof() {
        HouseGenerator.HouseAssembly two = HouseGenerator.assemble(
                new GenerationContext("residential", "plains", -5001817493828578269L,
                        new GridPos(0, FLOOR_Y, 0), Direction.NORTH, new PlainsStyleProfile()));
        assertEquals(RoomProgram.DEFAULT_STOREY_HEIGHT, two.ground().program().storeyHeight());
        assertTrue(two.flight().isPresent(), "the user seed must plan a two-storey house");
        StairFlight flight = two.flight().orElseThrow();
        assertEquals(4, flight.clearHeight(), "both stair kinds leave four clear rows");
        assertEquals(two.ground().floor().floorY() + RoomProgram.DEFAULT_STOREY_HEIGHT,
                flight.upperY(), "the flight lands on the next storey slab");

        RoomPlan stair = two.ground().floor().roomById("stair_room").orElseThrow();
        Set<Long> upperPosts = planColumnsOf(two.plan().localIntents(), "corner.post.upper");
        Set<Long> upperFloor = planCells(two.upperShell().orElseThrow().floorCells());
        Set<Long> stairVoid = planCells(stairVoidCells(two.ground()));
        int carried = 0;
        for (CellSet.Cell corner : stair.cornerPostCells()) {
            long column = key(corner.x(), corner.z());
            if (upperFloor.contains(column) || stairVoid.contains(column)) {
                continue;
            }
            assertTrue(upperPosts.contains(column),
                    "stair corner " + corner.x() + "," + corner.z()
                            + " must continue through the 2F to the roof");
            carried++;
        }
        assertTrue(carried > 0, "the stair room has exterior corners to carry");
    }

    /**
     * Same user seed, both stair kinds: every storey is five rows, so both
     * flights rise five blocks and leave four clear rows; the spiral winds ten
     * half treads so its top step is flush with the 2F floor.
     */
    @Test
    void userSeedLeavesFourClearRowsForBothStairKinds() {
        for (StairKind kind : StairKind.values()) {
            GroundFloorPlan ground = GroundFloorPlanner.plan(
                    -5001817493828578269L, TestPlans.program(2, HouseSize.MEDIUM),
                    TestPlans.BIG_SITE, kind, kind == StairKind.SPIRAL ? 10 : 5);
            StairFlight flight = StairFlightPlanner.plan(ground);
            assertEquals(5, flight.upperY() - ground.floor().floorY(),
                    kind + " must rise exactly one five-row storey");
            assertEquals(4, flight.clearHeight(),
                    kind + " must leave four clear rows under the upper slab");
            if (kind == StairKind.SPIRAL) {
                assertEquals(10, flight.treads().size(),
                        "the spiral winds ten half treads and closes the 2F slab row");
                assertEquals(flight.upperY(), flight.treads().get(8).blockY(),
                        "the ninth tread closes the lower half of the 2F slab row");
                assertEquals(TreadHalf.BOTTOM, flight.treads().get(8).half());
                assertEquals(flight.upperY(), flight.treads().get(9).blockY(),
                        "the tenth tread closes the upper half of the 2F slab row");
                assertEquals(TreadHalf.TOP, flight.treads().get(9).half());
            }
        }
    }

    private static RoofPlan upperRoofPlan(TwoStorey two) {
        UpperFloorPlan upper = two.upper();
        int roofY = upper.rooms().floorY() + 5;
        List<RectInt> postRects = new ArrayList<>();
        for (BlockIntent intent : owner(two.intents(), "corner.post.upper")) {
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            postRects.add(new RectInt(x, x + 1, z, z + 1));
        }
        CellSet posts = CellSet.of(postRects.toArray(RectInt[]::new));
        CellSet holes = upper.stairShaftOpeningCells().union(upper.centerColumn());
        RectInt stairEnvelope = two.ground().floor().roomById("stair_room")
                .flatMap(RoomPlan::bounds).orElse(null);
        return RoofGenerator.generateRectangular(
                two.upper().rooms().rooms(), CsgBuilding.ofUpper(two.upper()).solidXZ(),
                holes, roofY - 1, 0L, stairEnvelope, two.upperShell().wallCells());
    }

    @Test
    void atticFloorCoversEveryUpperColumnExceptTheStairVoid() {
        TwoStorey two = twoStorey(StairKind.STRAIGHT);
        int floorY = two.ground().floor().floorY();
        int roofY = two.upper().rooms().floorY() + 5;
        CellSet holes = two.upper().stairShaftOpeningCells()
                .union(two.upper().centerColumn());
        CellSet expected = CsgBuilding.ofUpper(two.upper()).solidXZ().difference(holes);

        RoofPlan plan = upperRoofPlan(two);
        int atticY = plan.baseY();
        Set<Long> coveredByRoof = new HashSet<>();
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : plan.cells().entrySet()) {
            if (entry.getValue().y() == atticY) {
                coveredByRoof.add(key(entry.getKey().x(), entry.getKey().z()));
            }
        }
        for (RoofPlan.GableFill fill : plan.gableFills()) {
            if (fill.fromY() <= atticY && fill.toY() >= atticY) {
                coveredByRoof.add(key(fill.column().x(), fill.column().z()));
            }
        }
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry
                : plan.underRoofs().entrySet()) {
            if (entry.getValue().y() == atticY) {
                coveredByRoof.add(key(entry.getKey().x(), entry.getKey().z()));
            }
        }
        Set<Long> atticExpected = new HashSet<>(columns(expected));
        atticExpected.removeAll(coveredByRoof);
        List<BlockIntent> attic = owner(two.intents(), "roof.upper.attic");
        Set<Long> atticColumns = planColumnsOf(two.intents(), "roof.upper.attic");
        assertFalse(attic.isEmpty(), "the attic must get a real floor");
        assertEquals(atticExpected, atticColumns,
                "the attic floor remains wherever no roof or gable closes the row");
        for (BlockIntent intent : attic) {
            assertEquals(roofY, intent.pos().y() + floorY,
                    "the attic floor must sit immediately above the wall top");
            assertEquals("bottom",
                    intent.state().property("type").orElse(""),
                    "the attic floor must be a slab, not a full block");
        }
        for (long column : coveredByRoof) {
            int x = (int) (column >> 32);
            int z = (int) column;
            List<BlockIntent> atRow = new ArrayList<>();
            for (BlockIntent intent : two.intents()) {
                if (intent.pos().right() == x
                        && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == z
                        && intent.pos().y() + floorY == roofY) {
                    atRow.add(intent);
                }
            }
            assertEquals(1, atRow.size(), "one final block at attic row " + x + "," + z);
            assertFalse(atRow.get(0).owner().endsWith(".attic"),
                    "roof or gable must replace the attic slab at " + x + "," + z);
        }
        for (CellSet.Cell hole : holes) {
            assertFalse(atticColumns.contains(key(hole.x(), hole.z())),
                    "the stair void at " + hole.x() + "," + hole.z()
                            + " must stay open through the attic floor");
        }
    }

    @Test
    void roofSurfaceRidgeAndValleyNeverFallBackToFullBlocks() {
        TwoStorey two = twoStorey(StairKind.STRAIGHT);
        int floorY = two.ground().floor().floorY();
        RoofPlan plan = upperRoofPlan(two);
        Map<String, BlockIntent> placed = new HashMap<>();
        for (BlockIntent intent : two.intents()) {
            if (!intent.owner().startsWith("roof.upper")) {
                continue;
            }
            String key = intent.pos().right() + ":" + (intent.pos().y() + floorY)
                    + ":" + (intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
            assertNull(placed.put(key, intent), "one roof intent per cell");
        }

        int ridges = 0;
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : plan.cells().entrySet()) {
            RoofPlan.Column column = entry.getKey();
            RoofPlan.RoofCell cell = entry.getValue();
            String key = column.x() + ":" + cell.y() + ":" + column.z();
            BlockIntent intent = placed.get(key);
            assertNotNull(intent, "missing roof intent at " + key);
            assertTrue(intent.state().property("half").isPresent()
                            || intent.state().property("type").isPresent(),
                    "roof cell " + key + " must be a stair or slab, not a full block");
            if (cell.role() == RoofPlan.Role.RIDGE) {
                ridges++;
                if (cell.owner() != null && cell.owner().ridgeWidth() == 1) {
                    assertEquals("bottom", intent.state().property("type").orElse(""),
                            "an odd ridge is a bottom slab, not a full cube");
                } else {
                    assertEquals("bottom", intent.state().property("half").orElse(""),
                            "an even ridge keeps two stair columns");
                }
            }
            if (cell.role() == RoofPlan.Role.VALLEY) {
                assertEquals("bottom", intent.state().property("half").orElse(""),
                        "the valley must be a stair, not a full cube");
                assertNotNull(cell.facing(), "the valley needs a real slope facing");
            }
        }
        assertTrue(ridges > 0, "the top roof always has a ridge");
    }

    private record TwoStorey(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan doors,
            StairFlight flight,
            UpperFloorPlan upper,
            BuildingShell upperShell,
            List<BlockIntent> intents) {
    }

    @Test
    void stackedRoofKeepsOneSurfaceAtTheEave() {
        CellSet shape = CellSet.of(new RectInt(0, 10, 0, 6), new RectInt(6, 14, 2, 10));
        List<BlockIntent> out = new ArrayList<>();
        HouseBlockPlanner.addTopRoof(out, shape, CellSet.of(), FLOOR_Y + 1, FLOOR_Y,
                PALETTE, NORTH, "roof", CellSet.of());

        List<Integer> atColumn = new ArrayList<>();
        for (BlockIntent intent : out) {
            if (intent.pos().right() == -1
                    && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == 0) {
                atColumn.add(intent.pos().y() + FLOOR_Y);
            }
        }
        assertEquals(List.of(66), atColumn,
                "the expanded gable end keeps one continuous surface, got " + atColumn);

        List<Integer> ridgeColumn = new ArrayList<>();
        for (BlockIntent intent : out) {
            if (intent.pos().right() == -1
                    && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == 2) {
                ridgeColumn.add(intent.pos().y() + FLOOR_Y);
            }
        }
        assertEquals(List.of(68), ridgeColumn,
                "the expanded ridge column keeps one surface layer, got " + ridgeColumn);

        List<Integer> stackedColumn = new ArrayList<>();
        for (BlockIntent intent : out) {
            if (intent.pos().right() == 5
                    && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == 4
                    && intent.owner().equals("roof")
                    && (intent.state().id().equals(PALETTE.roofStairs().id())
                    || intent.state().id().equals(PALETTE.roofSlab().id()))) {
                stackedColumn.add(intent.pos().y() + FLOOR_Y);
            }
        }
        stackedColumn.sort(null);
        assertEquals(1, stackedColumn.size(),
                "one eave layer, not a second stacked stair row, got "
                        + stackedColumn);
        assertTrue(stackedColumn.get(0) >= 66 && stackedColumn.get(0) <= 68,
                "the single surface stays on the slope, got " + stackedColumn);
    }

    @Test
    void tinyFlatFootprintIsClosedByStairsAtTheRoofBase() {
        CellSet flat = CellSet.of(new RectInt(0, 2, 0, 2));
        List<BlockIntent> out = new ArrayList<>();
        HouseBlockPlanner.addRoofPlan(out,
                HouseBlockPlanner.topRoofPlanRectangular(flat, FLOOR_Y + 1,
                        CellSet.of(), 0L),
                PALETTE, NORTH, "roof", FLOOR_Y);

        // The expanded union is a gable. Its overhanging eave column is not
        // wall infill; the column on the wall plane is the corner post.
        assertNull(findIntent(out, 0, 0, -1),
                "the eave overhang must not be filled as gable wall");
        BlockIntent endPost = findIntent(out, 0, 0, 0);
        assertNotNull(endPost, "the gable end must close down to the wall top");
        assertEquals(PALETTE.cornerPost().id(), endPost.state().id(),
                "the gable edge is a corner post, not wall infill");
        BlockIntent north = findIntent(out, 0, 1, -1);
        assertNotNull(north, "the expanded north ring must be covered");
        assertEquals(PALETTE.roofStairs().id(), north.state().id(),
                "the expanded north eave is a slope stair, not a wall-top slab");
        assertNotNull(north.state().property("facing").orElse(null),
                "the eave stair carries a facing");

        assertNull(findIntent(out, -1, 0, 0));
        BlockIntent west = null;
        for (int localY = 0; localY <= 4 && west == null; localY++) {
            west = findIntent(out, -1, localY, 0);
        }
        assertNotNull(west, "the expanded west ring must be covered");
        assertEquals(PALETTE.roofStairs().id(), west.state().id(),
                "a two-wide ridge emits stairs, not a slab");
        assertNotNull(west.state().property("facing").orElse(null));

    }

    private static boolean near(CellSet cells, int x, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (cells.contains(x + dx, z + dz)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static BlockIntent findIntent(
            List<BlockIntent> intents, int x, int localY, int z) {
        for (BlockIntent intent : intents) {
            if (intent.pos().right() == x
                    && intent.pos().y() == localY
                    && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == z) {
                return intent;
            }
        }
        return null;
    }
    /**
     * The 2F may use the whole 125% ground projection, not just the cells inside
     * the 1F ring. Deeply projecting rooms stand on four inset corner columns,
     * and the exposed part of the ground projection becomes one terrace with a
     * railing and a door.
     */
    @Test
    void upperStoreyUsesTheExpandedProjectionWithOneTerrace() {
        for (long seed : new long[] {3L, 12L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed, new GridPos(0, 64, 0),
                            Direction.NORTH, new PlainsStyleProfile()));
            UpperFloorPlan upper = assembly.upper().orElseThrow(
                    () -> new AssertionError("seed " + seed + " must build two storeys"));
            BuildingShell groundShell = assembly.groundShell();
            BuildingShell upperShell = assembly.upperShell().orElseThrow();
            CellSet ground = groundShell.structuralCells();
            CellSet overhang = UpperSupport.overhangCells(assembly.ground(), groundShell);
            CellSet allowed = ground.union(overhang);

            assertTrue(upperShell.structuralCells().difference(ground).difference(allowed).isEmpty(),
                    "seed " + seed + " leaves the 125% projection");
            assertTrue(overhang.size() <= Math.ceil(ground.size() * 0.25),
                    "seed " + seed + " overhang exceeds the 25% area cap: " + overhang.size()
                            + " of " + ground.size());
            for (RoomPlan room : upper.rooms().rooms()) {
                assertTrue(room.cells().difference(allowed).isEmpty(),
                        "seed " + seed + " room " + room.id() + " leaves the 125% projection");
            }

            CellSet groundLiving = assembly.ground().floor().rooms().stream()
                    .filter(room -> "living".equals(room.id()))
                    .map(RoomPlan::cells).findFirst().orElseThrow();
            CellSet upperLiving = upper.rooms().rooms().stream()
                    .filter(room -> "upper_living".equals(room.id()))
                    .map(RoomPlan::cells).findFirst().orElseThrow();
            assertTrue(upperLiving.difference(groundLiving).isEmpty(),
                    "seed " + seed + " upper living must sit inside the ground living room");
            assertTrue(upperLiving.size() >= Math.ceil(groundLiving.size() * 0.75),
                    "seed " + seed + " upper living must keep most of the ground living room: "
                            + upperLiving.size() + " of " + groundLiving.size());

            CellSet deepCorners = CellSet.builder().build();
            int deepRooms = 0;
            for (RoomPlan room : upper.rooms().rooms()) {
                CellSet outside = room.cells().difference(ground);
                if (outside.isEmpty() || projectionDepth(outside, ground) < 3) {
                    continue;
                }
                deepRooms++;
                deepCorners = deepCorners.union(room.cornerPostCells());
            }
            assertTrue(deepRooms > 0,
                    "seed " + seed + " needs a room projecting at least three cells");

            CellSet support = HouseBlockPlanner.supportColumns(upper, groundShell);
            assertFalse(support.isEmpty(), "seed " + seed + " deep projection needs columns");
            assertTrue(support.difference(deepCorners).isEmpty(),
                    "seed " + seed + " support columns must sit on a deep room's corner posts: "
                            + describe(support.difference(deepCorners)));
            assertTrue(support.intersection(upper.floorCells()).isEmpty(),
                    "seed " + seed + " support column stands in an upper room");
            assertTrue(support.intersection(groundShell.floorCells()).isEmpty(),
                    "seed " + seed + " support column stands in a ground room");

            int floorY = assembly.ground().floor().floorY();
            int beamY = upper.floorY() - 1 - floorY;
            Map<Long, Map<Integer, Set<String>>> owners = new HashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                owners.computeIfAbsent(key(intent.pos().right(),
                                intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET),
                        ignored -> new HashMap<>())
                        .computeIfAbsent(intent.pos().y(), ignored -> new HashSet<>())
                        .add(intent.owner());
            }
            for (CellSet.Cell cell : support) {
                Map<Integer, Set<String>> column = owners.get(key(cell.x(), cell.z()));
                assertNotNull(column, "seed " + seed + " support column has no blocks");
                for (int y = 0; y < beamY; y++) {
                    assertTrue(column.getOrDefault(y, Set.of()).contains("support.post"),
                            "seed " + seed + " support column breaks at ("
                                    + cell.x() + ", " + (y + floorY) + ", " + cell.z() + ")");
                }
            }

            CellSet exposed = ground.difference(upperShell.structuralCells());
            CellSet deck = CellSet.builder().build();
            int railings = 0;
            int terraceDoors = 0;
            int lowerRoof = 0;
            Map<LocalPos, BlockIntent> finalIntents = new HashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                finalIntents.put(intent.pos(), intent);
                int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                if ("roof.terrace".equals(intent.owner())) {
                    deck = deck.union(CellSet.of(new RectInt(
                            intent.pos().right(), intent.pos().right() + 1, z, z + 1)));
                } else if ("roof.terrace.railing".equals(intent.owner())) {
                    railings++;
                    assertEquals(PALETTE.fence().id(), intent.state().id(),
                            "seed " + seed + " terrace rail must be a fence run");
                } else if ("door.terrace".equals(intent.owner())) {
                    terraceDoors++;
                } else if ("roof.lower".equals(intent.owner())) {
                    lowerRoof++;
                    assertFalse(PALETTE.roof().id().equals(intent.state().id()),
                            "seed " + seed + " 1F roof must not be a full block deck");
                    assertTrue(!upperShell.structuralCells().contains(
                                    intent.pos().right(), z),
                            "seed " + seed + " 1F roof grows through the upper storey");
                }
            }
            assertTrue(lowerRoof > 0, "seed " + seed + " exposed ground needs a pitched roof");
            for (BlockIntent intent : assembly.plan().localIntents()) {
                if (!"roof.terrace.railing".equals(intent.owner())) {
                    continue;
                }
                BlockIntent replaced = finalIntents.get(intent.pos());
                assertEquals("roof.terrace.railing", replaced.owner(),
                        "seed " + seed + " railing replaced a wall or roof at "
                                + intent.pos());
            }
            assertFalse(deck.isEmpty(), "seed " + seed + " needs one terrace");
            assertTrue(deck.difference(exposed).isEmpty(),
                    "seed " + seed + " terrace covers upper rooms or other ground structure");
            assertTrue(deck.difference(allowed).isEmpty(),
                    "seed " + seed + " terrace leaves the 125% projection");
            assertTrue(railings > 0, "seed " + seed + " terrace needs a railing");
            assertTrue(terraceDoors >= 2, "seed " + seed + " terrace needs a double door");
        }
    }

    /**
     * Every beam is a real column: the overhanging 2F projection must not rest
     * on a beam that hangs in the air. A missing post here is the seesaw hole a
     * player sees from below.
     */
    @Test
    void everySupportBeamCarriesItsPostFromTheFoundationToTheFloorAbove() {
        for (long seed : new long[] {3L, 12L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                    "residential", "plains", seed, new GridPos(0, 64, 0),
                    Direction.NORTH, new PlainsStyleProfile()));
            List<BlockIntent> intents = assembly.plan().localIntents();
            Map<Long, Map<Integer, Set<String>>> owners = ownersByColumn(intents);
            Set<Long> beams = planColumnsOf(intents, "support.beam");
            int floorY = assembly.ground().floor().floorY();
            int relUpper = assembly.flight().orElseThrow().upperY() - floorY;
            assertFalse(beams.isEmpty(), "seed " + seed + " builds no support beams");
            for (long column : beams) {
                Map<Integer, Set<String>> rows = owners.getOrDefault(column, Map.of());
                assertTrue(rows.getOrDefault(relUpper - 1, Set.of()).contains("support.beam"),
                        "seed " + seed + " has no beam row at " + describeColumn(column));
                for (int y = 0; y < relUpper - 1; y++) {
                    Set<String> row = rows.getOrDefault(y, Set.of());
                    assertTrue(row.contains("support.post"),
                            "seed " + seed + " support beam at " + describeColumn(column)
                                    + " stops on air at y=" + (y + floorY) + ": " + row);
                    assertTrue(row.stream().noneMatch(owner -> owner.startsWith("floor.")),
                            "seed " + seed + " support post pierces a slab at "
                                    + describeColumn(column) + " y=" + (y + floorY));
                }
                assertTrue(rows.containsKey(relUpper),
                        "seed " + seed + " support beam at " + describeColumn(column)
                                + " carries nothing on the upper floor");
            }
        }
    }

    /**
     * The railing has to stand on the deck it guards, not on the roof plane one
     * cell outside it, and the door must keep a gap it can be walked through.
     */
    @Test
    void terraceRailingsStandOnTheDeckAndLeaveTheDoorOpen() {
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                "residential", "plains", 3L, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile()));
        List<BlockIntent> intents = assembly.plan().localIntents();
        Map<Long, Map<Integer, Set<String>>> owners = ownersByColumn(intents);
        Set<Long> railings = planColumnsOf(intents, "roof.terrace.railing");
        Set<Long> deck = planColumnsOf(intents, "roof.terrace");
        Set<Long> doors = planColumnsOf(intents, "door.terrace");
        int relUpper = assembly.flight().orElseThrow().upperY()
                - assembly.ground().floor().floorY();
        assertFalse(railings.isEmpty(), "the terrace must be fenced");
        assertFalse(doors.isEmpty(), "the terrace must be reachable");
        for (long column : railings) {
            Set<String> below = owners.getOrDefault(column, Map.of())
                    .getOrDefault(relUpper, Set.of());
            assertTrue(below.contains("roof.terrace"),
                    "railing at " + describeColumn(column) + " stands on " + below);
        }
        for (long door : doors) {
            assertTrue(minChebyshev(xOf(door), zOf(door), deck) == 1,
                    "terrace door at " + describeColumn(door) + " does not open onto the deck");
            assertTrue(minChebyshev(xOf(door), zOf(door), railings) > 1,
                    "railing blocks the terrace door at " + describeColumn(door));
        }
    }

    /**
     * The ground storey carries one continuous surface on the wall top: a stair
     * lip where the roof faces open air and a slab cover everywhere else. Wall
     * blocks or a second roof row here are the band the player sees from outside.
     */
    /**
     * The 1F roof is a rectangular hip: its outer row sits one cell below the
     * upper slab, its stair heights climb inward, and every exposed column is
     * either roofed, deck, or shaded by a higher roof rim.
     */
    @Test
    void theGroundStoreyRoofClimbsFromTheWallTopToTheUpperWall() {
        for (long seed : new long[] {3L, 12L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                    "residential", "plains", seed, new GridPos(0, 64, 0),
                    Direction.NORTH, new PlainsStyleProfile()));
            List<BlockIntent> intents = assembly.plan().localIntents();
            int floorY = assembly.ground().floor().floorY();
            int storey = assembly.flight().orElseThrow().upperY() - floorY;
            List<BlockIntent> roof = owner(intents, "roof.lower");
            assertFalse(roof.isEmpty(), "seed " + seed + " writes no ground storey roof");
            Set<Long> columns = new HashSet<>();
            Set<Integer> heights = new HashSet<>();
            for (BlockIntent intent : roof) {
                long column = key(intent.pos().right(),
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
                assertTrue(intent.state().id().equals(PALETTE.roofStairs().id())
                                || intent.state().id().equals(PALETTE.roofSlab().id()),
                        "seed " + seed + " uses a full block on the 1F slope at "
                                + describeColumn(column) + ": " + intent.state().id());
                assertTrue(columns.add(column),
                        "seed " + seed + " stacks a second block at " + describeColumn(column));
                assertTrue(intent.pos().y() >= storey - 1 && intent.pos().y() <= storey + storey - 2,
                        "seed " + seed + " leaves the slope band at " + describeColumn(column)
                                + ": y=" + (intent.pos().y() + floorY));
                if (intent.state().id().equals(PALETTE.roofStairs().id())) {
                    heights.add(intent.pos().y());
                }
            }
            assertTrue(heights.size() >= 2,
                    "seed " + seed + " lays a flat ground roof: heights " + heights);
            assertTrue(owner(intents, "roof.lower.attic").isEmpty(),
                    "seed " + seed + " keeps an attic slab under the ground roof");
            CellSet exposed = assembly.groundShell().structuralCells()
                    .difference(assembly.upperShell().orElseThrow().structuralCells());
            Set<Long> deck = planColumnsOf(intents, "roof.terrace");
            Map<Long, Map<Integer, Set<String>>> owners = ownersByColumn(intents);
            for (CellSet.Cell cell : exposed) {
                long column = key(cell.x(), cell.z());
                assertTrue(columns.contains(column) || deck.contains(column)
                                || hasBlockAtOrAbove(owners, cell.x(), cell.z(),
                                        storey - 1),
                        "seed " + seed + " leaves exposed column " + describeColumn(column)
                                + " uncovered");
            }
        }
    }

    /**
     * A 2F window may only open where its row still faces air after the 1F apron
     * is built: the apron climbs into the 2F wall, so a pane over it would look
     * into a roof block instead of open sky.
     */
    @Test
    void upperStoreyWindowsNeverLookIntoTheGroundStoreyRoof() {
        int placed = 0;
        for (long seed : new long[] {3L, 12L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                    "residential", "plains", seed, new GridPos(0, 64, 0),
                    Direction.NORTH, new PlainsStyleProfile()));
            List<BlockIntent> intents = assembly.plan().localIntents();
            int floorY = assembly.ground().floor().floorY();
            int relUpper = assembly.flight().orElseThrow().upperY() - floorY;
            Map<Long, Map<Integer, String>> cells = new HashMap<>();
            for (BlockIntent intent : intents) {
                long column = key(intent.pos().right(),
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
                cells.computeIfAbsent(column, ignored -> new HashMap<>())
                        .put(intent.pos().y(), intent.owner());
            }
            Map<Long, Integer> roofTop = new HashMap<>();
            for (BlockIntent intent : owner(intents, "roof.lower")) {
                long column = key(intent.pos().right(),
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
                roofTop.merge(column, intent.pos().y(), Math::max);
            }
            for (BlockIntent intent : owner(intents, "window")) {
                if (intent.pos().y() < relUpper + 2) {
                    continue;
                }
                placed++;
                long column = key(intent.pos().right(),
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
                boolean open = false;
                for (Side side : Side.values()) {
                    long neighbour = key(xOf(column) + side.dx(), zOf(column) + side.dz());
                    Integer top = roofTop.get(neighbour);
                    assertTrue(top == null || top < intent.pos().y(),
                            "seed " + seed + " buries the window at " + describeColumn(column)
                                    + " y=" + (intent.pos().y() + floorY)
                                    + " under the 1F slope at " + describeColumn(neighbour));
                    Map<Integer, String> row = cells.get(neighbour);
                    if (row == null || !row.containsKey(intent.pos().y())) {
                        open = true;
                    }
                }
                assertTrue(open, "seed " + seed + " window at " + describeColumn(column)
                        + " y=" + (intent.pos().y() + floorY) + " has no open neighbour row");
            }
        }
        assertTrue(placed > 0, "no upper storey window survives the 1F slope");
    }

    private static String describeColumn(long column) {
        return "(" + xOf(column) + "," + zOf(column) + ")";
    }

    private static Direction facingOf(String name) {
        return switch (name) {
            case "east" -> Direction.EAST;
            case "south" -> Direction.SOUTH;
            case "west" -> Direction.WEST;
            default -> Direction.NORTH;
        };
    }

    private static int projectionDepth(CellSet outside, CellSet structural) {
        CellSet reach = structural;
        for (int depth = 1; depth <= 6; depth++) {
            reach = reach.union(ShellBuilder.dilate(reach));
            if (outside.difference(reach).isEmpty()) {
                return depth;
            }
        }
        return 7;
    }

    private static String describe(CellSet cells) {
        StringBuilder out = new StringBuilder();
        for (CellSet.Cell cell : cells) {
            out.append('(').append(cell.x()).append(',').append(cell.z()).append(')');
        }
        return out.toString();
    }

    @Test
    void leanWingWallPlaneStaysWholeWallUnderTheRoof() {
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                "residential", "plains", -8678329067310088068L, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile()));
        Map<Long, Map<Integer, Set<String>>> owners =
                ownersByColumn(assembly.plan().localIntents());
        int[][] wallPlane = {{-1, -2}, {3, -2}};
        for (int[] column : wallPlane) {
            Map<Integer, Set<String>> rows = owners.get(key(column[0], column[1]));
            assertNotNull(rows, "no intents at " + column[0] + "," + column[1]);
            for (int y = 0; y <= 8; y++) {
                Set<String> row = rows.getOrDefault(y, Set.of());
                assertTrue(row.contains("wall"),
                        "gable wall missing at " + column[0] + "," + column[1] + " y=" + y);
                assertFalse(row.contains("roof.upper"),
                        "wing roof owns wall cell at " + column[0] + "," + column[1]
                                + " y=" + y + " owners=" + row);
            }
            assertTrue(rows.getOrDefault(9, Set.of()).contains("wall"),
                    "gable wall must continue to the roof underside at "
                            + column[0] + "," + column[1]);
        }
    }

}