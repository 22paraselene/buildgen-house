package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class GroupedChurchTest {
    private record Built(HouseGenerator.HouseAssembly assembly, GenerationContext context, RoofPlan roof,
            Map<GridPos, WorldIntent> blocks) {
        WorldIntent at(int x, int y, int z) {
            return blocks.get(context.orientation().toWorld(context.origin(), new LocalPos(x,
                    y - assembly.ground().floor().floorY(), z + HouseBlockPlanner.FORWARD_OFFSET)));
        }

        RoofPlan.Authored piece(String id) {
            return roof.authoredPieces().stream().filter(piece -> piece.id().equals(id)).findFirst().orElseThrow();
        }
    }

    @Test
    void sevenReachableRoomsProduceThreeRoofsAndOnlyTwoEndGablesPerStrip() throws IOException {
        for (Direction direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
            Built church = build(sample(), direction, 12);
            var floor = church.assembly().ground().floor();
            assertEquals(7, floor.rooms().size());
            assertEquals(floor.rooms().stream().map(RoomPlan::id).collect(Collectors.toSet()),
                    church.assembly().doors().reachableRoomIds());
            for (RoomPlan room : floor.rooms()) {
                if (room.id().equals("living")) continue;
                Door door = church.assembly().doors().doors().stream().filter(candidate ->
                        java.util.Set.of(candidate.roomA(), candidate.roomB()).equals(java.util.Set.of("living", room.id())))
                        .findFirst().orElseThrow();
                int floorY = floor.floorY();
                GridPos wall = door.wallCell();
                WorldIntent lower = church.at(wall.x(), floorY + 1, wall.z());
                WorldIntent upper = church.at(wall.x(), floorY + 2, wall.z());
                assertNotNull(lower, room.configRoomId());
                assertNotNull(upper, room.configRoomId());
                assertTrue(lower.owner().startsWith("door.") && upper.owner().startsWith("door."));
                assertEquals("lower", lower.state().properties().get("half"));
                assertEquals("upper", upper.state().properties().get("half"));
            }
            assertEquals(3, church.roof().authoredPieces().size());
            assertTrue(church.roof().pieces().isEmpty(), "authored half-faces must not invent a ridge or valley plane");
            assertTrue(church.roof().eaveCells().isEmpty());
            var main = church.piece("main");
            assertEquals(List.of(5, 10), java.util.stream.IntStream.range(0, main.sequence().size())
                    .filter(i -> main.sequence().get(i).equals("A")).boxed().toList());
            assertTrue(main.baseY() > church.piece("west").baseY());
            for (String id : List.of("west", "east")) {
                boolean west = id.equals("west");
                var side = church.piece(id);
                RectInt rect = side.frame();
                assertEquals(3, side.rooms().size());
                assertEquals(main.frame().height(), rect.height());
                assertEquals(2L, side.sequence().stream().filter("C"::equals).count());
                assertEquals("B", side.sequence().get(5));
                assertEquals("B", side.sequence().get(10));
                assertEquals(west ? main.frame().x0() : main.frame().x1(), west ? rect.x1() : rect.x0());
                int high = west ? rect.x1() - 1 : rect.x0();
                int outer = west ? rect.x0() : rect.x1() - 1;
                int highWall = high + (west ? 1 : -1);
                int seam = rect.z0() + 5;
                int lowestSlope = church.roof().cellAt(outer, seam).orElseThrow().y();
                int highestSlope = church.roof().cellAt(high, seam).orElseThrow().y();
                assertEquals(side.baseY(), lowestSlope);
                assertEquals(rect.width() - 1, highestSlope - lowestSlope);
                assertTrue(highestSlope < main.baseY());
                assertEquals("roof", church.at(high, highestSlope, seam).owner());
                var stair = church.at(high, highestSlope, seam);
                assertEquals(church.context().orientation().toWorldDirection(west ? Direction.EAST : Direction.WEST)
                        .getSerializedName(), stair.state().properties().get("facing"));
                assertFalse(church.at(highWall, main.baseY() - 1, seam).owner().startsWith("roof"),
                        "shared main wall remains under the full roof, not the low half");
                assertTrue(church.at(outer, lowestSlope + 1, seam) == null, "outside wall must not break through low roof");

                for (int x = rect.x0(); x < rect.x1(); x++) {
                    for (int offset : List.of(5, 10)) {
                        int z = rect.z0() + offset;
                        var rows = side.columns().get(new RoofPlan.Column(x, z));
                        assertEquals(1, rows.size(), "shared room boundary has one continuous roof skin");
                        int y = rows.getFirst().y();
                        assertEquals("roof", church.at(x, y, z).owner());
                        assertTrue(church.at(x, y + 1, z) == null);
                        for (int gap = side.baseY(); x != outer && gap < y; gap++) {
                            assertTrue(church.at(x, gap, z) == null,
                                    "interior partition stops below the upper part of the slope at x=" + x + ", z=" + z);
                        }
                    }
                    for (int z : List.of(rect.z0(), rect.z1() - 1)) {
                        int top = church.roof().cellAt(x, z).orElseThrow().y();
                        for (int y = side.baseY(); y <= top; y++) {
                            assertNotNull(church.at(x, y, z), "gable frame has no gap against the side wall or roof");
                        }
                    }
                }
            }
            var required = CsgBuilding.of(floor).solidXZ();
            assertTrue(required.difference(church.roof().footprint()).isEmpty());
            assertEquals(church.roof().footprint().size(), church.roof().cells().size());
        }
    }

    @Test
    void independentFullPiecesMayShareOneRealBoundaryWithoutAnInferredValley() throws IOException {
        JsonObject fixture = sample();
        var roof = fixture.getAsJsonObject("roof");
        var instances = pieces(fixture);
        instances.remove("east");
        instances.remove("west");
        var required = fixture.getAsJsonObject("rooms").getAsJsonArray("required");
        while (required.size() > 2) required.remove(2);
        required.get(1).getAsJsonObject().add("dimensions", JsonParser.parseString("[{\"width\":9,\"depth\":14}]"));
        fixture.getAsJsonObject("rules").getAsJsonObject("layout").add("attached", JsonParser.parseString("""
                [{"room":"west_front","host":"nave","side":"WEST"}]
                """));
        roof.getAsJsonObject("profiles").add("copied", roof.getAsJsonObject("profiles").get("church_span").deepCopy());
        var other = roof.getAsJsonObject("profiles").getAsJsonObject("copied");
        var skin = other.getAsJsonObject("slices").getAsJsonObject("skin").getAsJsonArray("grid");
        skin.set(skin.size() - 1, new com.google.gson.JsonPrimitive("←.........←"));
        instances.add("west", JsonParser.parseString("{\"rooms\":[\"west_front\"],\"profile\":\"copied\"}"));
        Built bridge = build(fixture, Direction.NORTH, 12);
        RectInt main = bridge.piece("main").frame();
        RectInt west = bridge.piece("west").frame();
        assertEquals(main.x0(), west.x1() - 1);
        int shared = main.height();
        assertEquals(main.area() + west.area() - shared, bridge.roof().cells().size());
        assertTrue(bridge.roof().tripwires().isEmpty());
        assertTrue(bridge.roof().underRoofs().isEmpty());
        for (int z = main.z0(); z < main.z1(); z++) assertEquals("roof", bridge.at(main.x0(), bridge.roof().baseY(), z).owner());

        skin.set(skin.size() - 1, new com.google.gson.JsonPrimitive("←.........→"));
        assertFailure(fixture, "claims a different authored state at");
    }

    @Test
    void authoredPlacementAndGroupingAreStableAcrossSeeds() throws IOException {
        var fixture = sample();
        Built first = build(fixture, Direction.NORTH, 0);
        for (long seed : List.of(1L, 12L, 37L, 2026L)) {
            Built next = build(fixture, Direction.NORTH, seed);
            assertEquals(first.roof(), next.roof());
            assertEquals(first.assembly().doors().reachableRoomIds(), next.assembly().doors().reachableRoomIds());
        }
    }

    @Test
    void authorMustDeclareCompleteGroupsAndARealLowerContactWall() throws IOException {
        var gap = sample();
        piece(gap, "west").getAsJsonArray("rooms").remove(1);
        assertFailure(gap, "members do not cover a complete rectangle; gap at");
        var miss = sample();
        piece(miss, "west").addProperty("abut", "east");
        assertFailure(miss, "high edge must share one complete wall");
        var tooHigh = sample();
        piece(tooHigh, "west").addProperty("baseY", -4);
        assertFailure(tooHigh, "high edge rises past the wall");
        var overlap = sample();
        piece(overlap, "east").getAsJsonArray("rooms").add("west_mid");
        assertTrue(assertThrows(ConfigException.class, () -> config(overlap)).getMessage().contains("repeats a roof id or room binding"));
        var unbound = sample();
        pieces(unbound).remove("east");
        assertFailure(unbound, "top columns uncovered");
    }

    private static void assertFailure(JsonObject fixture, String part) {
        var failure = assertThrows(PlanValidationException.class, () -> build(fixture, Direction.NORTH, 12));
        assertTrue(failure.getMessage().contains(part), failure.getMessage());
    }

    private static Built build(JsonObject fixture, Direction facing, long seed) {
        BuildingConfig config = config(fixture);
        var context = new GenerationContext(config.id(), config.category(), "plains", seed,
                new GridPos(30, 64, 20), facing, ConfigLoader.loadBundledStylePack("plains"));
        var assembly = HouseGenerator.assemble(context, LightEmissionResolver.NONE, GenerationRuntime.defaults(), config);
        var floor = assembly.ground().floor();
        var roof = RoofCatalog.generate(config.roof(), new RoofCatalog.RoofRequest(floor.rooms(),
                CsgBuilding.of(floor).solidXZ(), CellSet.of(),
                StoreyLevels.singleStorey(floor.floorY(), config.storeyHeight()).wallTopY(),
                seed, null, assembly.groundShell().wallCells(), config.roof().gableWindows()));
        return new Built(assembly, context, roof, BlockIntentCompiler.compile(assembly.plan(), context).stream()
                .collect(Collectors.toMap(WorldIntent::pos, block -> block)));
    }

    private static BuildingConfig config(JsonObject fixture) { return ConfigLoader.parseBuilding(fixture.toString()); }

    private static JsonObject sample() throws IOException {
        try (var input = GroupedChurchTest.class.getResourceAsStream("/roof/grouped_church.json")) {
            assertNotNull(input);
            return JsonParser.parseString(new String(input.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static JsonObject pieces(JsonObject fixture) {
        return fixture.getAsJsonObject("roof").getAsJsonObject("pieces");
    }

    private static JsonObject piece(JsonObject fixture, String id) { return pieces(fixture).getAsJsonObject(id); }
}
