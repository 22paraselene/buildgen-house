package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Room templates own corner materials; stair extensions and overhang supports are separate. */
class HouseBlockPlannerTest {
    private static final Orientation NORTH = Orientation.of(Direction.NORTH);
    private static final MaterialPalette PALETTE = MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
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

    private static TwoStorey twoStorey(StairKind kind, BuildingConfig config) {
        GroundFloorPlan ground = kind == StairKind.SPIRAL
                ? TestPlans.spiral(2L) : TestPlans.straight(4L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = UpperFloorPlanner.plan(
                ground, shell, ground.stair().orElseThrow(), flight, config);
        BuildingShell upperShell = ShellBuilder.buildUpper(upper);
        List<ComponentSetting> components = config.componentIds().stream()
                .map(ComponentSetting::new).toList();
        List<BlockIntent> intents = HouseBlockPlanner.twoFloors(
                ground, shell, doors, upper, upperShell, flight, PALETTE, NORTH,
                components, config, new PlainsStyleProfile());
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

    private static CellSet publicSpaceClear(FloorPlan floor) {
        CellSet clear = CellSet.of();
        for (RoomPlan room : floor.rooms()) {
            if (room.spec().publicSpace()) {
                clear = clear.union(room.cells());
            }
        }
        return clear;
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

    private static Set<Long> templatePosts(GroundFloorPlan ground, FloorPlan floor, int storey) {
        return templatePosts(ground, floor, storey, null);
    }

    private static Set<Long> templatePosts(
            GroundFloorPlan ground, FloorPlan floor, int storey, UpperFloorPlan upper) {
        var config = BuildingBlueprintRegistry.configFor("house");
        var style = com.buildgen.style.StylePackRegistry.defaultPack();
        int floorY = floor.floorY();
        int topY = floorY + ground.program().storeyHeight();
        var overrides = new HashMap<String, RectInt>();
        if (storey == 2) {
            ground.stairRoom().ifPresent(r -> overrides.put("upper_" + r.id(), r.projectionCube()));
        }
        List<BlockIntent> rendered;
        if (storey == 1) {
            rendered = new ArrayList<>(RoomStructureRenderer.renderFloor(config, style, PALETTE, NORTH,
                    floor, storey, floorY, topY, ground.floor().floorY(),
                    config.rules().slabMode(), false, ground.rootSeed(), null,
                    ground.bayPlans(), ground.compositionHosts()));
        } else {
            rendered = new ArrayList<>(RoomStructureRenderer.renderFloor(config, style, PALETTE, NORTH,
                    floor.rooms(), storey, floorY, topY, ground.floor().floorY(),
                    config.rules().slabMode(), false, overrides));
        }
        if (upper != null) {
            CellSet open = upper.stairShaftOpeningCells().union(upper.centerColumn());
            rendered.removeIf(intent -> intent.pos().y() + ground.floor().floorY() == upper.floorY()
                    && open.contains(intent.pos().right(),
                            intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
        }
        return planColumnsOf(rendered, storey == 1 ? "corner.post" : "corner.post.upper");
    }

    /** Columns that the real gate pass deliberately clears, including both approaches. */
    private static CellSet hallClearedColumns(DoorPlan doors) {
        CellSet cleared = CellSet.of();
        for (HallOpening opening : doors.hallOpenings()) {
            cleared = cleared.union(opening.columns());
            for (CellSet.Cell cell : opening.columns()) {
                for (int sign : new int[]{-1, 1}) {
                    int x = cell.x() + sign * opening.normal().dx();
                    int z = cell.z() + sign * opening.normal().dz();
                    cleared = cleared.union(CellSet.of(new RectInt(x, x + 1, z, z + 1)));
                }
            }
        }
        return cleared;
    }

    /** Force the existing double-room profile without changing production weights. */
    private static BuildingConfig doubleRoomDoorConfig() {
        try (var input = HouseBlockPlannerTest.class.getResourceAsStream(
                "/buildgen/configs/building/residential/house.json")) {
            JsonObject root = JsonParser.parseString(new String(
                    input.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject doubleRule = new JsonObject();
            doubleRule.addProperty("profile", DoorProfile.ROOM_DOUBLE.id());
            doubleRule.addProperty("weight", 100);
            JsonArray roomRules = new JsonArray();
            roomRules.add(doubleRule);
            root.getAsJsonObject("doors").add("room", roomRules);
            return ConfigLoader.parseBuilding(root.toString());
        } catch (java.io.IOException failure) {
            throw new AssertionError(failure);
        }
    }

    /**
     * Every door column in plan space: primary wall and head cells plus any
     * second leaf a wide door adds. Posts and windows must stay off this set.
     */
    private static Set<Long> doorColumns(
            FloorPlan floor, BuildingShell shell, DoorPlan doors, long seed) {
        CellSet baseDoorCells = doors.doorWallCells().union(doors.doorHeadCells());
        DoorVariantPlanner.Plan variants = DoorVariantPlanner.planGround(
                floor, shell, doors, seed,
                HouseBlockPlanner.plannedCornerPosts(floor).difference(baseDoorCells));
        Set<Long> keys = new HashSet<>(planCells(baseDoorCells));
        keys.addAll(planCells(variants.extraLeafCells()));
        return keys;
    }

    private static Set<Long> doorColumns(HouseGenerator.HouseAssembly assembly) {
        return doorColumns(assembly.ground().floor(), assembly.groundShell(),
                assembly.doors(), assembly.ground().rootSeed());
    }

    private static Set<Long> planColumnsOf(List<BlockIntent> intents, String owner) {
        Set<Long> keys = new HashSet<>();
        for (BlockIntent intent : owner(intents, owner)) {
            if (owner.startsWith("corner.post") && !isVerticalPost(intent)) {
                continue;
            }
            keys.add(key(intent.pos().right(),
                    intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
        }
        return keys;
    }

    /**
     * Structural corner posts are vertical logs. The unified room renderer also
     * emits horizontal log beams with a corner.post* owner (axis=x/z); those are
     * roof/slab joinery, not post columns.
     */
    private static boolean isVerticalPost(BlockIntent intent) {
        return intent.owner().startsWith("corner.post")
                && PALETTE.cornerPost().id().equals(intent.state().id())
                && (intent.state().properties().isEmpty()
                        || "y".equals(intent.state().property("axis").orElse("")));
    }

    /** Winner per position using the compiler's priority precedence. */
    private static List<BlockIntent> visibleIntents(List<BlockIntent> intents) {
        return List.copyOf(ComponentWorld.of(intents, FLOOR_Y).values());
    }

    private static List<BlockIntent> owner(List<BlockIntent> intents, String owner) {
        return intents.stream().filter(intent -> intent.owner().equals(owner)).toList();
    }

    private static List<BlockIntent> windowPanes(List<BlockIntent> intents) {
        return owner(intents, "component.windows").stream()
                .filter(intent -> isGlassPaneFamily(intent.state().id()))
                .toList();
    }

    /** Plain or coloured (stained) glass pane family resolved by the style GLASS_PANE slot. */
    private static boolean isGlassPaneFamily(String blockId) {
        int colon = blockId.indexOf(':');
        String path = colon >= 0 ? blockId.substring(colon + 1) : blockId;
        return path.equals("glass_pane") || path.endsWith("_glass_pane");
    }



    @Test
    void templatePostsAndGeometricRoomCornersAreDistinct() {
        for (int level = 0; level < 2; level++) {
            TwoStorey two = twoStorey(StairKind.STRAIGHT);
            FloorPlan floor = level == 0 ? two.ground().floor() : two.upper().rooms();
            Set<Long> placed = planColumnsOf(two.intents(),
                    level == 0 ? "corner.post" : "corner.post.upper");
            Set<Long> clear = planCells(floor.floorCells());
            assertFalse(placed.isEmpty(), "a house always has corner posts");
            Set<Long> expected = templatePosts(two.ground(), floor, level + 1,
                    level == 0 ? null : two.upper());
            expected.removeAll(level == 0
                    ? doorColumns(two.ground().floor(), two.groundShell(),
                            two.doors(), two.ground().rootSeed())
                    : Set.of());
            if (level == 0) {
                expected.removeAll(planCells(publicSpaceClear(floor)));
                assertTrue(java.util.Collections.disjoint(placed,
                                planCells(publicSpaceClear(floor))),
                        "1F posts must not stand inside public-space clear cells");
            }
            if (level == 1) {
                expected.removeAll(stairVoidColumns(two.ground()));
                CellSet stairVoid = stairVoidCells(two.ground());
                two.ground().floor().roomById("stair_room").ifPresent(stair ->
                        expected.addAll(planCells(stair.cornerPostCells()
                                .difference(two.upperShell().floorCells())
                                .difference(stairVoid))));
            }
            if (level == 1) {
                assertTrue(java.util.Collections.disjoint(placed, clear),
                        "2F posts must not stand on indoor floor");
                expected.removeAll(clear);
            }
            assertEquals(expected, placed,
                    (level == 0 ? "1F" : "2F") + " posts follow the resolved room templates");
            for (RoomPlan room : floor.rooms()) {
                RectInt bounds = room.bounds().orElseThrow();
                if (room.cells().size() == bounds.width() * bounds.height()) {
                    assertTrue(planCells(room.cornerPostCells())
                                    .containsAll(outerCornersOf(bounds)),
                            "room " + room.id() + " must carry all four outer corners");
                }
            }
            for (RoomPlan room : floor.rooms()) {
                CellSet allowedCorners = room.wholeShapeCorners()
                        ? RoomPlan.convexCornerCellsOf(room.cells()) : RoomPlan.cornerCellsOf(room.cells());
                for (CellSet.Cell corner : room.cornerPostCells()) {
                    int x = corner.x();
                    int z = corner.z();
                    assertTrue(allowedCorners.contains(x, z),
                            "room " + room.id() + " wrote a post outside its convex corners at "
                                    + x + "," + z);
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

        List<BlockIntent> visible = visibleIntents(two.intents());
        List<BlockIntent> groundPosts = owner(visible, "corner.post").stream()
                .filter(HouseBlockPlannerTest::isVerticalPost).toList();
        List<BlockIntent> upperPosts = owner(visible, "corner.post.upper").stream()
                .filter(HouseBlockPlannerTest::isVerticalPost).toList();
        assertFalse(groundPosts.isEmpty());
        assertFalse(upperPosts.isEmpty());

        int groundTop = Integer.MIN_VALUE;
        for (BlockIntent post : groundPosts) {
            int y = post.pos().y() + floorY;
            assertTrue(y >= floorY && y <= upperY, "1F post at y=" + y + " leaves its storey");
            assertTrue(isVerticalPost(post), "1F corner post state: " + post.state());
            groundTop = Math.max(groundTop, y);
        }
        assertEquals(upperY - 1, groundTop,
                "1F structural posts stop under the ceiling-skin row owned by ceiling.post");

        int upperBottom = Integer.MAX_VALUE;
        for (BlockIntent post : upperPosts) {
            int y = post.pos().y() + floorY;
            int x = post.pos().right();
            int z = post.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            boolean onSlab = two.upperShell().floorCells().contains(x, z)
                    || two.upperShell().wallCells().contains(x, z);
            assertTrue(y >= (onSlab ? upperY + 1 : upperY) && y < upperY + storey,
                    "2F post at " + x + "," + z + " y=" + y + " leaves its storey");
            assertTrue(isVerticalPost(post), "2F corner post state: " + post.state());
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
            Set<Long> upperCorners = templatePosts(two.ground(), two.upper().rooms(), 2, two.upper());
            CellSet stairVoid = stairVoidCells(two.ground());
            two.ground().floor().roomById("stair_room").ifPresent(stair ->
                    upperCorners.addAll(planCells(stair.cornerPostCells()
                            .difference(two.upperShell().floorCells())
                            .difference(stairVoid))));
            assertEquals(upperCorners, upperPosts, "upper posts must follow template and stair frame");
        }
    }

    @Test
    void windowsStartAboveTheStandingRow() {
        List<BlockIntent> intents = singleStorey();
        List<BlockIntent> windows = windowPanes(intents);
        assertFalse(windows.isEmpty(), "the seeded roll must keep at least one window");

        Map<Long, List<Integer>> rows = new HashMap<>();
        for (BlockIntent window : windows) {
            assertTrue(isGlassPaneFamily(window.state().id()),
                    "window glass comes from the style GLASS_PANE slot: " + window.state().id());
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
        List<BlockIntent> upperOnly = windowPanes(upperHouse.plan().localIntents()).stream()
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
        for (BlockIntent window : windowPanes(two.intents())) {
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
        List<BlockIntent> windows = windowPanes(singleStorey());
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
        var world = ComponentWorld.of(two.intents(), two.ground().floor().floorY());
        var visible = List.copyOf(world.values());
        int height = two.ground().program().storeyHeight();
        Set<Long> groundDoors = columns(world.doorColumns(two.ground().floor().floorY(), upperY));
        Set<Long> upperDoors = columns(world.doorColumns(upperY, upperY + height));
        assertFalse(groundDoors.isEmpty());
        assertFalse(upperDoors.isEmpty());
        Set<Long> groundPosts = planColumnsOf(visible, "corner.post");
        Set<Long> upperPosts = planColumnsOf(visible, "corner.post.upper");
        List<BlockIntent> windows = windowPanes(visible);
        assertFalse(windows.isEmpty());
        for (BlockIntent window : windows) {
            int x = window.pos().right();
            int z = window.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            boolean upper = window.pos().y() + FLOOR_Y >= upperY;
            Set<Long> doors = upper ? upperDoors : groundDoors;
            Set<Long> posts = upper ? upperPosts : groundPosts;
            assertTrue(minChebyshev(x, z, doors) >= 2,
                    "window " + x + "," + z + " touches a doorway");
            assertTrue(minChebyshev(x, z, posts) >= 2,
                    "window " + x + "," + z + (upper ? " (upper)" : " (ground)")
                            + " touches a corner post; nearest="
                            + posts.stream()
                                    .min(java.util.Comparator.comparingLong(post ->
                                            Math.max(Math.abs(x - xOf(post)),
                                                    Math.abs(z - zOf(post)))))
                                    .map(post -> xOf(post) + "," + zOf(post))
                                    .orElse("none"));
        }
    }

    /**
     * Every door keeps the wall row under it (the threshold) and the wall row
     * above its upper half (the lintel), so a doorway never leaves a hollow
     * frame regardless of single or double leaves.
     */
    @Test
    void doorLeavesKeepAThresholdBelowAndALintelAbove() {
        TwoStorey two = twoStorey(StairKind.STRAIGHT);
        Map<Long, Map<Integer, Set<String>>> owners = ownersByColumn(two.intents());
        int upperY = two.flight().upperY();
        int relUpper = upperY - two.ground().floor().floorY();
        int checked = 0;
        for (BlockIntent intent : two.intents()) {
            if (!intent.owner().startsWith("door.")
                    || intent.owner().equals("door.terrace")) {
                continue;
            }
            if (!"lower".equals(intent.state().property("half").orElse(""))) {
                continue;
            }
            long column = key(intent.pos().right(),
                    intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
            int row = intent.pos().y();
            // An upper door sits on the 2F slab, not on a wall threshold; only
            // ground doors have a wall row under the lower leaf.
            if (row >= relUpper) {
                continue;
            }
            Map<Integer, Set<String>> rows = owners.get(column);
            assertNotNull(rows);
            assertTrue(rows.getOrDefault(row - 1, Set.of()).contains("wall"),
                    "door at " + column + " lost its threshold wall row " + (row - 1)
                            + "; owners=" + rows.getOrDefault(row - 1, Set.of())
                            + "; wallCell=" + two.groundShell().wallCells()
                                    .contains(xOf(column),
                                            zOf(column) - HouseBlockPlanner.FORWARD_OFFSET));
            assertTrue(rows.getOrDefault(row + 2, Set.of()).contains("wall"),
                    "door at " + column + " lost its lintel wall row " + (row + 2));
            checked++;
        }
        assertTrue(checked >= 2, "no door leaf checked: " + checked);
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
        RoomPlan north = new RoomPlan("north", new RoomSpec(RoomType.CORRIDOR, 1, 1), true,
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
    void roomCornerPostsAreWrittenAtCommitAndFollowTheCarvedOutline() {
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
        assertEquals(planCells(RoomPlan.cornerCellsOf(carved.cells())), planCells(carved.cornerPostCells()),
                "carving recomputes posts from the whole remaining outline");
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
            Set<Long> groundCorners = templatePosts(assembly.ground(), ground, 1);
            groundCorners.removeAll(doorColumns(assembly));
            groundCorners.removeAll(planCells(publicSpaceClear(ground)));
            groundCorners.removeAll(planCells(hallClearedColumns(assembly.doors())));
            Set<Long> groundPosts = planColumnsOf(
                    visibleIntents(assembly.plan().localIntents()), "corner.post");
            assertEquals(groundCorners, groundPosts,
                    "seed " + seed + " must only use ground template posts outside doors");
            assertTrue(java.util.Collections.disjoint(groundPosts,
                            planCells(publicSpaceClear(ground))),
                    "seed " + seed + " must keep public clear cells free of corner posts");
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
                Set<Long> upperCorners = templatePosts(assembly.ground(), upper.rooms(), 2, upper);
                upperCorners.addAll(stairRoomUpperCorners(assembly.ground(),
                        assembly.upperShell().orElseThrow()));
                Set<Long> upperPosts = planColumnsOf(assembly.plan().localIntents(),
                        "corner.post.upper");
                assertEquals(upperCorners, upperPosts,
                        "seed " + seed + " must follow upper template and stair frame");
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

    /** Rows of visible vertical corner-post logs only, for post-column continuity. */
    private static Map<Long, Map<Integer, Set<String>>> verticalPostOwnersByColumn(
            List<BlockIntent> intents) {
        Map<Long, Map<Integer, Set<String>>> owners = new HashMap<>();
        for (BlockIntent intent : intents) {
            if (!isVerticalPost(intent)) {
                continue;
            }
            owners.computeIfAbsent(key(intent.pos().right(),
                            intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET),
                    ignored -> new HashMap<>())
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
            Map<Long, Map<Integer, Set<String>>> owners =
                    verticalPostOwnersByColumn(visibleIntents(two.intents()));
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
                int firstUpperRow = rows.entrySet().stream()
                        .filter(row -> row.getValue().contains("corner.post.upper"))
                        .mapToInt(Map.Entry::getKey).min().orElse(relUpper + 1);
                for (int y = firstUpperRow; y < relRoof; y++) {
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
                if (upper && slab) {
                    // The shared slab row belongs to floor/wall and ceiling.post
                    // skin; visible 2F post logs begin on the first open row above.
                    assertFalse(rows.getOrDefault(relUpper, Set.of())
                                    .contains("corner.post.upper"),
                                    kind + " 2F post at " + cx + "," + cz
                                            + " must not replace the floor slab");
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
    void overhangSupportUsesRoomCornersForPostsAndBrackets() {
        TwoStorey two = twoStorey(StairKind.SPIRAL);
        int floorY = two.ground().floor().floorY();
        int upperY = two.flight().upperY();
        int bracketRow = upperY - 1 - floorY;
        var world = ComponentWorld.of(two.intents(), floorY);

        CellSet upperSolid = CsgBuilding.ofUpper(two.upper()).solidXZ();
        CellSet groundStructural = two.groundShell().structuralCells();
        OverhangSupport.Plan plan = OverhangSupport.plan(groundStructural, upperSolid);
        for (RoomPlan room : two.upper().rooms().rooms()) {
            RectInt clear = room.bounds().orElseThrow();
            assertEquals(clear.expand(1), room.projectionCube());
            assertEquals(RoomPlan.cornerCellsOf(room.cells()), room.cornerPostCells());
            assertEquals(RoomCeilingPlan.of(room.cells()), room.ceilingPlan());
            if (room.cells().size() == clear.area()) {
                for (CellSet.Cell cell : CellSet.of(room.projectionCube())) {
                    assertTrue(upperSolid.contains(cell.x(), cell.z()),
                            "support projection misses the current cube of " + room.id());
                }
            }
        }
        assertFalse(plan.posts().isEmpty(),
                "an unsupported room corner must get a post");
        CellSet supported = two.groundShell().structuralCells();
        for (int i = 0; i < OverhangSupport.SUPPORT_REACH; i++) {
            supported = supported.union(ShellBuilder.dilate(supported));
        }
        for (CellSet.Cell cell : plan.posts()) {
            assertFalse(supported.contains(cell.x(), cell.z()),
                    "a room corner within 1F reach needs no post");
            for (int y = 0; y <= bracketRow; y++) {
                BlockIntent post = world.get(new LocalPos(cell.x(), y, cell.z() + HouseBlockPlanner.FORWARD_OFFSET));
                assertNotNull(post, "post column breaks at (" + cell.x() + ", "
                        + (y + floorY) + ", " + cell.z() + ")");
                assertEquals("component.support_posts", post.owner());
            }
            assertTrue(upperSolid.contains(cell.x(), cell.z()),
                    "a post must stand under the 2F projection, got " + cell);
            assertFalse(groundStructural.contains(cell.x(), cell.z()),
                    "a post must stand outside the 1F structure, got " + cell);
        }

        assertFalse(plan.braces().isEmpty(), "corner posts need brackets");
        for (Map.Entry<CellSet.Cell, Direction> brace : plan.braces().entrySet()) {
            CellSet.Cell cell = brace.getKey();
            boolean adjacent = false;
            for (CellSet.Cell post : plan.posts()) {
                if (Math.abs(post.x() - cell.x()) + Math.abs(post.z() - cell.z()) == 1) {
                    adjacent = true;
                    break;
                }
            }
            assertTrue(adjacent, "a bracket must lean against a post, got " + cell);
            BlockIntent intent = world.get(new LocalPos(cell.x(), bracketRow, cell.z() + HouseBlockPlanner.FORWARD_OFFSET));
            assertNotNull(intent, "bracket missing at " + cell);
            assertEquals("component.support_posts", intent.owner());
            assertEquals(PALETTE.roofStairs().id(), intent.state().id(),
                    "support bracket stair uses support_posts glyphSlots.STAIR=ROOF_STAIRS");
            assertEquals("top", intent.state().property("half").orElse(""));
        }

        List<BlockIntent> ring = owner(two.intents(), "support.beam");
        assertTrue(ring.isEmpty(), "support posts own the overhang edge, not a separate ring");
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
                        // The attic ladder opens the ceiling on its own column.
                        assertTrue(isCeiling(above.owner())
                                        || above.owner().startsWith("component.attic_ladder"),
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
                || owner.startsWith("ceiling.")
                || owner.startsWith("component.ceiling_light")
                || owner.startsWith("wall") || owner.startsWith("component.windows")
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
                    -5001817493828578269L, TestPlans.roomyProgram(2),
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
    void upperRoomsUseTheGroundFloorCeilingCap() {
        TwoStorey two = twoStorey(StairKind.STRAIGHT);
        int floorY = two.ground().floor().floorY();
        int roofY = two.upper().rooms().floorY() + 5;
        CellSet shaft = two.upper().stairShaftOpeningCells()
                .union(two.upper().centerColumn());

        assertTrue(owner(two.intents(), "roof.upper.attic").isEmpty(),
                "the attic slab mechanism is gone: the roof must not place a slab");

        int checked = 0;
        java.util.Set<Long> seen = new HashSet<>();
        for (RoomPlan room : two.upper().rooms().rooms()) {
            RoomCeilingPlan ceiling = room.ceilingPlan();
            for (CellSet.Cell cell : ceiling.fill()) {
                if (shaft.contains(cell.x(), cell.z())
                        || !seen.add(key(cell.x(), cell.z()))) {
                    continue;
                }
                List<BlockIntent> atCell = new ArrayList<>();
                for (BlockIntent intent : two.intents()) {
                    if (intent.pos().right() == cell.x()
                            && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET
                                    == cell.z()
                            && intent.pos().y() + floorY == roofY) {
                        atCell.add(intent);
                    }
                }
                assertFalse(atCell.isEmpty(),
                        "the upper room cell " + cell.x() + "," + cell.z()
                                + " has no ceiling block");
                assertTrue(atCell.stream().anyMatch(
                                intent -> intent.owner().startsWith("ceiling.")),
                        "the upper room cell " + cell.x() + "," + cell.z()
                                + " must carry a ceiling block, got " + atCell);
                checked++;
            }
        }
        assertTrue(checked > 20,
                "expected the upper rooms to get a real ceiling, got " + checked);
        for (CellSet.Cell hole : shaft) {
            boolean insideRoomCube = two.upper().rooms().rooms().stream()
                    .anyMatch(room -> room.projectionCube().contains(hole.x(), hole.z()));
            if (!insideRoomCube) {
                continue;
            }
            List<BlockIntent> atCell = new ArrayList<>();
            for (BlockIntent intent : two.intents()) {
                if (intent.pos().right() == hole.x()
                        && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET
                                == hole.z()
                        && intent.pos().y() + floorY == roofY) {
                    atCell.add(intent);
                }
            }
            assertTrue(atCell.stream().anyMatch(
                            intent -> intent.owner().startsWith("ceiling.")),
                    "the upper ceiling over stair void " + hole.x() + "," + hole.z()
                            + " must stay closed");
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
            // Rule 2 makes one full block where two opposite eaves claim the
            // same cell; ridge/valley still may not fall back to a full block.
            assertTrue(intent.state().property("half").isPresent()
                            || intent.state().property("type").isPresent()
                            || cell.role() == RoofPlan.Role.SOLID,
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
        // Current gable closure is a stair run on the slope rows; the old
        // synthetic fixture expected a corner-post log at the floor row.
        BlockIntent gableBase = findIntent(out, 0, 2, 0);
        assertNotNull(gableBase, "the gable end closes with a roof stair on its slope row");
        assertEquals(PALETTE.roofStairs().id(), gableBase.state().id(),
                "the gable edge is a roof stair, not wall infill");
        assertEquals("north", gableBase.state().property("facing").orElse(""));
        assertEquals("bottom", gableBase.state().property("half").orElse(""));
        assertNull(findIntent(out, 0, 0, 0),
                "no separate wall-row log belongs under the roof-only fixture");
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

    @Test
    void oneWidthRidgeEndOverhangsArePlacedAsSlabs() {
        CellSet flat = CellSet.of(new RectInt(0, 5, 0, 6));
        RoofPlan plan = HouseBlockPlanner.topRoofPlanRectangular(flat, FLOOR_Y + 1,
                CellSet.of(), 0L);
        List<BlockIntent> out = new ArrayList<>();
        HouseBlockPlanner.addRoofPlan(out, plan, PALETTE, NORTH, "roof", FLOOR_Y);
        int ridgeX = (int) plan.pieces().get(0).ridgeLine();

        for (RoofPlan.Column column : List.of(
                new RoofPlan.Column(ridgeX, -1), new RoofPlan.Column(ridgeX, 6))) {
            RoofPlan.RoofCell cell = plan.cells().get(column);
            BlockIntent placed = findIntent(out, column.x(), cell.y() - FLOOR_Y, column.z());
            assertNotNull(placed);
            assertEquals(PALETTE.roofSlab().id(), placed.state().id());
            assertEquals("bottom", placed.state().property("type").orElseThrow());
        }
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
     * Every beam is a real column: the overhanging 2F projection must not rest
     * on a beam that hangs in the air. A missing post here is the seesaw hole a
     * player sees from below.
     */
    @Test
    void everySupportPostRunsFromTheFoundationToTheBracketRow() {
        for (long seed : new long[] {3L, 12L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                    "residential", "plains", seed, new GridPos(0, 64, 0),
                    Direction.NORTH, new PlainsStyleProfile()));
            List<BlockIntent> intents = visibleIntents(assembly.plan().localIntents());
            Map<Long, Map<Integer, Set<String>>> owners = ownersByColumn(intents);
            Set<Long> posts = new HashSet<>();
            for (BlockIntent intent : intents) {
                if (intent.owner().equals("component.support_posts")
                        && intent.state().id().equals(PALETTE.cornerPost().id())) {
                    posts.add(key(intent.pos().right(),
                            intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
                }
            }
            int floorY = assembly.ground().floor().floorY();
            int relUpper = assembly.flight().orElseThrow().upperY() - floorY;
            assertFalse(posts.isEmpty(), "seed " + seed + " builds no support posts");
            for (long column : posts) {
                Map<Integer, Set<String>> rows = owners.getOrDefault(column, Map.of());
                for (int y = 0; y < relUpper - 1; y++) {
                    Set<String> row = rows.getOrDefault(y, Set.of());
                    assertTrue(row.contains("component.support_posts"),
                            "seed " + seed + " support post at " + describeColumn(column)
                                    + " stops on air at y=" + (y + floorY) + ": " + row);
                    assertTrue(row.stream().noneMatch(owner -> owner.startsWith("floor.")),
                            "seed " + seed + " support post pierces a slab at "
                                    + describeColumn(column) + " y=" + (y + floorY));
                }
                assertTrue(rows.containsKey(relUpper),
                        "seed " + seed + " support post at " + describeColumn(column)
                                + " carries nothing on the upper floor");
            }
        }
    }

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
            assertTrue(below.contains("roof.terrace")
                            || below.contains("roof.terrace.eave"),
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
            for (BlockIntent intent : owner(intents, "component.windows")) {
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

    /**
     * The lower roof surface is the visible skin of its own columns, so no
     * ceiling frame cell may win at or above the lowest roof-surface cell of a
     * column: a beam or an upside-down stair there reads as a horizontal log
     * over the eave with the roof stairs interleaved between logs. A ceiling
     * strictly below the surface is the room's own ceiling and stays.
     */
    @Test
    void noCeilingFrameSurvivesAtOrAboveTheLowerRoofSurface() {
        int exercised = 0;
        for (long seed : new long[] {3L, 4L, 12L, -8678329067310088068L,
                -3666926356359618212L, 6284605438433549558L,
                -857647304325170318L, 4665667935005930965L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(new GenerationContext(
                    "residential", "plains", seed, new GridPos(0, 64, 0),
                    Direction.NORTH, new PlainsStyleProfile()));
            int floorY = assembly.ground().floor().floorY();
            int upperY = assembly.flight().orElseThrow().upperY();
            int relUpper = upperY - floorY;
            int storey = assembly.ground().program().storeyHeight();
            RoofPlan lower = LowerPlatformPlanner.plan(
                    assembly.ground(), assembly.upper().orElseThrow(),
                    assembly.upperShell().orElseThrow(), upperY,
                    StoreyLevels.twoStorey(floorY, upperY, storey).roofBaseY(),
                    assembly.ground().rootSeed()).lowerRoof();
            Map<Long, Integer> foot = new HashMap<>();
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : lower.cells().entrySet()) {
                if (entry.getValue().y() <= upperY) {
                    foot.merge(key(entry.getKey().x(), entry.getKey().z()),
                            entry.getValue().y() - floorY, Math::min);
                }
            }
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry
                    : lower.underRoofs().entrySet()) {
                if (entry.getValue().y() <= upperY) {
                    foot.merge(key(entry.getKey().x(), entry.getKey().z()),
                            entry.getValue().y() - floorY, Math::min);
                }
            }
            Map<Long, Map<Integer, BlockIntent>> winner = new HashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                long column = key(intent.pos().right(),
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET);
                winner.computeIfAbsent(column, ignored -> new HashMap<>())
                        .merge(intent.pos().y(), intent,
                                (a, b) -> a.priority() >= b.priority() ? a : b);
            }
            for (Map.Entry<Long, Integer> entry : foot.entrySet()) {
                Map<Integer, BlockIntent> rows = winner.get(entry.getKey());
                for (int y = entry.getValue(); y <= relUpper && rows != null; y++) {
                    BlockIntent cell = rows.get(y);
                    assertFalse(cell != null && cell.owner().startsWith("ceiling."),
                            "seed " + seed + " keeps " + (cell == null ? "" : cell.owner())
                                    + " at " + describeColumn(entry.getKey()) + " y=" + (y + floorY)
                                    + " while the lower roof surface is at "
                                    + (entry.getValue() + floorY));
                }
                BlockIntent atRow = rows == null ? null : rows.get(relUpper);
                if (atRow != null && atRow.owner().startsWith("roof.lower")) {
                    exercised++;
                }
            }
        }
        assertTrue(exercised > 0,
                "no seed exercises a lower roof surface cell on the ceiling row");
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


    /**
     * A widened door must be two adjacent leaves with one facing and mirrored
     * hinges: hinges on the outer edges, handles meeting on the seam. The plan
     * stage is checked against the built intents, so a widening that forgets the
     * hinge or the second column fails here.
     */
    @Test
    void widenedDoorsFormMirroredPairsInAdjacentColumns() {
        int widened = 0;
        int entryWide = 0;
        int plans = 0;
        for (long seed = 1L; seed <= 12L; seed++) {
            GroundFloorPlan ground;
            try {
                ground = TestPlans.straight(seed, 5);
            } catch (RuntimeException ex) {
                continue;
            }
            BuildingShell shell = ShellBuilder.build(ground);
            DoorPlan doors = DoorPlanner.plan(ground);
            CellSet posts = HouseBlockPlanner.plannedCornerPosts(ground.floor());
            DoorVariantPlanner.Plan variants = DoorVariantPlanner.planGround(
                    ground.floor(), shell, doors, ground.rootSeed(), posts);
            Map<Long, Door> byWall = new HashMap<>();
            for (Door door : doors.doors()) {
                byWall.put(key(door.wallCell().x(), door.wallCell().z()), door);
            }
            List<BlockIntent> intents = HouseBlockPlanner.singleFloor(
                    ground, shell, doors, PALETTE, NORTH);
            plans++;
            for (Map.Entry<GridPos, DoorVariantPlanner.Layout> entry
                    : variants.layouts().entrySet()) {
                Door door = byWall.get(key(entry.getKey().x(), entry.getKey().z()));
                assertNotNull(door, "a variant cell must be a planned door");
                if (!entry.getValue().doubleLeaf()) {
                    continue;
                }
                if (door.kind() == DoorKind.ENTRY) {
                    entryWide++;
                }
                widened++;
                assertEquals(door.wallCell(), entry.getValue().primary(),
                        "a widened door never moves its primary wall cell");
                assertMirroredPair(intents, door.wallCell(), entry.getValue());
            }
        }
        assertTrue(plans >= 8, "too few straight plans generated: " + plans);
        assertTrue(widened > 0, "no door widened in the sample");
        assertTrue(entryWide > 0, "the entry door should widen at least once");
    }

    /** Every widened pair on the upper storey is adjacent, same-facing and mirrored. */
    @Test
    void twoStoreyWidenedDoorsKeepTheMirrorRule() {
        int widenedRooms = 0;
        for (StairKind kind : StairKind.values()) {
            TwoStorey two = twoStorey(kind, doubleRoomDoorConfig());
            Map<String, List<BlockIntent>> upperByOwner = new HashMap<>();
            for (BlockIntent intent : two.intents()) {
                if (intent.pos().y() == two.upper().floorY() + 1 - FLOOR_Y
                        && intent.owner().startsWith("door.")
                        && intent.state().id().endsWith("_door")
                        && "lower".equals(intent.state().property("half").orElse(""))) {
                    upperByOwner
                            .computeIfAbsent(intent.owner(), ignored -> new ArrayList<>())
                            .add(intent);
                }
            }
            for (Map.Entry<String, List<BlockIntent>> entry : upperByOwner.entrySet()) {
                List<BlockIntent> leaves = entry.getValue();
                assertTrue(leaves.size() <= 2,
                        "an upper door has more than two leaves: " + entry.getKey());
                if (leaves.size() != 2) {
                    continue;
                }
                widenedRooms++;
                BlockIntent first = leaves.get(0);
                BlockIntent second = leaves.get(1);
                assertEquals(1,
                        Math.abs(first.pos().right() - second.pos().right())
                                + Math.abs(first.pos().forward() - second.pos().forward()),
                        "upper widened leaves must be adjacent: " + entry.getKey());
                assertEquals(first.state().property("facing"),
                        second.state().property("facing"),
                        "upper widened leaves must face the same way: " + entry.getKey());
                assertNotEquals(first.state().property("hinge").orElse("left"),
                        second.state().property("hinge").orElse("left"),
                        "upper widened leaves must mirror their hinges: " + entry.getKey());
            }
        }
        assertTrue(widenedRooms > 0, "no upper door widened in the fixed test seeds");
    }

    private static void assertMirroredPair(
            List<BlockIntent> intents, GridPos wall, DoorVariantPlanner.Layout layout) {
        GridPos second = layout.second();
        assertNotNull(second, "a widened layout needs a second leaf");
        assertEquals(1, Math.abs(second.x() - wall.x()) + Math.abs(second.z() - wall.z()),
                "second leaf must continue the same wall run");
        assertEquals(!layout.leaves().get(0).rightHinge(), layout.leaves().get(1).rightHinge(),
                "the second leaf mirrors the primary hinge");
        BlockIntent lower = doorLeaf(intents, wall.x(), wall.z(), FLOOR_Y + 1);
        BlockIntent upper = doorLeaf(intents, second.x(), second.z(), FLOOR_Y + 1);
        assertNotNull(lower, "no door leaf at the planned wall cell " + wall);
        assertNotNull(upper, "no door leaf at the widened cell " + second);
        assertEquals(lower.state().property("facing"), upper.state().property("facing"),
                "widened leaves must face the same way");
        assertNotEquals(lower.state().property("hinge").orElse("left"),
                upper.state().property("hinge").orElse("left"),
                "widened leaves must mirror their hinges");
        BlockIntent upperHalfFirst = doorLeaf(intents, wall.x(), wall.z(), FLOOR_Y + 2);
        BlockIntent upperHalfSecond = doorLeaf(intents, second.x(), second.z(), FLOOR_Y + 2);
        assertNotNull(upperHalfFirst, "no upper half at the planned wall cell");
        assertNotNull(upperHalfSecond, "no upper half at the widened cell");
        assertEquals(lower.state().property("hinge"), upperHalfFirst.state().property("hinge"),
                "a leaf keeps one hinge across both halves");
    }

    private static BlockIntent doorLeaf(List<BlockIntent> intents, int x, int z, int y) {
        for (BlockIntent intent : intents) {
            if (intent.pos().right() == x
                    && intent.pos().forward() == z + HouseBlockPlanner.FORWARD_OFFSET
                    && intent.pos().y() == y - FLOOR_Y
                    && intent.owner().startsWith("door.")) {
                return intent;
            }
        }
        return null;
    }




}
