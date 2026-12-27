package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.config.RoomStructureRef;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePack;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Room nine-slice exterior relief: outer depth layers, real exposure and component modes. */
class ExteriorFacadeTest {
    private static final String FACADE = """
            {"id":"facade_test","base":"WALL","tokens":{
              "#":"FOUNDATION","W":"WALL",".":"NONE"},
             "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":1,
               "corner":["W"],"edge":["W"],"center":["."],
               "outerEdge":{"all":["#","#"]},
               "outerCorner":["##","##"]}]}
            """;

    @Test
    void parserExpandsOuterDirectionsAndRejectsUnsupportedFacadeTiles() {
        String valid = """
                {"id":"facade_parse","base":"WALL","tokens":{
                  "A":"FOUNDATION","B":"FLOOR","C":"WALL","D":"GLASS_PANE",
                  "P":"CORNER_POST",".":"NONE"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":1,
                   "corner":["C"],"edge":["C"],"center":["."],
                   "outerEdge":{"all":["A"],"front":["B","B"],
                                "right":{"mirror":"front"},"left":["D","D"]},
                   "outerCorner":{"all":["P"],"frontLeft":["BA","AB"],
                                  "backRight":{"mirror":"frontLeft"}}}]}
                """;
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(valid);
        var slice = profile.slices().getFirst();
        assertEquals(List.of("B", "B"), slice.outerEdges().get(Side.NORTH).grid());
        assertEquals(slice.outerEdges().get(Side.NORTH), slice.outerEdges().get(Side.EAST));
        assertEquals(List.of("A"), slice.outerEdges().get(Side.SOUTH).grid());
        assertEquals(List.of("D", "D"), slice.outerEdges().get(Side.WEST).grid());
        assertEquals(List.of("BA", "AB"),
                slice.outerCorners().get(RoomStructureProfile.Slice.Corner.FRONT_LEFT).grid());
        assertEquals(List.of("P"),
                slice.outerCorners().get(RoomStructureProfile.Slice.Corner.FRONT_RIGHT).grid());
        assertEquals(slice.outerCorners().get(RoomStructureProfile.Slice.Corner.FRONT_LEFT),
                slice.outerCorners().get(RoomStructureProfile.Slice.Corner.BACK_RIGHT));

        var shared = ConfigLoader.parseRoomStructureProfile(FACADE);
        assertEquals(List.of("##", "##"),
                shared.slices().getFirst().outerCorners()
                        .get(RoomStructureProfile.Slice.Corner.FRONT_LEFT).grid());
        assertEquals(4, shared.slices().getFirst().outerEdges().size());
        assertEquals(4, shared.slices().getFirst().outerCorners().size());

        for (String invalid : List.of(
                FACADE.replace("\"W\":\"WALL\"", "\"W\":\"WALL\",\"~\":\"AIR\"")
                        .replace("\"all\":[\"#\",\"#\"]", "\"all\":[\"~\",\"~\"]"),
                FACADE.replace("\"all\":[\"#\",\"#\"]",
                        "\"all\":{\"mirror\":\"all\"}"),
                FACADE.replace("\"outerEdge\":{\"all\":[\"#\",\"#\"]}",
                        "\"outerEdge\":{\"front\":[\"#\"]}"),
                FACADE.replace("\"outerEdge\":{\"all\":[\"#\",\"#\"]}",
                        "\"outerEdge\":{\"all\":[\"#\"],\"north\":[\"#\"]}"),
                FACADE.replace("\"outerEdge\":{\"all\":[\"#\",\"#\"]}",
                        "\"outerEdge\":{\"all\":[\"#\"],\"right\":{\"mirror\":\"missing\"}}"),
                FACADE.replace("\"outerEdge\":{\"all\":[\"#\",\"#\"]}",
                        "\"outerEdge\":{\"all\":[\"#\"],\"front\":{\"mirror\":\"back\"},"
                                + "\"back\":{\"mirror\":\"front\"}}"),
                "{\"id\":\"bad_outer\",\"tokens\":{\"#\":\"FOUNDATION\",\".\":\"NONE\"},"
                        + "\"sections\":[{\"anchors\":[\"STOREY_1\"],\"offset\":1,"
                        + "\"corner\":[\".\"],\"edge\":[\".\"],\"center\":[\".\"],\"outerEdge\":\"#\"}]}",
                "{\"id\":\"bad_texture\",\"tokens\":{\"A\":\"FOUNDATION\",\"B\":\"FLOOR\","
                        + "\"W\":\"WALL\",\"X\":\"FOUNDATION\",\".\":\"NONE\"},"
                        + "\"textures\":{\"X\":{\"pattern\":[\"AB\",\"BA\"]}},"
                        + "\"sections\":[{\"anchors\":[\"STOREY_1\"],\"offset\":1,"
                        + "\"corner\":[\"W\"],\"edge\":[\"W\"],\"center\":[\".\"],"
                        + "\"outerEdge\":{\"all\":[\"X\"]}}]}")) {
            assertThrows(ConfigException.class,
                    () -> ConfigLoader.parseRoomStructureProfile(invalid), invalid);
        }
    }

    @Test
    void templatesWithoutOuterFieldsWriteNothingOutsideTheirCube() {
        RoomStructureProfile plain = ConfigLoader.parseRoomStructureProfile("""
                {"id":"plain_room","base":"WALL","tokens":{"W":"WALL",".":"NONE"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":1,
                   "corner":["W"],"edge":["W"],"center":["."]}]}
                """);
        assertTrue(plain.slices().stream().allMatch(slice ->
                slice.outerEdges().isEmpty() && slice.outerCorners().isEmpty()));
        StylePack style = styleWith(plain);
        MaterialPalette palette = MaterialResolver.resolve(style, 0L);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        RoomPlan room = room("plain", new RectInt(1, 8, 1, 8), "plain_room");
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(config, style, palette,
                Orientation.of(Direction.NORTH), List.of(room), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);
        RectInt cube = room.projectionCube();
        assertTrue(out.stream().noneMatch(intent -> {
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            return x < cube.x0() || x >= cube.x1() || z < cube.z0() || z >= cube.z1();
        }), "a room without outer fields must not grow facade intents");
    }

    @Test
    void standaloneFacadeBuildsTwoOuterRingsWithoutChangingTheRoomCube() {
        RoomStructureProfile profile = ConfigLoader.parseRoomStructureProfile(FACADE);
        StylePack style = styleWith(profile);
        MaterialPalette palette = MaterialResolver.resolve(style, 0L);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        RoomPlan room = room("solo", new RectInt(1, 8, 1, 8), "facade_test");
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(config, style, palette,
                Orientation.of(Direction.NORTH), List.of(room), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);
        RectInt cube = room.projectionCube();
        assertEquals(new RectInt(0, 9, 0, 9), cube);
        assertEquals(new RectInt(1, 8, 1, 8), room.bounds().orElseThrow());
        CellSet expected = CellSet.of(new RectInt(-2, 11, -2, 11))
                .difference(CellSet.of(cube));
        CellSet actual = CellSet.builder().build();
        for (BlockIntent intent : out) {
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            if (intent.pos().y() == 1
                    && intent.state().equals(palette.require(MaterialSlot.FOUNDATION))) {
                assertEquals("wall", intent.owner());
                assertEquals(HouseBlockPlanner.WALL_PRIORITY, intent.priority());
                actual = actual.union(CellSet.of(new RectInt(x, x + 1, z, z + 1)));
            }
        }
        assertEquals(88, expected.size());
        assertEquals(expected, actual);
    }

    @Test
    void directionalFacadeUsesAuthoredFaceAndMirrorBlockStates() {
        String json = """
                {"id":"facade_directional","base":"WALL","tokens":{
                  "A":"FOUNDATION","B":"FLOOR","D":"GLASS_PANE","P":"CORNER_POST",
                  "E":{"slot":"GLASS_PANE","properties":{"facing":"east"}},".":"NONE"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":1,
                   "corner":["P"],"edge":["P"],"center":["."],
                   "outerEdge":{"all":["A"],"front":["E"],
                                "right":{"mirror":"front"},"back":["B"],"left":["D"]},
                   "outerCorner":{"all":["P"],"frontLeft":["A"],
                                  "backRight":{"mirror":"frontLeft"}}}]}
                """;
        StylePack style = styleWith(ConfigLoader.parseRoomStructureProfile(json));
        MaterialPalette palette = MaterialResolver.resolve(style, 0L);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        RoomPlan room = room("directional", new RectInt(1, 8, 1, 8), "facade_directional");
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(config, style, palette,
                Orientation.of(Direction.NORTH), List.of(room), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);
        assertEquals("east", at(out, 4, 1, -1).state().property("facing").orElseThrow());
        assertEquals("north", at(out, 9, 1, 4).state().property("facing").orElseThrow());
        assertEquals(palette.require(MaterialSlot.FLOOR), at(out, 4, 1, 9).state());
        assertEquals(palette.require(MaterialSlot.GLASS_PANE), at(out, -1, 1, 4).state());
        assertEquals(palette.require(MaterialSlot.FOUNDATION), at(out, -1, 1, -1).state());
        assertEquals(palette.require(MaterialSlot.CORNER_POST), at(out, 9, 1, -1).state());
        assertEquals(palette.require(MaterialSlot.CORNER_POST), at(out, -1, 1, 9).state());
        assertEquals(palette.require(MaterialSlot.FOUNDATION), at(out, 9, 1, 9).state());
    }

    @Test
    void sharedWallsDoNotGrowButEveryExposedUnionEdgeMatchedByBothRoomsDoes() {
        StylePack style = styleWith(ConfigLoader.parseRoomStructureProfile(FACADE));
        MaterialPalette palette = MaterialResolver.resolve(style, 0L);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        RoomPlan left = room("left", new RectInt(1, 7, 1, 7), "facade_test");
        RoomPlan right = room("right", new RectInt(8, 14, 1, 7), "facade_test");
        FloorPlan floor = new FloorPlan(0, 64, CellSet.of(new RectInt(-4, 18, -4, 12)),
                List.of(left, right), CellSet.of());
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(config, style, palette,
                Orientation.of(Direction.NORTH), floor.rooms(), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);
        CellSet unionCube = CellSet.of(new RectInt(0, 15, 0, 8));
        CellSet expected = CellSet.of(new RectInt(-2, 17, -2, 10)).difference(unionCube);
        CellSet actual = CellSet.builder().build();
        for (BlockIntent intent : out) {
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            if (intent.pos().y() == 1
                    && intent.state().equals(palette.require(MaterialSlot.FOUNDATION))) {
                assertTrue(!unionCube.contains(x, z), "facade must stay outside shared walls at " + x + "," + z);
                actual = actual.union(CellSet.of(new RectInt(x, x + 1, z, z + 1)));
            }
        }
        assertEquals(108, expected.size());
        assertEquals(expected, actual);
        long junction = out.stream().filter(intent -> intent.pos().right() == 7
                && intent.pos().y() == 1
                && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == -1).count();
        assertEquals(1, junction, "two rooms meeting at the outer junction emit one intent");
    }

    @Test
    void partialExposureKeepsOnlyExposedRunsAndDropsAWholeBlockedCornerTile() {
        String facadeB = FACADE.replace("\"id\":\"facade_test\"", "\"id\":\"facade_other\"")
                .replace("\"#\":\"FOUNDATION\"", "\"&\":\"FLOOR\"")
                .replace("##", "&&")
                .replace("\"#\"", "\"&\"");
        RoomStructureProfile profileA = ConfigLoader.parseRoomStructureProfile(FACADE
                .replace("\"outerCorner\":[\"##\",\"##\"]",
                        "\"outerCorner\":[\"####\",\"####\",\"####\",\"####\"]"));
        RoomStructureProfile profileB = ConfigLoader.parseRoomStructureProfile(facadeB
                .replace("\"outerCorner\":[\"&&\",\"&&\"]",
                        "\"outerCorner\":[\"&&&&\",\"&&&&\",\"&&&&\",\"&&&&\"]"));
        StylePack style = styleWith(profileA, profileB);
        MaterialPalette palette = MaterialResolver.resolve(style, 0L);
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        RoomPlan top = room("top", new RectInt(1, 7, 1, 7), "facade_test");
        RoomPlan lower = room("lower", new RectInt(4, 10, 8, 14), "facade_other");
        FloorPlan floor = new FloorPlan(0, 64, CellSet.of(new RectInt(-5, 18, -5, 22)),
                List.of(top, lower), CellSet.of());
        List<BlockIntent> out = RoomStructureRenderer.renderFloor(config, style, palette,
                Orientation.of(Direction.NORTH), floor.rooms(), 1, 64, 69, 64,
                BuildingConfig.SlabMode.CEILING, false);
        var a = palette.require(MaterialSlot.FOUNDATION);
        var b = palette.require(MaterialSlot.FLOOR);
        // A's east face is exposed north of the shared wall. B is later in the
        // room list, so B's north facade overwrites its corner of A's relief.
        for (int z = 0; z <= 4; z++) {
            assertEquals(a, at(out, 8, 1, z).state(), "A east depth 0 at z=" + z);
            assertEquals(a, at(out, 9, 1, z).state(), "A east depth 1 at z=" + z);
        }
        for (int z = 5; z <= 6; z++) {
            assertEquals(b, at(out, 8, 1, z).state(), "B north overwrites A east depth 0 at z=" + z);
            assertEquals(b, at(out, 9, 1, z).state(), "B north overwrites A east depth 1 at z=" + z);
        }
        assertTrue(at(out, 8, 1, 7) == null || !at(out, 8, 1, 7).state().equals(a));
        assertTrue(at(out, 9, 1, 7) == null || !at(out, 9, 1, 7).state().equals(a));
        // A's south-east corner tile spans x=8..11,z=8..11. B blocks x=8..10;
        // the tail column x=11 belongs to B's east facade, not a partial A corner.
        for (int z = 8; z <= 11; z++) {
            BlockIntent hit = at(out, 11, 1, z);
            assertTrue(hit == null || !hit.state().equals(a),
                    "A's blocked 4x4 corner must not leave a partial column at z=" + z);
        }
        // B's west face is exposed only south of A's wall band.
        assertTrue(at(out, 2, 1, 7) == null || !at(out, 2, 1, 7).state().equals(b));
        for (int z = 8; z <= 14; z++) {
            assertEquals(b, at(out, 2, 1, z).state(), "B west at z=" + z);
            assertEquals(b, at(out, 1, 1, z).state(), "B west depth 1 at z=" + z);
        }
        assertEquals(a, at(out, 0, 1, 8).state(), "A south remains outside B's west relief");
        assertEquals(a, at(out, 0, 1, 9).state(), "A south depth 1 remains outside B's west relief");
        // B's north face has only the run x=8..10 exposed beside A.
        for (int x = 3; x <= 7; x++) {
            assertTrue(at(out, x, 1, 6) == null || !at(out, x, 1, 6).state().equals(b),
                    "B north hidden under A at x=" + x);
        }
        for (int x = 8; x <= 10; x++) {
            assertEquals(b, at(out, x, 1, 6).state(), "B north exposed run at x=" + x);
            assertEquals(b, at(out, x, 1, 5).state(), "B north exposed run depth 1 at x=" + x);
        }
    }

    private static StylePack styleWith(RoomStructureProfile... profiles) {
        StylePack plains = ConfigLoader.loadBundledStylePack("plains");
        Map<String, RoomStructureProfile> structures = new HashMap<>(plains.roomStructures());
        for (RoomStructureProfile profile : profiles) {
            structures.put(profile.id(), profile);
        }
        return new LoadedStylePack(plains.id(), plains.prototype(), Set.of(),
                plains.material(), plains.components(), structures, plains.specialRooms());
    }

    private static RoomPlan room(String id, RectInt clear, String structureId) {
        CellSet cells = CellSet.of(clear);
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
}
