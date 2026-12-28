package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.config.RoomStructureRef;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePack;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** 9-slice room structure scaling, mirroring and 1F/2F fallback. */
class RoomStructureRendererTest {
    @Test
    void edgeTransformsKeepOutwardNormalsAndPatternDirection() {
        for (Side side : Side.values()) {
            var transform = NineSlice.Transform.edge(side);
            assertEquals(Direction.UP, transform.apply(Direction.UP));
            assertEquals(Direction.DOWN, transform.apply(Direction.DOWN));
            assertEquals(Direction.valueOf(side.name()), transform.apply(Direction.NORTH));
            Direction along = side.dx() == 0 ? Direction.EAST : Direction.SOUTH;
            assertEquals(along, transform.apply(Direction.EAST));
            assertEquals(along.getOpposite(), transform.apply(Direction.WEST));
        }
    }

    @Test
    void nineSlicePreservesOuterCellsAndMirrorsRepeatedPatterns() {
        assertScale(1, 0, 0, 0);
        assertScale(4, 0, 1, 2, 3);
        assertScale(5, 0, 2, 2, 4);
        assertScale(3, 0, 1, 0, 1, 1, 0, 1, 0);
        assertScale(4, 0, 1, 2, 3, 0, 3, 2, 1, 0);
    }

    private static void assertScale(int sourceSize, int... expected) {
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], NineSlice.scaleIndex(i, expected.length, sourceSize),
                    "source width " + sourceSize + ", target index " + i);
        }
    }

    private static StylePack styleWith(RoomStructureProfile profile) {
        return styleWith(Map.of(profile.id(), profile));
    }

    private static StylePack styleWith(Map<String, RoomStructureProfile> extra) {
        StylePack plains = ConfigLoader.loadBundledStylePack("plains");
        Map<String, RoomStructureProfile> structures = new HashMap<>(plains.roomStructures());
        structures.putAll(extra);
        return new LoadedStylePack(plains.id(), plains.prototype(), Set.of(),
                plains.material(), plains.components(), structures, plains.specialRooms());
    }

    private static RoomPlan room(String id, RectInt clear) {
        return room(id, clear, "nine_test");
    }

    private static RoomPlan room(String id, RectInt clear, String structureId) {
        return roomCells(id, CellSet.of(clear), structureId);
    }

    private static RoomPlan roomCells(String id, CellSet cells, String structureId) {
        return new RoomPlan(id, new RoomSpec(RoomType.LIVING, 1, 1), true, cells,
                CellSet.of(), Set.of(), RoomPlan.cornerCellsOf(cells), Set.of(),
                RoomCeilingPlan.of(cells), id, 0,
                new RoomStructureRef("rectangle", structureId));
    }

    private static BlockIntent at(List<BlockIntent> intents, int x, int y, int z) {
        for (BlockIntent intent : intents) {
            if (intent.pos().right() == x && intent.pos().y() == y
                    && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == z) {
                return intent;
            }
        }
        return null;
    }

    @Test
    void cornerCropKeepsOuterCellAndEvenCenterDuplicatesFourCells() {
        String json = """
                {"id":"nine_test","base":"WALL","tokens":{
                  "P":"CORNER_POST","W":"WALL","G":"GLASS_PANE"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                   "corner":["P"],"edge":["W"],
                   "center":["WWW","WGW","WWW"]}]}""";
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(json);
        StylePack style = styleWith(profile);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(style, 0L);
        Orientation north = Orientation.of(Direction.NORTH);

        // clear 1x1 -> cube 3x3; 2x2 corner crops to outer 1x1; center 3x3 crops to G.
        RoomPlan small = room("small", new RectInt(1, 2, 1, 2));
        List<BlockIntent> smallOut = RoomStructureRenderer.renderFloor(
                config, style, palette, north, List.of(small), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);
        assertEquals(MaterialSlot.CORNER_POST,
                paletteSlot(palette, at(smallOut, 0, 0, 0).state().id()));
        assertEquals(MaterialSlot.GLASS_PANE,
                paletteSlot(palette, at(smallOut, 1, 0, 1).state().id()));

        // clear 2x2 -> cube 4x4; center region 2x2 duplicates center into 4 cells.
        RoomPlan even = room("even", new RectInt(1, 3, 1, 3));
        List<BlockIntent> evenOut = RoomStructureRenderer.renderFloor(
                config, style, palette, north, List.of(even), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);
        for (int x = 1; x <= 2; x++) {
            for (int z = 1; z <= 2; z++) {
                assertTrue(at(evenOut, x, 0, z) != null);
                assertEquals(MaterialSlot.GLASS_PANE,
                        paletteSlot(palette, at(evenOut, x, 0, z).state().id()));
            }
        }

        // 2F without its own sections copies the 1F definition.
        List<BlockIntent> upperOut = RoomStructureRenderer.renderFloor(
                config, style, palette, north, List.of(small), 2, 69, 74, 64,
                BuildingConfig.SlabMode.CEILING, false);
        assertEquals(MaterialSlot.GLASS_PANE,
                paletteSlot(palette, at(upperOut, 1, 5, 1).state().id()));
    }

    @Test
    void openRoomsHaveNoWallBetweenTheirSharedEdges() {
        String json = """
                {"id":"nine_test","base":"WALL","tokens":{
                  "P":"CORNER_POST","W":"WALL","G":"GLASS_PANE"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                   "corner":["P"],"edge":["W"],"center":["G"]}]}""";
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(json);
        StylePack style = styleWith(profile);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(style, 0L);
        RoomPlan living = room("living", new RectInt(1, 4, 1, 4));
        RoomPlan kitchen = room("kitchen", new RectInt(4, 6, 1, 4));
        List<RoomPlan> rooms = List.of(living, kitchen);
        FloorPlan floor = new FloorPlan(0, 64, CellSet.of(new RectInt(-2, 9, -2, 6)),
                rooms, CellSet.of());

        List<BlockIntent> out = RoomStructureRenderer.renderFloor(
                config, style, palette, Orientation.of(Direction.NORTH), floor.rooms(),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);

        assertTrue(floor.roomById("living").orElseThrow().openRoomIds().contains("kitchen"));
        assertTrue(floor.roomById("kitchen").orElseThrow().openRoomIds().contains("living"));
        for (int y = 1; y <= 4; y++) {
            for (int x = 3; x <= 4; x++) {
                for (int z = 1; z <= 3; z++) {
                    assertTrue(at(out, x, y, z) == null,
                            "open edge must not write a wall at " + x + "," + y + "," + z);
                }
            }
        }
        for (int x = 3; x <= 4; x++) {
            for (int z = 1; z <= 3; z++) {
                assertTrue(at(out, x, 0, z) != null, "open edge keeps its floor");
                assertTrue(at(out, x, 5, z) != null, "open edge keeps its ceiling");
            }
        }
        assertTrue(at(out, 0, 1, 1) != null, "the exterior wall remains");
        assertTrue(at(out, 6, 1, 1) != null, "the opposite exterior wall remains");
    }
    @Test
    void ceilingKeepsHigherPriorityThanUpperFloorEvenInFloorMode() {
        String json = """
                {"id":"nine_test","base":"WALL","tokens":{
                  "A":"FOUNDATION","B":"FLOOR","W":"WALL"},
                 "sections":[
                   {"anchors":["STOREY_1"],"from":"TOP","offset":0,
                    "corner":["W"],"edge":["W"],"center":["A"]},
                   {"anchors":["STOREY_2"],"from":"FLOOR","offset":0,
                    "corner":["W"],"edge":["W"],"center":["B"]}]}""";
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(json);
        StylePack style = styleWith(profile);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(style, 0L);
        Orientation north = Orientation.of(Direction.NORTH);

        List<BlockIntent> ceiling = RoomStructureRenderer.renderFloor(
                config, style, palette, north,
                List.of(room("ground", new RectInt(1, 4, 1, 4))),
                1, 64, 69, 64, BuildingConfig.SlabMode.FLOOR, true);
        List<BlockIntent> upperFloor = RoomStructureRenderer.renderFloor(
                config, style, palette, north,
                List.of(room("upper", new RectInt(1, 4, 1, 4))),
                2, 69, 74, 64, BuildingConfig.SlabMode.FLOOR, false);
        BlockIntent ceilingIntent = at(ceiling, 2, 5, 2);
        BlockIntent floorIntent = at(upperFloor, 2, 5, 2);
        assertTrue(ceilingIntent != null && floorIntent != null);
        assertTrue(ceilingIntent.priority() > floorIntent.priority(),
                "1F ceiling must beat 2F floor: "
                        + ceilingIntent.priority() + " vs " + floorIntent.priority());
    }

    @Test
    void edgeStairTrimMirrorsHorizontallyOnEastWestWithoutFlippingFrontBack() {
        String json = """
                {"id":"nine_test","base":"WALL","tokens":{"W":"WALL"},
                 "glyphSlots":{"STAIR":"STAIRS"},
                 "sections":[{"anchors":["STOREY_2"],"from":"FLOOR","offset":0,
                   "corner":["W"],"edge":["W","⇓"],"center":["."]}]}""";
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(json);
        StylePack style = styleWith(profile);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(style, 0L);
        Orientation north = Orientation.of(Direction.NORTH);

        List<BlockIntent> out = RoomStructureRenderer.renderFloor(
                config, style, palette, north,
                List.of(room("edge", new RectInt(1, 8, 1, 8))),
                2, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        // ⇓ is an inverted (top) stair whose semantic front is TOWARD_WALL under
        // the reversed double-stroke definition; for a
        // top stair the block facing is the semantic direction, so the north edge
        // trims face the room (south) and mirroring only swaps the tangent side.
        assertEquals("south", facing(out, 4, 0, 0), "north edge");
        assertEquals("north", facing(out, 4, 0, 8), "south edge");
        assertEquals("west", facing(out, 0, 0, 4), "west edge");
        assertEquals("east", facing(out, 8, 0, 4), "east edge");
    }

    private static String facing(List<BlockIntent> intents, int x, int y, int z) {
        BlockIntent intent = at(intents, x, y, z);
        assertTrue(intent != null, "missing cell " + x + "," + z);
        return intent.state().property("facing").orElse("");
    }

    @Test
    void centerWorldOptionTilesOnlyTheFirstFloorAcrossRoomsByAbsolutePosition() {
        String json = """
                {"id":"nine_test","center":true,"base":"WALL","tokens":{
                  "A":"FOUNDATION","B":"FLOOR","W":"WALL"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                   "corner":["W"],"edge":["W"],"center":["AB","BA"]}]}""";
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(json);
        assertTrue(profile.centerWorldTiled());
        StylePack style = styleWith(profile);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(style, 0L);
        Orientation north = Orientation.of(Direction.NORTH);

        List<BlockIntent> out = RoomStructureRenderer.renderFloor(
                config, style, palette, north,
                List.of(room("first", new RectInt(1, 4, 1, 4)),
                        room("second", new RectInt(4, 7, 1, 4))),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        for (int x = 1; x <= 6; x++) {
            for (int z = 1; z <= 3; z++) {
                BlockIntent intent = at(out, x, 0, z);
                assertTrue(intent != null, "missing floor cell " + x + "," + z);
                MaterialSlot expected = ((x + z) % 2 == 0)
                        ? MaterialSlot.FOUNDATION : MaterialSlot.FLOOR;
                assertEquals(expected, paletteSlot(palette, intent.state().id()),
                        "floor cell " + x + "," + z);
            }
        }
    }

    @Test
    void thinCubeUsesTheFullCornerTileInsteadOfForcingACenterRow() {
        String json = """
                {"id":"nine_test","base":"WALL","tokens":{
                  "A":"CORNER_POST","B":"GLASS_PANE","C":"FLOOR","D":"FOUNDATION","W":"WALL"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                   "corner":["AB","CD"],"edge":["W"],"center":["."]}]}""";
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(json);
        StylePack style = styleWith(profile);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(style, 0L);
        Orientation north = Orientation.of(Direction.NORTH);

        // Straight stair room clear 9x2 -> cube 11x4; full 2x2 corner tile
        // must keep its second row/column instead of cropping to 1x1.
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(
                config, style, palette, north,
                List.of(room("stair", new RectInt(1, 10, 1, 3))),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        MaterialSlot[] expected = {
            MaterialSlot.CORNER_POST, MaterialSlot.GLASS_PANE,
            MaterialSlot.FLOOR, MaterialSlot.FOUNDATION
        };
        int[] xs = {0, 1, 0, 1};
        int[] zs = {0, 0, 1, 1};
        for (int i = 0; i < xs.length; i++) {
            BlockIntent intent = at(out, xs[i], 0, zs[i]);
            assertTrue(intent != null, "missing corner cell " + xs[i] + "," + zs[i]);
            assertEquals(expected[i],
                    paletteSlot(palette, intent.state().id()),
                    "corner cell " + xs[i] + "," + zs[i]);
        }
        BlockIntent southOuter = at(out, 0, 0, 3);
        assertTrue(southOuter != null);
        assertEquals(MaterialSlot.CORNER_POST,
                paletteSlot(palette, southOuter.state().id()));
    }

    @Test
    void stretchedEdgesAndCenterTileThePatternInsteadOfStretchingTheCenter() {
        String edgeJson = """
                {"id":"nine_test","base":"WALL","tokens":{
                  "A":"CORNER_POST","B":"GLASS_PANE","C":"SLAB",
                  "E":"STAIRS","W":"WALL"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                   "corner":["C"],"edge":["...","ABA","..."],"center":["E"]}]}""";
        StylePack edgeStyle = styleWith(ConfigLoader.parseRoomStructureProfile(edgeJson));
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(edgeStyle, 0L);
        Orientation north = Orientation.of(Direction.NORTH);

        // Odd stretch: ABA over 9 cells must alternate A B A B A B A B A.
        List<BlockIntent> odd = RoomStructureRenderer.renderFloor(
                config, edgeStyle, palette, north,
                List.of(room("odd", new RectInt(1, 10, 1, 2))),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        String expectedOdd = "ABABABABA";
        for (int i = 0; i < expectedOdd.length(); i++) {
            BlockIntent intent = at(odd, 1 + i, 0, 0);
            assertTrue(intent != null, "missing odd edge cell " + i);
            assertEquals(expectedOdd.charAt(i) == 'A' ? MaterialSlot.CORNER_POST
                            : MaterialSlot.GLASS_PANE,
                    paletteSlot(palette, intent.state().id()), "odd edge " + i);
        }

        // Even stretch duplicates the centre point once: ABAB + mirror => ABABBABA.
        List<BlockIntent> even = RoomStructureRenderer.renderFloor(
                config, edgeStyle, palette, north,
                List.of(room("even_edge", new RectInt(1, 9, 1, 2))),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        String expectedEven = "ABABBABA";
        for (int i = 0; i < expectedEven.length(); i++) {
            BlockIntent intent = at(even, 1 + i, 0, 0);
            assertTrue(intent != null, "missing even edge cell " + i);
            assertEquals(expectedEven.charAt(i) == 'A' ? MaterialSlot.CORNER_POST
                            : MaterialSlot.GLASS_PANE,
                    paletteSlot(palette, intent.state().id()), "even edge " + i);
        }

        // Checkerboard centre AB A / BA B / AB A continues alternating when stretched.
        String centerJson = """
                {"id":"nine_test","base":"WALL","tokens":{
                  "A":"CORNER_POST","B":"GLASS_PANE","C":"SLAB","W":"WALL"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                   "corner":["C"],"edge":["W"],
                   "center":["ABA","BAB","ABA"]}]}""";
        StylePack centerStyle = styleWith(ConfigLoader.parseRoomStructureProfile(centerJson));
        var centerPalette = MaterialResolver.resolve(centerStyle, 0L);
        List<BlockIntent> center = RoomStructureRenderer.renderFloor(
                config, centerStyle, centerPalette, north,
                List.of(room("center", new RectInt(1, 6, 1, 6))),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        for (int z = 0; z < 5; z++) {
            for (int x = 0; x < 5; x++) {
                BlockIntent intent = at(center, 1 + x, 0, 1 + z);
                assertTrue(intent != null, "missing center cell " + x + "," + z);
                MaterialSlot slot = (x + z) % 2 == 0
                        ? MaterialSlot.CORNER_POST : MaterialSlot.GLASS_PANE;
                assertEquals(slot, paletteSlot(centerPalette, intent.state().id()),
                        "center " + x + "," + z);
            }
        }
    }

    @Test
    void rectangularEdgeAndCenterTilesLoadAndScaleWithoutBeingSquare() {
        String json = """
                {"id":"nine_test","base":"WALL","tokens":{
                  "A":"CORNER_POST","B":"GLASS_PANE","C":"SLAB","W":"WALL"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                   "corner":["C"],"edge":["...","ABA"],"center":["AB","BA"]}]}""";
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(json);
        assertEquals(2, profile.slices().get(0).edge().height());
        assertEquals(3, profile.slices().get(0).edge().width());
        StylePack style = styleWith(profile);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(style, 0L);
        Orientation north = Orientation.of(Direction.NORTH);

        // clear 5x5 -> cube 7x7; rectangular edge 2x3 must load and the top edge
        // uses its 2-row middle crop ABA stretched over the 5-column middle.
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(
                config, style, palette, north,
                List.of(room("rect", new RectInt(1, 6, 1, 6))),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        String expected = "ABABA";
        for (int i = 0; i < expected.length(); i++) {
            BlockIntent intent = at(out, 1 + i, 0, 0);
            assertTrue(intent != null, "missing rectangular edge cell " + i);
            assertEquals(expected.charAt(i) == 'A' ? MaterialSlot.CORNER_POST
                            : MaterialSlot.GLASS_PANE,
                    paletteSlot(palette, intent.state().id()), "rect edge " + i);
        }
        for (int z = 0; z < 5; z++) {
            for (int x = 0; x < 5; x++) {
                BlockIntent intent = at(out, 1 + x, 0, 1 + z);
                assertTrue(intent != null, "missing rectangular center cell " + x + "," + z);
                MaterialSlot slot = (x + z) % 2 == 0
                        ? MaterialSlot.CORNER_POST : MaterialSlot.GLASS_PANE;
                assertEquals(slot, paletteSlot(palette, intent.state().id()),
                        "rect center " + x + "," + z);
            }
        }
    }

    @Test
    void laterPlacedRoomOwnsOverlappingCeilingCells() {
        RoomStructureProfile low = ConfigLoader.parseRoomStructureProfile("""
                {"id":"low","base":"WALL","tokens":{"A":"FOUNDATION","W":"WALL"},
                 "sections":[{"anchors":["STOREY_1"],"from":"TOP","offset":0,
                   "corner":["A"],"edge":["A"],"center":["A"]}]}""");
        RoomStructureProfile high = ConfigLoader.parseRoomStructureProfile("""
                {"id":"high","base":"WALL","tokens":{"B":"FLOOR","W":"WALL"},
                 "sections":[{"anchors":["STOREY_1"],"from":"TOP","offset":0,
                   "corner":["B"],"edge":["B"],"center":["B"]}]}""");
        StylePack style = styleWith(Map.of("low", low, "high", high));
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(style, 0L);
        Orientation north = Orientation.of(Direction.NORTH);
        // Small earlier room, larger later room; their projection cubes overlap
        // at the ceiling band cell (2,3) which belongs to neither clear set.
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(
                config, style, palette, north,
                List.of(room("first", new RectInt(0, 3, 0, 3), "low"),
                        room("second", new RectInt(3, 7, 3, 7), "high")),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        BlockIntent overlap = at(out, 2, 5, 3);
        assertTrue(overlap != null, "missing overlapping ceiling cell");
        assertEquals(MaterialSlot.FLOOR, paletteSlot(palette, overlap.state().id()),
                "later biting room must replace the earlier ceiling");
    }

    @Test
    void anEarlierExplicitProfileCannotOverrideALaterDefaultRoom() {
        var stone = ConfigLoader.parseRoomStructureProfile("""
                {"id":"stone_test","base":"FOUNDATION","tokens":{"S":"FOUNDATION"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                 "corner":["S"],"edge":["S"],"center":["."]}]}
                """);
        var config = ConfigLoader.loadBundledBuilding("house");
        var style = styleWith(stone);
        var palette = MaterialResolver.resolve(style, 0L);
        var first = room("first", new RectInt(0, 6, 0, 6), "stone_test");
        var second = new RoomPlan("second", new RoomSpec(RoomType.BEDROOM, 2, 2), true,
                CellSet.of(new RectInt(7, 12, 0, 6)), CellSet.of(), Set.of());
        var north = Orientation.of(Direction.NORTH);
        var mode = BuildingConfig.SlabMode.CEILING;
        var both = RoomStructureRenderer.renderFloor(config, style, palette, north,
                List.of(first, second), 1, 64, 69, 64, mode, false);
        var reversed = RoomStructureRenderer.renderFloor(config, style, palette, north,
                List.of(second, first), 1, 64, 69, 64, mode, false);
        var onlySecond = RoomStructureRenderer.renderFloor(config, style, palette, north,
                List.of(second), 1, 64, 69, 64, mode, false);
        for (int y = 0; y <= 5; y++) {
            assertEquals(at(onlySecond, 6, y, 2), at(both, 6, y, 2), "shared row " + y);
            assertEquals(palette.foundation(), at(reversed, 6, y, 2).state());
        }
    }

    @Test
    void solidStoneRoomCornersDoNotAcquireWoodenPostsInBlockPlanner() {
        var stone = ConfigLoader.parseRoomStructureProfile("""
                {"id":"default","base":"WALL","tokens":{"S":"FOUNDATION"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                 "corner":["S"],"edge":["S"],"center":["."]}]}
                """);
        var style = styleWith(stone);
        var config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(style, 0L);
        var program = new RoomProgram(1, List.of(TestPlans.request(RoomType.LIVING, 10, 10)), List.of());
        var ground = GroundFloorPlanner.plan(0L, program, TestPlans.SITE);
        var out = HouseBlockPlanner.singleFloor(ground, ShellBuilder.build(ground), DoorPlanner.plan(ground),
                palette, Orientation.of(Direction.NORTH), List.of(), config, style);
        var corners = ground.floor().roomById("living").orElseThrow().cornerPostCells();
        assertEquals(4, corners.size());
        assertTrue(out.stream().noneMatch(i -> i.owner().startsWith("corner.post")));
        var world = ComponentWorld.of(out, ground.floor().floorY());
        for (var c : corners) {
            assertEquals(palette.foundation(), world.get(new LocalPos(c.x(), 1,
                    c.z() + HouseBlockPlanner.FORWARD_OFFSET)).state());
        }
    }

    @Test
    void ceilingCornerPostStaysBelowRoofPriority() {
        String json = """
                {"id":"nine_test","base":"WALL","tokens":{
                  "P":"CORNER_POST","W":"WALL"},
                 "sections":[
                   {"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                    "corner":["P"],"edge":["W"],"center":["W"]},
                   {"anchors":["STOREY_1"],"from":"TOP","offset":0,
                    "corner":["P"],"edge":["W"],"center":["W"]}]}""";
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(json);
        StylePack style = styleWith(profile);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        var palette = MaterialResolver.resolve(style, 0L);
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(
                config, style, palette, Orientation.of(Direction.NORTH),
                List.of(room("corner", new RectInt(1, 2, 1, 2))),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, true);
        BlockIntent corner = at(out, 0, 5, 0);
        assertTrue(corner != null);
        assertEquals("ceiling.post", corner.owner(),
                "ceiling skin corner log is distinct from structural corner.post columns");
        assertTrue(corner.priority() < HouseBlockPlanner.ROOF_PRIORITY,
                "a roof must be able to replace the 9-slice ceiling corner");
    }

    @Test
    void carvedRoomCeilingTrimFollowsTheBiteWalls() {
        // The older room is carved into an L when a later room takes its
        // top-right corner and the later room's wall band. The older room's
        // cube is still its bounding rectangle, so bbox-anchored 9-slice trim
        // would stop at the old edge instead of the new carve walls.
        CellSet victimCells = CellSet.of(new RectInt(0, 2, 0, 3))
                .union(CellSet.of(new RectInt(0, 6, 3, 5)));
        CellSet biterCells = CellSet.of(new RectInt(3, 6, 0, 2));
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        StylePack style = styleWith(ConfigLoader.loadBundledStylePack("plains").roomStructures());
        var palette = MaterialResolver.resolve(style, 0L);
        Orientation north = Orientation.of(Direction.NORTH);
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(
                config, style, palette, north,
                List.of(roomCells("victim", victimCells, "default"),
                        roomCells("biter", biterCells, "default")),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);

        // Candidate wall band: (4,2) is a south-edge beam at the ceiling row.
        BlockIntent beam = at(out, 4, 5, 2);
        assertTrue(beam != null);
        assertEquals("ceiling.beam", beam.owner(),
                "the newer room's wall band keeps its beam");

        // Victim cells next to the carved east wall (x=2) take the east trim
        // and face away from that wall, even where the corner post stands.
        BlockIntent eastTrim = at(out, 1, 5, 1);
        assertTrue(eastTrim != null);
        assertEquals("ceiling.trim", eastTrim.owner(),
                "cell next to the carved east wall must be trim, not slab");
        assertEquals("east", eastTrim.state().property("facing").orElse(""));
        BlockIntent postTrim = at(out, 1, 5, 2);
        assertTrue(postTrim != null);
        assertEquals("ceiling.trim", postTrim.owner(),
                "cell next to the carved corner post must be trim, not slab");
        assertEquals("east", postTrim.state().property("facing").orElse(""));

        // Victim cells next to the carved north wall (z=2) take the north trim.
        for (int x = 2; x <= 4; x++) {
            BlockIntent northTrim = at(out, x, 5, 3);
            assertTrue(northTrim != null, "missing carved north trim at " + x + ",3");
            assertEquals("ceiling.trim", northTrim.owner(),
                    "cell next to the carved north wall must be trim at " + x + ",3");
            assertEquals("south", northTrim.state().property("facing").orElse(""));
        }
        // Convex carved corner at the east edge: walls north+east.
        BlockIntent eastCorner = at(out, 5, 5, 3);
        assertTrue(eastCorner != null);
        assertEquals("ceiling.trim", eastCorner.owner());
        assertEquals("south", eastCorner.state().property("facing").orElse(""));
        // A cell with no wall next to it stays the ordinary center slab.
        BlockIntent center = at(out, 1, 5, 3);
        assertTrue(center != null);
        assertEquals("ceiling.fill", center.owner());
    }

    @Test
    void forgedRoomBaseFollowsOwnedEnvelopeInsteadOfOuterProjectionWall() {
        CellSet bent = CellSet.of(new RectInt(0, 6, 0, 6))
                .difference(CellSet.of(new RectInt(4, 6, 4, 6)));
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        StylePack style = styleWith(ConfigLoader.loadBundledStylePack("plains").roomStructures());
        var palette = MaterialResolver.resolve(style, 0L);
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(
                config, style, palette, Orientation.of(Direction.NORTH),
                List.of(roomCells("bent", bent, "default")),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);

        // The layout bbox still spans (-1..6, -1..6); (6,4) belongs neither to
        // the L-shaped room's clear cells, their touching wall band, nor its posts.
        for (int y = 0; y <= 5; y++) {
            assertTrue(at(out, 6, y, 4) == null,
                    "outside owned columns must not receive floor, wall or ceiling at y=" + y);
        }
        assertTrue(at(out, 4, 1, 4) != null,
                "true wall touching the clear side of the notch stays");
        assertTrue(at(out, 6, 1, 0) != null,
                "true exterior wall touching clear cells stays");

        // Rectangular rooms own their entire projection cube unchanged.
        RoomPlan plain = roomCells("plain", CellSet.of(new RectInt(0, 4, 0, 4)), "default");
        List<BlockIntent> full = RoomStructureRenderer.renderFloor(
                config, style, palette, Orientation.of(Direction.NORTH),
                List.of(plain), 1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        for (int x = -1; x <= 4; x++) {
            for (int z = -1; z <= 4; z++) {
                assertTrue(at(full, x, 0, z) != null, "rectangular floor covers cube column " + x + "," + z);
                boolean perimeter = x == -1 || x == 4 || z == -1 || z == 4;
                if (perimeter) {
                    assertTrue(at(full, x, 1, z) != null, "rectangular wall column " + x + "," + z);
                }
            }
        }
    }

    private static StylePack multiRowStyle() {
        return styleWith(ConfigLoader.parseRoomStructureProfile("""
                {"id":"nine_test","base":"WALL","tokens":{"W":"WALL","A":"FOUNDATION",
                  "B":"FLOOR","C":"GLASS_PANE","K":"CORNER_POST"},
                 "sections":[
                   {"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                    "corner":["WWW","WAA","WAK"],"edge":["W","A","B"],"center":["C"]},
                   {"anchors":["STOREY_1"],"from":"FLOOR","offset":1,
                    "corner":["W"],"edge":["W"],"center":["."]},
                   {"anchors":["STOREY_1"],"from":"TOP","offset":0,
                    "corner":["WWW","WBB","WBK"],"edge":["W","B","A"],"center":["C"]}]}
                """));
    }

    @Test
    void bothSurfacesRebuildEveryTrimRowAlongTheCut() {
        var style = multiRowStyle();
        var palette = MaterialResolver.resolve(style, 0L);
        var cut = CellSet.of(new RectInt(0, 14, 0, 15))
                .difference(CellSet.of(new RectInt(7, 14, 0, 7)));
        var out = RoomStructureRenderer.renderFloor(ConfigLoader.loadBundledBuilding("house"),
                style, palette, Orientation.of(Direction.NORTH), List.of(roomCells("cut", cut, "nine_test")),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        for (int y : new int[]{0, 5}) {
            var first = y == 0 ? palette.foundation() : palette.require(MaterialSlot.FLOOR);
            var second = y == 0 ? palette.require(MaterialSlot.FLOOR) : palette.foundation();
            assertEquals(first, at(out, 6, y, 4).state());
            assertEquals(second, at(out, 5, y, 4).state());
            assertEquals(first, at(out, 10, y, 7).state());
            assertEquals(second, at(out, 10, y, 8).state());
            assertEquals(palette.cornerPost(), at(out, 5, y, 1).state());
            assertEquals(palette.require(MaterialSlot.GLASS_PANE), at(out, 4, y, 4).state());
        }
    }

    @Test
    void partialOpenEdgeSkipsBothBordersButKeepsThePerpendicularWall() {
        var style = multiRowStyle();
        var palette = MaterialResolver.resolve(style, 0L);
        var left = room("left", new RectInt(0, 9, 0, 12)).withOpenRoom("right");
        var right = room("right", new RectInt(9, 16, 3, 10)).withOpenRoom("left");
        var out = RoomStructureRenderer.renderFloor(ConfigLoader.loadBundledBuilding("house"),
                style, palette, Orientation.of(Direction.NORTH), List.of(left, right),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        for (int y : new int[]{0, 5}) {
            for (int x = 7; x <= 10; x++) {
                assertEquals(palette.require(MaterialSlot.GLASS_PANE), at(out, x, y, 6).state());
            }
            var border = y == 0 ? palette.foundation() : palette.require(MaterialSlot.FLOOR);
            assertEquals(border, at(out, 8, y, 2).state());
            assertEquals(border, at(out, 9, y, 3).state());
        }
    }

    @Test
    void aCutKeepsPatternPhaseAndDoesNotBridgeDisconnectedSegments() {
        var style = styleWith(ConfigLoader.parseRoomStructureProfile("""
                {"id":"nine_test","base":"WALL","center":true,"tokens":{
                 "W":"WALL","A":"FOUNDATION","B":"FLOOR","K":"CORNER_POST"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                 "corner":["WWW","WKK","WKK"],"edge":["WWW","ABA","BAB"],"center":["AB","BA"]}]}
                """));
        var palette = MaterialResolver.resolve(style, 0L);
        var cells = CellSet.of(new RectInt(-10, 6, -8, 9))
                .difference(CellSet.of(new RectInt(-2, 6, -5, 5)));
        var out = RoomStructureRenderer.renderFloor(ConfigLoader.loadBundledBuilding("house"),
                style, palette, Orientation.of(Direction.NORTH), List.of(roomCells("cut", cells, "nine_test")),
                1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
        for (int z = -4; z < 4; z++) {
            var a = palette.foundation();
            var b = palette.require(MaterialSlot.FLOOR);
            // The uncut ABA edge alternates from z=-6, even across the cut.
            int col = Math.floorMod(z, 2);
            assertEquals(col == 1 ? b : a, at(out, -3, 0, z).state());
            assertEquals(col == 1 ? a : b, at(out, -4, 0, z).state());
            assertEquals(Math.floorMod(-5 + z, 2) == 0 ? a : b, at(out, -5, 0, z).state());
        }
    }

    @Test
    void copiedStairFrameDoesNotTreatShaftCutoutAsAnExtraWall() {
        var style = multiRowStyle();
        var palette = MaterialResolver.resolve(style, 0L);
        var room = room("upper_stair_room", new RectInt(0, 6, 0, 9)).withOpenRoom("upper_living");
        var living = room("upper_living", new RectInt(-5, 0, 0, 9)).withOpenRoom(room.id());
        var frame = new RectInt(-1, 10, -1, 10);
        var out = RoomStructureRenderer.renderFloor(ConfigLoader.loadBundledBuilding("house"),
                style, palette, Orientation.of(Direction.NORTH), List.of(living, room),
                2, 69, 74, 64, BuildingConfig.SlabMode.CEILING, false, Map.of(room.id(), frame));
        for (int y : new int[]{5, 10}) {
            assertEquals(palette.require(MaterialSlot.GLASS_PANE), at(out, 5, y, 4).state());
            assertEquals(palette.require(MaterialSlot.GLASS_PANE), at(out, 0, y, 4).state());
        }
    }

    @Test
    void baseCeilingSurvivesUpperDecoratedFloorAtSharedRow() {
        var style = multiRowStyle();
        var palette = MaterialResolver.resolve(style, 0L);
        var config = ConfigLoader.loadBundledBuilding("house");
        var plain = new RoomStructureProfile("plain");
        var lower = room("lower", new RectInt(0, 9, 0, 9), "plain");
        var upper = room("upper", new RectInt(0, 9, 0, 9));
        var single = RoomStructureRenderer.renderFloor(config, styleWith(plain), palette,
                Orientation.of(Direction.NORTH), List.of(lower), 1, 64, 69, 64,
                BuildingConfig.SlabMode.DOUBLE, false);
        assertEquals("ceiling.fill", at(single, 4, 5, 4).owner());
        assertTrue(at(single, 4, 4, 4) == null, "no upper slab: keep four clear rows");
        for (var mode : BuildingConfig.SlabMode.values()) {
            var out = new java.util.ArrayList<>(RoomStructureRenderer.renderFloor(config, styleWith(plain),
                    palette, Orientation.of(Direction.NORTH), List.of(lower), 1, 64, 69, 64, mode, true));
            out.addAll(RoomStructureRenderer.renderFloor(config, style, palette, Orientation.of(Direction.NORTH),
                    List.of(upper), 2, 69, 74, 64, mode, false));
            var world = ComponentWorld.of(out, 64);
            boolean separate = mode == BuildingConfig.SlabMode.DOUBLE;
            assertEquals(palette.wall(), world.get(new LocalPos(4, separate ? 4 : 5,
                    4 + HouseBlockPlanner.FORWARD_OFFSET)).state());
            if (separate) assertEquals(palette.require(MaterialSlot.GLASS_PANE),
                    world.get(new LocalPos(4, 5, 4 + HouseBlockPlanner.FORWARD_OFFSET)).state());
        }
    }

    private static final String TEXTURED = """
            {"id":"nine_test","base":"WALL","tokens":{"W":"WALL","A":"FOUNDATION","B":"FLOOR"},
             "textures":{"X":{"pattern":["AB","BA"]},"Z":{"random":["A","B","B"]}},
             "sections":[
               {"anchors":["STOREY_1"],"from":"FLOOR","offset":0,
                "corner":["X"],"edge":["W"],"center":["X"],"innerCorner":["...",".WB",".AX"]},
               {"anchors":["STOREY_1"],"from":"FLOOR","offset":1,
                "corner":["W"],"edge":["W"],"center":["."]},
               {"anchors":["STOREY_1"],"from":"TOP","offset":0,
                "corner":["W"],"edge":["W"],"center":["Z"],"innerCorner":["..",".X"]}]}
            """;

    @Test
    void textureLeavesAreOrdinarySymbolsAndNeverRecursive() {
        var profile = ConfigLoader.parseRoomStructureProfile(TEXTURED);
        assertTrue(profile.hasCornerPosts());
        for (var invalid : List.of("\"A\":{\"pattern\":[\"B\"]}", "\"●\":{\"pattern\":[\"B\"]}",
                "\".\":{\"random\":[\"A\"]}", "\"X\":{\"random\":[\"AB\"]}",
                "\"X\":{\"pattern\":[\"AA\",\"B\"]}", "\"X\":{\"pattern\":[\"Z\"]}",
                "\"X\":{\"pattern\":[\"X\"]}", "\"X\":{\"random\":[]}",
                "\"X\":{\"pattern\":[\"?\"]}", "\"X\":{\"pattern\":[\"A\"],\"random\":[\"B\"]}")) {
            var json = TEXTURED.replace("\"X\":{\"pattern\":[\"AB\",\"BA\"]}", invalid);
            org.junit.jupiter.api.Assertions.assertThrows(com.buildgen.config.ConfigException.class,
                    () -> ConfigLoader.parseRoomStructureProfile(json), invalid);
        }
        for (String invalid : List.of(TEXTURED.replace(".WB", ".?B"),
                TEXTURED.replace(".WB", ".W"), TEXTURED.replace("\"offset\":0", "\"offset\":2"))) {
            org.junit.jupiter.api.Assertions.assertThrows(com.buildgen.config.ConfigException.class,
                    () -> ConfigLoader.parseRoomStructureProfile(invalid));
        }
    }

    @Test
    void textureCoordinatesSurviveSplittingRotationAndNegativePositions() {
        var style = styleWith(ConfigLoader.parseRoomStructureProfile(TEXTURED));
        var palette = MaterialResolver.resolve(style, 0L);
        var config = ConfigLoader.loadBundledBuilding("house");
        var left = room("west", new RectInt(-7, 0, -4, 4)).withOpenRoom("east");
        var right = room("east", new RectInt(0, 6, -4, 4)).withOpenRoom("west");
        var whole = room("whole", new RectInt(-7, 6, -4, 4));
        var split = RoomStructureRenderer.renderFloor(config, style, palette, Orientation.of(Direction.EAST),
                List.of(right, left), 1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false, Map.of(), 11L);
        var original = RoomStructureRenderer.renderFloor(config, style, palette, Orientation.of(Direction.NORTH),
                List.of(whole), 1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false, Map.of(), 11L);
        var otherSeed = RoomStructureRenderer.renderFloor(config, style, palette, Orientation.of(Direction.NORTH),
                List.of(whole), 1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false, Map.of(), 12L);
        int changed = 0;
        for (var c : whole.cells()) {
            int x = c.x(), z = c.z();
            assertEquals((x + z) % 2 == 0 ? palette.foundation() : palette.require(MaterialSlot.FLOOR),
                    at(split, x, 0, z).state());
            assertEquals(at(original, x, 5, z).state(), at(split, x, 5, z).state());
            if (!at(original, x, 5, z).state().equals(at(otherSeed, x, 5, z).state())) changed++;
        }
        assertTrue(changed > 0 && changed < whole.cells().size());
    }

    @Test
    void blockPlannerPassesTheHouseSeedToSurfaceTextures() {
        var profile = ConfigLoader.parseRoomStructureProfile(TEXTURED.replace("nine_test", "default"));
        var style = styleWith(profile);
        var palette = MaterialResolver.resolve(style, 0L);
        var config = ConfigLoader.loadBundledBuilding("house");
        var program = new RoomProgram(1, List.of(TestPlans.request(RoomType.LIVING, 10, 10)), List.of());
        var ground = GroundFloorPlanner.plan(13L, program, TestPlans.SITE);
        var out = HouseBlockPlanner.singleFloor(ground, ShellBuilder.build(ground), DoorPlanner.plan(ground),
                palette, Orientation.of(Direction.NORTH), List.of(), config, style);
        var random = profile.textures().get('Z');
        int different = 0;
        for (int z = 2; z < 8; z++) for (int x = 2; x < 8; x++) {
            char choice = random.sample(13L, 'Z', x, z);
            if (choice != random.sample(0L, 'Z', x, z)) different++;
            assertEquals(palette.require(profile.actionAt(choice).slot()), at(out, x, 5, z).state());
        }
        assertTrue(different > 0);
    }

    @Test
    void innerCornerMirrorsIntoRemainingCellsAndLeavesOpenTurnsAlone() {
        var style = styleWith(ConfigLoader.parseRoomStructureProfile(TEXTURED));
        var palette = MaterialResolver.resolve(style, 0L);
        var config = ConfigLoader.loadBundledBuilding("house");
        for (int sx : new int[]{-1, 1}) for (int sz : new int[]{-1, 1}) {
            var notch = CellSet.of(new RectInt(sx == 1 ? -5 : 0, sx == 1 ? 1 : 6,
                    sz == 1 ? -5 : 0, sz == 1 ? 1 : 6));
            var cut = roomCells("cut", CellSet.of(new RectInt(-5, 6, -5, 6)).difference(notch), "nine_test");
            var out = RoomStructureRenderer.renderFloor(config, style, palette, Orientation.of(Direction.NORTH),
                    List.of(cut), 1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
            assertEquals(palette.wall(), at(out, sx, 0, sz).state());
            assertEquals(palette.require(MaterialSlot.FLOOR), at(out, sx, 0, 0).state(),
                    "a transparent entry must preserve the checkerboard");
            assertEquals(palette.require(MaterialSlot.FLOOR), at(out, 2 * sx, 0, sz).state());
            assertEquals(palette.foundation(), at(out, sx, 0, 2 * sz).state());
            assertEquals(palette.foundation(), at(out, sx, 5, sz).state());
            var open = RoomStructureRenderer.renderFloor(config, style, palette, Orientation.of(Direction.NORTH),
                    List.of(cut.withOpenRoom("peer"), roomCells("peer", notch, "nine_test").withOpenRoom("cut")),
                    1, 64, 69, 64, BuildingConfig.SlabMode.CEILING, false);
            assertEquals(palette.foundation(), at(open, sx, 0, sz).state());
        }
    }

    private static final String DIRECTIONAL = """
            {"id":"nine_directional","base":"WALL","tokens":{
              "N":"FOUNDATION","S":"WALL","W":"FLOOR","G":"GLASS_PANE",
              "P":"CORNER_POST","F":"SLAB",".":"NONE"},
             "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":1,
               "corner":{"all":["P"],"frontLeft":["F"],
                         "backRight":{"mirror":"frontLeft"}},
               "edge":{"all":["W"],"front":["N"],"back":["S"],"left":["G"]},
               "center":["."]}]}
            """;

    @Test
    void directionalFacesPickTheirOwnTilesAndMirrorAliasesKeepTheTargetTransform() {
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(DIRECTIONAL);
        StylePack style = styleWith(profile);
        var palette = MaterialResolver.resolve(style, 0L);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        RoomPlan room = room("directional", new RectInt(1, 8, 1, 8), "nine_directional");
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(config, style, palette,
                Orientation.of(Direction.NORTH), List.of(room), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);

        assertEquals(palette.require(MaterialSlot.FOUNDATION), at(out, 4, 1, 0).state());
        assertEquals(palette.require(MaterialSlot.WALL), at(out, 4, 1, 8).state());
        assertEquals(palette.require(MaterialSlot.GLASS_PANE), at(out, 0, 1, 4).state());
        assertEquals(palette.require(MaterialSlot.FLOOR), at(out, 8, 1, 4).state());
        BlockSpec bottomSlab = BlockSpec.with(palette.require(MaterialSlot.SLAB).id(),
                Map.of("type", "bottom"));
        assertEquals(bottomSlab, at(out, 0, 1, 0).state());
        assertEquals(palette.require(MaterialSlot.CORNER_POST), at(out, 8, 1, 0).state());
        assertEquals(palette.require(MaterialSlot.CORNER_POST), at(out, 0, 1, 8).state());
        assertEquals(bottomSlab, at(out, 8, 1, 8).state());

        RoomStructureProfile shared = ConfigLoader.parseRoomStructureProfile("""
                {"id":"nine_directional","base":"WALL","tokens":{
                  "W":"FLOOR","P":"CORNER_POST",".":"NONE"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":1,
                   "corner":{"all":["P"]},"edge":{"all":["W"]},"center":["."]}]}
                """);
        RoomStructureProfile legacy = ConfigLoader.parseRoomStructureProfile("""
                {"id":"nine_directional","base":"WALL","tokens":{
                  "W":"FLOOR","P":"CORNER_POST",".":"NONE"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":1,
                   "corner":["P"],"edge":["W"],"center":["."]}]}
                """);
        StylePack sharedStyle = styleWith(shared);
        StylePack legacyStyle = styleWith(legacy);
        var sharedOut = RoomStructureRenderer.renderFloor(config, sharedStyle, palette,
                Orientation.of(Direction.NORTH), List.of(room), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);
        var legacyOut = RoomStructureRenderer.renderFloor(config, legacyStyle, palette,
                Orientation.of(Direction.NORTH), List.of(room), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);
        assertEquals(legacyOut, sharedOut, "all-only objects must equal the old four-side arrays");

        RoomStructureProfile mirrored = ConfigLoader.parseRoomStructureProfile("""
                {"id":"nine_mirror","base":"WALL","tokens":{
                  "P":"CORNER_POST","F":{"slot":"GLASS_PANE","properties":{"facing":"east"}},
                  ".":"NONE"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":1,
                   "corner":{"all":["P"]},
                   "edge":{"all":["."],"front":["F"],"right":{"mirror":"front"}},
                   "center":["."]}]}
                """);
        StylePack mirrorStyle = styleWith(mirrored);
        var mirrorRoom = room("directional", new RectInt(1, 8, 1, 8), "nine_mirror");
        var mirrorOut = RoomStructureRenderer.renderFloor(config, mirrorStyle, palette,
                Orientation.of(Direction.NORTH), List.of(mirrorRoom), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);
        assertEquals("east", at(mirrorOut, 4, 1, 0).state().property("facing").orElseThrow());
        assertEquals("north", at(mirrorOut, 8, 1, 4).state().property("facing").orElseThrow(),
                "the mirrored face reuses the tile through the east-edge transform");
    }

    @Test
    void directionalTemplateRotatesLocalPositionsAndBlockStatesTogether() {
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(DIRECTIONAL);
        StylePack style = styleWith(profile);
        var palette = MaterialResolver.resolve(style, 0L);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        RoomPlan room = room("directional", new RectInt(1, 8, 1, 8), "nine_directional");
        GridPos origin = new GridPos(0, 64, 0);
        for (Direction direction : new Direction[]{
                Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            Orientation orientation = Orientation.of(direction);
            List<BlockIntent> rendered = RoomStructureRenderer.renderFloor(config, style, palette,
                    orientation, List.of(room), 1, 64, 69, 64,
                    BuildingConfig.SlabMode.CEILING, false);
            HousePlan plan = new HousePlan("residential", "plains", 1L, 166,
                    direction, 1, List.of(), rendered);
            GenerationContext context = new GenerationContext("residential", "plains",
                    1L, origin, direction, style);
            List<WorldIntent> compiled = BlockIntentCompiler.compile(plan, context);
            BlockIntent local = at(rendered, 4, 1, 0);
            WorldIntent world = compiled.stream().filter(intent -> intent.pos().equals(
                    orientation.toWorld(origin, local.pos()))).findFirst().orElseThrow();
            assertEquals(palette.require(MaterialSlot.FOUNDATION), world.state());
        }
    }

    @Test
    void invalidDirectionalDefinitionsFailWhileLoading() {
        for (String invalid : List.of(
                DIRECTIONAL.replace("\"front\":[\"N\"]", "\"north\":[\"N\"]"),
                DIRECTIONAL.replace("\"all\":[\"W\"],", "")
                        .replace("\"back\":[\"S\"],", "")
                        .replace("\"left\":[\"G\"],", ""),
                DIRECTIONAL.replace("\"back\":[\"S\"]", "\"back\":{\"mirror\":\"missing\"}"),
                DIRECTIONAL.replace("\"back\":[\"S\"]", "\"back\":{\"mirror\":\"front\"}")
                        .replace("\"front\":[\"N\"]", "\"front\":{\"mirror\":\"back\"}"),
                DIRECTIONAL.replace("\"frontLeft\":[\"F\"]",
                        "\"frontLeft\":[\"FF\",\"FF\"]"),
                DIRECTIONAL.replace("\"all\":[\"W\"]", "\"all\":{\"mirror\":\"front\"}"),
                DIRECTIONAL.replace("\"left\":[\"G\"]", "\"left\":\"G\""))) {
            org.junit.jupiter.api.Assertions.assertThrows(
                    com.buildgen.config.ConfigException.class,
                    () -> ConfigLoader.parseRoomStructureProfile(invalid), invalid);
        }
    }

    private static MaterialSlot paletteSlot(
            com.buildgen.style.MaterialPalette palette, String blockId) {
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (palette.require(slot).id().equals(blockId)) {
                return slot;
            }
        }
        throw new AssertionError("unknown block id " + blockId);
    }
}
