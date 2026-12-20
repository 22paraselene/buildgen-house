package com.buildgen.style;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigLoader;
import com.buildgen.plan.BlockSpec;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Tiered material selection: exclusive priority, shared id/tag/template pools, strict absence. */
class MaterialListResolverTest {

    private static final BlockSpec FALLBACK = BlockSpec.of("minecraft:cobblestone");
    private static final MaterialSlot SEAT = MaterialSlot.of("TIER_SEAT");
    private static final MaterialSlot CURTAIN = MaterialSlot.of("CURTAIN");

    private static Map<MaterialSlot, SlotRule> pinnedDefaults() {
        Map<MaterialSlot, SlotRule> rules = new LinkedHashMap<>();
        for (MaterialSlot slot : MaterialSlot.values()) {
            rules.put(slot, SlotRule.pinned(BlockSpec.of("minecraft:stone")));
        }
        return rules;
    }

    private static MaterialRules rulesWith(MaterialSlot slot, SlotRule rule) {
        Map<MaterialSlot, SlotRule> rules = pinnedDefaults();
        rules.put(slot, rule);
        return MaterialRules.of(rules);
    }

    private static final class SetCatalog implements BlockCatalog {
        private final Set<String> available;
        private final Map<String, List<String>> tags;

        SetCatalog(Set<String> available, Map<String, List<String>> tags) {
            this.available = Set.copyOf(available);
            this.tags = tags;
        }

        @Override
        public boolean available(String blockId) {
            return available.contains(blockId);
        }

        @Override
        public List<String> tagIds(String tag) {
            return tags.getOrDefault(tag, List.of());
        }
    }

    private static final BlockCatalog CATALOG = new SetCatalog(
            Set.of("minecraft:oak_stairs", "minecraft:birch_stairs", "minecraft:spruce_planks",
                    "minecraft:oak_table", "minecraft:spruce_table", "minecraft:cobblestone",
                    "mod:red_sofa", "mod:blue_sofa", "mod:oak_chair", "mod:spruce_chair",
                    "mod:oak_table", "mod:spruce_table", "mod:white_curtain"),
            Map.of(
                    "mod:sofas", List.of("mod:red_sofa", "mod:blue_sofa"),
                    "mod:chairs", List.of("mod:oak_chair", "mod:spruce_chair"),
                    "mod:tables", List.of("mod:oak_table", "mod:spruce_table"),
                    "mod:curtains", List.of("mod:white_curtain")));

    private static SlotRule.ListRuleTier tier(List<String> ids, List<String> tags, String... patterns) {
        return new SlotRule.ListRuleTier(ids, tags,
                java.util.Arrays.stream(patterns).map(MaterialTemplate::of).toList());
    }

    @Test
    void firstNonEmptyTierIsExclusiveAndCombinesIdsTagsAndTemplates() {
        MaterialRules rules = rulesWith(SEAT, SlotRule.tiers(List.of(
                tier(List.of("minecraft:oak_stairs", "mod:missing"),
                        List.of("mod:sofas", "mod:chairs", "mod:missing_tag"),
                        "minecraft:{wood}_stairs"),
                tier(List.of(), List.of("mod:tables")))));
        Set<String> expected = Set.of("minecraft:oak_stairs", "mod:red_sofa", "mod:blue_sofa",
                "mod:oak_chair");
        Set<String> seen = new LinkedHashSet<>();
        for (long seed = 0; seed < 100; seed++) {
            MaterialPalette once = MaterialResolver.resolve(rules, CATALOG, seed);
            MaterialPalette twice = MaterialResolver.resolve(rules, CATALOG, seed);
            assertEquals(once.require(SEAT), twice.require(SEAT));
            assertTrue(expected.contains(once.require(SEAT).id()), "seed " + seed);
            seen.add(once.require(SEAT).id());
            assertEquals(expected, once.candidates(SEAT).stream().map(BlockSpec::id)
                    .collect(java.util.stream.Collectors.toSet()));
            assertEquals("list", once.source(SEAT));
        }
        assertEquals(expected, seen);
    }

    @Test
    void lowerTiersActAsSuccessiveReplacementsOnlyWhenEarlierOnesAreEmpty() {
        MaterialRules rules = rulesWith(SEAT, SlotRule.tiers(List.of(
                tier(List.of("mod:missing"), List.of("mod:missing_tag"), "minecraft:{wood}_absent_shape"),
                tier(List.of("mod:missing"), List.of("mod:tables")),
                tier(List.of("minecraft:cobblestone"), List.of()))));
        MaterialPalette tables = MaterialResolver.resolve(rules, CATALOG, 3L);
        assertEquals("mod:oak_table", tables.require(SEAT).id(),
                "template absent, first tag tier wins and the default oak filters spruce");
        assertEquals("list", tables.source(SEAT));
        assertEquals(2, tables.tiers(SEAT).size(), "the winning tier is followed by its replacement");

        BlockCatalog onlyTables = new SetCatalog(Set.of("mod:oak_table"), Map.of("mod:tables", List.of("mod:oak_table")));
        assertEquals("mod:oak_table", MaterialResolver.resolve(rules, onlyTables, 3L).require(SEAT).id());
        BlockCatalog empty = new SetCatalog(Set.of("minecraft:cobblestone"), Map.of("mod:tables", List.of("mod:oak_table")));
        MaterialPalette fallback = MaterialResolver.resolve(rules, empty, 3L);
        assertEquals(FALLBACK, fallback.require(SEAT));
        assertEquals("list", fallback.source(SEAT), "a vanilla literal is an ordinary closing tier");
    }

    @Test
    void emptyTiersLeaveCustomSlotsAbsentAndStandardSlotsUnresolvable() {
        MaterialRules emptySeat = rulesWith(CURTAIN, SlotRule.tiers(List.of(
                tier(List.of("mod:missing_curtain"), List.of("mod:missing_tag")))));
        MaterialPalette absent = MaterialResolver.resolve(emptySeat, CATALOG, 4L);
        assertFalse(absent.has(CURTAIN));
        assertNull(absent.find(CURTAIN));
        assertThrows(IllegalArgumentException.class, () -> absent.require(CURTAIN));
        assertTrue(absent.has(MaterialSlot.WALL));
        MaterialRules presentSeat = rulesWith(CURTAIN, SlotRule.tiers(List.of(
                tier(List.of(), List.of("mod:curtains")))));
        MaterialPalette present = MaterialResolver.resolve(presentSeat, CATALOG, 4L);
        assertEquals("mod:white_curtain", present.require(CURTAIN).id());

        Map<MaterialSlot, SlotRule> rules = pinnedDefaults();
        rules.put(MaterialSlot.DOOR, SlotRule.tiers(List.of(tier(List.of("mod:missing_door"), List.of()))));
        assertThrows(IllegalArgumentException.class,
                () -> MaterialResolver.resolve(MaterialRules.of(rules), CATALOG, 0L));
        rules.put(MaterialSlot.DOOR, SlotRule.tiers(List.of(
                tier(List.of("mod:missing_door"), List.of()),
                tier(List.of("minecraft:oak_stairs"), List.of()))));
        assertEquals("minecraft:oak_stairs", MaterialResolver.resolve(MaterialRules.of(rules), CATALOG, 0L).door().id());
    }

    @Test
    void scopeIsCarriedByThePaletteAndPinnedSlotsStayHouseScoped() {
        SlotRule cell = SlotRule.tiers(List.of(tier(List.of("minecraft:oak_stairs"), List.of())), MaterialScope.BLOCK);
        MaterialPalette palette = MaterialResolver.resolve(rulesWith(SEAT, cell), CATALOG, 1L);
        assertEquals(MaterialScope.BLOCK, palette.scope(SEAT));
        assertEquals(MaterialScope.HOUSE, palette.scope(MaterialSlot.WALL));
        assertThrows(IllegalArgumentException.class,
                () -> new SlotRule(BlockSpec.of("minecraft:stone"), List.of(), MaterialScope.COMPONENT));
    }

    @Test
    void idsUseCatalogAvailabilityAndRulesValidateTierShape() {
        BlockCatalog oneBlock = new SetCatalog(Set.of("minecraft:stone"), Map.of());
        assertEquals(List.of(BlockSpec.of("minecraft:stone")), oneBlock.blockCandidates("minecraft:stone"));
        assertEquals(List.of(), oneBlock.blockCandidates("mod:anything"));
        assertThrows(IllegalArgumentException.class, () -> SlotRule.tiers(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new SlotRule(BlockSpec.of("a:b"), List.of(tier(List.of("c:d"), List.of())), MaterialScope.HOUSE));
    }

    // -------------------------------------------------------- bundled slots

    private static final class FurnitureCatalog implements BlockCatalog {
        @Override
        public boolean available(String blockId) {
            return blockId.startsWith("minecraft:") || blockId.startsWith("another_furniture:")
                    || blockId.startsWith("farmersdelight:") || blockId.startsWith("mcwfurnitures:");
        }

        @Override
        public List<String> tagIds(String tag) {
            if (tag.startsWith("minecraft:")) {
                return VanillaMaterialTags.DEFAULT.tagIds(tag);
            }
            return switch (tag) {
                case "another_furniture:sofas" -> List.of("another_furniture:white_sofa", "another_furniture:red_sofa");
                case "another_furniture:chairs" -> List.of("another_furniture:oak_chair");
                case "another_furniture:tables" -> List.of("another_furniture:oak_table", "another_furniture:spruce_table");
                case "another_furniture:drawers" ->
                        woodNames(com.buildgen.config.WoodTypes.VANILLA_WOODS, "another_furniture:", "_drawer");
                case "farmersdelight:cabinets/wooden" ->
                        woodNames(com.buildgen.config.WoodTypes.VANILLA_WOODS, "farmersdelight:", "_cabinet");
                case "another_furniture:lamps" -> List.of("another_furniture:oak_lamp");
                default -> tag.startsWith("mcwfurnitures:")
                        ? woodNames(com.buildgen.config.WoodTypes.VANILLA_WOODS, "mcwfurnitures:",
                                tag.contains("drawer") ? "_drawer" : "_cabinet")
                        : List.of();
            };
        }

        private static List<String> woodNames(List<String> woods, String prefix, String suffix) {
            return woods.stream().map(wood -> prefix + wood + suffix).toList();
        }
    }

    @Test
    void bundledTiersUsePriorityNotFallbackAndKeepIgnoringWoodForStructuralSlots() {
        StylePack pack = ConfigLoader.loadBundledStylePack("plains");
        for (long seed = 0; seed < 24; seed++) {
            String wood = "oak";
            MaterialPalette vanilla = MaterialResolver.resolve(pack, VanillaMaterialTags.DEFAULT, seed);
            assertEquals("minecraft:" + wood + "_stairs", vanilla.require(MaterialSlot.of("SOFA")).id());
            assertEquals("minecraft:barrel", vanilla.require(MaterialSlot.of("COUNTER")).id());
            assertEquals(List.of(BlockSpec.of("minecraft:barrel")), vanilla.candidates(MaterialSlot.of("COUNTER")));
            assertEquals("list", vanilla.source(MaterialSlot.of("COUNTER")));
            assertEquals("minecraft:" + wood + "_trapdoor",
                    vanilla.require(MaterialSlot.of("WARDROBE_PANEL")).id());
            assertEquals("list", vanilla.source(MaterialSlot.of("WARDROBE_PANEL")));
            assertEquals("minecraft:" + wood + "_slab",
                    vanilla.require(MaterialSlot.of("TEA_TABLE")).id());
            assertEquals("list", vanilla.source(MaterialSlot.of("TEA_TABLE")));
            assertFalse(vanilla.has(MaterialSlot.of("LARGE_SHELVES")),
                    "the current LARGE_SHELVES tag has no vanilla candidates");
            assertFalse(vanilla.has(MaterialSlot.of("CURTAIN")));

            MaterialPalette mixed = MaterialResolver.resolve(pack, new FurnitureCatalog(), seed);
            Set<String> counters = Set.of("mcwfurnitures:" + wood + "_cabinet",
                    "mcwfurnitures:" + wood + "_drawer");
            assertEquals(counters, mixed.candidates(MaterialSlot.of("COUNTER")).stream()
                            .map(BlockSpec::id).collect(java.util.stream.Collectors.toSet()),
                    "MCW counter tags share tier 0 and win before FD or barrel");
            assertTrue(counters.contains(mixed.require(MaterialSlot.of("COUNTER")).id()));
            assertEquals("mcwfurnitures:" + wood + "_cabinet",
                    mixed.require(MaterialSlot.of("WARDROBE")).id(),
                    "wardrobes lead with MCW in the current common.json");
            assertEquals("mcwfurnitures:" + wood + "_drawer",
                    mixed.require(MaterialSlot.of("DRAWER")).id());
            assertEquals(Set.of("farmersdelight:" + wood + "_cabinet",
                            "mcwfurnitures:" + wood + "_cabinet",
                            "minecraft:barrel"),
                    mixed.candidates(MaterialSlot.of("WALL_CUPBOARD")).stream().map(BlockSpec::id)
                            .collect(java.util.stream.Collectors.toSet()),
                    "the single WALL_CUPBOARD tier combines mod tags and the barrel id");
            String lamp = mixed.require(MaterialSlot.of("TABLE_LAMP")).id();
            assertEquals("another_furniture:oak_lamp", lamp,
                    "the default oak role keeps the oak lamp candidate");
        }
    }
}
