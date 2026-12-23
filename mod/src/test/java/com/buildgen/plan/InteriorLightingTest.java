package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ColorTable;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.MaterialConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.BlockCatalog;
import com.buildgen.style.LoadedStylePack;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import com.buildgen.style.VanillaMaterialTags;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class InteriorLightingTest {
    private static final LightEmissionResolver PLANNED_LIGHT = spec -> {
        String id = spec.id();
        if (id.endsWith(":lantern") || id.endsWith(":glowstone")
                || id.endsWith(":campfire") || id.endsWith(":sea_lantern")) {
            return 15;
        }
        if (id.endsWith(":torch")) {
            return 14;
        }
        if (id.endsWith("_lamp")) {
            return "true".equals(spec.properties().get("lit")) ? 15 : 0;
        }
        return 0;
    };

    private static HouseGenerator.HouseAssembly house(long seed) {
        return house(seed, GenerationRuntime.defaults(), LightEmissionResolver.NONE);
    }

    private static HouseGenerator.HouseAssembly house(
            long seed, GenerationRuntime runtime, LightEmissionResolver resolver) {
        return HouseGenerator.assemble(new GenerationContext(
                "residential", "plains", seed, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile()), resolver, runtime);
    }

    @Test
    void ceilingPartitionCoversAnIrregularMaskWithDisjointRectangles() {
        CellSet lShape = CellSet.of(
                new RectInt(0, 5, 0, 3), new RectInt(0, 3, 3, 5));
        List<RectInt> cuts = CeilingLightComponent.partition(lShape);
        assertEquals(List.of(new RectInt(0, 5, 0, 3), new RectInt(0, 3, 3, 5)), cuts);
        Set<Long> covered = new HashSet<>();
        int area = 0;
        for (RectInt cut : cuts) {
            assertTrue(cut.area() > 0);
            for (int z = cut.z0(); z < cut.z1(); z++) {
                for (int x = cut.x0(); x < cut.x1(); x++) {
                    assertTrue(lShape.contains(x, z), "cut must stay inside the mask");
                    assertTrue(covered.add(((long) x << 32) ^ (z & 0xffffffffL)),
                            "cuts must be disjoint");
                }
            }
            area += cut.area();
        }
        assertEquals(lShape.size(), area);
        assertTrue(CeilingLightComponent.partition(null).isEmpty());
        assertTrue(CeilingLightComponent.partition(CellSet.of()).isEmpty());
    }

    @Test
    void pendantsHangFromAFullBlockCanopyAndStairRosetteOnlyInLivingAndBedrooms() {
        int total = 0;
        for (long seed = 0; seed < 12; seed++) {
            HouseGenerator.HouseAssembly assembly = house(seed);
            Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                byPosition.put(intent.pos(), intent);
            }
            int lanterns = 0;
            int canopies = 0;
            int rosetteStairs = 0;
            for (BlockIntent intent : byPosition.values()) {
                if (!intent.owner().equals("component.ceiling_light")) {
                    continue;
                }
                String id = intent.state().id();
                if (id.equals("minecraft:lantern")) {
                    assertEquals("true", intent.state().property("hanging").orElse(""));
                    BlockIntent above = byPosition.get(new LocalPos(
                            intent.pos().right(), intent.pos().y() + 1,
                            intent.pos().forward()));
                    assertNotNull(above, "lantern must hang directly below its canopy");
                    assertEquals("component.ceiling_light", above.owner(),
                            "the built-in pendant hangs from its own configured full-block canopy");
                    assertEquals("minecraft:birch_planks", above.state().id(),
                            "F=CEILING_LIGHT_PLANKS resolves to a full block, not a top slab");
                    assertFalse(above.state().id().endsWith("_slab"));
                    lanterns++;
                } else if (id.equals("minecraft:birch_planks")) {
                    canopies++;
                } else if (id.equals("minecraft:birch_stairs")) {
                    assertEquals("top", intent.state().property("half").orElse(""));
                    rosetteStairs++;
                } else {
                    throw new AssertionError("unexpected ceiling_light fixture block: " + id);
                }
            }
            assertEquals(eligiblePendantRooms(assembly), lanterns,
                    "seed " + seed + " places one pendant per living room/bedroom only");
            assertEquals(lanterns, canopies,
                    "each pendant has one full-block FLOOR canopy center");
            assertEquals(lanterns * 4, rosetteStairs,
                    "each canopy is ringed by four top-stair ornaments");
            total += lanterns;
        }
        assertTrue(total > 0, "some sampled houses have living rooms or bedrooms");
    }

    private static int eligiblePendantRooms(HouseGenerator.HouseAssembly assembly) {
        int count = 0;
        for (RoomPlan room : assembly.ground().floor().rooms()) {
            if (room.spec().type() == RoomType.LIVING
                    || room.spec().type() == RoomType.BEDROOM) {
                count++;
            }
        }
        if (assembly.upper().isPresent()) {
            for (RoomPlan room : assembly.upper().get().rooms().rooms()) {
                if (room.spec().type() == RoomType.LIVING
                        || room.spec().type() == RoomType.BEDROOM) {
                    count++;
                }
            }
        }
        return count;
    }

    private static final class AfLampsCatalog implements BlockCatalog {
        private static final List<String> WOODS = List.of(
                "oak", "spruce", "birch", "jungle", "acacia", "dark_oak",
                "mangrove", "cherry", "bamboo", "crimson", "warped");
        private static final List<String> LAMPS = List.of(
                "another_furniture:white_lamp", "another_furniture:orange_lamp",
                "another_furniture:yellow_lamp");

        @Override
        public boolean available(String blockId) {
            return blockId.startsWith("another_furniture:")
                    || blockId.startsWith("farmersdelight:")
                    || VanillaMaterialTags.DEFAULT.available(blockId);
        }

        @Override
        public List<String> tagIds(String tag) {
            return switch (tag) {
                case "another_furniture:lamps" -> LAMPS;
                case "another_furniture:tables" -> wood("table");
                case "another_furniture:drawers" -> wood("drawer");
                case "another_furniture:chairs" -> wood("chair");
                case "another_furniture:shelves" -> wood("shelf");
                case "farmersdelight:cabinets/wooden" -> WOODS.stream()
                        .map(wood -> "farmersdelight:" + wood + "_cabinet").toList();
                default -> VanillaMaterialTags.DEFAULT.tagIds(tag);
            };
        }

        private static List<String> wood(String piece) {
            return WOODS.stream()
                    .map(wood -> "another_furniture:" + wood + "_" + piece).toList();
        }
    }

    @Test
    void furnitureAndNonKitchenCabinetsCarryProbabilisticModLampsInTheirOwnTemplates() {
        GenerationRuntime runtime = new GenerationRuntime(
                new AfLampsCatalog(), ConfigLoader.loadBundledStateMappings(),
                ColorTable.builtin());
        int lamps = 0;
        Set<String> ids = new HashSet<>();
        Set<String> owners = new HashSet<>();
        Set<String> supports = new HashSet<>();
        for (long seed = 0; seed < 20; seed++) {
            HouseGenerator.HouseAssembly assembly = house(seed, runtime, LightEmissionResolver.NONE);
            Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                byPosition.put(intent.pos(), intent);
            }
            for (BlockIntent intent : byPosition.values()) {
                if (!intent.state().id().endsWith("_lamp")) {
                    assertFalse(intent.owner().equals("component.table_light"),
                            "standalone table_light pass must not exist");
                    continue;
                }
                lamps++;
                ids.add(intent.state().id());
                owners.add(intent.owner());
                assertEquals("true", intent.state().property("lit").orElse(""),
                        "AF lamp must be authored lit");
                BlockIntent support = byPosition.get(new LocalPos(intent.pos().right(),
                        intent.pos().y() - 1, intent.pos().forward()));
                assertNotNull(support, "furniture lamp needs a real support below");
                assertTrue(support.owner().startsWith("component."));
                assertFalse(support.owner().contains("kitchen_cabinet"),
                        "kitchen cabinets are excluded from lamps");
                supports.add(support.state().id());
            }
        }
        assertTrue(lamps > 0, "optional lamp tokens must place in sampled houses");
        assertEquals(Set.of("another_furniture:white_lamp", "another_furniture:orange_lamp",
                "another_furniture:yellow_lamp"), ids, "only available AF lamp candidates render");
        assertTrue(owners.contains("component.bed_set"), "bedside nightstand lamp: " + owners);
        for (String cabinet : List.of("component.living_cabinet", "component.bookcase",
                "component.wardrobe")) {
            assertTrue(owners.contains(cabinet), "cabinet-embedded lamps: " + cabinet);
        }
        assertFalse(owners.contains("component.kitchen_cabinet"));
        assertFalse(owners.contains("component.dining_table_set"),
                "dining tables are intentionally left without lamps");
        assertTrue(supports.stream().anyMatch(id -> id.startsWith("another_furniture:")
                && id.endsWith("_table")), "table lamps: " + supports);
        assertTrue(supports.stream().anyMatch(id -> id.startsWith("another_furniture:")
                && id.endsWith("_drawer")), "drawer lamps: " + supports);
    }

    @Test
    void withoutModLampsTheSameTemplateTokenFallsBackToStandingLantern() {
        Set<String> owners = new HashSet<>();
        int lanterns = 0;
        for (long seed = 0; seed < 20; seed++) {
            HouseGenerator.HouseAssembly assembly = house(seed);
            for (BlockIntent intent : assembly.plan().localIntents()) {
                if (!intent.state().id().equals("minecraft:lantern")
                        || "true".equals(intent.state().property("hanging").orElse(""))) {
                    continue;
                }
                if (!intent.owner().contains("bed_set")
                        && !intent.owner().contains("cabinet")
                        && !intent.owner().contains("wardrobe")
                        && !intent.owner().contains("bookcase")) {
                    continue;
                }
                lanterns++;
                owners.add(intent.owner());
                assertEquals("false", intent.state().property("hanging").orElse(""));
            }
        }
        assertTrue(lanterns > 0, "fallback lanterns must be written by furniture/cabinet tokens");
        assertTrue(owners.contains("component.bed_set"), owners.toString());
        assertFalse(owners.stream().anyMatch(owner -> owner.contains("dining_table_set")));
    }

    @Test
    void bundledLightingIsSurfaceConfiguredInTheStyleAndOnlyLivingAndBedroomsEnablePendants() {
        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        assertTrue(style.material().slots().containsKey(MaterialSlot.of("TABLE_LAMP")));
        assertTrue(style.material().slots().containsKey(MaterialSlot.of("CEILING_LIGHT_PLANKS")),
                "the pendant plate uses a dedicated style material slot");

        for (String id : List.of("bed_set", "desk_set")) {
            ComponentProfile furniture = style.furnitureTemplates().get(id);
            ComponentProfile.TokenAction lamp = furniture.actionAt('L');
            assertEquals(ComponentProfile.TokenKind.MATERIAL, lamp.kind());
            assertEquals(MaterialSlot.of("TABLE_LAMP"), lamp.slot());
            assertFalse(lamp.required(), "lamp is optional and rolled per cell");
            assertTrue(lamp.chance() > 0 && lamp.chance() < 100);
            assertEquals("false", lamp.properties().get("hanging"));
        }
        ComponentProfile dining = style.furnitureTemplates().get("dining_table_set");
        assertTrue(dining.tokens().values().stream()
                .noneMatch(action -> action.slot() == MaterialSlot.of("TABLE_LAMP")),
                "dining table lamps were explicitly cancelled");

        Map<String, Character> lampKeys = Map.of(
                "living_cabinet", 'P', "bookcase", 'L', "wardrobe", 'P');
        for (Map.Entry<String, Character> entry : lampKeys.entrySet()) {
            String id = entry.getKey();
            ComponentProfile cabinet = style.cabinetTemplates().get(id);
            assertTrue(cabinet.tokens().containsKey(entry.getValue()),
                    id + " needs its top-surface lamp token " + entry.getValue());
            assertTrue(cabinet.tokens().values().stream().anyMatch(action ->
                            action.slot() == MaterialSlot.of("TABLE_LAMP")
                                    && action.chance() > 0 && action.chance() < 100
                                    && !action.required()),
                    id + " lamps are probabilistic optional MATERIAL tokens");
        }
        ComponentProfile kitchen = style.cabinetTemplates().get("kitchen_cabinet");
        assertTrue(kitchen.tokens().values().stream()
                .noneMatch(action -> action.slot() == MaterialSlot.of("TABLE_LAMP")));

        ComponentProfile ceiling = ConfigLoader.loadBundledComponentProfile("ceiling_light");
        assertEquals(List.of(3), ceiling.widths().stream()
                .map(ComponentProfile.WidthProfile::width).toList());
        assertNotNull(ceiling.lighting(), "pendant policy is declared in ceiling_light.json");
        assertEquals(ComponentProfile.LightingMode.PENDANT, ceiling.lighting().mode());
        assertEquals('L', ceiling.lighting().lightToken());
        assertEquals(MaterialSlot.of("CEILING_LIGHT_PLANKS"), ceiling.actionAt('F').slot(),
                "F is the full-block birch canopy material, not a top slab");
        assertEquals("minecraft:birch_planks",
                style.material().slots().get(MaterialSlot.of("CEILING_LIGHT_PLANKS")).pinned().id());
        assertNull(ceiling.tokens().get('B'), "the old birch plank plate token is gone");
        assertEquals(MaterialSlot.of("LANTERN"), ceiling.actionAt('L').slot());
        assertEquals("true", ceiling.actionAt('L').properties().get("hanging"));
        assertEquals(MaterialSlot.STAIRS,
                ceiling.glyphSlots().get(ComponentProfile.GlyphFamily.STAIR),
                "the stair rosette is configured through glyphSlots");
        List<ComponentProfile.SectionSpec> ceilingSections =
                ceiling.widths().get(0).sections();
        assertEquals(2, ceilingSections.size());
        ComponentProfile.SectionSpec canopy = ceilingSections.get(0);
        assertEquals(-1, canopy.offset());
        assertEquals(ComponentProfile.OffsetFrom.TOP, canopy.from());
        assertEquals(List.of(".⇑.", "⇐F⇒", ".⇓."), canopy.grid());
        ComponentProfile.SectionSpec hanging = ceilingSections.get(1);
        assertEquals(0, hanging.offset());
        assertEquals(ComponentProfile.OffsetFrom.TOP, hanging.from());
        assertEquals(List.of("...", ".L.", "..."), hanging.grid());
        for (ComponentProfile.SectionSpec section : ceilingSections) {
            assertFalse(section.anchors().contains(ComponentProfile.Anchor.ROOF)
                            || section.anchors().contains(ComponentProfile.Anchor.ROOF_PLUS),
                    "pendants never use the ROOF renderer; TOP -1 writes the real ceiling row");
        }
        ComponentProfile wall = ConfigLoader.loadBundledComponentProfile("wall_light");
        assertNotNull(wall.lighting(), "supplement policy is declared in wall_light.json");
        assertEquals(ComponentProfile.LightingMode.SUPPLEMENT, wall.lighting().mode());
        assertEquals('L', wall.lighting().lightToken());
        assertEquals('F', wall.lighting().mountToken());
        assertEquals(6, wall.lighting().minExistingBrightness());
        assertEquals(3, wall.lighting().minSpacing());
        assertEquals(10_000_000, wall.lighting().brightnessWeight());
        assertEquals(1, wall.lighting().distanceWeight());
        assertEquals(MaterialSlot.FENCE, wall.actionAt('F').slot());
        assertEquals(MaterialSlot.of("LANTERN"), wall.actionAt('L').slot());
        assertEquals(1, wall.cabinetClearance(),
                "the style keeps at least one empty block between a sconce and a cabinet");
    }

    @Test
    void cabinetClearanceIsAnOptionalNonNegativeTemplateField() {
        ComponentProfile omitted = ConfigLoader.parseComponentProfile("""
                {"id":"clearance_default","tokens":{"F":"FENCE",".":"NONE"},
                 "widths":[{"width":3,"sections":[
                   {"anchors":["STOREY_1"],"offset":0,"grid":[".F."]}]}]}
                """);
        assertEquals(0, omitted.cabinetClearance());
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile("""
                {"id":"clearance_negative","cabinetClearance":-1,
                 "tokens":{"F":"FENCE",".":"NONE"},"widths":[{"width":3,"sections":[
                   {"anchors":["STOREY_1"],"offset":0,"grid":[".F."]}]}]}
                """));
    }

    @Test
    void lightingStrategiesComeFromComponentJsonAndInvalidPoliciesAreRejected() {
        ComponentProfile pendant = ConfigLoader.parseComponentProfile("""
                {"id":"custom_pendant","lighting":{"mode":"pendant","lightToken":"G"},
                 "tokens":{"G":{"slot":"LANTERN","properties":{"hanging":"true"}},".":"NONE"},
                 "widths":[{"width":3,"sections":[
                   {"anchors":["STOREY_1"],"offset":0,"from":"TOP","grid":["...",".G.","..."]}]}]}
                """);
        assertEquals(ComponentProfile.LightingMode.PENDANT, pendant.lighting().mode());
        assertEquals('G', pendant.lighting().lightToken());

        ComponentProfile wall = ConfigLoader.parseComponentProfile("""
                {"id":"custom_sconce","lighting":{"mode":"supplement","lightToken":"G",
                   "mountToken":"M","minExistingBrightness":4,"minSpacing":2,
                   "brightnessWeight":500,"distanceWeight":7},
                 "tokens":{"G":{"slot":"LANTERN","properties":{"hanging":"true"}},"M":"FENCE"},
                 "widths":[{"width":3,"sections":[
                   {"offset":2,"grid":[".G."]},{"offset":3,"grid":[".M."]}]}]}
                """);
        assertEquals(ComponentProfile.LightingMode.SUPPLEMENT, wall.lighting().mode());
        assertEquals('G', wall.lighting().lightToken());
        assertEquals('M', wall.lighting().mountToken());
        assertEquals(4, wall.lighting().minExistingBrightness());
        assertEquals(2, wall.lighting().minSpacing());
        assertEquals(500, wall.lighting().brightnessWeight());
        assertEquals(7, wall.lighting().distanceWeight());

        for (String bad : List.of(
                "\"lighting\":{\"mode\":\"pendant\",\"lightToken\":\"Z\"}",
                "\"lighting\":{\"mode\":\"pendant\",\"lightToken\":\"L\",\"minSpacing\":3}",
                "\"lighting\":{\"mode\":\"pendant\",\"lightToken\":\"L\",\"brightnessWeight\":1}",
                "\"lighting\":{\"mode\":\"supplement\",\"lightToken\":\"L\",\"mountToken\":\"F\"}",
                "\"lighting\":{\"mode\":\"supplement\",\"lightToken\":\"L\",\"mountToken\":\"L\","
                        + "\"minExistingBrightness\":6,\"minSpacing\":3,"
                        + "\"brightnessWeight\":10000000,\"distanceWeight\":1}",
                "\"lighting\":{\"mode\":\"supplement\",\"lightToken\":\"L\",\"mountToken\":\"F\","
                        + "\"minExistingBrightness\":16,\"minSpacing\":3,"
                        + "\"brightnessWeight\":10000000,\"distanceWeight\":1}",
                "\"lighting\":{\"mode\":\"supplement\",\"lightToken\":\"L\",\"mountToken\":\"F\","
                        + "\"minExistingBrightness\":6,\"minSpacing\":0,"
                        + "\"brightnessWeight\":10000000,\"distanceWeight\":1}")) {
            assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile("""
                    {"id":"bad_light","tokens":{"L":{"slot":"LANTERN","properties":{"hanging":"true"}},
                    "F":"FENCE",".":"NONE"},"widths":[{"width":3,"sections":[
                      {"anchors":["STOREY_1"],"offset":3,"grid":[".L.","...","..."]},
                      {"anchors":["STOREY_1"],"offset":4,"grid":[".F.","...","..."]}]}],
                    %s}
                    """.formatted(bad)), bad);
        }
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile("""
                {"id":"roof_pendant","lighting":{"mode":"pendant","lightToken":"G"},
                 "tokens":{"G":{"slot":"LANTERN","properties":{"hanging":"true"}}},
                 "widths":[{"width":1,"sections":[
                   {"anchors":["ROOF"],"offset":0,"grid":["G"]}]}]}
                """), "a pendant attaches to the existing ceiling and cannot own ROOF blocks");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseFurnitureTemplate("""
                {"id":"furniture_light","kind":"furniture","placement":{"type":"room"},
                 "lighting":{"mode":"pendant","lightToken":"G"},
                 "tokens":{"G":{"slot":"LANTERN","properties":{"hanging":"true"}},".":"NONE"},
                 "widths":[{"width":1,"sections":[{"offset":0,"from":"TOP","grid":["G"]}]}]}
                """), "lighting policies are component-only");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile("""
                {"id":"ordinary_overhead","tokens":{"F":"FLOOR",".":"NONE"},
                 "widths":[{"width":3,"sections":[
                   {"offset":-1,"from":"TOP","grid":[".F.","FFF",".F."]}]}]}
                """), "negative TOP offset -1 is reserved for pendant ceiling canopies");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile("""
                {"id":"too_high_pendant","lighting":{"mode":"pendant","lightToken":"G"},
                 "tokens":{"G":{"slot":"LANTERN","properties":{"hanging":"true"}},"F":"FLOOR"},
                 "widths":[{"width":3,"sections":[
                   {"offset":-2,"from":"TOP","grid":[".G.","GFG",".G."]},
                   {"offset":0,"from":"TOP","grid":["...",".G.","..."]}]}]}
                """), "a pendant may write only the real ceiling row above its interior fixture");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseComponentProfile("""
                {"id":"floor_negative","lighting":{"mode":"pendant","lightToken":"G"},
                 "tokens":{"G":{"slot":"LANTERN","properties":{"hanging":"true"}},"F":"FLOOR"},
                 "widths":[{"width":3,"sections":[{"offset":-1,"grid":[".G.","GFG",".G."]}]}]}
                """), "negative offsets are TOP-relative only");
    }

    @Test
    void customConfiguredLightGlyphsDriveActualHousePlacement() {
        StylePack base = ConfigLoader.loadBundledStylePack("plains");
        ComponentProfile ceiling = ConfigLoader.parseComponentProfile("""
                {"id":"ceiling_light","lighting":{"mode":"pendant","lightToken":"G"},
                 "tokens":{"G":{"slot":"LANTERN","properties":{"hanging":"true"}},".":"NONE"},
                 "widths":[
                   {"width":5,"sections":[{"offset":0,"from":"TOP","grid":[
                     ".....",".....","..G..",".....","....."]}]},
                   {"width":3,"sections":[{"offset":0,"from":"TOP","grid":[
                     "...",".G.","..."]}]}]}
                """);
        ComponentProfile wall = ConfigLoader.parseComponentProfile("""
                {"id":"wall_light","cabinetClearance":1,
                 "lighting":{"mode":"supplement","lightToken":"G","mountToken":"M",
                   "minExistingBrightness":6,"minSpacing":3,
                   "brightnessWeight":10000000,"distanceWeight":1},
                 "wall":{"line":0},
                 "tokens":{"M":"FENCE","G":{"slot":"LANTERN","properties":{"hanging":"true"}},".":"NONE"},
                 "widths":[{"width":3,"sections":[
                   {"offset":3,"grid":[".G.","...","..."]},
                   {"offset":4,"grid":[".M.","...","..."]}]}]}
                """);
        Map<String, ComponentProfile> components = new LinkedHashMap<>(base.components());
        components.put("ceiling_light", ceiling);
        components.put("wall_light", wall);
        StylePack style = new LoadedStylePack(base.id(), base.prototype(), Set.of(),
                base.material(), components, base.roomStructures(), base.specialRooms(),
                base.furnitureTemplates(), base.cabinetTemplates(),
                base.shackFurnitureTemplates(), base.colors(), base.maxColors(), base.woods());
        int lanterns = 0;
        int sconces = 0;
        for (long seed = 0; seed < 4; seed++) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, 64, 0), Direction.NORTH, style),
                    PLANNED_LIGHT, GenerationRuntime.defaults());
            for (BlockIntent intent : assembly.plan().localIntents()) {
                if (intent.owner().equals("component.ceiling_light")) {
                    assertEquals("minecraft:lantern", intent.state().id());
                    assertEquals("true", intent.state().property("hanging").orElse(""));
                    lanterns++;
                } else if (intent.owner().equals("component.wall_light")) {
                    if (intent.state().id().equals("minecraft:lantern")) {
                        assertEquals("true", intent.state().property("hanging").orElse(""));
                        sconces++;
                    } else {
                        assertTrue(intent.state().id().endsWith("_fence"),
                                "custom M mountToken renders the configured bracket: "
                                        + intent.state().id());
                    }
                }
            }
        }
        assertTrue(lanterns > 0, "custom G pendant token must render from ceiling_light.json");
        assertTrue(sconces > 0, "custom G/M sconce tokens must render from wall_light.json");
    }

    @Test
    void supplementaryWallLightsKeepOneCellClearOfEveryCabinetKind() {
        Set<String> cabinetOwners = Set.of("component.kitchen_cabinet",
                "component.living_cabinet", "component.bookcase", "component.wardrobe");
        int wallFixtures = 0;
        int cabinetBlocks = 0;
        for (long seed = 0; seed < 12; seed++) {
            List<BlockIntent> cabinets = new java.util.ArrayList<>();
            List<BlockIntent> walls = new java.util.ArrayList<>();
            HouseGenerator.HouseAssembly assembly = house(seed,
                    GenerationRuntime.defaults(), PLANNED_LIGHT);
            for (BlockIntent intent : assembly.plan().localIntents()) {
                if (cabinetOwners.contains(intent.owner())
                        && !intent.state().id().equals("minecraft:air")
                        && !intent.state().id().endsWith("_chair")) {
                    cabinets.add(intent);
                }
                if (intent.owner().equals("component.wall_light")) {
                    walls.add(intent);
                }
            }
            cabinetBlocks += cabinets.size();
            for (BlockIntent light : walls) {
                if (light.state().id().equals("minecraft:lantern")) {
                    wallFixtures++;
                }
                for (BlockIntent cabinet : cabinets) {
                    int dx = Math.abs(light.pos().right() - cabinet.pos().right());
                    int dy = Math.abs(light.pos().y() - cabinet.pos().y());
                    int dz = Math.abs(light.pos().forward() - cabinet.pos().forward());
                    int distance = Math.max(dx, Math.max(dy, dz));
                    assertTrue(distance > 1,
                            "seed " + seed + ": wall light " + light.pos() + " ("
                                    + light.state().id() + ") needs an empty cell between it and "
                                    + cabinet.owner() + " " + cabinet.state().id() + " at "
                                    + cabinet.pos() + ", distance=" + distance);
                }
            }
        }
        assertTrue(cabinetBlocks > 0, "sample houses must contain placed cabinets");
        assertTrue(wallFixtures > 0, "remaining low-light rooms still receive supplementary sconces");
    }

    @Test
    void actualPlannedEmittersReduceSupplementaryWallLights() {
        int withoutEmission = 0;
        int withEmission = 0;
        for (long seed = 0; seed < 12; seed++) {
            withoutEmission += wallLanterns(house(seed, GenerationRuntime.defaults(),
                    LightEmissionResolver.NONE));
            withEmission += wallLanterns(house(seed, GenerationRuntime.defaults(),
                    PLANNED_LIGHT));
        }
        assertTrue(withoutEmission > 0, "unlit plans need some supplementary wall lights");
        assertTrue(withEmission < withoutEmission,
                "lanterns counted as real emitters must suppress redundant sconces: "
                        + withEmission + " vs " + withoutEmission);
        assertTrue(withEmission * 4 <= withoutEmission * 3,
                "pendant-lit rooms must remove at least a quarter of all sconces: "
                        + withEmission + " vs " + withoutEmission);
    }

    private static int wallLanterns(HouseGenerator.HouseAssembly assembly) {
        int count = 0;
        for (BlockIntent intent : assembly.plan().localIntents()) {
            if (intent.owner().equals("component.wall_light")
                    && intent.state().id().equals("minecraft:lantern")) {
                count++;
            }
        }
        return count;
    }
}
