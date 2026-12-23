package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.config.RoomStructureRef;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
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
