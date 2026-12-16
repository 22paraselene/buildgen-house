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
import com.buildgen.style.StylePack;
import com.buildgen.style.VanillaMaterialTags;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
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
        assertEquals(6, building.components().size());
        assertTrue(building.components().containsKey("stair_rooms"));
        assertTrue(building.components().containsKey("doors"));
        assertTrue(building.components().containsKey("windows"));
        assertTrue(building.components().containsKey("attic_ladder"));
        assertTrue(building.components().containsKey("dormer"));
        assertTrue(building.components().containsKey("support_posts"));
        assertEquals(50, building.floors().get(0).weight());
        assertEquals(40, building.floors().get(1).weight());
        assertEquals(10, building.floors().get(2).weight());
        assertEquals(HouseSize.SMALL, building.sizes().get(0).size());
        assertEquals(55, building.sizes().get(0).weight());

        BuildingBlueprint blueprint = building.toBlueprint();
        assertEquals(BuildingBlueprintRegistry.defaultBlueprint(), blueprint);
        assertEquals(
                List.of(RoomType.LIVING, RoomType.KITCHEN, RoomType.BATHROOM, RoomType.BEDROOM),
                blueprint.requiredRooms().stream()
                        .map(BuildingBlueprint.RequiredRoomRule::type).toList());
        assertEquals(List.of("living", "kitchen", "bathroom", "bedroom"),
                blueprint.requiredRooms().stream()
                        .map(BuildingBlueprint.RequiredRoomRule::configRoomId).toList());
        assertEquals(RoomType.STORAGE, blueprint.optionalRooms().get(0).type());
        assertEquals(RoomType.BEDROOM,
                blueprint.optionalRooms().get(blueprint.optionalRooms().size() - 1).type());
        assertEquals(new com.buildgen.plan.RoomDimensions(10, 10),
                building.requiredRooms().get(0).dimensions().target(RoomType.LIVING,
                        HouseSize.SMALL));
        assertEquals(new com.buildgen.plan.RoomDimensions(14, 12),
                building.requiredRooms().get(0).dimensions().target(RoomType.LIVING,
                        HouseSize.MEDIUM));
        assertEquals(RoomStructureRef.DEFAULT, building.roomStructureFor("living"));
        assertEquals(2, building.upperRequiredRooms().size());
        assertEquals(3, building.upperOptionalRooms().size());
        assertEquals(2, building.rules().upperSupport().reach());
        assertTrue(building.rules().upperSupport().braces());
    }

    @Test
    void configuredMaterialResolvesToTheShippedPalette() {
        MaterialConfig material = ConfigLoader.loadBundledMaterial("plains");
        MaterialPalette palette = MaterialResolver.resolve(
                material.rules(), VanillaMaterialTags.DEFAULT, 123L);
        assertEquals("minecraft:cobblestone", palette.foundation().id());
        assertEquals("minecraft:snow_block", palette.wall().id());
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
        JsonObject customSlot = fixedSlots();
        customSlot.add("CUSTOM_STONE", rule(Map.of("mode", "fixed", "id", "minecraft:stone")));
        MaterialConfig withCustom = ConfigLoader.parseMaterial(materialJson(customSlot));
        assertTrue(withCustom.slots().containsKey(MaterialSlot.of("CUSTOM_STONE")));
        MaterialPalette customPalette = MaterialResolver.resolve(
                withCustom.rules(), VanillaMaterialTags.DEFAULT, 1L);
        assertEquals("minecraft:stone",
                customPalette.require(MaterialSlot.of("CUSTOM_STONE")).id());

        JsonObject invalidSlot = fixedSlots();
        invalidSlot.add("bad-slot", rule(Map.of("mode", "fixed", "id", "minecraft:stone")));
        assertThrows(ConfigException.class,
                () -> ConfigLoader.parseMaterial(materialJson(invalidSlot)));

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
        String valid = "{\"id\":\"house\",\"category\":\"residential\",\"style\":\"plains\","
                + "\"content\":\"house_content\",\"roof\":{\"kind\":\"default\"},"
                + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                + "\"rooms\":{\"required\":[{\"id\":\"living\",\"type\":\"LIVING\"}]},"
                + "\"components\":{}}";
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("{\"kind\":\"default\"}", "{\"kind\":\"unknown\"}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"weight\":100}", "\"weight\":50}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"type\":\"LIVING\"", "\"type\":\"KITCHEN\"")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"type\":\"LIVING\"", "\"type\":\"GARAGE\"")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"components\":{}", "\"components\":{\"tower\":{}}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"components\":{}", "\"components\":{},\"extra\":1")));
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

    @Test
    void typedComponentSchemaRejectsOldOrInvalidFields() {
        String valid = "{\"id\":\"typed\",\"category\":\"residential\",\"style\":\"plains\","
                + "\"content\":\"house_content\",\"roof\":"
                + "{\"kind\":\"default\",\"gableWindows\":{\"enabled\":true,\"chance\":25,"
                + "\"count\":1,\"height\":\"AUTO\",\"widthPriority\":[2,1]}},"
                + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                + "\"rooms\":{\"required\":[{\"id\":\"living\",\"type\":\"LIVING\","
                + "\"components\":{\"windows\":{\"storeys\":"
                + "{\"1\":{\"chance\":80,\"count\":2}}}}}]},"
                + "\"components\":{\"attic_ladder\":{\"count\":{\"min\":1,\"max\":2},"
                + "\"secondChance\":50}}}";
        BuildingConfig config = ConfigLoader.parseBuilding(valid);
        assertEquals(80, config.roomRules("living").get("windows")
                .storey(1).chance());
        assertEquals(2, config.components().get("attic_ladder").count().max());

        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"type\":\"LIVING\"", "\"type\":\"LIVING\",\"weight\":100")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"chance\":25", "\"chance\":101")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"count\":2", "\"count\":-1")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("{\"1\":{\"chance\":80", "{\"0\":{\"chance\":80")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"height\":\"AUTO\"", "\"height\":\"FIXED\"")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"id\":\"living\"", "\"id\":\"living\",\"extra\":1")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"id\":\"living\",\"type\":\"LIVING\"",
                        "\"id\":\"living\",\"type\":\"LIVING\"},"
                                + "{\"id\":\"living\",\"type\":\"KITCHEN\"")));
    }

    @Test
    void slabModeAndNearAlignmentRangeAreStrictlyParsed() {
        BuildingConfig house = ConfigLoader.loadBundledBuilding("house");
        assertEquals(BuildingConfig.SlabMode.CEILING, house.rules().slabMode());
        assertEquals(2, house.rules().layout().cornerAlignment().range());

        String base = "{\"id\":\"slab_test\",\"category\":\"residential\","
                + "\"style\":\"plains\",\"content\":\"house_content\","
                + "\"roof\":{\"kind\":\"default\"},"
                + "\"floors\":[{\"floors\":2,\"weight\":100}],"
                + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                + "\"rooms\":{\"required\":[{\"id\":\"living\",\"type\":\"LIVING\"}]},"
                + "\"rules\":{\"slabMode\":\"FLOOR\","
                + "\"layout\":{\"cornerAlignment\":{\"range\":4}}},\"components\":{}}";
        BuildingConfig parsed = ConfigLoader.parseBuilding(base);
        assertEquals(BuildingConfig.SlabMode.FLOOR, parsed.rules().slabMode());
        assertEquals(4, parsed.rules().layout().cornerAlignment().range());
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                base.replace("FLOOR", "UNKNOWN")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                base.replace("\"range\":4", "\"range\":17")));
    }

    @Test
    void layoutRulesAreTypedAndDefaultToTheShippedPlanner() {
        BuildingConfig plain = ConfigLoader.loadBundledBuilding("house");
        assertEquals(LayoutConfig.DEFAULT, plain.rules().layout());

        String valid = "{\"id\":\"layout\",\"category\":\"residential\","
                + "\"style\":\"plains\",\"content\":\"house_content\","
                + "\"roof\":{\"kind\":\"default\"},"
                + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                + "\"rooms\":{\"required\":[{\"id\":\"living\",\"type\":\"LIVING\"}]},"
                + "\"rules\":{\"layout\":{"
                + "\"roomOrder\":{\"sequence\":[\"living\",\"kitchen\"],\"chance\":40},"
                + "\"passes\":[{\"name\":\"corridor\",\"chance\":0},"
                + "{\"name\":\"weldGaps\",\"chance\":100}],"
                + "\"candidateScan\":{\"mode\":\"CYCLIC\",\"headChoices\":2},"
                + "\"entranceSkew\":{\"chance\":10,\"relaxFromAttempt\":3},"
                + "\"cornerAlignment\":{\"range\":3},"
                + "\"finalAlign\":{\"maxPasses\":4,\"step\":2},"
                + "\"weldGaps\":{\"maxPasses\":1,\"step\":1}}},"
                + "\"components\":{}}";
        BuildingConfig config = ConfigLoader.parseBuilding(valid);
        LayoutConfig layout = config.rules().layout();
        assertEquals(List.of("living", "kitchen"), layout.roomOrder().sequence());
        assertEquals(40, layout.roomOrder().chance());
        assertEquals(2, layout.candidateScan().headChoices());
        assertEquals(10, layout.entranceSkew().chance());
        assertEquals(3, layout.entranceSkew().relaxFromAttempt());
        assertEquals(3, layout.cornerAlignment().range());
        assertEquals(4, layout.finalAlign().maxPasses());
        assertEquals(2, layout.finalAlign().step());
        assertEquals(0, layout.passChance("corridor", 50));
        assertEquals(100, layout.passChance("weldGaps", 100));
        assertEquals(100, layout.passChance("carve", 100));

        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"mode\":\"CYCLIC\"", "\"mode\":\"RANDOM\"")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"range\":3", "\"range\":2,\"extra\":1")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"headChoices\":2", "\"headChoices\":0")));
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
                + "\"roof\":{\"kind\":\"default\"},"
                + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                + "\"rooms\":{\"required\":[{\"id\":\"living\",\"type\":\"LIVING\"}]},"
                + "\"components\":{\"windows\":{\"chance\":75,"
                + "\"widthPriority\":[3,2,1]}}}";
        BuildingConfig config = ConfigLoader.parseBuilding(building);
        assertEquals(75, config.components().get("windows").chance());
        assertEquals(List.of(3, 2, 1), config.components().get("windows").widthPriority());
        assertTrue(ComponentCatalog.supportsComponent("windows"));
    }



    @Test
    void roomComponentChancesAreDataDrivenAndValidated() {
        BuildingConfig demo = ConfigLoader.loadBundledBuilding("house_chimney");
        assertEquals(100, demo.roomRules("living").get("chimney").chance());
        assertEquals(50, demo.roomRules("kitchen").get("chimney").chance());
        assertEquals(6, demo.components().size());
        assertTrue(demo.components().containsKey("stair_rooms"));
        assertFalse(demo.components().containsKey("chimney"));
        assertTrue(demo.components().containsKey("doors"));
        assertTrue(demo.components().containsKey("windows"));
        assertTrue(demo.components().containsKey("attic_ladder"));
        assertTrue(demo.components().containsKey("dormer"));
        assertTrue(demo.components().containsKey("support_posts"));

        String valid = "{\"id\":\"x\",\"category\":\"residential\","
                + "\"style\":\"plains\",\"content\":\"house_content\","
                + "\"roof\":{\"kind\":\"default\"},"
                + "\"floors\":[{\"floors\":1,\"weight\":100}],"
                + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                + "\"rooms\":{\"required\":[{\"id\":\"living\",\"type\":\"LIVING\","
                + "\"components\":{\"chimney\":{\"chance\":40}}}]},\"components\":{}}";
        BuildingConfig parsed = ConfigLoader.parseBuilding(valid);
        assertEquals(40, parsed.roomRules("living").get("chimney").chance());

        String unknownComponent = valid.replace("\"chimney\":{\"chance\":40}",
                "\"bogus\":{\"chance\":40}");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(unknownComponent));

        String badChance = valid.replace("\"chance\":40", "\"chance\":101");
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
                + "[{\"anchors\":[\"STOREY_1\"],\"grid\":[\"#▲△■\",\"##\"]}]}]}";
        ComponentProfile profile = ConfigLoader.parseComponentProfile(json);
        ComponentProfile.SectionSpec section = profile.widths().get(0).sections().get(0);
        assertEquals(List.of(ComponentProfile.Anchor.STOREY_1), section.anchors());
        assertEquals(ComponentProfile.RoofHeightMode.PER_COLUMN, section.roofHeight());

        ComponentProfile.TokenAction up = profile.actionAt('▲');
        assertEquals(ComponentProfile.TokenKind.STAIR, up.kind());
        assertEquals(net.minecraft.core.Direction.NORTH, up.facing());
        assertEquals(false, up.top());
        assertEquals(MaterialSlot.CHIMNEY_STAIRS, up.slot());

        ComponentProfile.TokenAction upsideDown = profile.actionAt('△');
        assertTrue(upsideDown.top());
        assertEquals(net.minecraft.core.Direction.NORTH, upsideDown.facing());

        ComponentProfile.TokenAction slab = profile.actionAt('■');
        assertEquals(ComponentProfile.TokenKind.SLAB, slab.kind());
        assertEquals(false, slab.top());
        assertEquals(MaterialSlot.ROOF_SLAB, slab.slot());

        ComponentProfile.TokenAction topSlab = profile.actionAt('□');
        assertEquals(ComponentProfile.TokenKind.SLAB, topSlab.kind());
        assertTrue(topSlab.top());
        assertEquals(MaterialSlot.ROOF_SLAB, topSlab.slot());

        ComponentProfile.TokenAction explicit = profile.actionAt('X');
        assertEquals(ComponentProfile.TokenKind.STAIR, explicit.kind());
        assertEquals(net.minecraft.core.Direction.EAST, explicit.facing());
        assertTrue(explicit.top());
        assertEquals(MaterialSlot.STAIRS, explicit.slot());

        ComponentProfile.TokenAction none = profile.actionAt('.');
        assertEquals(ComponentProfile.TokenKind.NONE, none.kind());
        assertThrows(ConfigException.class, () -> profile.actionAt('Z'));
    }

    @Test
    void componentSectionsAcceptAnchorListsAndValidateRoofHeightAndOffset() {
        String json = "{\"id\":\"tower\",\"tokens\":{\"#\":\"CHIMNEY_BRICK\"},"
                + "\"widths\":[{\"width\":3,\"sections\":["
                + "{\"anchors\":[\"STOREY_1\",\"STOREY_2\"],\"grid\":[\"###\"]},"
                + "{\"anchors\":[\"ROOF\"],\"height\":\"FOOTPRINT_MAX\","
                + "\"offset\":1,\"grid\":[\"###\"]}]}]}";
        List<ComponentProfile.SectionSpec> sections = ConfigLoader.parseComponentProfile(json)
                .widths().get(0).sections();
        assertEquals(List.of(ComponentProfile.Anchor.STOREY_1, ComponentProfile.Anchor.STOREY_2),
                sections.get(0).anchors());
        assertEquals(ComponentProfile.RoofHeightMode.PER_COLUMN, sections.get(0).roofHeight());
        assertEquals(ComponentProfile.RoofHeightMode.FOOTPRINT_MAX, sections.get(1).roofHeight());
        assertEquals(1, sections.get(1).offset());

        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"offset\":1", "\"offset\":-1")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("FOOTPRINT_MAX", "UNKNOWN_HEIGHT")));
    }

    @Test
    void tokenObjectsCarryExplicitStairSlabAndBlockStates() {
        String json = "{\"id\":\"state_tokens\",\"tokens\":{"
                + "\"S\":{\"kind\":\"STAIR\",\"slot\":\"STAIRS\",\"facing\":\"EAST\","
                + "\"half\":\"TOP\",\"shape\":\"outer_left\",\"waterlogged\":true},"
                + "\"L\":{\"kind\":\"SLAB\",\"slot\":\"SLAB\",\"half\":\"BOTTOM\","
                + "\"waterlogged\":false},"
                + "\"G\":{\"kind\":\"MATERIAL\",\"slot\":\"GLASS_PANE\","
                + "\"properties\":{\"waterlogged\":\"true\"}}},"
                + "\"widths\":[{\"width\":3,\"sections\":[{\"anchors\":[\"STOREY_1\"],"
                + "\"grid\":[\"S..\",\".L.\",\"..G\"]}]}]}";
        ComponentProfile profile = ConfigLoader.parseComponentProfile(json);
        ComponentProfile.TokenAction stair = profile.actionAt('S');
        assertEquals(ComponentProfile.TokenKind.STAIR, stair.kind());
        assertEquals(Direction.EAST, stair.facing());
        assertTrue(stair.top());
        assertEquals("outer_left", stair.properties().get("shape"));
        assertEquals("true", stair.properties().get("waterlogged"));

        ComponentProfile.TokenAction slab = profile.actionAt('L');
        assertEquals(ComponentProfile.TokenKind.SLAB, slab.kind());
        assertFalse(slab.top());
        assertEquals("false", slab.properties().get("waterlogged"));

        ComponentProfile.TokenAction pane = profile.actionAt('G');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, pane.kind());
        assertEquals("true", pane.properties().get("waterlogged"));

        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"shape\":\"outer_left\"", "\"shape\":\"outer_left\",\"properties\":{\"facing\":\"north\"}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"waterlogged\":true", "\"waterlogged\":\"maybe\"")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"kind\":\"SLAB\"", "\"kind\":\"TRAPDOOR\"")));
    }

    @Test
    void bundledComponentProfilesUseUnifiedLayerTables() {
        List<ComponentProfile.SectionSpec> chimney = ConfigLoader
                .loadBundledComponentProfile("chimney").widths().get(0).sections();
        assertEquals(13, chimney.size());
        for (int offset = 0; offset <= 4; offset++) {
            assertEquals(List.of(ComponentProfile.Anchor.STOREY_1), chimney.get(offset).anchors());
            assertEquals(offset, chimney.get(offset).offset());
        }
        assertEquals(List.of("###", "#~#", "###"), chimney.get(5).grid());
        assertEquals(List.of(ComponentProfile.Anchor.STOREY_2), chimney.get(5).anchors());
        assertEquals(0, chimney.get(5).offset());
        assertEquals(List.of(".#.", "#~#", ".#."), chimney.get(6).grid());
        assertEquals(1, chimney.get(6).offset());
        assertEquals(List.of(ComponentProfile.Anchor.ROOF), chimney.get(7).anchors());
        assertEquals(ComponentProfile.RoofHeightMode.FOOTPRINT_MAX, chimney.get(7).roofHeight());
        assertEquals(List.of(".#.", "#~#", ".#."), chimney.get(7).grid());
        assertEquals(List.of(ComponentProfile.Anchor.ROOF), chimney.get(8).anchors());
        assertEquals(ComponentProfile.RoofHeightMode.FOOTPRINT_MAX, chimney.get(8).roofHeight());
        assertEquals(1, chimney.get(8).offset());
        for (int index = 9; index <= 12; index++) {
            assertEquals(List.of(ComponentProfile.Anchor.ROOF_PLUS), chimney.get(index).anchors());
            assertEquals(ComponentProfile.RoofHeightMode.FOOTPRINT_MAX,
                    chimney.get(index).roofHeight());
            assertEquals(index - 9, chimney.get(index).offset());
        }
        assertEquals(List.of("LLL", "L.L", "LLL"), chimney.get(12).grid());

        List<ComponentProfile.SectionSpec> ladder = ConfigLoader
                .loadBundledComponentProfile("attic_ladder").widths().get(0).sections();
        assertEquals(4, ladder.size());
        List<ComponentProfile.Anchor> storeys = List.of(
                ComponentProfile.Anchor.STOREY_1, ComponentProfile.Anchor.STOREY_2);
        assertEquals(storeys, ladder.get(0).anchors());
        assertEquals(storeys, ladder.get(1).anchors());
        assertEquals(List.of(".#.", "...", "..."), ladder.get(0).grid());
        assertEquals(List.of("%#%", "$L$", "..."), ladder.get(1).grid());
        for (int index = 2; index <= 3; index++) {
            assertEquals(List.of(ComponentProfile.Anchor.ROOF), ladder.get(index).anchors());
            assertEquals(ComponentProfile.RoofHeightMode.PER_COLUMN, ladder.get(index).roofHeight());
            assertEquals(index - 2, ladder.get(index).offset());
        }
        assertEquals(List.of("%#%", "%L%", "▽▽▽"), ladder.get(2).grid());
        assertEquals(List.of("...", "...", "..."), ladder.get(3).grid());
        assertEquals(2, ConfigLoader.loadBundledComponentProfile("attic_ladder")
                .replaceMode('$'));

        ComponentProfile dormer = ConfigLoader.loadBundledComponentProfile("dormer");
        assertEquals(5, dormer.widths().get(0).width());
        assertEquals(6, dormer.widths().get(0).sections().size());
        assertEquals(List.of(ComponentProfile.Anchor.ROOF_PLUS),
                dormer.widths().get(0).sections().get(0).anchors());
    }

    @Test
    void componentProfilesAcceptEvenWidthsAndTopOrigin() {
        String json = "{\"id\":\"window\",\"tokens\":{\"G\":\"GLASS_PANE\"},"
                + "\"widths\":[{\"width\":4,\"sections\":[{\"anchors\":[\"STOREY_1\"],"
                + "\"from\":\"TOP\",\"offset\":0,\"grid\":[\"....\",\".GG.\",\"....\"]}]}]}";
        ComponentProfile profile = ConfigLoader.parseComponentProfile(json);
        ComponentProfile.SectionSpec section = profile.widths().get(0).sections().get(0);
        assertEquals(4, profile.widths().get(0).width());
        assertEquals(ComponentProfile.OffsetFrom.TOP, section.from());

        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"STOREY_1\"", "\"ROOF\"")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"TOP\"", "\"UNKNOWN\"")));
    }

    @Test
    void componentWallLineAndReplaceModesAreParsedAndValidated() {
        String json = "{\"id\":\"wall_mode_test\",\"wallLine\":2,"
                + "\"tokens\":{\"#\":\"WALL\",\"~\":\"AIR\",\".\":\"NONE\"},"
                + "\"replaceModes\":{\"#\":2,\"▲\":1},"
                + "\"widths\":[{\"width\":3,\"sections\":[{\"anchors\":[\"STOREY_1\"],"
                + "\"offset\":0,\"grid\":[\"#~.\",\"...\"]}]}]}";
        ComponentProfile profile = ConfigLoader.parseComponentProfile(json);
        assertEquals(2, profile.wallLine());
        assertEquals(2, profile.replaceMode('#'));
        assertEquals(1, profile.replaceMode('▲'));
        assertEquals(1, profile.replaceMode('~'));

        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"wallLine\":2", "\"wallLine\":-1")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"wallLine\":2", "\"wallLine\":3")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"#\":2", "\"#\":3")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"#\":2", "\"~\":2")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"#\":2", "\"Z\":2")));

        assertEquals(1, ConfigLoader.loadBundledComponentProfile("attic_ladder").wallLine());
        assertEquals(2, ConfigLoader.loadBundledComponentProfile("chimney").wallLine());
        for (String id : List.of("entry_door_single", "entry_door_double",
                "room_door_single", "room_door_double",
                "window_wall_1", "window_wall_2", "window_wall_3",
                "window_gable_1", "window_gable_2")) {
            assertEquals(2, ConfigLoader.loadBundledComponentProfile(id).wallLine(),
                    "wallLine of " + id);
        }
        assertFalse(ConfigLoader.loadBundledComponentProfile("stair_rooms").hasWallLine());
        assertFalse(ConfigLoader.loadBundledComponentProfile("dormer").hasWallLine());
    }

    @Test
    void specialRoomsAreTypedAndValidatedAgainstTheStylePack() {
        BuildingConfig house = ConfigLoader.loadBundledBuilding("house");
        assertEquals(2, house.specialRooms().size());
        assertEquals("stair_room", house.specialRooms().get("stair_straight").template());
        assertEquals(100, house.specialRooms().get("stair_straight").chance());
        assertEquals(1, house.specialRooms().get("stair_straight").count());
        assertEquals("stair_room_spiral",
                house.specialRooms().get("stair_spiral").template());

        StylePack plains = ConfigLoader.loadBundledStylePack("plains");
        ConfigLoader.validateSpecialRoomReferences(plains, house);

        String valid = "{\"id\":\"special\",\"category\":\"residential\","
                + "\"style\":\"plains\",\"content\":\"house_content\","
                + "\"roof\":{\"kind\":\"default\"},"
                + "\"floors\":[{\"floors\":2,\"weight\":100}],"
                + "\"sizes\":[{\"size\":\"SMALL\",\"weight\":100}],"
                + "\"rooms\":{\"required\":[{\"id\":\"living\",\"type\":\"LIVING\"}]},"
                + "\"specialRooms\":{\"stair\":{\"template\":\"stair_room\","
                + "\"chance\":100,\"count\":1}},\"components\":{}}";
        BuildingConfig parsed = ConfigLoader.parseBuilding(valid);
        assertEquals("stair_room", parsed.specialRooms().get("stair").template());
        assertEquals(100, parsed.specialRooms().get("stair").chance());
        assertEquals(1, parsed.specialRooms().get("stair").count());

        ConfigLoader.validateSpecialRoomReferences(plains, parsed);
        BuildingConfig missing = ConfigLoader.parseBuilding(
                valid.replace("\"stair_room\"", "\"missing_template\""));
        assertThrows(ConfigException.class,
                () -> ConfigLoader.validateSpecialRoomReferences(plains, missing));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"chance\":100", "\"chance\":101")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"count\":1", "\"count\":0")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"count\":1", "\"count\":9")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"template\":\"stair_room\"", "\"template\":\"\"")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(
                valid.replace("\"count\":1", "\"count\":1,\"extra\":1")));

        ContentConfig content = ConfigLoader.loadBundledContent("house_content");
        ConfigLoader.Bundle bundle = ConfigLoader.loadBundle(plains, parsed, content);
        assertEquals(parsed, bundle.building());
    }

    @Test
    void specialRoomTemplatesRejectBadSidesStoreysAndGrids() {
        String valid = "{\"kind\":\"stair\",\"size\":{\"width\":9,\"depth\":2},"
                + "\"storeys\":[1],\"optional\":true,\"joinable\":true,"
                + "\"join\":{\"side\":\"BOTTOM\"},\"mergeIntoHost\":true}";
        assertEquals(9, ConfigLoader.parseSpecialRoomTemplate("stair", valid).width());

        assertThrows(ConfigException.class, () -> ConfigLoader.parseSpecialRoomTemplate(
                "stair", valid.replace("\"BOTTOM\"", "\"NORTH\"")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseSpecialRoomTemplate(
                "stair", valid.replace("}",
                        ",\"walls\":{\"defaultSlot\":\"WALL\",\"sections\":[]}}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseSpecialRoomTemplate(
                "stair", valid.replace("\"joinable\":true", "\"joinable\":false")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseSpecialRoomTemplate(
                "stair", valid.replace("}",
                        ",\"components\":{}}")));
    }

    @Test
    void doorsAndStairRoomsAreOrdinaryComponentProfiles() {
        StylePack plains = ConfigLoader.loadBundledStylePack("plains");
        for (String id : List.of("entry_door_single", "entry_door_double",
                "room_door_single", "room_door_double", "stair_rooms")) {
            assertTrue(plains.components().containsKey(id), id);
            assertTrue(plains.doors().containsKey(id)
                    || id.equals("stair_rooms"), "door metadata for " + id);
        }
        assertEquals(4, plains.doors().size(),
                "exactly the four door layer tables are the door contract");
        ComponentProfile single = ConfigLoader.loadBundledComponentProfile("entry_door_single");
        assertEquals(3, single.widths().get(0).width());
        assertTrue(single.tokens().values().stream()
                .anyMatch(token -> token.kind() == ComponentProfile.TokenKind.DOOR));
        ComponentProfile doubleDoor = ConfigLoader.loadBundledComponentProfile("room_door_double");
        assertEquals(4, doubleDoor.widths().get(0).width());
        ComponentProfile stairs = ConfigLoader.loadBundledComponentProfile("stair_rooms");
        assertEquals(List.of(11, 5, 7), stairs.widths().stream()
                .map(ComponentProfile.WidthProfile::width).toList());
    }

    @Test
    void bundledWindowProfilesCoverWallAndGableWidths() {
        assertEquals(3, ConfigLoader.loadBundledComponentProfile("window_wall_1")
                .widths().get(0).width());
        assertEquals(4, ConfigLoader.loadBundledComponentProfile("window_wall_2")
                .widths().get(0).width());
        assertEquals(5, ConfigLoader.loadBundledComponentProfile("window_wall_3")
                .widths().get(0).width());
        assertEquals(3, ConfigLoader.loadBundledComponentProfile("window_gable_1")
                .widths().get(0).width());
        assertEquals(4, ConfigLoader.loadBundledComponentProfile("window_gable_2")
                .widths().get(0).width());
        for (String id : List.of("window_gable_1", "window_gable_2")) {
            List<ComponentProfile.SectionSpec> sections = ConfigLoader
                    .loadBundledComponentProfile(id).widths().get(0).sections();
            assertEquals(2, sections.size());
            for (int index = 0; index < 2; index++) {
                assertEquals(ComponentProfile.OffsetFrom.TOP, sections.get(index).from());
                assertEquals(index == 0 ? 0 : 2, sections.get(index).offset());
                if (index == 0) {
                    assertFalse(sections.get(index).grid().get(1).contains("G"),
                            id + " keeps the row under the glass as wall");
                } else {
                    assertTrue(sections.get(index).grid().get(1).contains("G"),
                            id + " writes glass on the lower gable row");
                }
            }
        }
        assertTrue(ComponentCatalog.supportsComponent("windows"));
        assertFalse(ComponentCatalog.supportsComponent("window_sill"));
    }


}
