package com.buildgen.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.plan.BuildingBlueprint;
import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.ComponentRuleResolver;
import com.buildgen.plan.HouseSize;
import com.buildgen.plan.RoomProgram;
import com.buildgen.plan.RoomProgramPolicy;
import com.buildgen.plan.RoomType;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialScope;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.MaterialTemplate;
import com.buildgen.style.MaterialTags;
import com.buildgen.style.SlotRule;
import com.buildgen.style.StylePack;
import com.buildgen.style.VanillaMaterialTags;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** The JSON layer is the data source of the structure and material records. */
class ConfigLoaderTest {

    @Test
    void bundledCabinetsAreAnonymousUniqueAndApplyToAllOrdinaryStoreys() {
        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        assertEquals(Set.of("bookcase", "kitchen_cabinet", "living_cabinet", "storage_cabinet", "wardrobe"),
                style.cabinetTemplates().keySet());
        Map<String, Integer> runtimeWidths = Map.of(
                "bookcase", 13,
                "kitchen_cabinet", 7,
                "living_cabinet", 10,
                "storage_cabinet", 5,
                "wardrobe", 4);
        record Geometry(int width, List<ComponentProfile.SectionSpec> sections) {}
        for (Map.Entry<String, Integer> entry : runtimeWidths.entrySet()) {
            String id = entry.getKey();
            ComponentProfile profile = style.cabinetTemplates().get(id);
            assertTrue(profile != null, "bundled cabinet " + id);
            assertEquals(entry.getValue(), profile.widths().size(),
                    "source variants plus mirror-expanded geometry for " + id);
            Map<Geometry, Integer> geometryCounts = new java.util.LinkedHashMap<>();
            for (ComponentProfile.WidthProfile width : profile.widths()) {
                assertFalse(width.sections().isEmpty(), id + " width " + width.width());
                for (ComponentProfile.SectionSpec section : width.sections()) {
                    assertTrue(section.defaultsToAllStoreys(),
                            id + " width " + width.width() + " omits explicit storey copies");
                    assertTrue(section.appliesTo(ComponentProfile.Anchor.STOREY_1)
                                    && section.appliesTo(ComponentProfile.Anchor.STOREY_2),
                            id + " width " + width.width() + " applies to both ordinary storeys");
                    assertFalse(section.appliesTo(ComponentProfile.Anchor.ROOF)
                                    || section.appliesTo(ComponentProfile.Anchor.ROOF_PLUS),
                            id + " cabinet geometry is not a roof layer");
                }
                geometryCounts.merge(new Geometry(width.width(), width.sections()), 1, Integer::sum);
            }
            assertEquals(profile.widths().size(), geometryCounts.size(),
                    id + " must not ship duplicate geometry or redundant fallback copies");
        }
    }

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
        assertEquals(73, material.slots().size(),
                "bundled plains exposes the common and style-fixed slots plus seven semantic roof slots");
        for (String custom : List.of("WALLA", "WALLB", "STRIPPEDA", "STRIPPEDB",
                "GLOWSTONE", "LANTERN", "TRAPDOORA", "TRAPDOORB",
                "SOFA", "TEA_TABLE", "CHAIR", "BENCH", "STOOL", "TALL_STOOL", "TABLE", "DESK",
                "NIGHTSTAND", "BED", "COUNTER", "BOOKSHELF", "WALL_CUPBOARD", "LARGE_SHELVES",
                "CURTAIN", "CHEST", "STOVE", "CUTTING_BOARD", "BASKET", "COOKING_POT",
                "WASHING_SINK", "ASHBIN", "STONE_WALL", "DRAWER", "WARDROBE",
                "JUKEBOX", "CARTOGRAPHY_TABLE", "STORAGE_BARREL", "CHISELED_BOOKSHELF",
                "WARDROBE_PANEL", "CHAIN", "TABLE_LAMP")) {
            MaterialSlot slot = MaterialSlot.of(custom);
            assertTrue(material.slots().containsKey(slot), "custom slot " + custom);
            assertFalse(slot.isStandard(), "slot " + custom + " is a style custom slot");
        }
        for (String removed : List.of("WALLCABINET", "CUPBOARD", "CABINET_TABLE",
                "WARDROBE_FRAME", "FINE_CABINET", "FINE_DRAWER", "FINE_TABLE", "FINE_SHELF",
                "FINE_CHAIR", "CABINET", "WARDROBE_DRAWER", "KITCHEN_BASE", "KITCHEN_WALL",
                "SHELVES", "SMOKER", "KITCHEN_UTILITY", "PLAIN_BOOKSHELF", "WARDROBE_DOOR",
                "SOFA_SLAB", "TALLSTOOL")) {
            assertFalse(material.slots().containsKey(MaterialSlot.of(removed)),
                    "retired compatibility/duplicate slot " + removed);
        }
        SlotRule chest = material.slots().get(MaterialSlot.of("CHEST"));
        assertTrue(chest.isPinned(), "CHEST is a fixed slot");
        assertEquals(BlockSpec.of("minecraft:chest"), chest.pinned());
        // The current counters lead with MCW, then Farmer's Delight, and end on barrel.
        SlotRule counter = material.slots().get(MaterialSlot.of("COUNTER"));
        assertTrue(counter.isTiered());
        assertEquals(MaterialScope.COMPONENT, counter.scope());
        assertEquals(3, counter.tiers().size());
        assertEquals(List.of("mcwfurnitures:counter", "mcwfurnitures:drawer_counter",
                        "mcwfurnitures:double_drawer_counter", "mcwfurnitures:oak_cupboard_counter"),
                counter.tiers().get(0).tags());
        assertEquals(List.of("farmersdelight:cabinets/wooden"), counter.tiers().get(1).tags());
        assertEquals(List.of("minecraft:barrel"), counter.tiers().get(2).ids());
        SlotRule drawer = material.slots().get(MaterialSlot.of("DRAWER"));
        assertEquals(MaterialScope.COMPONENT, drawer.scope());
        assertEquals(3, drawer.tiers().size());
        assertEquals(List.of("mcwfurnitures:drawer", "mcwfurnitures:double_drawer",
                "mcwfurnitures:lower_triple_drawer", "mcwfurnitures:triple_drawer",
                "mcwfurnitures:large_drawer"), drawer.tiers().get(0).tags());
        assertEquals(List.of("another_furniture:drawers"), drawer.tiers().get(1).tags());
        assertEquals(List.of("minecraft:barrel"), drawer.tiers().get(2).ids());
        SlotRule wardrobe = material.slots().get(MaterialSlot.of("WARDROBE"));
        assertEquals(MaterialScope.COMPONENT, wardrobe.scope());
        assertEquals(List.of("mcwfurnitures:wardrobe", "mcwfurnitures:modern_wardrobe",
                "mcwfurnitures:double_wardrobe"), wardrobe.tiers().get(0).tags());
        assertTrue(wardrobe.tiers().get(1).tags().contains("farmersdelight:cabinets/wooden"));
        assertEquals(List.of("minecraft:barrel"), wardrobe.tiers().get(2).ids());
        SlotRule shelves = material.slots().get(MaterialSlot.of("LARGE_SHELVES"));
        assertTrue(shelves.isTiered());
        assertEquals(1, shelves.tiers().size());
        SlotRule bookshelf = material.slots().get(MaterialSlot.of("BOOKSHELF"));
        assertTrue(bookshelf.isTiered());
        assertEquals(2, bookshelf.tiers().size());
        assertEquals(List.of("minecraft:bookshelf"), bookshelf.tiers().get(1).ids());
        assertEquals("minecraft:jukebox",
                material.slots().get(MaterialSlot.of("JUKEBOX")).pinned().id());
        assertEquals("minecraft:cartography_table",
                material.slots().get(MaterialSlot.of("CARTOGRAPHY_TABLE")).pinned().id());
        assertEquals("minecraft:barrel",
                material.slots().get(MaterialSlot.of("STORAGE_BARREL")).pinned().id());
        assertEquals("minecraft:chiseled_bookshelf",
                material.slots().get(MaterialSlot.of("CHISELED_BOOKSHELF")).pinned().id());
        assertEquals("minecraft:{wood}_stairs",
                material.slots().get(MaterialSlot.of("SOFA")).tiers().get(1).templates().get(0).pattern());
        assertEquals(MaterialScope.COMPONENT, material.slots().get(MaterialSlot.of("SOFA")).scope(),
                "each sofa combination picks one whole sofa, independently from other combinations");
        assertEquals(MaterialScope.COMPONENT, material.slots().get(MaterialSlot.of("TEA_TABLE")).scope());
        assertEquals("minecraft:{wood}_stairs",
                material.slots().get(MaterialSlot.of("CHAIR")).tiers().get(1).templates().get(0).pattern());
        assertEquals("minecraft:{wood}_slab",
                material.slots().get(MaterialSlot.of("TEA_TABLE")).tiers().get(0).templates().get(0).pattern());
        assertEquals("minecraft:{wood}_trapdoor",
                material.slots().get(MaterialSlot.of("WARDROBE_PANEL")).tiers().get(0).templates().get(0).pattern());
        assertEquals("minecraft:{color}_bed",
                material.slots().get(MaterialSlot.of("BED")).tiers().get(0).templates().get(0).pattern());

        // Style pack wood whitelist and cabinet template list.
        StylePack plains = ConfigLoader.loadBundledStylePack("plains");
        assertEquals(List.of("oak", "dark_oak", "spruce", "birch"), plains.woods(),
                "the example style whitelists exactly its four directly specified woods");
        assertEquals(4, plains.materials().allowedWoods().size());
        assertEquals(15, plains.materials().allowedStones().size(),
                "omitted stone whitelist means every stone type in the shared family");
        assertEquals(1, plains.materials().maxWoods());
        assertEquals(1, plains.materials().maxStones());
        assertEquals(3, plains.materials().maxColors());
        assertEquals("spruce", plains.materials().roleBindings().get("trapdoor_a"),
                "spruce trapdoors keep their independent accent role");
        assertEquals("oak", plains.materials().roleBindings().get("default"),
                "the style default role is oak");
        assertEquals("oak", plains.materials().roleBindings().get("furniture"),
                "unspecified furniture is explicitly bound to oak");
        assertEquals(Set.of("bookcase", "kitchen_cabinet", "living_cabinet", "storage_cabinet", "wardrobe"),
                plains.cabinetTemplates().keySet(), "bundled cabinet templates");
        for (String id : List.of("bookcase", "kitchen_cabinet", "living_cabinet",
                "wardrobe")) {
            assertTrue(ComponentCatalog.supportsComponent(id),
                    "cabinet template registered as a component: " + id);
            assertTrue(ComponentCatalog.isCabinetTemplate(id), id);
        }

        assertEquals("house", building.id());
        assertEquals("residential", building.category());
        assertEquals("plains", building.styleId());
        assertEquals("house_content", building.contentId());
        assertEquals("default", building.roofKind());
        assertEquals(11, building.components().size());
        assertTrue(building.materialRoles().isEmpty(),
                "house inherits style material roles unless it declares overrides");
        assertTrue(building.components().containsKey("stair_rooms"));
        assertTrue(building.components().containsKey("doors"));
        assertTrue(building.components().containsKey("windows"));
        assertTrue(building.components().containsKey("ceiling_light"));
        assertTrue(building.components().containsKey("shack"));
        assertTrue(building.components().get("shack").enabled(),
                "the development house exercises the blacksmith shack");
        assertFalse(building.components().get("ceiling_light").enabled(),
                "only living rooms and bedrooms enable ceiling pendants");
        assertFalse(building.components().containsKey("table_light"),
                "table lamps live in furniture/cabinet templates, not a component");
        assertTrue(building.components().containsKey("wall_light"));
        for (String roomId : List.of("living", "bedroom", "bedroom_2")) {
            assertTrue(building.roomRules(roomId).get("ceiling_light").enabled(), roomId);
        }
        assertFalse(building.roomRules("kitchen").containsKey("ceiling_light"));
        assertFalse(building.roomRules("bathroom").containsKey("ceiling_light"));
        assertFalse(building.roomRules("dining").containsKey("ceiling_light"));
        assertFalse(building.roomRules("study").containsKey("ceiling_light"));
        assertTrue(building.components().containsKey("attic_ladder"));
        assertTrue(building.components().containsKey("dormer"));
        assertTrue(building.components().containsKey("support_posts"));
        assertTrue(building.components().containsKey("exterior_wall_light"));
        assertTrue(building.components().containsKey("terrace_railing_light"));
        assertFalse(building.components().containsKey("living_atrium"),
                "living_atrium is retained for larger future buildings but disabled in house");
        assertTrue(com.buildgen.plan.HouseComponents.supportedIds().contains("living_atrium"));
        assertEquals(List.of(9, 7), ConfigLoader.loadBundledComponentProfile("living_atrium")
                .widths().stream().map(ComponentProfile.WidthProfile::width).toList());
        // Cabinet room rules: living/kitchen/study/bedroom and their upper entries.
        assertTrue(building.roomRules("living").containsKey("living_cabinet"));
        assertTrue(building.roomRules("kitchen").containsKey("kitchen_cabinet"));
        assertTrue(building.roomRules("study").containsKey("bookcase"));
        assertTrue(building.roomRules("bedroom").containsKey("wardrobe"));
        assertTrue(building.roomRules("bedroom_2").containsKey("wardrobe"));
        assertTrue(building.roomRules("upper_study").containsKey("bookcase"));
        assertTrue(building.roomRules("upper_bedroom").containsKey("wardrobe"));
        assertTrue(building.roomRules("upper_bedroom_2").containsKey("wardrobe"));
        for (String[] rule : List.of(
                new String[] {"living_cabinet", "living"},
                new String[] {"kitchen_cabinet", "kitchen"},
                new String[] {"bookcase", "study"},
                new String[] {"wardrobe", "bedroom"})) {
            ComponentRuleResolver.ResolvedRule resolved =
                    ComponentRuleResolver.resolve(building, rule[0], rule[1], 0, 1);
            assertTrue(resolved.enabled(), rule[0] + " enabled in " + rule[1]);
            assertEquals(100, resolved.chance(), rule[0] + " chance");
            assertEquals(1, resolved.count().max(), rule[0] + " count");
        }
        assertEquals(2, building.floors().size());
        assertEquals(50, building.floors().get(0).weight());
        assertEquals(50, building.floors().get(1).weight());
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
                material.rules(), VanillaMaterialTags.DEFAULT, 123L,
                material.rules().allowedWoods());
        assertEquals("minecraft:stone", palette.foundation().id());
        assertEquals("minecraft:snow_block", palette.wall().id());
        assertEquals("minecraft:spruce_log", palette.cornerPost().id());
        assertEquals("minecraft:oak_planks", palette.floor().id());
        assertEquals("minecraft:birch_stairs", palette.stairs().id());
        assertEquals("minecraft:birch_slab", palette.slab().id());
        assertEquals("minecraft:dark_oak_planks", palette.roof().id());
        assertEquals("minecraft:dark_oak_stairs", palette.roofStairs().id());
        assertEquals("minecraft:dark_oak_slab", palette.roofSlab().id());
        assertEquals("minecraft:dark_oak_door", palette.door().id());
        assertEquals("minecraft:light_blue_stained_glass_pane", palette.glassPane().id());
        assertEquals("minecraft:tripwire", palette.valleyMarker().id());
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.isSemanticRoofTile()) {
                assertEquals("list", palette.source(slot), "semantic roof slot " + slot);
            } else if (slot.optional()) {
                assertEquals("inherit:" + slot.inheritFrom().orElseThrow().name(),
                        palette.source(slot), "slot " + slot);
            } else {
                assertEquals("pinned", palette.source(slot));
            }
        }
        String wood = MaterialResolver.chooseWood(123L, material.rules().allowedWoods());
        String color = MaterialResolver.chooseColor(123L, material.rules().allowedColors());
        assertEquals("minecraft:" + wood + "_stairs", palette.require(MaterialSlot.of("SOFA")).id());
        assertEquals("minecraft:" + wood + "_stairs", palette.require(MaterialSlot.of("CHAIR")).id());
        assertEquals("minecraft:" + wood + "_stairs", palette.require(MaterialSlot.of("BENCH")).id());
        assertEquals("minecraft:" + wood + "_slab", palette.require(MaterialSlot.of("STOOL")).id());
        assertEquals("list", palette.source(MaterialSlot.of("SOFA")));
        assertEquals("minecraft:scaffolding", palette.require(MaterialSlot.of("TABLE")).id());
        assertEquals("minecraft:barrel", palette.require(MaterialSlot.of("NIGHTSTAND")).id());
        assertEquals("minecraft:" + wood + "_slab", palette.require(MaterialSlot.of("TEA_TABLE")).id());
        assertEquals("list", palette.source(MaterialSlot.of("TEA_TABLE")),
                "TEA_TABLE resolves its template to the selected wood inside a tier");
        assertEquals("minecraft:barrel", palette.require(MaterialSlot.of("COUNTER")).id());
        assertEquals("list", palette.source(MaterialSlot.of("COUNTER")));
        assertEquals(List.of("minecraft:barrel"),
                palette.candidates(MaterialSlot.of("COUNTER")).stream()
                        .map(BlockSpec::id).toList());
        assertEquals("minecraft:barrel", palette.require(MaterialSlot.of("DRAWER")).id());
        assertEquals("minecraft:barrel", palette.require(MaterialSlot.of("WARDROBE")).id());
        assertEquals("minecraft:barrel", palette.require(MaterialSlot.of("WALL_CUPBOARD")).id());
        assertEquals("list", palette.source(MaterialSlot.of("WALL_CUPBOARD")));
        assertEquals("minecraft:bookshelf", palette.require(MaterialSlot.of("BOOKSHELF")).id());
        assertTrue(palette.has(MaterialSlot.of("WASHING_SINK")));
        assertEquals("minecraft:cauldron", palette.require(MaterialSlot.of("WASHING_SINK")).id());
        assertTrue(palette.has(MaterialSlot.of("ASHBIN")));
        assertFalse(palette.has(MaterialSlot.of("LARGE_SHELVES")));
        assertThrows(IllegalArgumentException.class,
                () -> palette.require(MaterialSlot.of("LARGE_SHELVES")));
        assertEquals("minecraft:chest", palette.require(MaterialSlot.of("CHEST")).id());
        assertEquals("pinned", palette.source(MaterialSlot.of("CHEST")),
                "CHEST is a fixed custom slot, not a list or tag rule");
        assertEquals("list", palette.source(MaterialSlot.of("BED")),
                "BED participates in the same tier pipeline");
        assertEquals("minecraft:" + color + "_bed", palette.require(MaterialSlot.of("BED")).id(),
                "the bed template follows the dye selected for this house");
        assertFalse(palette.has(MaterialSlot.of("CURTAIN")));
        assertNull(palette.find(MaterialSlot.of("CURTAIN")));
        assertThrows(IllegalArgumentException.class,
                () -> palette.require(MaterialSlot.of("CURTAIN")));
        for (String retired : List.of("WALLCABINET", "CUPBOARD", "CABINET_TABLE", "WARDROBE_FRAME",
                "FINE_CABINET", "FINE_DRAWER", "FINE_TABLE", "FINE_SHELF", "FINE_CHAIR",
                "CABINET", "WARDROBE_DRAWER", "KITCHEN_BASE", "KITCHEN_WALL", "SHELVES",
                "SMOKER", "KITCHEN_UTILITY", "PLAIN_BOOKSHELF", "WARDROBE_DOOR", "SOFA_SLAB")) {
            assertFalse(material.slots().containsKey(MaterialSlot.of(retired)), retired);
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
    void orderedTiersAndSamplingScopeProjectToTheResolver() {
        JsonObject slots = fixedSlots();
        slots.add("SOFA", com.google.gson.JsonParser.parseString("""
                {"tiers":[
                  {"ids":["minecraft:copper_block"],"tags":["mod:empty_tag"]},
                  {"ids":["minecraft:oxidized_copper"],"templates":["minecraft:{wood}_stairs"]}
                ],"scope":"block"}
                """).getAsJsonObject());
        slots.add("KITCHEN_BASE", com.google.gson.JsonParser.parseString("""
                {"tiers":[{"ids":["minecraft:barrel"]}],"scope":"component"}
                """).getAsJsonObject());
        MaterialConfig config = ConfigLoader.parseMaterial(materialJson(slots));
        assertTrue(config.slots().get(MaterialSlot.of("SOFA")).isTiered());
        assertEquals(MaterialScope.BLOCK, config.slots().get(MaterialSlot.of("SOFA")).scope());
        assertEquals(MaterialScope.COMPONENT, config.slots().get(MaterialSlot.of("KITCHEN_BASE")).scope());

        MaterialPalette palette = MaterialResolver.resolve(config.rules(), VanillaMaterialTags.DEFAULT, 11L);
        assertEquals("minecraft:copper_block", palette.require(MaterialSlot.of("SOFA")).id());
        assertEquals(List.of("minecraft:copper_block"),
                palette.candidates(MaterialSlot.of("SOFA")).stream().map(BlockSpec::id).toList());
        assertEquals("list", palette.source(MaterialSlot.of("SOFA")));
        assertEquals("minecraft:barrel", palette.require(MaterialSlot.of("KITCHEN_BASE")).id());
    }

    @Test
    void templatesParticipateInTheSamePriorityTiersAsIdsAndTags() {
        JsonObject slots = fixedSlots();
        slots.add("SOFA", com.google.gson.JsonParser.parseString("""
                {"mode":"tiers","tiers":[
                  {"ids":["minecraft:oak_stairs"],"tags":["another_furniture:sofas"],
                   "templates":["minecraft:{wood}_stairs"]},
                  {"templates":["minecraft:{color}_bed"]}
                ],"scope":"component"}
                """).getAsJsonObject());
        SlotRule sofa = ConfigLoader.parseMaterial(materialJson(slots))
                .slots().get(MaterialSlot.of("SOFA"));
        assertTrue(sofa.isTiered());
        assertEquals(List.of("minecraft:{wood}_stairs"),
                sofa.tiers().get(0).templates().stream().map(MaterialTemplate::pattern).toList());
        assertEquals(List.of("minecraft:{color}_bed"),
                sofa.tiers().get(1).templates().stream().map(MaterialTemplate::pattern).toList());
        assertEquals(MaterialScope.COMPONENT, sofa.scope());
    }

    @Test
    void malformedTierTemplatesAreRejected() {
        for (String bad : List.of("minecraft:{variant}_stairs", "minecraft:{wood}_{color}_door",
                "minecraft:{wood}_stairs!")) {
            JsonObject slots = fixedSlots();
            slots.add("SOFA", com.google.gson.JsonParser.parseString(
                    "{\"mode\":\"tiers\",\"tiers\":[{\"templates\":[\"" + bad + "\"]}]}")
                    .getAsJsonObject());
            assertThrows(ConfigException.class,
                    () -> ConfigLoader.parseMaterial(materialJson(slots)), bad);
        }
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

        for (String retired : List.of("tag", "family", "palette", "list")) {
            JsonObject oldMode = fixedSlots();
            oldMode.add("DOOR", rule(Map.of("mode", retired, "tag", "minecraft:planks")));
            assertThrows(ConfigException.class,
                    () -> ConfigLoader.parseMaterial(materialJson(oldMode)),
                    "retired material mode " + retired);
        }

        assertThrows(ConfigException.class, () -> ConfigLoader.parseMaterial("{"));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseMaterial(
                "{\"id\":\"x\",\"prototype\":true,\"biomes\":[\"minecraft:is_forest\"],"
                        + "\"slots\":{}}"));
    }

    @Test
    void prioritizedListTiersAndSamplingScopeParseInOrder() {
        JsonObject slots = fixedSlots();
        slots.add("SOFA", com.google.gson.JsonParser.parseString("""
                {"tiers":[
                  {"ids":["minecraft:oak_stairs","minecraft:spruce_stairs"],
                   "tags":["another_furniture:sofas"],"templates":["minecraft:{wood}_stairs"]},
                  {"tags":["mcwfurnitures:couchs"]}
                 ],
                 "scope":"component"}
                """).getAsJsonObject());
        SlotRule rule = ConfigLoader.parseMaterial(materialJson(slots))
                .slots().get(MaterialSlot.of("SOFA"));
        assertTrue(rule.isTiered());
        assertEquals(MaterialScope.COMPONENT, rule.scope());
        assertEquals(2, rule.tiers().size());
        assertEquals(List.of("minecraft:oak_stairs", "minecraft:spruce_stairs"),
                rule.tiers().get(0).ids());
        assertEquals(List.of("another_furniture:sofas"), rule.tiers().get(0).tags());
        assertEquals("minecraft:{wood}_stairs",
                rule.tiers().get(0).templates().get(0).pattern());
        assertEquals(List.of("mcwfurnitures:couchs"), rule.tiers().get(1).tags());

        JsonObject legacy = fixedSlots();
        JsonArray tags = new JsonArray();
        tags.add("another_furniture:sofas");
        JsonObject flat = new JsonObject();
        flat.addProperty("mode", "list");
        flat.add("tags", tags);
        flat.addProperty("fallback", "minecraft:oak_stairs");
        legacy.add("SOFA", flat);
        assertThrows(ConfigException.class,
                () -> ConfigLoader.parseMaterial(materialJson(legacy)),
                "flat legacy list rules are retired; priority is expressed only by tiers");
    }

    @Test
    void materialTagsAreNormalizedToLowercaseResourceLocations() {
        JsonObject slots = fixedSlots();
        slots.add("SOFA", com.google.gson.JsonParser.parseString("""
                {"tiers":[{"tags":["another_furniture:LARGE_SHELVES"]}]}
                """).getAsJsonObject());
        SlotRule rule = ConfigLoader.parseMaterial(materialJson(slots))
                .slots().get(MaterialSlot.of("SOFA"));
        assertEquals(List.of("another_furniture:large_shelves"), rule.tiers().get(0).tags());
    }

    @Test
    void malformedListPriorityAndScopeConfigsAreRejected() {
        for (String bad : List.of(
                "{\"mode\":\"list\",\"tiers\":[{}],\"fallback\":\"minecraft:oak_stairs\"}",
                "{\"mode\":\"list\",\"tiers\":\"x\",\"fallback\":\"minecraft:oak_stairs\"}",
                "{\"mode\":\"list\",\"ids\":[\"minecraft:oak_stairs\"],\"tiers\":[{\"ids\":[\"minecraft:spruce_stairs\"]}],\"fallback\":\"minecraft:oak_stairs\"}",
                "{\"mode\":\"list\",\"tiers\":[{\"ids\":[\"minecraft:oak_stairs\"],\"weight\":2}],\"fallback\":\"minecraft:oak_stairs\"}",
                "{\"mode\":\"list\",\"tiers\":[{\"tags\":[]}],\"fallback\":\"minecraft:oak_stairs\"}",
                "{\"mode\":\"list\",\"ids\":[\"minecraft:oak_stairs\"],\"fallback\":\"minecraft:oak_stairs\",\"scope\":\"cell\"}",
                "{\"mode\":\"fixed\",\"id\":\"minecraft:oak_stairs\",\"scope\":\"component\"}")) {
            JsonObject slots = fixedSlots();
            slots.add("SOFA", com.google.gson.JsonParser.parseString(bad).getAsJsonObject());
            assertThrows(ConfigException.class,
                    () -> ConfigLoader.parseMaterial(materialJson(slots)), bad);
        }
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
        BuildingConfig demo = ConfigLoader.loadBundledBuilding("house");
        assertEquals(100, demo.roomRules("living").get("chimney").chance());
        assertEquals(50, demo.roomRules("kitchen").get("chimney").chance());
        assertEquals(11, demo.components().size());
        assertTrue(demo.components().containsKey("stair_rooms"));
        assertFalse(demo.components().containsKey("chimney"));
        assertTrue(demo.components().containsKey("doors"));
        assertTrue(demo.components().containsKey("windows"));
        assertTrue(demo.components().containsKey("attic_ladder"));
        assertTrue(demo.components().containsKey("dormer"));
        assertTrue(demo.components().containsKey("support_posts"));
        assertTrue(demo.components().containsKey("exterior_wall_light"));
        assertTrue(demo.components().containsKey("terrace_railing_light"));
        assertTrue(demo.components().containsKey("ceiling_light"));
        assertTrue(demo.components().containsKey("wall_light"));
        assertTrue(demo.components().containsKey("shack"));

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
                + "\"SLAB\":\"ROOF_SLAB\",\"LOG\":\"CORNER_POST\"},"
                + "\"tokens\":{\"X\":\"STAIR:EAST:TOP:STAIRS\","
                + "\"#\":\"CHIMNEY_BRICK\"},\"widths\":[{\"width\":5,\"sections\":"
                + "[{\"anchors\":[\"STOREY_1\"],\"grid\":[\"#↑⇑■□\",\"↓⇓→←━\"]}]}]}";
        ComponentProfile profile = ConfigLoader.parseComponentProfile(json);
        ComponentProfile.SectionSpec section = profile.widths().get(0).sections().get(0);
        assertEquals(List.of(ComponentProfile.Anchor.STOREY_1), section.anchors());
        assertEquals(ComponentProfile.RoofHeightMode.PER_COLUMN, section.roofHeight());

        // Arrows point along the semantic slope/front direction: single-stroke
        // ↑↓←→ are bottom stairs and double-stroke ⇑⇓⇐⇒ are inverted (top) stairs.
        ComponentProfile.TokenAction up = profile.actionAt('↑');
        assertEquals(ComponentProfile.TokenKind.STAIR, up.kind());
        assertEquals(TokenFacing.TOWARD_WALL, up.facing());
        assertEquals(false, up.top());
        assertEquals("BOTTOM", up.half());
        assertEquals(MaterialSlot.CHIMNEY_STAIRS, up.slot());
        assertNull(up.block(), "arrow glyphs select their block through glyphSlots");

        ComponentProfile.TokenAction upsideDown = profile.actionAt('⇑');
        assertTrue(upsideDown.top());
        assertEquals(TokenFacing.INTO_ROOM, upsideDown.facing());
        assertEquals("TOP", upsideDown.half());
        assertEquals(MaterialSlot.CHIMNEY_STAIRS, upsideDown.slot());

        ComponentProfile.TokenAction intoRoom = profile.actionAt('↓');
        assertEquals(ComponentProfile.TokenKind.STAIR, intoRoom.kind());
        assertEquals(TokenFacing.INTO_ROOM, intoRoom.facing());
        assertFalse(intoRoom.top());
        ComponentProfile.TokenAction intoRoomTop = profile.actionAt('⇓');
        assertEquals(TokenFacing.TOWARD_WALL, intoRoomTop.facing());
        assertTrue(intoRoomTop.top());
        ComponentProfile.TokenAction along = profile.actionAt('→');
        assertEquals(TokenFacing.ALONG_TANGENT, along.facing());
        assertFalse(along.top());
        ComponentProfile.TokenAction against = profile.actionAt('←');
        assertEquals(TokenFacing.AGAINST_TANGENT, against.facing());
        assertFalse(against.top());
        ComponentProfile.TokenAction alongTop = profile.actionAt('⇒');
        assertTrue(alongTop.top());
        assertEquals(TokenFacing.AGAINST_TANGENT, alongTop.facing());
        ComponentProfile.TokenAction againstTop = profile.actionAt('⇐');
        assertTrue(againstTop.top());
        assertEquals(TokenFacing.ALONG_TANGENT, againstTop.facing());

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
        assertEquals(TokenFacing.ALONG_TANGENT, explicit.facing());
        assertTrue(explicit.top());
        assertEquals(MaterialSlot.STAIRS, explicit.slot());

        ComponentProfile.TokenAction none = profile.actionAt('.');
        assertEquals(ComponentProfile.TokenKind.NONE, none.kind());
        assertThrows(ConfigException.class, () -> profile.actionAt('Z'));

        // The retired triangle glyphs are no longer recognised at all.
        for (char retired : "▲▼▶◀△▽▷◁".toCharArray()) {
            assertThrows(ConfigException.class, () -> profile.actionAt(retired),
                    "retired triangle glyph " + retired);
        }

        // Log glyphs emit MATERIAL actions with frame-local axes bound to
        // glyphSlots.LOG (default CORNER_POST); the MATERIAL facing default
        // does not write a direction for these plain log tokens.
        ComponentProfile.TokenAction tangentLog = profile.actionAt('━');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, tangentLog.kind());
        assertEquals(MaterialSlot.CORNER_POST, tangentLog.slot());
        assertNull(tangentLog.block());
        assertEquals(TokenFacing.INTO_ROOM, tangentLog.facing());
        assertEquals(Map.of("axis", "x"), tangentLog.properties());
        ComponentProfile.TokenAction inwardLog = profile.actionAt('┃');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, inwardLog.kind());
        assertEquals(MaterialSlot.CORNER_POST, inwardLog.slot());
        assertEquals(Map.of("axis", "z"), inwardLog.properties());
        ComponentProfile.TokenAction verticalLog = profile.actionAt('●');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, verticalLog.kind());
        assertEquals(MaterialSlot.CORNER_POST, verticalLog.slot());
        assertEquals(Map.of("axis", "y"), verticalLog.properties());

        // Without a LOG binding the glyph still defaults to CORNER_POST; an
        // explicit LOG mapping redirects it to another material slot.
        ComponentProfile defaults = ConfigLoader.parseComponentProfile(
                "{\"id\":\"plain_logs\",\"tokens\":{\"#\":\"WALL\"},"
                        + "\"widths\":[{\"width\":3,\"sections\":[{\"anchors\":[\"STOREY_1\"],"
                        + "\"grid\":[\"●#●\"]}]}]}");
        assertEquals(MaterialSlot.CORNER_POST, defaults.actionAt('●').slot());
        ComponentProfile stripped = ConfigLoader.parseComponentProfile(
                "{\"id\":\"stripped_logs\",\"glyphSlots\":{\"LOG\":\"STRIPPEDA\"},"
                        + "\"tokens\":{\"#\":\"WALL\"},"
                        + "\"widths\":[{\"width\":3,\"sections\":[{\"anchors\":[\"STOREY_1\"],"
                        + "\"grid\":[\"━┃●\"]}]}]}");
        assertEquals(MaterialSlot.of("STRIPPEDA"), stripped.actionAt('━').slot());
        assertEquals(MaterialSlot.of("STRIPPEDA"), stripped.actionAt('┃').slot());
        assertEquals(MaterialSlot.of("STRIPPEDA"), stripped.actionAt('●').slot());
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
    void omittedSectionAnchorsDefaultToEveryOrdinaryStorey() {
        String json = "{\"id\":\"tower\",\"tokens\":{\"#\":\"CHIMNEY_BRICK\"},"
                + "\"widths\":[{\"width\":3,\"sections\":[{\"offset\":1,\"grid\":[\"###\"]}]}]}";
        ComponentProfile.SectionSpec section = ConfigLoader.parseComponentProfile(json)
                .widths().get(0).sections().get(0);
        assertTrue(section.anchors().isEmpty());
        assertTrue(section.defaultsToAllStoreys());
        assertTrue(section.appliesTo(ComponentProfile.Anchor.STOREY_1));
        assertTrue(section.appliesTo(ComponentProfile.Anchor.STOREY_2));
        assertFalse(section.appliesTo(ComponentProfile.Anchor.ROOF));
        assertFalse(section.appliesTo(ComponentProfile.Anchor.ROOF_PLUS));

        String explicitEmpty = json.replace("\"offset\":1", "\"anchors\":[],\"offset\":1");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(explicitEmpty));
        String explicitUpper = json.replace("\"offset\":1",
                "\"anchors\":[\"STOREY_2\"],\"offset\":1");
        ComponentProfile.SectionSpec upper = ConfigLoader.parseComponentProfile(explicitUpper)
                .widths().get(0).sections().get(0);
        assertFalse(upper.appliesTo(ComponentProfile.Anchor.STOREY_1));
        assertTrue(upper.appliesTo(ComponentProfile.Anchor.STOREY_2));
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
        assertEquals(TokenFacing.ALONG_TANGENT, stair.facing());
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
        assertEquals(List.of("$$$", "$~$", "$$$"), chimney.get(5).grid());
        assertEquals(List.of(ComponentProfile.Anchor.STOREY_2), chimney.get(5).anchors());
        assertEquals(0, chimney.get(5).offset());
        assertEquals(List.of(".$.", "$~$", ".$."), chimney.get(6).grid());
        assertEquals(1, chimney.get(6).offset());
        assertEquals(List.of(ComponentProfile.Anchor.ROOF), chimney.get(7).anchors());
        assertEquals(ComponentProfile.RoofHeightMode.FOOTPRINT_MAX, chimney.get(7).roofHeight());
        assertEquals(List.of(".$.", "$~$", ".$."), chimney.get(7).grid());
        assertEquals(List.of(ComponentProfile.Anchor.ROOF), chimney.get(8).anchors());
        assertEquals(ComponentProfile.RoofHeightMode.FOOTPRINT_MAX, chimney.get(8).roofHeight());
        assertEquals(1, chimney.get(8).offset());
        assertEquals(List.of(".$.", "$~$", ".$."), chimney.get(8).grid());
        for (int index = 9; index <= 12; index++) {
            assertEquals(List.of(ComponentProfile.Anchor.ROOF_PLUS), chimney.get(index).anchors());
            assertEquals(ComponentProfile.RoofHeightMode.FOOTPRINT_MAX,
                    chimney.get(index).roofHeight());
            assertEquals(index - 9, chimney.get(index).offset());
        }
        assertEquals(List.of(".$.", "$~$", ".$."), chimney.get(11).grid());
        assertEquals(List.of("■■■", "■.■", "■■■"), chimney.get(12).grid());

        List<ComponentProfile.SectionSpec> ladder = ConfigLoader
                .loadBundledComponentProfile("attic_ladder").widths().get(0).sections();
        assertEquals(5, ladder.size());
        assertTrue(ladder.get(0).defaultsToAllStoreys());
        assertTrue(ladder.get(1).defaultsToAllStoreys());
        assertEquals(List.of("...", "...", "..."), ladder.get(0).grid());
        assertEquals(1, ladder.get(1).offset());
        assertEquals(List.of(".●.", "$L$", "..."), ladder.get(1).grid());
        for (int index = 2; index <= 4; index++) {
            assertEquals(List.of(ComponentProfile.Anchor.ROOF), ladder.get(index).anchors());
            assertEquals(ComponentProfile.RoofHeightMode.PER_COLUMN, ladder.get(index).roofHeight());
            assertEquals(index - 2, ladder.get(index).offset());
        }
        assertEquals(List.of("━●━", "⇐L⇒", "⇓⇓⇓"), ladder.get(2).grid());
        assertEquals(List.of("...", ".T.", ".■."), ladder.get(3).grid());
        assertEquals(List.of("...", "...", "..."), ladder.get(4).grid());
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
        String json = "{\"id\":\"wall_mode_test\",\"wall\":{\"line\":2},"
                + "\"tokens\":{\"#\":\"WALL\",\"~\":\"AIR\",\".\":\"NONE\"},"
                + "\"replaceModes\":{\"#\":2,\"■\":1},"
                + "\"widths\":[{\"width\":3,\"sections\":[{\"anchors\":[\"STOREY_1\"],"
                + "\"offset\":0,\"grid\":[\"#~.\",\"...\"]}]}]}";
        ComponentProfile profile = ConfigLoader.parseComponentProfile(json);
        assertEquals(2, profile.wallLine());
        assertEquals(2, profile.replaceMode('#'));
        assertEquals(1, profile.replaceMode('■'));
        assertEquals(1, profile.replaceMode('~'));

        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"wall\":{\"line\":2}", "\"wall\":{\"line\":-1}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"wall\":{\"line\":2}", "\"wall\":{\"line\":3}")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"#\":2", "\"#\":4")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"#\":2", "\"~\":2")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(
                json.replace("\"#\":2", "\"Z\":2")));

        assertEquals(1, ConfigLoader.loadBundledComponentProfile("attic_ladder").wallLine());
        assertEquals(2, ConfigLoader.loadBundledComponentProfile("chimney").wallLine());
        for (String id : List.of("entry_door_single", "entry_door_double")) {
            assertEquals(3, ConfigLoader.loadBundledComponentProfile(id).wallLine(),
                    "wallLine of " + id);
        }
        for (String id : List.of("room_door_single", "room_door_double",
                "window_wall_1", "window_wall_2",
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
    void bundledDoorTablesUseOneAutomaticDoorTokenAndStrippedLogLintels() {
        assertDoorTable("entry_door_single", 3, 3, Set.of('~', 'L', '.', 'D'), List.of(
                List.of("...", "...", ".━."),
                List.of(".~.", ".~.", ".D."),
                List.of(".~.", ".~.", "..."),
                List.of(".~.", ".~L", "..."),
                List.of("...", "■□■", "...")));
        assertDoorTable("entry_door_double", 4, 3, Set.of('$', '%', 'L', '~', '.', 'D'),
                List.of(
                        List.of("....", "....", ".━━."),
                        List.of("$~~$", "$~~$", ".DD."),
                        List.of("$~~$", ".~~.", "...."),
                        List.of("$~~$", ".~~L", "...."),
                        List.of("■⇒⇐■", "■⇒⇐■", "....")));
        assertDoorTable("room_door_single", 3, 2, Set.of('~', '.', 'D'), List.of(
                List.of("...", ".━.", "..."),
                List.of(".~.", ".D.", ".~."),
                List.of(".~.", "...", ".~."),
                List.of("...", "...", "...")));
        assertDoorTable("room_door_double", 4, 2, Set.of('~', '.', 'D'), List.of(
                List.of("....", ".━━.", "...."),
                List.of(".~~.", ".DD.", ".~~."),
                List.of(".~~.", "....", ".~~."),
                List.of("....", "....", "....")));
    }

    private static void assertDoorTable(
            String id, int width, int wallLine, Set<Character> tokenChars,
            List<List<String>> grids) {
        ComponentProfile profile = ConfigLoader.loadBundledComponentProfile(id);
        assertEquals(width, profile.widths().get(0).width(), id + " width");
        assertEquals(wallLine, profile.wallLine(), id + " wall line");
        assertEquals(tokenChars, profile.tokens().keySet(), id + " token set");
        List<ComponentProfile.SectionSpec> sections = profile.widths().get(0).sections();
        assertEquals(grids.size(), sections.size(), id + " section count");
        for (int index = 0; index < grids.size(); index++) {
            assertEquals(grids.get(index), sections.get(index).grid(),
                    id + " section offset " + index);
        }
        // The lintel row is a log glyph bound to STRIPPEDA, not an explicit token.
        assertEquals(MaterialSlot.of("STRIPPEDA"),
                profile.glyphSlots().get(ComponentProfile.GlyphFamily.LOG),
                id + " glyphSlots.LOG");
        ComponentProfile.TokenAction lintel = profile.actionAt('━');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, lintel.kind(), id + " ━ kind");
        assertEquals(MaterialSlot.of("STRIPPEDA"), lintel.slot(), id + " ━ slot");
        assertEquals(Map.of("axis", "x"), lintel.properties(), id + " ━ axis");
        // D is the one auto door token: no half, no hinge and no facing authored.
        ComponentProfile.TokenAction door = profile.actionAt('D');
        assertEquals(ComponentProfile.TokenKind.DOOR, door.kind(), id + " D kind");
        assertEquals(MaterialSlot.DOOR, door.slot(), id + " D slot");
        assertNull(door.half(), id + " auto D must omit half");
        assertNull(door.facing(), id + " door facing follows the placement");
        assertNull(door.properties().get("hinge"), id + " auto D must omit hinge");
        assertTrue(door.properties().isEmpty(), id + " D has no authored properties");
        assertEquals(1, profile.tokens().values().stream()
                .filter(token -> token.kind() == ComponentProfile.TokenKind.DOOR).count(),
                id + " must have exactly one DOOR token");
        for (char retired : new char[] {'A', 'W', 'U', 'u', 'd'}) {
            assertFalse(profile.tokens().containsKey(retired),
                    id + " must not define the old token " + retired);
        }
        for (List<String> grid : grids) {
            for (String row : grid) {
                for (char glyph : row.toCharArray()) {
                    assertFalse("AWUud".indexOf(glyph) >= 0,
                            id + " grid still uses old door token " + glyph);
                }
            }
        }
    }

    @Test
    void bundledSupportPostsStairRoomsAndBedUseLogGlyphsAndAutoBedToken() {
        ComponentProfile support = ConfigLoader.loadBundledComponentProfile("support_posts");
        assertEquals(MaterialSlot.CORNER_POST,
                support.glyphSlots().get(ComponentProfile.GlyphFamily.LOG),
                "support_posts ● reads glyphSlots.LOG = CORNER_POST");
        assertFalse(support.tokens().containsKey('C'), "the old C post token is gone");
        assertEquals(Set.of('$', 'F', 'h', 'v', 'G'), support.tokens().keySet());
        ComponentProfile.TokenAction post = support.actionAt('●');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, post.kind());
        assertEquals(MaterialSlot.CORNER_POST, post.slot());
        assertEquals(Map.of("axis", "y"), post.properties());
        List<ComponentProfile.SectionSpec> supportSections = support.widths().get(0).sections();
        assertEquals(List.of("...", ".●.", "..."), supportSections.get(1).grid(),
                "STOREY_1 offset 1 writes the ● post");
        assertEquals(List.of("...", ".●.", "..."), supportSections.get(2).grid(),
                "STOREY_1 offset 2 writes the ● post");
        assertEquals(List.of(".$.", "$●.", "..."), supportSections.get(4).grid(),
                "STOREY_2 offset 0 writes the ● post");
        assertEquals(List.of(".↑.", "←●.", "..."), supportSections.get(5).grid(),
                "STOREY_2 offset 1 writes the ● post");

        ComponentProfile stair = ConfigLoader.loadBundledComponentProfile("stair_rooms");
        assertEquals(MaterialSlot.CORNER_POST,
                stair.glyphSlots().get(ComponentProfile.GlyphFamily.LOG),
                "stair_rooms ● reads glyphSlots.LOG = CORNER_POST");
        assertFalse(stair.tokens().containsKey('W'), "the old W wall token is gone");
        assertEquals(Set.of('G', '~', '.'), stair.tokens().keySet());
        ComponentProfile.TokenAction stairPost = stair.actionAt('●');
        assertEquals(ComponentProfile.TokenKind.MATERIAL, stairPost.kind());
        assertEquals(MaterialSlot.CORNER_POST, stairPost.slot());
        assertEquals(Map.of("axis", "y"), stairPost.properties());
        assertEquals(List.of(11, 5, 7), stair.widths().stream()
                .map(ComponentProfile.WidthProfile::width).toList());
        int circleRows = 0;
        for (ComponentProfile.WidthProfile width : stair.widths()) {
            for (ComponentProfile.SectionSpec section : width.sections()) {
                for (String row : section.grid()) {
                    assertFalse(row.indexOf('W') >= 0, "stair_rooms grid still uses W: " + row);
                    if (row.indexOf('●') >= 0) {
                        circleRows++;
                    }
                }
            }
        }
        assertTrue(circleRows > 0, "the spiral stair tables draw their centre posts with ●");
        assertTrue(stair.widths().get(1).sections().stream()
                        .flatMap(section -> section.grid().stream())
                        .anyMatch(row -> row.contains("●")),
                "the 5-wide spiral table uses ● posts");
        assertTrue(stair.widths().get(2).sections().stream()
                        .flatMap(section -> section.grid().stream())
                        .anyMatch(row -> row.contains("●")),
                "the 7-wide spiral table uses ● posts");

        StylePack pack = ConfigLoader.loadBundledStylePack("plains");
        ComponentProfile bed = pack.furnitureTemplates().get("bed_set");
        assertEquals(Set.of('N', 'B', 'L'), bed.tokens().keySet(),
                "one B token fills both bed halves and L is the optional nightstand lamp");
        assertFalse(bed.tokens().containsKey('F'));
        assertEquals(List.of("NBBN", ".BB."), bed.widths().get(0).sections().get(0).grid());
        assertEquals(List.of("NB", ".B"), bed.widths().get(1).sections().get(0).grid());
        assertEquals(List.of("B", "B"), bed.widths().get(2).sections().get(0).grid());
        assertEquals(List.of("L..L", "...."), bed.widths().get(0).sections().get(1).grid());
        assertEquals(List.of("L.", ".."), bed.widths().get(1).sections().get(1).grid());
        assertEquals(MaterialSlot.of("TABLE_LAMP"), bed.actionAt('L').slot());
        assertEquals(30, bed.actionAt('L').chance());
        assertEquals(List.of(4, 2, 1), bed.widths().stream()
                .map(ComponentProfile.WidthProfile::width).toList());
        assertEquals(TokenFacing.INTO_ROOM, bed.actionAt('B').facing(),
                "B takes the MATERIAL default; the paired-bed auto properties still derive its block facing");
        assertTrue(bed.actionAt('B').properties().isEmpty(),
                "bed part/facing/occupied are auto-derived from the pair");
    }

    @Test
    void stylePackWoodWhitelistIsParsedAndValidated() {
        // An omitted/empty wood whitelist selects every vanilla wood.
        assertEquals(WoodTypes.VANILLA_WOODS,
                ConfigLoader.loadBundledStylePack("test_second").woods(),
                "an omitted style wood key means all-select");
        assertEquals(WoodTypes.VANILLA_WOODS,
                ConfigLoader.loadBundledStylePack("test_wood_empty").woods(),
                "an empty wood array means all-select");
        assertEquals(List.of("dark_oak"),
                ConfigLoader.loadBundledStylePack("test_wood_string").woods(),
                "a single wood name is accepted and keeps the underscore name");
        assertEquals(List.of("oak", "spruce"),
                ConfigLoader.loadBundledStylePack("test_wood_array").woods(),
                "a wood array is normalized to lower-case and keeps order");
        StylePack stoneArray = ConfigLoader.loadBundledStylePack("test_wood_array");
        assertEquals(List.of("mossy_stone_bricks", "stone_bricks"),
                stoneArray.materials().allowedStones(),
                "a stone array is parsed independently from wood");
        assertEquals(2, stoneArray.materials().maxColors());
        assertEquals(2, stoneArray.materials().maxWoods());
        assertEquals(2, stoneArray.materials().maxStones());
        ConfigException invalid = assertThrows(ConfigException.class,
                () -> ConfigLoader.loadBundledStylePack("test_wood_invalid"));
        assertTrue(invalid.getMessage().contains("wood"), invalid.getMessage());
        ConfigException duplicate = assertThrows(ConfigException.class,
                () -> ConfigLoader.loadBundledStylePack("test_wood_duplicate"));
        assertTrue(duplicate.getMessage().contains("twice"), duplicate.getMessage());
        assertThrows(ConfigException.class,
                () -> ConfigLoader.loadBundledStylePack("test_wood_type"),
                "wood must be a string or a string array");
    }

    @Test
    void cabinetTemplatesUseSharedTwoDimensionalVariants() {
        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        assertEquals(Set.of("bookcase", "kitchen_cabinet", "living_cabinet", "storage_cabinet", "wardrobe"),
                style.cabinetTemplates().keySet());
        ComponentProfile living = style.cabinetTemplates().get("living_cabinet");
        assertTrue(living instanceof ComponentProfile);
        assertEquals("cabinet", living.placement(),
                "authored placement.type COUNTER is canonicalized to the internal cabinet key");
        assertEquals(new ComponentProfile.LengthRange(2, 6), living.length());
        assertTrue(living.cornerTurn());
        assertEquals('A', living.cornerPlaceholder());
        assertTrue(living.cornerFill());
        assertTrue(living.widths().stream().allMatch(w -> w.weight() > 0));
        assertTrue(living.widths().stream().anyMatch(w -> w.weight() == 6),
                "closed counters carry weight 6 in the current layout");
        assertTrue(living.widths().stream().anyMatch(w -> w.weight() == 3),
                "the narrow bookshelf column carries weight 3");
        assertTrue(living.widths().stream().anyMatch(w -> w.width() > 1),
                "a cabinet is no longer restricted to a one-column run");
        ComponentProfile wardrobe = style.cabinetTemplates().get("wardrobe");
        assertEquals(new ComponentProfile.LengthRange(1, 4), wardrobe.length());
        assertTrue(wardrobe.cornerTurn());
        assertTrue(wardrobe.cornerFill());
        assertTrue(wardrobe.widths().stream().anyMatch(w -> w.width() == 2));
        assertTrue(wardrobe.widths().stream().noneMatch(ComponentProfile.WidthProfile::fallback),
                "the current wardrobe ships no fallback-only copy");
        assertTrue(wardrobe.tokens().containsKey('C'));
        assertTrue(wardrobe.tokens().containsKey('W'));
        assertTrue(wardrobe.tokens().containsKey('P'));
        assertFalse(wardrobe.tokens().containsKey('O'),
                "the current wardrobe has no real-door token");
        ComponentProfile book = style.cabinetTemplates().get("bookcase");
        assertEquals(new ComponentProfile.LengthRange(2, 6), book.length());
        assertTrue(book.cornerFill());
        ComponentProfile.WidthProfile desk = book.widths().stream()
                .filter(w -> w.width() == 2 && w.sections().stream()
                        .anyMatch(s -> s.offset() == 1 && s.grid().equals(List.of("TT", "↑."))))
                .findFirst().orElseThrow();
        assertEquals("TT", desk.sections().stream().filter(s -> s.offset() == 1)
                .findFirst().orElseThrow().grid().get(0));
        assertEquals("↑.", desk.sections().stream().filter(s -> s.offset() == 1)
                .findFirst().orElseThrow().grid().get(1));
        assertEquals(Map.of(ComponentProfile.GlyphFamily.STAIR, MaterialSlot.of("CHAIR")),
                book.glyphSlots(), "wall-view chair cells use directional STAIR glyphs");
        assertEquals(ComponentProfile.TokenKind.STAIR, book.actionAt('↑').kind());
        assertEquals(MaterialSlot.of("CHAIR"), book.actionAt('↑').slot());
        assertEquals(TokenFacing.TOWARD_WALL, book.actionAt('↑').facing(),
                "↑ in the wall-view desk faces the wall, away from the room centre");
        ComponentProfile kitchen = style.cabinetTemplates().get("kitchen_cabinet");
        assertTrue(kitchen.tokens().containsKey('S'));
        assertEquals(new ComponentProfile.LengthRange(3, 8), kitchen.length());
        assertTrue(kitchen.cornerTurn());
        assertEquals('A', kitchen.cornerPlaceholder());
        assertFalse(kitchen.cornerFill(), "the kitchen corner only fills the standing-row placeholder");
    }

    @Test
    void counterPlacementIsAcceptedForCabinetsAndCanonicalized() {
        ComponentProfile counter = ConfigLoader.parseCabinetProfile("""
                {"id":"counter_alias","placement":{"type":"COUNTER"},"wall":{"distance":[0]},
                 "tokens":{"C":"COUNTER"},
                 "widths":[{"width":1,"view":"wall","layers":[{"depth":0,"grid":["C"]}]}]}
                """);
        assertEquals("cabinet", counter.placement());
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile("""
                {"id":"bad_counter","placement":{"type":"counter"},"wall":{"distance":[0]},
                 "tokens":{"C":"COUNTER"},
                 "widths":[{"width":1,"view":"wall","layers":[{"depth":0,"grid":["C"]}]}]}
                """));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile("""
                {"id":"bad_placement","placement":{"type":"room"},"wall":{"distance":[0]},
                 "tokens":{"C":"COUNTER"},
                 "widths":[{"width":1,"view":"wall","layers":[{"depth":0,"grid":["C"]}]}]}
                """));
    }

    @Test
    void cabinetSharedLibrariesReferencesAndVariantIdsAreRejected() {
        String template = """
                {"id": "test_cabinet", "placement": {"type": "cabinet"},
                 "wall": {"distance": [0]},
                 "tokens": {"T": "TABLE", "K": {"kind": "MATERIAL", "slot": "CHAIR",
                    "facing": "TOWARD_WALL"}},
                 "widths": [
                   {"width": 2, "mirror": true, "view": "wall",
                    "layers": [{"depth": 0, "grid": ["KT"]}]},
                   %s
                 ]}
                """;
        ComponentProfile profile = ConfigLoader.parseCabinetProfile(
                template.formatted("{\"width\": 1, \"view\": \"wall\", \"layers\": [{\"depth\": 0, \"grid\": [\"T\"]}]}"));
        assertEquals(3, profile.widths().size(), "forward, mirrored and second width survive without ids");
        assertEquals(List.of("KT"), profile.widths().get(0).sections().get(0).grid());
        for (String removed : List.of(
                "{\"use\": \"desk\", \"weight\": 3}",
                "{\"id\": \"desk_turned\", \"width\": 1, \"view\": \"wall\", \"layers\": [{\"depth\": 0, \"grid\": [\"T\"]}]}",
                "{\"id\": \"legacy\", \"width\": 1, \"sections\": [{\"offset\": 1, \"grid\": [\"T\"]}]}")) {
            assertThrows(ConfigException.class,
                    () -> ConfigLoader.parseCabinetProfile(template.formatted(removed)),
                    "removed variant field must be rejected: " + removed);
        }
        String withExtends = """
                {"id": "test_cabinet", "extends": "library", "placement": {"type": "cabinet"},
                 "wall": {"distance": [0]}, "tokens": {"T": "TABLE"},
                 "widths": [{"width": 1, "view": "wall", "layers": [{"depth": 0, "grid": ["T"]}]}]}
                """;
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(withExtends));
    }

    @Test
    void legacyCabinetStructureFieldsAreRejected() {
        String template = """
                {"id": "legacy", "placement": {"type": "cabinet"}, "wall": {"distance": [0]},
                 "tokens": {"C": {"kind": "MATERIAL", "slot": "WARDROBE"}},
                 "widths": [{"width": 1,
                   "sections": [{"offset": 1, "grid": ["C"]}]}],
                 %s}
                """;
        for (String legacy : List.of(
                "\"modules\": {}",
                "\"layouts\": []",
                "\"fallback\": {\"sequence\": []}")) {
            assertThrows(ConfigException.class,
                    () -> ConfigLoader.parseCabinetProfile(template.formatted(legacy)),
                    "legacy cabinet key must not be accepted: " + legacy);
        }
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(template.formatted(
                "\"rows\": [\"C\"]")));
        String badWeight = template.formatted("\"note\": 1").replace(
                "\"width\": 1,", "\"weight\": 0, \"width\": 1,");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(badWeight));
        for (String bad : List.of(
                "\"length\": {\"min\": 4, \"max\": 2}",
                "\"length\": {\"min\": 1}",
                "\"length\": {\"min\": 0, \"max\": 4}",
                "\"cornerPlaceholder\": \"Z\"",
                "\"cornerFill\": true",
                "\"cornerTurn\": true")) {
            assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                    template.formatted(bad)), "invalid cabinet run field must be rejected: " + bad);
        }
        String nonCabinet = template.formatted("\"length\": {\"min\": 1, \"max\": 4}")
                .replace("\"placement\": {\"type\": \"cabinet\"}", "\"placement\": {\"type\": \"room\"}");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseFurnitureTemplate(nonCabinet),
                "cabinet run fields are cabinet-only");
        // windowPolicy is a current furniture/cabinet root property, not a legacy key.
        assertEquals(ComponentProfile.WindowPolicy.AVOID, ConfigLoader.parseCabinetProfile(
                template.formatted("\"windowPolicy\": \"avoid\"")).windowPolicy());
        assertEquals(ComponentProfile.WindowPolicy.ALLOW, ConfigLoader.parseCabinetProfile(
                template.formatted("\"windowPolicy\": \"allow\"")).windowPolicy());
        String noPolicy = template.formatted("\"windowPolicy\": \"allow\"")
                .replace(",\n                 \"windowPolicy\": \"allow\"", "");
        assertEquals(ComponentProfile.WindowPolicy.ALLOW, ConfigLoader.parseCabinetProfile(
                noPolicy).windowPolicy(), "omitted windowPolicy defaults to allow");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseCabinetProfile(
                template.formatted("\"windowPolicy\": \"shade\"")), "unknown windowPolicy value");
        String roomFurniture = template.formatted("\"windowPolicy\": \"avoid\"")
                .replace("\"placement\": {\"type\": \"cabinet\"}", "\"placement\": {\"type\": \"room\"}");
        assertEquals(ComponentProfile.WindowPolicy.AVOID,
                ConfigLoader.parseFurnitureTemplate(roomFurniture).windowPolicy(),
                "ordinary room furniture also accepts windowPolicy at root");
        String component = """
                {"id":"lamp","placement":{"type":"room"},"windowPolicy":"avoid",
                 "tokens":{"L":"TABLE_LAMP"},
                 "widths":[{"width":1,"sections":[{"offset":2,"grid":["L"]}]}]}
                """;
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile(component),
                "windowPolicy is only valid for furniture/cabinet templates");
    }

    @Test
    void bundledWindowProfilesCoverWallAndGableWidths() {
        assertEquals(3, ConfigLoader.loadBundledComponentProfile("window_wall_1")
                .widths().get(0).width());
        assertEquals(4, ConfigLoader.loadBundledComponentProfile("window_wall_2")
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
