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
import com.buildgen.style.StylePack;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class RoomRoofTest {
    private static final long SEED = 12;

    private record Generated(GenerationContext context, HouseGenerator.HouseAssembly assembly,
            RoofPlan roof, Map<GridPos, WorldIntent> compiled) {
        GridPos world(int x, int y, int z) {
            return context.orientation().toWorld(context.origin(), new LocalPos(x,
                    y - assembly.ground().floor().floorY(), z + HouseBlockPlanner.FORWARD_OFFSET));
        }
    }

    @Test
    void sampleHallCompilesCbbabbabbcWithVisibleRoofAndRealRecesses() throws IOException {
        Generated result = build(sample(), Direction.NORTH);
        RoofPlan roof = result.roof();
        assertSequence(roof, "CBBABBABBC");
        assertTrue(roof.pieces().isEmpty(), "a cell section has no invented plane");
        assertTrue(roof.eaveCells().isEmpty());
        assertTrue(roof.gableFills().isEmpty());
        assertTrue(roof.backing().isEmpty());
        assertEquals(roof.footprint().size(), roof.cells().size(), "single room roof covers every projected column");
        assertEquals(roof.authored().columns().values().stream().mapToInt(List::size).sum(),
                result.compiled().values().stream().filter(block -> block.owner().equals("roof")).count());
        RectInt bounds = roof.footprint().bounds().orElseThrow();
        int middle = (bounds.x0() + bounds.x1() - 1) / 2;
        int base = roof.baseY();
        RoofSurfaceIndex surface = RoofSurfaceIndex.of(roof);
        for (int i = 0; i < bounds.height(); i++) {
            int z = bounds.z0() + i;
            List<Integer> rows = shaftRoofRows(result, middle, z);
            assertEquals(surface.surfaceY(middle, z).orElseThrow(), rows.getLast());
            assertEquals(roof.lowestSolidY(middle, z).orElseThrow(), rows.getFirst());
            switch (roof.authored().sequence().get(i)) {
                case "A" -> {
                    assertTrue(rows.getFirst() < base, "arch descends below the eave datum");
                    assertTrue(rows.contains(base), "tie crosses the nave");
                    assertTrue(rows.getLast() > base + 1);
                    assertFalse(result.compiled().containsKey(result.world(middle, base + 1, z)),
                            "air between roof skin and tie must remain unfilled");
                }
                case "B" -> {
                    assertEquals(1, rows.size(), "only roof skin over the middle of the open bay");
                    for (int y = base - 1; y < rows.getFirst(); y++) {
                        assertFalse(result.compiled().containsKey(result.world(middle, y, z)),
                                "no flat ceiling at the central view into the roof");
                    }
                }
                case "C" -> assertEquals(rows.getLast() - rows.getFirst() + 1, rows.size(),
                        "gable and skin form the authored end closure");
                default -> throw new AssertionError("fixture section " + roof.authored().sequence().get(i));
            }
        }
    }

    @Test
    void repeatUnitGrowsWholeAndExplicitStretchPreservesArchDepth() throws IOException {
        JsonObject longer = sample();
        dimensions(longer).addProperty("depth", 11);
        dimensions(longer).addProperty("width", 11);
        profile(longer).addProperty("stretch", 5);
        Generated result = build(longer, Direction.NORTH);
        assertSequence(result.roof(), "CBBABBABBABBC");
        RectInt bounds = result.roof().footprint().bounds().orElseThrow();
        assertEquals(13, bounds.width());
        int a = bounds.z0() + 3;
        int left = bounds.x0() + 5;
        Generated original = build(sample(), Direction.NORTH);
        RectInt originalBounds = original.roof().footprint().bounds().orElseThrow();
        List<Integer> originalArch = shaftRoofRows(original, originalBounds.x0() + 5,
                originalBounds.z0() + 3).stream().map(y -> y - original.roof().baseY()).toList();
        for (int x = left; x <= left + 2; x++) {
            assertEquals(originalArch, shaftRoofRows(result, x, a).stream()
                    .map(y -> y - result.roof().baseY()).toList());
        }
    }

    @Test
    void fixedSequenceAndBothRidgeAxesRotateThroughAllHouseFacings() throws IOException {
        JsonObject fixture = sample();
        profile(fixture).add("sequence", JsonParser.parseString("[\"C\",\"B\",\"B\",\"A\",\"B\",\"B\",\"A\",\"B\",\"B\",\"C\"]"));
        for (String axis : List.of("Z", "X")) {
            profile(fixture).addProperty("ridgeAxis", axis);
            dimensions(fixture).addProperty("width", axis.equals("Z") ? 9 : 8);
            dimensions(fixture).addProperty("depth", axis.equals("Z") ? 8 : 9);
            for (Direction direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
                Generated result = build(fixture, direction);
                RoofPlan roof = result.roof();
                assertSequence(roof, "CBBABBABBC");
                RectInt rect = roof.footprint().bounds().orElseThrow();
                int x = rect.x0() + (axis.equals("Z") ? 0 : 1);
                int z = rect.z0() + (axis.equals("Z") ? 1 : 0);
                WorldIntent stair = result.compiled().get(result.world(x, roof.baseY(), z));
                assertNotNull(stair, "first slope cell rotates into the world footprint");
                Direction slope = axis.equals("Z") ? Direction.EAST : Direction.SOUTH;
                assertEquals(result.context().orientation().toWorldDirection(slope).getSerializedName(),
                        stair.state().properties().get("facing"));
                x = rect.x0() + (axis.equals("Z") ? 1 : 3);
                z = rect.z0() + (axis.equals("Z") ? 3 : 1);
                WorldIntent beam = result.compiled().get(result.world(x, roof.baseY(), z));
                assertNotNull(beam);
                assertEquals(result.context().orientation().toWorldDirection(slope).getAxis().getName(),
                        beam.state().properties().get("axis"));
            }
        }
    }

    @Test
    void badSizesAndUncoveredStairProjectionAreReportedRatherThanFilled() throws IOException {
        JsonObject extraLength = sample();
        dimensions(extraLength).addProperty("depth", 9);
        assertTrue(assertThrows(PlanValidationException.class,
                () -> build(extraLength, Direction.NORTH)).getMessage().contains("ridge length 11"));
        JsonObject wide = sample();
        dimensions(wide).addProperty("width", 10);
        assertTrue(assertThrows(PlanValidationException.class,
                () -> build(wide, Direction.NORTH)).getMessage().contains("projected width 12"));
        JsonObject narrow = sample();
        dimensions(narrow).addProperty("width", 8);
        profile(narrow).addProperty("stretch", 5);
        assertTrue(assertThrows(PlanValidationException.class,
                () -> build(narrow, Direction.NORTH)).getMessage().contains("projected width 10"));

        var built = build(sample(), Direction.NORTH);
        var floor = built.assembly().ground().floor();
        var config = ConfigLoader.parseBuilding(sample().toString());
        RectInt rect = built.roof().footprint().bounds().orElseThrow();
        var exception = assertThrows(PlanValidationException.class, () -> RoofCatalog.generate(config.roof(),
                new RoofCatalog.RoofRequest(floor.rooms(), CsgBuilding.of(floor).solidXZ(), CellSet.of(),
                        built.roof().wallTopY(), SEED,
                        new RectInt(rect.x0(), rect.x1(), rect.z1(), rect.z1() + 2),
                        built.assembly().groundShell().wallCells(), config.roof().gableWindows())));
        assertTrue(exception.getMessage().contains("uncovered (first at"));
    }

    @Test
    void invalidConfigRejectsUnboundRoomUnknownSlicesAndSolidConflicts() throws IOException {
        JsonObject wrongId = sample();
        roofRooms(wrongId).add("missing", roofRooms(wrongId).remove("nave"));
        assertConfigFailure(wrongId, "no required room 'missing'");
        JsonObject unknown = sample();
        profile(unknown).getAsJsonObject("sections").add("B", JsonParser.parseString("[\"missing\"]"));
        assertConfigFailure(unknown, "unknown slice 'missing'");
        JsonObject overlaps = sample();
        profile(overlaps).getAsJsonObject("sections").getAsJsonArray("C").add("brackets");
        assertConfigFailure(overlaps, "conflicting glyphs");
        JsonObject noCover = sample();
        profile(noCover).getAsJsonObject("sections").add("B", JsonParser.parseString("[\"brackets\"]"));
        assertConfigFailure(noCover, "no roof cover");
    }

    @Test
    void aTemplateGalleryVoidKeepsItsRoofButATrueMissingCornerDoesNotMatch() throws IOException {
        var config = ConfigLoader.parseBuilding(sample().toString());
        var result = build(sample(), Direction.NORTH);
        RoomPlan hall = result.roof().authored().room();
        RectInt rect = hall.bounds().orElseThrow();
        CellSet voidCells = CellSet.of(new RectInt(rect.x0() + 2, rect.x1() - 2,
                rect.z0() + 2, rect.z1() - 2));
        RoomPlan gallery = hall.withCells(hall.cells().difference(voidCells)).withOpenAirCells(voidCells);
        RoofPlan roof = catalogFor(config, gallery, result.roof().wallTopY());
        assertEquals(result.roof().footprint(), roof.footprint());
        for (CellSet.Cell cell : voidCells) assertTrue(roof.covers(cell.x(), cell.z()));

        CellSet missingCorner = CellSet.of(new RectInt(rect.x0(), rect.x0() + 2, rect.z0(), rect.z0() + 2));
        RoomPlan notAHall = hall.withCells(hall.cells().difference(missingCorner));
        assertTrue(assertThrows(PlanValidationException.class,
                () -> catalogFor(config, notAHall, result.roof().wallTopY())).getMessage()
                .contains("rectangular hall"));
    }

    private static RoofPlan catalogFor(BuildingConfig config, RoomPlan room, int wallTop) {
        return RoofCatalog.generate(config.roof(), new RoofCatalog.RoofRequest(List.of(room),
                room.envelopeCells(), CellSet.of(), wallTop, SEED, null,
                room.envelopeCells().difference(room.cells()), config.roof().gableWindows()));
    }

    private static List<Integer> shaftRoofRows(Generated result, int x, int z) {
        List<Integer> rows = new ArrayList<>();
        for (RoofPlan.AuthoredCell cell : result.roof().authored().columns().get(new RoofPlan.Column(x, z))) {
            WorldIntent written = result.compiled().get(result.world(x, cell.y(), z));
            assertNotNull(written, "authored cell reaches compilation");
            assertEquals("roof", written.owner());
            rows.add(cell.y());
        }
        return rows.stream().sorted().toList();
    }

    private static void assertSequence(RoofPlan roof, String expected) {
        assertEquals(expected, String.join("", roof.authored().sequence()));
    }

    private static void assertConfigFailure(JsonObject fixture, String message) {
        assertTrue(assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(fixture.toString()))
                .getMessage().contains(message));
    }

    private static JsonObject sample() throws IOException {
        try (var stream = RoomRoofTest.class.getResourceAsStream("/roof/ordered_hall.json")) {
            assertNotNull(stream);
            return JsonParser.parseString(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static JsonObject dimensions(JsonObject fixture) {
        return fixture.getAsJsonObject("rooms").getAsJsonArray("required").get(0).getAsJsonObject()
                .getAsJsonArray("dimensions").get(0).getAsJsonObject();
    }

    private static JsonObject roofRooms(JsonObject fixture) {
        return fixture.getAsJsonObject("roof").getAsJsonObject("rooms");
    }

    private static JsonObject profile(JsonObject fixture) {
        return roofRooms(fixture).getAsJsonObject("nave");
    }

    private static Generated build(JsonObject fixture, Direction facing) {
        BuildingConfig config = ConfigLoader.parseBuilding(fixture.toString());
        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        GenerationContext context = new GenerationContext(config.id(), config.category(), "plains",
                SEED, new GridPos(10, 64, 20), facing, style);
        var assembly = HouseGenerator.assemble(context, LightEmissionResolver.NONE, GenerationRuntime.defaults(), config);
        var floor = assembly.ground().floor();
        int wallTop = StoreyLevels.singleStorey(floor.floorY(), config.storeyHeight()).wallTopY();
        var roof = RoofCatalog.generate(config.roof(), new RoofCatalog.RoofRequest(floor.rooms(),
                CsgBuilding.of(floor).solidXZ(), CellSet.of(), wallTop, SEED, null,
                assembly.groundShell().wallCells(), config.roof().gableWindows()));
        return new Generated(context, assembly, roof, BlockIntentCompiler.compile(assembly.plan(), context).stream()
                .collect(Collectors.toMap(WorldIntent::pos, block -> block)));
    }
}
