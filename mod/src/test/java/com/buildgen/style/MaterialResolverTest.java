package com.buildgen.style;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigException;
import com.buildgen.config.WoodTypes;
import com.buildgen.plan.BlockSpec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Resolves one deterministic whole-building material before any runtime sampler draws it. */
class MaterialResolverTest {

    private static final BlockSpec FALLBACK = BlockSpec.of("minecraft:cobblestone");
    private static final MaterialSlot SEAT = MaterialSlot.of("CHAIR");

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

    private static SlotRule.ListRuleTier tier(List<String> ids, List<String> tags, String... patterns) {
        return new SlotRule.ListRuleTier(ids, tags,
                java.util.Arrays.stream(patterns).map(MaterialTemplate::of).toList());
    }

    private static MaterialTags tags(Map<String, List<BlockSpec>> tags) {
        return new MaterialTags() {
            @Override
            public List<BlockSpec> candidates(String tag) {
                return tags.containsKey(tag) ? tags.get(tag) : VanillaMaterialTags.DEFAULT.candidates(tag);
            }

            @Override
            public List<BlockSpec> blockCandidates(String blockId) {
                if (tags.values().stream().flatMap(List::stream).anyMatch(spec -> spec.id().equals(blockId))) {
                    return List.of(BlockSpec.of(blockId));
                }
                return VanillaMaterialTags.DEFAULT.blockCandidates(blockId);
            }
        };
    }

    /** A catalog containing only the listed tag members and block ids. */
    private static MaterialTags closedTags(Map<String, List<BlockSpec>> tags) {
        return new MaterialTags() {
            @Override
            public List<BlockSpec> candidates(String tag) {
                return tags.getOrDefault(tag, List.of());
            }

            @Override
            public List<BlockSpec> blockCandidates(String blockId) {
                if (tags.values().stream().flatMap(List::stream).anyMatch(spec -> spec.id().equals(blockId))) {
                    return List.of(BlockSpec.of(blockId));
                }
                return List.of();
            }
        };
    }

    @Test
    void prototypeResolvesEveryPinnedSlotWithoutSeedInfluence() {
        MaterialPalette first = MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
        MaterialPalette second = MaterialResolver.resolve(new PlainsStyleProfile(), 987654321L);
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.optional()) {
                assertEquals("inherit:" + slot.inheritFrom().orElseThrow().name(), first.source(slot));
                assertEquals(first.require(slot.inheritFrom().orElseThrow()), first.require(slot));
            } else {
                assertEquals("pinned", first.source(slot), "slot " + slot);
            }
            assertEquals(first.require(slot), second.require(slot), "slot " + slot);
        }
        assertEquals("minecraft:stone", first.foundation().id());
        assertEquals("minecraft:snow_block", first.wall().id());
        assertEquals("minecraft:spruce_log", first.cornerPost().id());
        assertEquals("minecraft:oak_planks", first.floor().id());
        assertEquals("minecraft:dark_oak_planks", first.roof().id());
        assertEquals(first.roofStairs(), first.roofEaveStairs());
        assertEquals(first.roofStairs(), first.roofRidgeStairs());
        assertEquals(first.roofSlab(), first.roofRidgeSlab());
        assertEquals(first.roofSlab(), first.roofFlatSlab());
        assertEquals(first.roof(), first.roofSeamBlock());
    }

    @Test
    void bundledPlainsUsesSixtyFiveSlotsWithoutRenamingFurnitureAsFurnitureTypes() {
        StylePack plains = new PlainsStyleProfile();
        MaterialRules rules = plains.materials();
        assertEquals(65, rules.rules().size());
        for (String removed : List.of("WALLCABINET", "CUPBOARD", "CABINET_TABLE", "BOOKSHELF",
                "WARDROBE_FRAME", "FINE_CABINET", "FINE_DRAWER", "FINE_TABLE", "FINE_SHELF",
                "FINE_CHAIR")) {
            assertFalse(rules.rules().containsKey(MaterialSlot.of(removed)), removed);
        }
        for (String kept : List.of("CABINET", "DRAWER", "WARDROBE", "WARDROBE_DRAWER", "KITCHEN_BASE",
                "KITCHEN_WALL", "SHELVES", "SOFA", "CHAIR", "BENCH", "STOOL", "TALLSTOOL", "TABLE")) {
            assertTrue(rules.rules().containsKey(MaterialSlot.of(kept)), kept);
        }
        assertTrue(rules.rules().get(MaterialSlot.of("CABINET")).isTiered());
        MaterialPalette palette = MaterialResolver.resolve(plains, VanillaMaterialTags.DEFAULT, 0L);
        assertEquals("minecraft:barrel", palette.require(MaterialSlot.of("CABINET")).id());
        assertEquals("minecraft:barrel", palette.require(MaterialSlot.of("DRAWER")).id());
        assertEquals("minecraft:barrel", palette.require(MaterialSlot.of("WARDROBE")).id());
        assertFalse(palette.has(MaterialSlot.of("CURTAIN")));
    }

    @Test
    void templateIdsAreSharedWithLiteralIdsAndDoNotRenameLiterals() {
        MaterialRules rules = rulesWith(SEAT, SlotRule.tiers(List.of(
                tier(List.of(), List.of("mod:chairs"), "minecraft:{wood}_stairs"),
                tier(List.of("minecraft:cobblestone"), List.of()))));
        MaterialTags withOnlySpruce = tags(Map.of("mod:chairs", List.of(BlockSpec.of("mod:spruce_chair"))));
        MaterialRules spruce = rules.forWood("spruce", Map.of());
        MaterialPalette mixed = MaterialResolver.resolve(spruce, withOnlySpruce, 5L, List.of("spruce"));
        assertEquals(Set.of("minecraft:spruce_stairs", "mod:spruce_chair"),
                mixed.candidates(SEAT).stream().map(BlockSpec::id).collect(Collectors.toSet()),
                "an explicit template joins ids and tags in the same priority pool");
        assertTrue(Set.of("minecraft:spruce_stairs", "mod:spruce_chair").contains(mixed.require(SEAT).id()));
        assertEquals("list", mixed.source(SEAT));

        MaterialPalette fallback = MaterialResolver.resolve(spruce,
                closedTags(Map.of("minecraft:cobblestone", List.of(FALLBACK))), 5L, List.of("spruce"));
        assertEquals("minecraft:cobblestone", fallback.require(SEAT).id(),
                "a literal closing tier must not be renamed to spruce for a spruce building");

        assertEquals("minecraft:spruce_trapdoor", MaterialTemplate.of("minecraft:{wood}_trapdoor")
                .resolve("spruce", "red").id());
        assertEquals("minecraft:blue_bed", MaterialTemplate.of("minecraft:{color}_bed")
                .resolve("spruce", "blue").id());
        for (String bad : List.of("minecraft:stone", "minecraft:{variant}_stairs!",
                "minecraft:{wood}_{color}_door", "minecraft:{wood}_stairs!")) {
            assertThrows(IllegalArgumentException.class, () -> MaterialTemplate.of(bad), bad);
        }
    }

    @Test
    void woodFilterAppliesToTieredPoolsWhilePinnedStructureKeepsItsAccents() {
        MaterialTags both = tags(Map.of(
                "mod:chairs", List.of(BlockSpec.of("mod:oak_chair"), BlockSpec.of("mod:spruce_chair")),
                "minecraft:wooden_stairs", List.of(BlockSpec.of("minecraft:oak_stairs"),
                        BlockSpec.of("minecraft:spruce_stairs"))));
        MaterialRules furniture = rulesWith(SEAT, SlotRule.tiers(List.of(tier(List.of(), List.of("mod:chairs")))))
                .forWood("spruce", Map.of());
        MaterialPalette spruced = MaterialResolver.resolve(furniture, both, 3L, List.of("spruce"));
        assertEquals("mod:spruce_chair", spruced.require(SEAT).id());
        assertEquals(List.of(BlockSpec.of("mod:spruce_chair")), spruced.candidates(SEAT));
        MaterialPalette actual = MaterialResolver.resolveStyle(new PlainsStyleProfile(),
                VanillaMaterialTags.DEFAULT, 3L, Map.of("furniture", "spruce"));
        assertEquals("pinned", actual.source(MaterialSlot.ROOF_STAIRS));
        assertEquals("minecraft:dark_oak_stairs", actual.roofStairs().id());
    }

    @Test
    void selectedDyeFiltersColoredFurnitureAndBedTemplateFollowsIt() {
        Map<String, List<BlockSpec>> furniture = new LinkedHashMap<>();
        furniture.put("another_furniture:sofas", List.of(BlockSpec.of("mod:red_sofa"), BlockSpec.of("mod:blue_sofa"),
                BlockSpec.of("mod:white_sofa")));
        MaterialTags catalog = tags(furniture);
        MaterialRules base = new PlainsStyleProfile().materials();
        MaterialRules red = MaterialRules.merged(base.explicitSlots(), base.catalog(),
                Map.of("furniture", "oak"), base.allowedWoods(), "oak", List.of("red"));
        MaterialPalette palette = MaterialResolver.resolve(
                red.forWood("oak", Map.of()), catalog, 7L, base.allowedWoods());
        assertEquals("mod:red_sofa", palette.require(MaterialSlot.of("SOFA")).id());
        assertEquals(List.of("mod:red_sofa"), palette.candidates(MaterialSlot.of("SOFA")).stream()
                .map(BlockSpec::id).toList());
        assertEquals("minecraft:red_bed", palette.require(MaterialSlot.of("BED")).id(),
                "AF/mod sofa colors do not rename vanilla BED; its template uses the chosen dye");
        assertFalse(palette.candidates(MaterialSlot.of("SOFA")).stream()
                .anyMatch(spec -> spec.id().contains("white") || spec.id().contains("blue")));
    }

    @Test
    void sharedMaterialRolesKeepPlainsAccentsAndAllowBuildingOverrides() {
        StylePack plains = new PlainsStyleProfile();
        MaterialPalette original = MaterialResolver.resolveStyle(
                plains, VanillaMaterialTags.DEFAULT, 5L, Map.of());
        assertEquals("minecraft:stripped_birch_log", original.require(MaterialSlot.of("STRIPPEDA")).id());
        assertEquals("minecraft:stripped_dark_oak_log", original.require(MaterialSlot.of("STRIPPEDB")).id());
        assertEquals("minecraft:birch_stairs", original.stairs().id());
        assertEquals("minecraft:spruce_log", original.cornerPost().id());
        assertEquals("minecraft:dark_oak_planks", original.roof().id());
        assertEquals("minecraft:dark_oak_door", original.door().id());
        String selected = MaterialResolver.chooseWood(5L, plains.woods());
        assertEquals("minecraft:" + selected + "_stairs", original.require(MaterialSlot.of("SOFA")).id());
        assertEquals("minecraft:" + selected + "_stairs", original.require(MaterialSlot.of("CHAIR")).id());
        assertEquals("minecraft:" + selected + "_slab", original.require(MaterialSlot.of("SOFA_SLAB")).id());

        MaterialPalette furnished = MaterialResolver.resolveStyle(plains,
                VanillaMaterialTags.DEFAULT, 5L, Map.of("furniture", "spruce"));
        assertEquals("minecraft:spruce_stairs", furnished.require(MaterialSlot.of("SOFA")).id());
        assertEquals("minecraft:spruce_slab", furnished.require(MaterialSlot.of("SOFA_SLAB")).id());
        assertEquals("minecraft:birch_stairs", furnished.stairs().id());
        assertThrows(ConfigException.class, () -> MaterialResolver.resolveStyle(plains,
                VanillaMaterialTags.DEFAULT, 5L, Map.of("furniture", "not_a_wood")));
    }

    @Test
    void woodChoiceAndFamiliesAreSharedAndStillCoverVanillaShapes() {
        assertEquals("oak", MaterialResolver.chooseWood(0L, null));
        assertEquals("spruce", MaterialResolver.chooseWood(123L, List.of("spruce")));
        MaterialFamilies.Catalog catalog = new PlainsStyleProfile().materials().catalog();
        assertEquals(Set.copyOf(WoodTypes.VANILLA_WOODS), catalog.families().get("wood").variants().keySet());
        MaterialFamilies.Family stone = catalog.families().get("stone");
        assertEquals("stone_bricks", stone.complete());
    }

    @Test
    void slotRulesRejectAmbiguousOrEmptyData() {
        assertThrows(IllegalArgumentException.class, () -> SlotRule.tiers(List.of()));
        assertThrows(IllegalArgumentException.class, () -> tier(List.of(" "), List.of()));
        assertThrows(IllegalArgumentException.class, () -> MaterialRules.of(Map.of()));
    }

    @Test
    void vanillaTagTablesCoverTheShippedTags() {
        for (String tag : List.of("minecraft:planks", "minecraft:wooden_stairs", "minecraft:wooden_slabs",
                "minecraft:wooden_doors", "minecraft:wooden_fences", "minecraft:logs")) {
            assertFalse(VanillaMaterialTags.DEFAULT.blockCandidates("minecraft:" + tag).isEmpty());
        }
        assertTrue(VanillaMaterialTags.DEFAULT.blockCandidates("mod:unknown").isEmpty());
        assertEquals(FALLBACK.id(), "minecraft:cobblestone");
    }
}
