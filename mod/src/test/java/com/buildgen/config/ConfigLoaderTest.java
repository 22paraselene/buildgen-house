package com.buildgen.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.plan.BuildingBlueprint;
import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.plan.HouseSize;
import com.buildgen.plan.RoomProgram;
import com.buildgen.plan.RoomProgramPolicy;
import com.buildgen.plan.RoomType;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.MaterialTags;
import com.buildgen.style.VanillaMaterialTags;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The JSON layer is the data source of the structure and material records. */
class ConfigLoaderTest {

    @Test
    void bundledDefaultsMatchTheShippedTuning() {
        ConfigLoader.Bundle bundle = ConfigLoader.loadBundledDefaults();
        MaterialConfig material = bundle.material();
        BuildingConfig building = bundle.building();

        assertEquals("plains", material.id());
        assertTrue(material.prototype());
        assertTrue(material.biomes().isEmpty());
        for (MaterialSlot slot : MaterialSlot.values()) {
            // Roof region slots are optional and inherit the body roof slot.
            if (slot.optional()) {
                continue;
            }
            assertTrue(material.slots().containsKey(slot), "slot " + slot);
        }

        assertEquals("house", building.id());
        assertEquals("residential", building.category());
        assertEquals("plains", building.styleId());
        assertEquals("house_content", building.contentId());
        assertEquals("default", building.roofKind());
        assertEquals(1, building.components().size());
        assertEquals("attic_ladder", building.components().get(0).id());
        assertEquals(50, building.floors().get(0).weight());
        assertEquals(40, building.floors().get(1).weight());
        assertEquals(10, building.floors().get(2).weight());
        assertEquals(HouseSize.SMALL, building.sizes().get(0).size());
        assertEquals(55, building.sizes().get(0).weight());

        BuildingBlueprint blueprint = building.toBlueprint();
        assertEquals(BuildingBlueprintRegistry.defaultBlueprint(), blueprint);
        assertEquals(
                List.of(RoomType.LIVING, RoomType.KITCHEN, RoomType.BATHROOM, RoomType.BEDROOM),
                blueprint.requiredRooms());
        assertEquals(RoomType.STORAGE, blueprint.optionalRooms().get(0).type());
        assertEquals(RoomType.BEDROOM,
                blueprint.optionalRooms().get(blueprint.optionalRooms().size() - 1).type());
    }

    @Test
    void configuredMaterialResolvesToTheShippedPalette() {
        MaterialConfig material = ConfigLoader.loadBundledMaterial("plains");
        MaterialPalette palette = MaterialResolver.resolve(
                material.rules(), VanillaMaterialTags.DEFAULT, 123L);
        assertEquals("minecraft:cobblestone", palette.foundation().id());
        assertEquals("minecraft:oak_planks", palette.wall().id());
        assertEquals("minecraft:dark_oak_planks", palette.roof().id());
        assertEquals("minecraft:dark_oak_stairs", palette.roofStairs().id());
        assertEquals("minecraft:dark_oak_slab", palette.roofSlab().id());
        assertEquals("minecraft:oak_door", palette.door().id());
        assertEquals("minecraft:glass_pane", palette.glassPane().id());
        assertEquals("minecraft:tripwire", palette.valleyMarker().id());
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.optional()) {
                assertEquals("inherit:" + slot.inheritFrom().orElseThrow().name(),
                        palette.source(slot), "slot " + slot);
            } else {
                assertEquals("pinned", palette.source(slot));
            }
        }
    }

    @Test
    void buildingConfigDrivesTheRuntimeProgram() {
        BuildingConfig building = ConfigLoader.loadBundledBuilding("house");
        BuildingBlueprint blueprint = building.toBlueprint();
        for (long seed = 0; seed < 20; seed++) {
            RoomProgram program = RoomProgramPolicy.choose(seed, blueprint);
            assertEquals(4, program.required().size(), "seed " + seed);
            assertTrue(program.required().get(0).type() == RoomType.LIVING);
            assertTrue(program.optional().stream()
                    .anyMatch(request -> request.type() == RoomType.STORAGE));
        }
    }

    @Test
    void tagFamilyAndPaletteRulesProjectToTheResolver() {
        JsonObject slots = fixedSlots();
        slots.add("WALL", rule(Map.of(
                "mode", "family", "family", "wood",
                "tag", "minecraft:planks", "fallback", "minecraft:oak_planks")));
        slots.add("STAIRS", rule(Map.of(
                "mode", "family", "family", "wood",
                "tag", "minecraft:planks", "fallback", "minecraft:oak_planks")));
        slots.add("ROOF_SURFACE", rule(Map.of(
                "mode", "palette",
                "weights", weights(Map.of(
                        "minecraft:copper_block", 50, "minecraft:oxidized_copper", 50)),
                "fallback", "minecraft:copper_block")));
        MaterialConfig config = ConfigLoader.parseMaterial(materialJson(slots));

        MaterialTags tags = tag -> List.of(
                com.buildgen.plan.BlockSpec.of("minecraft:oak_planks"),
                com.buildgen.plan.BlockSpec.of("minecraft:spruce_planks"),
                com.buildgen.plan.BlockSpec.of("minecraft:birch_planks"),
                com.buildgen.plan.BlockSpec.of("minecraft:jungle_planks"));
        MaterialPalette first = MaterialResolver.resolve(config.rules(), tags, 11L);
        assertEquals(first.require(MaterialSlot.WALL), first.require(MaterialSlot.STAIRS),
                "a family shares one pick across its slots");
        assertEquals("tag:minecraft:planks", first.source(MaterialSlot.WALL));

        boolean copper = false;
        boolean oxidized = false;
        for (long seed = 0; seed < 40; seed++) {
            MaterialPalette palette = MaterialResolver.resolve(config.rules(), tags, seed);
            String id = palette.roof().id();
            copper |= id.equals("minecraft:copper_block");
            oxidized |= id.equals("minecraft:oxidized_copper");
            assertEquals("weights", palette.source(MaterialSlot.ROOF_SURFACE));
        }
        assertTrue(copper && oxidized, "a 50/50 palette must reach both blocks");
    }

    @Test
    void malformedMaterialConfigsAreRejected() {
        JsonObject unknownSlot = fixedSlots();
        unknownSlot.add("NOT_A_SLOT", rule(Map.of("mode", "fixed", "id", "minecraft:stone")));
        assertThrows(ConfigException.class,
                () -> ConfigLoader.parseMaterial(materialJson(unknownSlot)));

        JsonObject missingSlot = fixedSlots();
        missingSlot.remove("DOOR");
        assertThrows(ConfigException.class,
                () -> ConfigLoader.parseMaterial(materialJson(missingSlot)));

        JsonObject optionalOmitted = fixedSlots();
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.optional()) {
                optionalOmitted.remove(slot.name());
            }
        }
        MaterialConfig optionalConfig = ConfigLoader.parseMaterial(materialJson(optionalOmitted));
        assertFalse(optionalConfig.slots().containsKey(MaterialSlot.ROOF_EAVE_STAIRS));

        JsonObject unknownMode = fixedSlots();
        unknownMode.add("DOOR", rule(Map.of("mode", "magic")));
        assertThrows(ConfigException.class,
                () -> ConfigLoader.parseMaterial(materialJson(unknownMode)));

        JsonObject tagWithoutFallback = fixedSlots();
        tagWithoutFallback.add("DOOR", rule(Map.of(
                "mode", "tag", "tag", "minecraft:planks")));
        assertThrows(ConfigException.class,
                () -> ConfigLoader.parseMaterial(materialJson(tagWithoutFallback)));

        JsonObject badPalette = fixedSlots();
        badPalette.add("DOOR", rule(Map.of(
                "mode", "palette",
                "weights", weights(Map.of("minecraft:oak_door", 90)),
                "fallback", "minecraft:oak_door")));
        assertThrows(ConfigException.class,
                () -> ConfigLoader.parseMaterial(materialJson(badPalette)));

        JsonObject familyMismatch = fixedSlots();
        familyMismatch.add("WALL", rule(Map.of(
                "mode", "family", "family", "wood",
                "tag", "minecraft:planks", "fallback", "minecraft:oak_planks")));
        familyMismatch.add("STAIRS", rule(Map.of(
                "mode", "family", "family", "wood",
                "tag", "minecraft:logs", "fallback", "minecraft:oak_log")));
        assertThrows(ConfigException.class,
                () -> ConfigLoader.parseMaterial(materialJson(familyMismatch)));

        assertThrows(ConfigException.class, () -> ConfigLoader.parseMaterial("{"));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseMaterial(
                "{\"id\":\"x\",\"prototype\":true,\"biomes\":[\"minecraft:is_forest\"],"
                        + "\"slots\":{}}"));
    }

    @Test
    void malformedBuildingConfigsAreRejected() {
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                "{\"id\":\"house\",\"category\":\"residential\",\"style\":\"plains\","
                        + "\"content\":\"house_content\",\"roof\":\"unknown\","
                        + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                        + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                        + "\"rooms\":{\"required\":[{\"type\":\"LIVING\"}]},\"components\":[]}"));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                "{\"id\":\"house\",\"category\":\"residential\",\"style\":\"plains\","
                        + "\"content\":\"house_content\",\"roof\":\"default\","
                        + "\"floors\":[{\"floors\":1,\"weight\":50}],"
                        + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                        + "\"rooms\":{\"required\":[{\"type\":\"LIVING\"}]},\"components\":[]}"));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                "{\"id\":\"house\",\"category\":\"residential\",\"style\":\"plains\","
                        + "\"content\":\"house_content\",\"roof\":\"default\","
                        + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                        + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                        + "\"rooms\":{\"required\":[{\"type\":\"KITCHEN\"}]},\"components\":[]}"));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                "{\"id\":\"house\",\"category\":\"residential\",\"style\":\"plains\","
                        + "\"content\":\"house_content\",\"roof\":\"default\","
                        + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                        + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                        + "\"rooms\":{\"required\":[{\"type\":\"GARAGE\"}]},\"components\":[]}"));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                "{\"id\":\"house\",\"category\":\"residential\",\"style\":\"plains\","
                        + "\"content\":\"house_content\",\"roof\":\"default\","
                        + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                        + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                        + "\"rooms\":{\"required\":[{\"type\":\"LIVING\"}]},"
                        + "\"components\":[{\"id\":\"tower\"}]}"));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                "{\"id\":\"house\",\"category\":\"residential\",\"style\":\"plains\","
                        + "\"content\":\"house_content\",\"roof\":\"default\","
                        + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                        + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                        + "\"rooms\":{\"required\":[{\"type\":\"LIVING\"}]},"
                        + "\"components\":[],\"extra\":1}"));
    }

    @Test
    void bundledReferencesMustMatch() {
        MaterialConfig material = ConfigLoader.loadBundledMaterial("plains");
        BuildingConfig building = ConfigLoader.loadBundledBuilding("house");
        ContentConfig content = ConfigLoader.loadBundledContent("house_content");
        ConfigLoader.Bundle bundle = ConfigLoader.loadBundle(material, building, content);
        assertEquals("house", bundle.building().id());

        ContentConfig otherContent = new ContentConfig("other_content", List.of(), List.of(), List.of());
        assertThrows(ConfigException.class,
                () -> ConfigLoader.loadBundle(material, building, otherContent));
    }

    // ---------------------------------------------------------------- helpers

    private static JsonObject fixedSlots() {
        JsonObject slots = new JsonObject();
        for (MaterialSlot slot : MaterialSlot.values()) {
            slots.add(slot.name(), rule(Map.of("mode", "fixed", "id", "minecraft:stone")));
        }
        return slots;
    }

    private static JsonObject rule(Map<String, Object> fields) {
        JsonObject rule = new JsonObject();
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof JsonObject object) {
                rule.add(entry.getKey(), object);
            } else if (value instanceof Integer number) {
                rule.addProperty(entry.getKey(), number);
            } else {
                rule.addProperty(entry.getKey(), String.valueOf(value));
            }
        }
        return rule;
    }

    private static JsonObject weights(Map<String, Integer> values) {
        JsonObject weights = new JsonObject();
        values.forEach(weights::addProperty);
        return weights;
    }

    private static String materialJson(JsonObject slots) {
        JsonObject root = new JsonObject();
        root.addProperty("id", "test_material");
        root.addProperty("prototype", false);
        root.add("slots", slots);
        return root.toString();
    }

    @Test
    void aRegisteredComponentCanBeConfigured() {
        String building = "{\"id\":\"silled\",\"category\":\"residential\","
                + "\"style\":\"plains\",\"content\":\"house_content\","
                + "\"roof\":\"default\","
                + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                + "\"rooms\":{\"required\":[{\"type\":\"LIVING\"}]},"
                + "\"components\":[{\"id\":\"window_sill\","
                + "\"parameters\":{\"note\":\"test\"}}]}";
        BuildingConfig config = ConfigLoader.parseBuilding(building);
        assertEquals("window_sill", config.components().get(0).id());
        assertEquals("test", config.components().get(0).parameters().get("note"));
        assertTrue(ComponentCatalog.supportsComponent("window_sill"));
    }



    @Test
    void roomComponentChancesAreDataDrivenAndValidated() {
        BuildingConfig demo = ConfigLoader.loadBundledBuilding("house_chimney");
        Map<RoomType, Map<String, Integer>> chances = demo.roomComponentChances();
        assertEquals(100, chances.get(RoomType.LIVING).get("chimney"));
        assertEquals(50, chances.get(RoomType.KITCHEN).get("chimney"));
        assertEquals(2, demo.components().size());
        assertEquals("chimney", demo.components().get(0).id());
        assertEquals("attic_ladder", demo.components().get(1).id());

        String valid = "{\"id\":\"x\",\"category\":\"residential\","
                + "\"style\":\"plains\",\"content\":\"house_content\","
                + "\"roof\":\"default\","
                + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                + "\"rooms\":{\"required\":[{\"type\":\"LIVING\","
                + "\"components\":{\"chimney\":40}}]},\"components\":[]}";
        BuildingConfig parsed = ConfigLoader.parseBuilding(valid);
        assertEquals(40, parsed.roomComponentChances().get(RoomType.LIVING).get("chimney"));

        String unknownComponent = valid.replace("\"chimney\":40", "\"bogus\":40");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(unknownComponent));

        String badChance = valid.replace("\"chimney\":40", "\"chimney\":0");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(badChance));
    }



    @Test
    void fixedMaterialsMayCarryBlockStates() {
        JsonObject slots = fixedSlots();
        slots.add("WALL", rule(Map.of(
                "mode", "fixed",
                "id", "minecraft:oak_stairs",
                "properties", weights(Map.of("facing", 1)))));
        // properties must be strings, not numbers
        assertThrows(ConfigException.class,
                () -> ConfigLoader.parseMaterial(materialJson(slots)));

        JsonObject valid = fixedSlots();
        JsonObject properties = new JsonObject();
        properties.addProperty("facing", "east");
        properties.addProperty("half", "top");
        JsonObject wall = new JsonObject();
        wall.addProperty("mode", "fixed");
        wall.addProperty("id", "minecraft:oak_stairs");
        wall.add("properties", properties);
        valid.add("WALL", wall);
        MaterialConfig config = ConfigLoader.parseMaterial(materialJson(valid));
        assertEquals("east",
                config.slots().get(MaterialSlot.WALL).pinned().property("facing").orElseThrow());
        assertEquals("top",
                config.slots().get(MaterialSlot.WALL).pinned().property("half").orElseThrow());
    }

    @Test
    void componentGlyphsSelectStairFacingHalfAndMaterial() {
        String json = "{\"id\":\"tower\",\"glyphSlots\":{\"STAIR\":\"CHIMNEY_STAIRS\","
                + "\"SLAB\":\"ROOF_SLAB\"},\"tokens\":{\"X\":\"STAIR:EAST:TOP:STAIRS\","
                + "\"#\":\"CHIMNEY_BRICK\"},\"widths\":[{\"width\":3,\"sections\":"
                + "[{\"anchor\":\"FLOOR\",\"grid\":[\"#▲△▁\",\"##\"]}]}]}";
        ComponentProfile profile = ConfigLoader.parseComponentProfile(json);

        ComponentProfile.TokenAction up = profile.actionAt('▲');
        assertEquals(ComponentProfile.TokenKind.STAIR, up.kind());
        assertEquals(net.minecraft.core.Direction.NORTH, up.facing());
        assertEquals(false, up.top());
        assertEquals(MaterialSlot.CHIMNEY_STAIRS, up.slot());

        ComponentProfile.TokenAction upsideDown = profile.actionAt('△');
        assertTrue(upsideDown.top());
        assertEquals(net.minecraft.core.Direction.NORTH, upsideDown.facing());

        ComponentProfile.TokenAction slab = profile.actionAt('▁');
        assertEquals(ComponentProfile.TokenKind.SLAB, slab.kind());
        assertEquals(false, slab.top());
        assertEquals(MaterialSlot.ROOF_SLAB, slab.slot());

        ComponentProfile.TokenAction explicit = profile.actionAt('X');
        assertEquals(ComponentProfile.TokenKind.STAIR, explicit.kind());
        assertEquals(net.minecraft.core.Direction.EAST, explicit.facing());
        assertTrue(explicit.top());
        assertEquals(MaterialSlot.STAIRS, explicit.slot());

        ComponentProfile.TokenAction none = profile.actionAt('.');
        assertEquals(ComponentProfile.TokenKind.NONE, none.kind());
        assertThrows(ConfigException.class, () -> profile.actionAt('Z'));
    }


}
