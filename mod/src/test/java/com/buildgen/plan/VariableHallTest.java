package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.StylePack;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class VariableHallTest {
    private static final long SEED = 12;

    private record Built(GenerationContext context, RoofPlan roof, Map<GridPos, WorldIntent> blocks,
            int floorY) {
        WorldIntent at(int x, int y, int z) {
            return blocks.get(context.orientation().toWorld(context.origin(),
                    new LocalPos(x, y - floorY, z + HouseBlockPlanner.FORWARD_OFFSET)));
        }
    }

    @Test
    void authoredSlopesRiseAsWholeSegmentsWhileTieAndArchKeepTheirHeight() throws IOException {
        Built small = build(sizeOnly(sample(), 0), Direction.NORTH);
        Built large = build(sizeOnly(sample(), 2), Direction.NORTH);
        assertEquals("CBBABBABBC", String.join("", small.roof().authored().sequence()));
        assertEquals("CBBABBABBABBC", String.join("", large.roof().authored().sequence()));
        assertEquals(2, ridge(large) - ridge(small));
        RectInt a = frame(small), b = frame(large);
        assertEquals(4, b.width() - a.width());
        assertEquals(3, b.height() - a.height());
        int[] baseHalf = {0, 1, 2, 3, 4, 5};
        int[] grownHalf = {0, 1, 2, 3, 4, 5, 6, 7};
        for (int i = 0; i < grownHalf.length; i++) {
            int z = b.z0() + 1;
            assertEquals(large.roof().baseY() + grownHalf[i], large.roof().cellAt(b.x0() + i, z).orElseThrow().y());
            assertEquals(large.roof().baseY() + grownHalf[i], large.roof().cellAt(b.x1() - 1 - i, z).orElseThrow().y());
            if (i < baseHalf.length) {
                assertEquals(small.roof().baseY() + baseHalf[i],
                        small.roof().cellAt(a.x0() + i, a.z0() + 1).orElseThrow().y());
            }
        }
        for (Built hall : List.of(small, large)) {
            RectInt frame = frame(hall);
            int center = (frame.x0() + frame.x1() - 1) / 2;
            int base = hall.roof().baseY();
            for (int i = 1; i < frame.height() - 1; i++) {
                int z = frame.z0() + i;
                boolean arch = hall.roof().authored().sequence().get(i).equals("A");
                assertEquals(arch ? base - 1 : ridge(hall), hall.roof().lowestSolidY(center, z).orElseThrow());
                if (arch) {
                    assertEquals("roof", hall.at(center, base - 1, z).owner());
                    assertEquals("roof", hall.at(center, base, z).owner());
                    assertEquals("roof", hall.at(frame.x0() + 1, base - 3, z).owner());
                } else {
                    assertTrue(hall.at(center, base, z) == null, "open bays must not become a flat ceiling");
                }
                assertTrue(hall.at(center, base + 1, z) == null, "the shaft above the framing stays open");
            }
            for (int z : List.of(frame.z0(), frame.z1() - 1)) {
                for (int x = frame.x0(); x < frame.x1(); x++) {
                    int top = hall.roof().cellAt(x, z).orElseThrow().y();
                    for (int y = base; y <= top; y++) {
                        assertNotNull(hall.at(x, y, z), "explicit gable carry must close the widened end");
                    }
                }
            }
        }
    }

    @Test
    void drawnHangingEavesOccupyOnlyThePaintedColumnsAndRotateWithTheRoof() throws IOException {
        for (String axis : List.of("Z", "X")) {
            boolean ridgeZ = axis.equals("Z");
            var fixture = ridgeZ ? sizeOnly(sample(), 2) : xRidge(sample());
            int offset = ridgeZ ? -1 : 0;
            profile(fixture).getAsJsonObject("slices").getAsJsonObject("eaves").addProperty("baseY", offset);
            var withoutEaves = fixture.deepCopy();
            var sections = profile(withoutEaves).getAsJsonObject("sections");
            sections.getAsJsonArray("A").remove(1);
            sections.getAsJsonArray("B").remove(1);
            for (Direction facing : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
                Built hall = build(fixture, facing);
                Built reference = build(withoutEaves, facing);
                RectInt frame = frame(hall);
                assertEquals(frame(reference), frame, "eaves must not move the original walls");
                int length = ridgeZ ? frame.height() : frame.width();
                int eaveY = hall.roof().baseY() + offset;
                assertEquals(2 * (length - 2), hall.roof().eaveCells().size());
                assertEquals(frame.area() + hall.roof().eaveCells().size(), hall.roof().footprint().size());
                var surfaces = RoofSurfaceIndex.of(hall.roof());
                for (int along = 0; along < length; along++) {
                    for (boolean low : List.of(true, false)) {
                        int x = ridgeZ ? low ? frame.x0() - 1 : frame.x1() : frame.x0() + along;
                        int z = ridgeZ ? frame.z0() + along : low ? frame.z0() - 1 : frame.z1();
                        if (along == 0 || along == length - 1) {
                            assertFalse(hall.roof().footprint().contains(x, z), "blank outer columns are not eaves");
                            assertEquals(reference.at(x, eaveY, z), hall.at(x, eaveY, z), "no implicit gable overhang");
                        } else {
                            assertTrue(hall.roof().eaveCells().contains(x, z));
                            assertTrue(hall.roof().covers(x, z));
                            assertEquals(eaveY, surfaces.surfaceY(x, z).orElseThrow());
                            assertEquals(eaveY, hall.roof().lowestSolidY(x, z).orElseThrow());
                            assertEquals(reference.at(x, eaveY - 1, z), hall.at(x, eaveY - 1, z),
                                    "walls do not grow under an eave");
                            assertEquals("roof", hall.at(x, eaveY, z).owner());
                            Direction across = ridgeZ ? Direction.EAST : Direction.SOUTH;
                            assertEquals(hall.context().orientation().toWorldDirection(low ? across : across.getOpposite())
                                    .getSerializedName(), hall.at(x, eaveY, z).state().properties().get("facing"));
                        }
                    }
                }
            }
        }
    }

    @Test
    void mixedPairsUseTheSameSeedAndWeightsAsTheOriginalLegalList() throws IOException {
        var mixed = sample();
        var noInvalid = mixed.deepCopy();
        dimensions(noInvalid).remove(1);
        BuildingConfig raw = config(mixed);
        BuildingConfig reference = config(noInvalid);
        var originalLegal = reference.requiredRooms().getFirst().dimensions();
        Set<RoomDimensions> observed = new java.util.HashSet<>();
        for (long seed = 0; seed < 64; seed++) {
            RoomDimensions expected = originalLegal.choose(seed, "rooms.ground.nave.0.dimensions");
            var actual = RoomProgramPolicy.choose(seed, raw.toBlueprint(), 1, raw.rules().layout().mode())
                    .required().getFirst();
            assertEquals(expected, new RoomDimensions(actual.targetWidth(), actual.targetHeight()));
            if (observed.add(expected)) {
                Built hall = build(mixed, Direction.NORTH, seed, plains());
                assertEquals(expected.width() + 2, frame(hall).width());
                assertEquals(expected.height() + 2, frame(hall).height());
            }
        }
        assertEquals(originalLegal.choices().size(), observed.size());
    }

    @Test
    void noSolutionNamesTheCandidateAndTheGapBeforeLayout() throws IOException {
        var bad = sizeOnly(sample(), 1);
        var lengthOnly = JsonParser.parseString("{\"width\":9,\"depth\":9}");
        dimensions(bad).add(lengthOnly);
        var failure = assertThrows(PlanValidationException.class, () -> build(bad, Direction.NORTH));
        assertTrue(failure.getMessage().contains("nave has no compatible room dimensions"));
        assertTrue(failure.getMessage().contains("10×9") && failure.getMessage().contains("transverse repeat unit 4"));
        assertTrue(failure.getMessage().contains("9×9") && failure.getMessage().contains("ridge length 11"));

        var extreme = sizeOnly(sample(), 2);
        profile(extreme).getAsJsonObject("across").addProperty("rise", Integer.MAX_VALUE);
        var height = assertThrows(PlanValidationException.class, () -> build(extreme, Direction.NORTH));
        assertTrue(height.getMessage().contains("exceeds the packed Y span"));
    }

    @Test
    void onlyExactNonreplaceableOuterStructureConflictsWithEaves() throws IOException {
        var fixture = sizeOnly(sample(), 0);
        room(fixture).getAsJsonObject("roomStructure").addProperty("profile", "eave_facade");
        StylePack collision = facade(6);
        var failure = assertThrows(PlanValidationException.class,
                () -> build(fixture, Direction.NORTH, SEED, collision));
        assertTrue(failure.getMessage().contains("authored eave conflicts with wall at ("));
        Built clear = build(fixture, Direction.NORTH, SEED, facade(5));
        RectInt frame = frame(clear);
        int z = frame.z0() + 1;
        int y = clear.roof().baseY() - 1;
        assertEquals("roof", clear.at(frame.x0() - 1, y, z).owner());
        assertEquals("wall", clear.at(frame.x0() - 1, y - 1, z).owner());

        BlockSpec material = BlockSpec.of("minecraft:stone");
        var column = new RoofPlan.Column(frame.x0() - 1, z);
        LocalPos pos = new LocalPos(0, 0, 0);
        HouseBlockPlanner.requireEaveSpace(new BlockIntent(pos, BlockSpec.AIR, "air", 90), material, column, y, "nave");
        HouseBlockPlanner.requireEaveSpace(new BlockIntent(pos, BlockSpec.of("minecraft:dirt"), "optional", 90, true),
                material, column, y, "nave");

        var doors = assertThrows(PlanValidationException.class,
                () -> build(xRidge(sample()), Direction.NORTH));
        assertTrue(doors.getMessage().matches(".*authored eave conflicts with door\\.entry at \\(-?\\d+, -?\\d+, -?\\d+\\)"));
    }

    @Test
    void aRoomThatDoesNotApplyToTheChosenFloorDoesNotFilterItsDimensions() throws IOException {
        var fixture = sizeOnly(sample(), 1);
        fixture.addProperty("storeyHeight", 5);
        fixture.add("floors", JsonParser.parseString("[{\"floors\":1,\"weight\":50},{\"floors\":2,\"weight\":50}]"));
        room(fixture).add("targetFloors", JsonParser.parseString("[2]"));
        fixture.getAsJsonObject("rooms").getAsJsonArray("required").add(JsonParser.parseString("""
                {"id":"other_nave","type":"LIVING","targetFloors":[1],"dimensions":[{"width":9,"depth":8}]}
                """));
        BuildingConfig config = config(fixture);
        var blueprint = config.toBlueprint();
        var mode = config.rules().layout().mode();
        assertEquals("other_nave", RoomProgramPolicy.choose(SEED, blueprint, 1, mode).required().getFirst().configRoomId());
        assertTrue(assertThrows(PlanValidationException.class,
                () -> RoomProgramPolicy.choose(SEED, blueprint, 2, mode)).getMessage().contains("nave has no compatible"));
    }

    private static StylePack facade(int y) {
        StylePack base = plains();
        var structures = new HashMap<>(base.roomStructures());
        var profile = ConfigLoader.parseRoomStructureProfile("""
                {"id":"eave_facade","base":"WALL","tokens":{"W":"WALL"},
                 "sections":[{"anchors":["STOREY_1"],"from":"FLOOR","offset":%d,
                   "corner":["W"],"edge":["W"],"center":["."],"outerEdge":{"all":["."],"left":["W"]}},
                  {"anchors":["STOREY_1"],"from":"FLOOR","offset":%d,
                   "corner":["W"],"edge":["W"],"center":["."]}]}
                """.formatted(y, y + 1));
        structures.put(profile.id(), profile);
        return new LoadedStylePack("eave_test", base.prototype(), Set.of(), base.material(),
                base.components(), structures, base.specialRooms());
    }

    private static int ridge(Built hall) {
        return hall.roof().cells().values().stream().mapToInt(RoofPlan.RoofCell::y).max().orElseThrow();
    }

    private static RectInt frame(Built hall) { return hall.roof().authored().room().projectionCube(); }

    private static StylePack plains() { return ConfigLoader.loadBundledStylePack("plains"); }

    private static Built build(JsonObject fixture, Direction facing) { return build(fixture, facing, SEED, plains()); }

    private static Built build(JsonObject fixture, Direction facing, long seed, StylePack style) {
        BuildingConfig config = config(fixture);
        var context = new GenerationContext(config.id(), config.category(), style.id(), seed,
                new GridPos(10, 64, 20), facing, style);
        var assembly = HouseGenerator.assemble(context, LightEmissionResolver.NONE, GenerationRuntime.defaults(), config);
        var floor = assembly.ground().floor();
        int wallTop = StoreyLevels.singleStorey(floor.floorY(), config.storeyHeight()).wallTopY();
        var roof = RoofCatalog.generate(config.roof(), new RoofCatalog.RoofRequest(floor.rooms(),
                CsgBuilding.of(floor).solidXZ(), CellSet.of(), wallTop, seed, null,
                assembly.groundShell().wallCells(), config.roof().gableWindows()));
        return new Built(context, roof, BlockIntentCompiler.compile(assembly.plan(), context).stream()
                .collect(Collectors.toMap(WorldIntent::pos, block -> block)), floor.floorY());
    }

    private static BuildingConfig config(JsonObject fixture) { return ConfigLoader.parseBuilding(fixture.toString()); }

    private static JsonObject sample() throws IOException {
        try (var resource = VariableHallTest.class.getResourceAsStream("/roof/variable_hall.json")) {
            assertNotNull(resource);
            return JsonParser.parseString(new String(resource.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static JsonObject sizeOnly(JsonObject fixture, int choice) {
        var chosen = dimensions(fixture).get(choice);
        var list = new JsonArray();
        list.add(chosen);
        room(fixture).add("dimensions", list);
        return fixture;
    }

    private static JsonObject xRidge(JsonObject fixture) {
        sizeOnly(fixture, 2);
        profile(fixture).addProperty("ridgeAxis", "X");
        dimensions(fixture).get(0).getAsJsonObject().addProperty("width", 11);
        dimensions(fixture).get(0).getAsJsonObject().addProperty("depth", 13);
        return fixture;
    }

    private static JsonObject room(JsonObject fixture) {
        return fixture.getAsJsonObject("rooms").getAsJsonArray("required").get(0).getAsJsonObject();
    }

    private static JsonArray dimensions(JsonObject fixture) { return room(fixture).getAsJsonArray("dimensions"); }

    private static JsonObject profile(JsonObject fixture) {
        return fixture.getAsJsonObject("roof").getAsJsonObject("rooms").getAsJsonObject("nave");
    }
}
