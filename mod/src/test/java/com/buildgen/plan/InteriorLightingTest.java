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
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StylePack;
import com.buildgen.style.VanillaMaterialTags;
import java.util.HashMap;
import java.util.HashSet;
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
    void pendantsAreOnePlankPlateAndOneTopAnchoredLanternOnlyInLivingAndBedrooms() {
        int total = 0;
        for (long seed = 0; seed < 12; seed++) {
            HouseGenerator.HouseAssembly assembly = house(seed);
            Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                byPosition.put(intent.pos(), intent);
            }
            int plates = 0;
            int lanterns = 0;
            for (BlockIntent intent : byPosition.values()) {
                if (!intent.owner().equals("component.ceiling_light")) {
                    continue;
                }
                String id = intent.state().id();
                if (id.equals("minecraft:birch_planks")) {
                    plates++;
                    BlockIntent below = byPosition.get(new LocalPos(
                            intent.pos().right(), intent.pos().y() - 1,
                            intent.pos().forward()));
                    assertNotNull(below, "ROOF plate must have a lantern directly below");
                    assertEquals("component.ceiling_light", below.owner());
                    assertEquals("minecraft:lantern", below.state().id());
                    assertEquals("true", below.state().property("hanging").orElse(""));
                } else if (id.equals("minecraft:lantern")) {
                    lanterns++;
                    assertEquals("true", intent.state().property("hanging").orElse(""));
                    BlockIntent above = byPosition.get(new LocalPos(
                            intent.pos().right(), intent.pos().y() + 1,
                            intent.pos().forward()));
                    assertNotNull(above, "lantern must hang below its ceiling plate");
                    assertEquals("component.ceiling_light", above.owner());
                    assertEquals("minecraft:birch_planks", above.state().id());
                } else {
                    throw new AssertionError("ceiling_light only writes plank plate and lantern: "
                            + id);
                }
            }
            assertEquals(plates, lanterns, "each ceiling plate carries exactly one lantern");
            assertEquals(eligiblePendantRooms(assembly), plates,
                    "seed " + seed + " places one pendant per living room/bedroom only");
            total += plates;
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
        assertTrue(supports.stream().anyMatch(id -> id.startsWith("farmersdelight:")
                && id.endsWith("_cabinet")), "closed cabinet tops: " + supports);
        assertTrue(supports.stream().anyMatch(id -> id.endsWith("shelf")),
                "shelf-top lamps: " + supports);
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
        assertTrue(style.material().slots().containsKey(MaterialSlot.of("CEILING_LIGHT_PLANKS")));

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

        for (String id : List.of("living_cabinet", "bookcase", "wardrobe")) {
            ComponentProfile cabinet = style.cabinetTemplates().get(id);
            assertTrue(cabinet.tokens().containsKey('L'), id + " needs top-surface lamp token");
            assertTrue(cabinet.tokens().containsKey('L') || cabinet.tokens().containsKey('B')
                    || cabinet.tokens().containsKey('P'), id);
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
        assertEquals(List.of(5, 3), ceiling.widths().stream()
                .map(ComponentProfile.WidthProfile::width).toList());
        assertEquals(MaterialSlot.of("CEILING_LIGHT_PLANKS"), ceiling.actionAt('B').slot());
        assertEquals(MaterialSlot.of("LANTERN"), ceiling.actionAt('L').slot());
        assertEquals("true", ceiling.actionAt('L').properties().get("hanging"));
        assertNull(ceiling.glyphSlots().get(ComponentProfile.GlyphFamily.STAIR),
                "the old stair medallion is gone");
        for (ComponentProfile.WidthProfile width : ceiling.widths()) {
            for (ComponentProfile.SectionSpec section : width.sections()) {
                if (section.anchors().contains(ComponentProfile.Anchor.ROOF)) {
                    assertEquals(0, section.offset());
                    for (String row : section.grid()) {
                        for (char token : row.toCharArray()) {
                            assertTrue(token == 'B' || token == '.',
                                    "ROOF plate is only the center plank");
                        }
                    }
                } else {
                    assertEquals(0, section.offset());
                    assertEquals(ComponentProfile.OffsetFrom.TOP, section.from());
                    for (String row : section.grid()) {
                        for (char token : row.toCharArray()) {
                            assertTrue(token == 'L' || token == '.',
                                    "storey from TOP writes only the center lantern");
                        }
                    }
                }
            }
        }
        ComponentProfile wall = ConfigLoader.loadBundledComponentProfile("wall_light");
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
