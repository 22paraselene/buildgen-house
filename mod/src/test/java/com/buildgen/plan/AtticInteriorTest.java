package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.PlainsStyleProfile;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class AtticInteriorTest {
    private static final LightEmissionResolver EMISSION = block -> switch (block.id()) {
        case "minecraft:lantern" -> 15;
        case "minecraft:torch" -> 14;
        default -> 0;
    };

    private static JsonObject building() throws IOException {
        try (var in = AtticInteriorTest.class.getResourceAsStream(
                "/buildgen/configs/building/residential/house.json")) {
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
        }
    }

    private static HouseGenerator.HouseAssembly generate(JsonObject json) {
        return generate(json, 2L);
    }

    private static HouseGenerator.HouseAssembly generate(JsonObject json, long seed) {
        BuildingConfig config = ConfigLoader.parseBuilding(json.toString());
        var context = new GenerationContext("house", "residential", "plains", seed,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
        var assembly = HouseGenerator.assemble(context, EMISSION, GenerationRuntime.defaults(), config);
        assertFalse(BlockIntentCompiler.compile(assembly.plan(), context).isEmpty());
        return assembly;
    }

    private static List<BlockIntent> owned(HouseGenerator.HouseAssembly house, String id) {
        return house.plan().localIntents().stream()
                .filter(b -> b.owner().equals("component." + id)).toList();
    }

    @Test
    void dividerFitsAtticAndOrdinaryRooms() throws IOException {
        var json = building();
        json.getAsJsonObject("roof").add("atticRooms", JsonParser.parseString("""
                [{"template":"attic_storage","furniture":{
                  "partition_shelf":{"count":1,"areaPerCopy":1,"allowLow":true}}}]
                """));
        var house = generate(json);
        var attic = owned(house, "partition_shelf");
        assertFalse(attic.isEmpty());
        assertDivider(house, true);
        assertEquals(attic, owned(generate(json), "partition_shelf"));
        assertLit(house);
        json.getAsJsonObject("roof").remove("atticRooms");
        var living = json.getAsJsonObject("rooms").getAsJsonArray("required").get(0)
                .getAsJsonObject().getAsJsonObject("components");
        living.remove("living_cabinet");
        living.add("partition_shelf", JsonParser.parseString("""
                {"enabled":true,"count":1,"chance":100}
                """));
        assertDivider(generate(json), false);
    }

    private static void assertDivider(HouseGenerator.HouseAssembly house, boolean attic) {
        var blocks = owned(house, "partition_shelf");
        var world = ComponentWorld.of(house.plan().localIntents(), house.ground().floor().floorY());
        int base = attic ? house.ground().program().storeyHeight() + 1 : 1;
        var feet = blocks.stream().map(BlockIntent::pos).filter(p -> p.y() == base).toList();
        assertTrue(feet.size() >= 2 && feet.size() <= 5);
        var first = feet.getFirst();
        int dx = feet.get(1).right() - first.right();
        int dz = feet.get(1).forward() - first.forward();
        assertEquals(1, Math.abs(dx) + Math.abs(dz));
        var behind = world.get(new LocalPos(first.right() - dx, base, first.forward() - dz));
        assertTrue(attic ? behind.owner().startsWith("roof") : behind.owner().startsWith("wall"));
        int expected = 0;
        for (int i = 0; i < feet.size(); i++) {
            int x = first.right() + dx * i, z = first.forward() + dz * i;
            assertEquals(new LocalPos(x, base, z), feet.get(i));
            for (int h = 0; h < 3; h++) {
                var block = world.get(new LocalPos(x, base + h, z));
                if (attic && block != null && (block.owner().startsWith("roof")
                        || block.owner().equals("component.dormer"))) break;
                assertEquals("component.partition_shelf", block.owner());
                expected++;
            }
        }
        assertEquals(expected, blocks.size());
        if (attic) assertTrue(expected > feet.size() && expected < 3 * feet.size());
        for (int y = base; y <= base + 1; y++) {
            assertNull(world.get(new LocalPos(feet.getLast().right() + dx, y, feet.getLast().forward() + dz)));
        }
    }

    @Test
    void rejectsUnknownAndDuplicateTemplates() throws IOException {
        var json = building();
        for (String ids : List.of("[\"does_not_exist\"]",
                "[\"attic_storage\",\"attic_storage\"]")) {
            json.getAsJsonObject("roof").add("atticRooms", JsonParser.parseString(ids));
            assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(json.toString()));
        }
    }

    @Test
    void selectedRoomUsesRealFurnitureAndBothBedHalves() throws IOException {
        var json = building();
        for (String id : List.of("attic_bedroom", "attic_workshop", "attic_storage")) {
            var choices = new com.google.gson.JsonArray();
            choices.add(id);
            json.getAsJsonObject("roof").add("atticRooms", choices);
            var house = generate(json);
            assertFalse(owned(house, "attic_ladder").isEmpty());
            var layout = owned(house, id);
            assertFalse(layout.isEmpty(), id);
            if (id.equals("attic_bedroom")) {
                var parts = layout.stream().flatMap(b -> b.state().property("part").stream())
                        .sorted().toList();
                assertEquals(List.of("foot", "head"), parts);
            }
            assertLit(house);
        }
    }

    @Test
    void unconfiguredAndInaccessibleAtticsRemainEmptyAndLit() throws IOException {
        for (boolean allowAccess : List.of(true, false)) {
            var json = building();
            if (allowAccess) {
                json.getAsJsonObject("roof").remove("atticRooms");
            } else {
                json.getAsJsonObject("components").getAsJsonObject("attic_ladder")
                        .addProperty("enabled", false);
            }
            var house = generate(json);
            assertEquals(allowAccess, !owned(house, "attic_ladder").isEmpty());
            for (String id : List.of("attic_bedroom", "attic_workshop", "attic_storage")) {
                assertTrue(owned(house, id).isEmpty());
            }
            assertLit(house);
        }
    }

    @Test
    void secondStoreyUsesTheActualUpperCeiling() throws IOException {
        var house = generate(building(), 3L);
        assertTrue(house.upper().isPresent());
        assertFalse(owned(house, "attic_bedroom").isEmpty());
        assertLit(house);
    }

    @Test
    void usableAreaExcludesLandingAndFallsBackToEmpty() throws IOException {
        var json = building();
        json.getAsJsonObject("roof").add("atticRooms", JsonParser.parseString(
                "[\"attic_bedroom\",\"attic_workshop\",\"attic_storage\"]"));
        var assembly = generate(json);
        var style = new PlainsStyleProfile();
        int floor = assembly.ground().floor().floorY();
        int height = assembly.ground().program().storeyHeight();
        var roof = RoofGenerator.generateRectangular(assembly.ground().floor().rooms(),
                com.buildgen.csg.CsgBuilding.of(assembly.ground().floor()).solidXZ(),
                CellSet.of(), floor + height - 1, 2L, null, assembly.groundShell().wallCells());
        var context = new ComponentContext(assembly.ground(), assembly.groundShell(), assembly.doors(),
                assembly.upper(), assembly.upperShell(), assembly.flight(),
                MaterialResolver.resolve(style, 2L), Orientation.of(Direction.NORTH), 2L,
                floor, height, -1, floor + height, Optional.empty(), roof, RoofSurfaceIndex.of(roof),
                ConfigLoader.parseBuilding(json.toString()), style);
        var landing = CellSet.of(new RectInt(0, 1, 0, 1));
        for (int width : List.of(2, 3, 4, 5, 6)) {
            var region = CellSet.of(new RectInt(0, width, 0, width == 2 ? 2 : 3));
            var columns = new HashMap<RoofPlan.Column, AtticSpace.Column>();
            for (var c : region) {
                columns.put(new RoofPlan.Column(c.x(), c.z()),
                        new AtticSpace.Column(roof.pieces().getFirst(), 2, 0, false));
            }
            var space = new AtticSpace(columns, List.of(region));
            List<BlockIntent> out = new ArrayList<>();
            RoomTemplatePlanner.furnishAttic(context, ComponentWorld.of(out, floor), out,
                    space, region, landing, context.roofY() + 3);
            String expected = switch (width) {
                case 2 -> "";
                case 3, 4 -> "component.attic_storage";
                case 5 -> "component.attic_workshop";
                default -> "component.attic_bedroom";
            };
            assertEquals(expected.isEmpty(), out.isEmpty());
            for (var intent : out) {
                assertEquals(expected, intent.owner());
                assertFalse(landing.contains(context.planX(intent.pos()), context.planZ(intent.pos())));
            }
        }
    }

    @Test
    void emptyListAndOmissionAreEquivalent() throws IOException {
        var json = building();
        json.getAsJsonObject("roof").remove("atticRooms");
        var empty = generate(json).plan().localIntents();
        json.getAsJsonObject("roof").add("atticRooms", new com.google.gson.JsonArray());
        assertEquals(empty, generate(json).plan().localIntents());
    }

    @Test
    void lanternsAreSingleFreeCellsHangingDirectlyBelowUnchangedSlopes() throws IOException {
        var house = generate(building());
        var lamps = owned(house, "attic_lantern");
        assertFalse(lamps.isEmpty());
        int origin = house.ground().floor().floorY();
        var intents = house.plan().localIntents();
        var before = ComponentWorld.of(intents.stream()
                .filter(b -> !b.owner().equals("component.attic_lantern")).toList(), origin);
        var after = ComponentWorld.of(intents, origin);
        for (var lamp : lamps) {
            assertEquals("true", lamp.state().property("hanging").orElseThrow());
            assertNull(before.get(lamp.pos()));
            var support = new LocalPos(lamp.pos().right(), lamp.pos().y() + 1, lamp.pos().forward());
            assertTrue(before.get(support).owner().startsWith("roof"));
            assertEquals(before.get(support), after.get(support));
            assertTrue(GenerationRuntime.defaults().blocks()
                    .supportsHangingLantern(after.get(support).state()));
            assertTrue(lamp.pos().y() >= house.ground().program().storeyHeight() + 3);
        }
        for (var block : before.values()) {
            if (block.owner().startsWith("roof")) assertEquals(block, after.get(block.pos()));
        }
        assertLit(house);
    }

    @Test
    void optionalExtrasShareTheRoomAndUseLowEdges() throws IOException {
        var json = building();
        var rooms = JsonParser.parseString("""
                [{"template":"attic_bedroom","furniture":{
                  "attic_storage":{"count":3,"areaPerCopy":12,"allowLow":true},
                  "attic_workshop":{"chance":0},
                  "attic_crates":{"count":5,"areaPerCopy":1000,"allowLow":true}
                }}]""");
        json.getAsJsonObject("roof").add("atticRooms", rooms);
        var house = generate(json);
        assertTrue(owned(house, "attic_workshop").isEmpty());
        assertTrue(owned(house, "attic_crates").isEmpty());
        var storage = owned(house, "attic_storage");
        assertEquals(3, storage.size());
        var world = ComponentWorld.of(house.plan().localIntents(), house.ground().floor().floorY());
        assertTrue(storage.stream().anyMatch(b -> {
            var top = world.get(new LocalPos(b.pos().right(), b.pos().y() + 1, b.pos().forward()));
            return top != null && top.owner().startsWith("roof");
        }));
        assertLit(house);
    }

    @Test
    void rejectsInvalidExtraRules() throws IOException {
        var json = building();
        for (String rule : List.of("\"count\":-1", "\"chance\":101", "\"areaPerCopy\":0", "\"required\":true")) {
            var rooms = JsonParser.parseString("[{\"template\":\"attic_storage\",\"furniture\":{"
                    + "\"attic_crates\":{" + rule + "}}}]");
            json.getAsJsonObject("roof").add("atticRooms", rooms);
            assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(json.toString()));
        }
    }

    @Test
    void coveredCeilingStripsBetweenRoofPiecesAreLitToo() throws IOException {
        var house = generate(building(), -6823935073930248610L);
        assertLit(house);
    }

    @Test
    void standingTorchNeedsAnUpperSupportFace() {
        var blocks = GenerationRuntime.defaults().blocks();
        assertTrue(blocks.supportsFloorTorch(BlockSpec.slab("minecraft:birch_slab", true)));
        assertFalse(blocks.supportsFloorTorch(BlockSpec.slab("minecraft:birch_slab", false)));
        assertTrue(blocks.supportsFloorTorch(BlockSpec.stair("minecraft:birch_stairs", Direction.EAST, true)));
        assertFalse(blocks.supportsFloorTorch(BlockSpec.stair("minecraft:birch_stairs", Direction.EAST, false)));
        assertFalse(blocks.supportsFloorTorch(BlockSpec.AIR));
    }

    private static void assertLit(HouseGenerator.HouseAssembly house) {
        assertTrue(house.plan().localIntents().stream()
                .noneMatch(b -> b.state().id().equals("minecraft:light")));
        assertFalse(owned(house, "attic_torch").isEmpty());
        int origin = house.ground().floor().floorY();
        int floor = (house.upper().isPresent() ? house.flight().orElseThrow().upperY() : origin)
                + house.ground().program().storeyHeight();
        var world = ComponentWorld.of(house.plan().localIntents(), origin);
        for (var torch : owned(house, "attic_torch")) {
            assertEquals("minecraft:torch", torch.state().id());
            var p = torch.pos();
            var below = world.get(new LocalPos(p.right(), p.y() - 1, p.forward()));
            assertTrue(GenerationRuntime.defaults().blocks().supportsFloorTorch(below.state()));
            assertEquals(torch, world.get(p));
        }
        var field = LightField.of(world.values(), origin, EMISSION);
        int checked = 0;
        for (BlockIntent block : world.values()) {
            int y = block.pos().y() + origin;
            if (y < floor || !(block.owner().startsWith("ceiling.")
                    || block.owner().startsWith("component.attic_")
                    && !block.owner().equals("component.attic_lantern")
                    && !block.owner().equals("component.attic_torch")
                    && !block.owner().startsWith("component.attic_ladder"))) continue;
            int x = block.pos().right(), z = block.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            if (!field.isOpen(x, y + 1, z)) continue;
            assertTrue(field.brightnessAt(x, y + 1, z) > 0, block.toString());
            checked++;
        }
        assertTrue(checked > 0);
    }
}
