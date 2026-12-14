package com.buildgen.style;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.plan.BlockSpec;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The resolver is the only place that decides which block fills a slot. */
class MaterialResolverTest {

    private static final BlockSpec FALLBACK = BlockSpec.of("minecraft:cobblestone");

    private static Map<MaterialSlot, SlotRule> pinnedDefaults() {
        Map<MaterialSlot, SlotRule> rules = new EnumMap<>(MaterialSlot.class);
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

    @Test
    void prototypeResolvesEveryPinnedSlotWithoutSeedInfluence() {
        MaterialPalette first = MaterialResolver.resolve(new PlainsStyleProfile(), 0L);
        MaterialPalette second = MaterialResolver.resolve(new PlainsStyleProfile(), 987654321L);
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.optional()) {
                assertEquals("inherit:" + slot.inheritFrom().orElseThrow().name(),
                        first.source(slot), "slot " + slot);
                assertEquals(first.require(slot.inheritFrom().orElseThrow()),
                        first.require(slot), "slot " + slot);
            } else {
                assertEquals("pinned", first.source(slot), "slot " + slot);
            }
            assertEquals(first.require(slot), second.require(slot),
                    "prototype slot " + slot + " must not depend on the seed");
        }
        assertEquals("minecraft:cobblestone", first.foundation().id());
        assertEquals("minecraft:oak_planks", first.wall().id());
        assertEquals("minecraft:spruce_log", first.cornerPost().id());
        assertEquals("minecraft:dark_oak_planks", first.roof().id());
        assertEquals("minecraft:dark_oak_stairs", first.roofStairs().id());
        assertEquals("minecraft:dark_oak_slab", first.roofSlab().id());
        assertEquals(first.roofStairs(), first.roofEaveStairs());
        assertEquals(first.roofStairs(), first.roofRidgeStairs());
        assertEquals(first.roofSlab(), first.roofRidgeSlab());
        assertEquals(first.roofSlab(), first.roofFlatSlab());
        assertEquals(first.roof(), first.roofSeamBlock());
        assertEquals("minecraft:oak_door", first.door().id());
        assertEquals("minecraft:glass_pane", first.glassPane().id());
        assertEquals("minecraft:tripwire", first.valleyMarker().id());
    }

    @Test
    void customTagWinsOverVanillaTagAndFallback() {
        MaterialTags tags = tag -> switch (tag) {
            case "mod:roof_materials" -> List.of(
                    BlockSpec.of("mod:copper_roof"), BlockSpec.of("mod:tin_roof"));
            case "minecraft:planks" -> List.of(BlockSpec.of("minecraft:oak_planks"));
            default -> List.of();
        };
        MaterialRules rules = rulesWith(MaterialSlot.ROOF_SURFACE,
                SlotRule.tagged(List.of("mod:roof_materials", "minecraft:planks"), FALLBACK));

        MaterialPalette custom = MaterialResolver.resolve(rules, tags, 3L);
        assertEquals("tag:mod:roof_materials", custom.source(MaterialSlot.ROOF_SURFACE));
        assertTrue(custom.roof().id().startsWith("mod:"), custom.roof().id());

        MaterialTags vanillaOnly = tag -> tag.equals("minecraft:planks")
                ? List.of(BlockSpec.of("minecraft:oak_planks"))
                : List.of();
        MaterialPalette vanilla = MaterialResolver.resolve(rules, vanillaOnly, 3L);
        assertEquals("tag:minecraft:planks", vanilla.source(MaterialSlot.ROOF_SURFACE));
        assertEquals("minecraft:oak_planks", vanilla.roof().id());

        MaterialPalette fallback = MaterialResolver.resolve(rules, tag -> List.of(), 3L);
        assertEquals("fallback", fallback.source(MaterialSlot.ROOF_SURFACE));
        assertEquals(FALLBACK, fallback.roof());
    }

    @Test
    void tagPicksAreDeterministicPerSeedAndInsideTheCandidateList() {
        List<BlockSpec> candidates = List.of(
                BlockSpec.of("minecraft:oak_stairs"),
                BlockSpec.of("minecraft:spruce_stairs"),
                BlockSpec.of("minecraft:birch_stairs"));
        MaterialTags tags = tag -> candidates;
        MaterialRules rules = rulesWith(MaterialSlot.ROOF_STAIRS,
                SlotRule.tagged(List.of("minecraft:wooden_stairs"), FALLBACK));

        for (long seed = 0; seed < 12; seed++) {
            MaterialPalette once = MaterialResolver.resolve(rules, tags, seed);
            MaterialPalette twice = MaterialResolver.resolve(rules, tags, seed);
            assertEquals(once.require(MaterialSlot.ROOF_STAIRS),
                    twice.require(MaterialSlot.ROOF_STAIRS), "seed " + seed);
            assertTrue(candidates.contains(once.require(MaterialSlot.ROOF_STAIRS)),
                    "seed " + seed + " must pick a real candidate");
        }
    }

    @Test
    void aStyleMustFillEverySlot() {
        Map<MaterialSlot, SlotRule> missing = pinnedDefaults();
        missing.remove(MaterialSlot.DOOR);
        MaterialRules rules = MaterialRules.of(missing);
        assertThrows(IllegalArgumentException.class,
                () -> MaterialResolver.resolve(rules, tag -> List.of(), 0L));
        assertThrows(IllegalArgumentException.class,
                () -> rules.require(MaterialSlot.DOOR));
    }

    @Test
    void omittedRoofRegionSlotsInheritTheirBodySlot() {
        Map<MaterialSlot, SlotRule> rules = pinnedDefaults();
        rules.put(MaterialSlot.ROOF_SURFACE,
                SlotRule.pinned(BlockSpec.of("minecraft:spruce_planks")));
        rules.put(MaterialSlot.ROOF_STAIRS,
                SlotRule.pinned(BlockSpec.of("minecraft:spruce_stairs")));
        rules.put(MaterialSlot.ROOF_SLAB,
                SlotRule.pinned(BlockSpec.of("minecraft:spruce_slab")));
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.optional()) {
                rules.remove(slot);
            }
        }

        MaterialPalette palette = MaterialResolver.resolve(
                MaterialRules.of(rules), tag -> List.of(), 0L);
        assertEquals("minecraft:spruce_stairs", palette.roofEaveStairs().id());
        assertEquals("minecraft:spruce_stairs", palette.roofRidgeStairs().id());
        assertEquals("minecraft:spruce_slab", palette.roofRidgeSlab().id());
        assertEquals("minecraft:spruce_slab", palette.roofFlatSlab().id());
        assertEquals("minecraft:spruce_planks", palette.roofSeamBlock().id());
        assertEquals("inherit:ROOF_STAIRS", palette.source(MaterialSlot.ROOF_EAVE_STAIRS));
    }

    @Test
    void configuredRoofRegionSlotOverridesOnlyItsRegion() {
        Map<MaterialSlot, SlotRule> rules = pinnedDefaults();
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.optional()) {
                rules.remove(slot);
            }
        }
        rules.put(MaterialSlot.ROOF_STAIRS,
                SlotRule.pinned(BlockSpec.of("minecraft:spruce_stairs")));
        rules.put(MaterialSlot.ROOF_EAVE_STAIRS,
                SlotRule.pinned(BlockSpec.of("minecraft:oak_stairs")));
        rules.put(MaterialSlot.ROOF_RIDGE_SLAB,
                SlotRule.pinned(BlockSpec.of("minecraft:cobblestone_slab")));

        MaterialPalette palette = MaterialResolver.resolve(
                MaterialRules.of(rules), tag -> List.of(), 0L);
        assertEquals("minecraft:oak_stairs", palette.roofEaveStairs().id());
        assertEquals("minecraft:spruce_stairs", palette.roofRidgeStairs().id());
        assertEquals("minecraft:cobblestone_slab", palette.roofRidgeSlab().id());
        assertEquals("pinned", palette.source(MaterialSlot.ROOF_EAVE_STAIRS));
        assertEquals("inherit:ROOF_STAIRS", palette.source(MaterialSlot.ROOF_RIDGE_STAIRS));
    }

    @Test
    void slotRulesRejectAmbiguousData() {
        assertThrows(IllegalArgumentException.class,
                () -> new SlotRule(BlockSpec.of("minecraft:stone"), List.of("a:b"), null,
                        Map.of(), FALLBACK));
        assertThrows(IllegalArgumentException.class,
                () -> SlotRule.tagged(List.of(), FALLBACK));
        assertThrows(IllegalArgumentException.class,
                () -> SlotRule.tagged(List.of(" "), FALLBACK));
        assertThrows(IllegalArgumentException.class, () -> MaterialRules.of(Map.of()));
    }

    @Test
    void vanillaTagTablesCoverTheShippedTags() {
        for (String tag : List.of(
                "minecraft:planks",
                "minecraft:wooden_stairs",
                "minecraft:wooden_slabs",
                "minecraft:wooden_doors",
                "minecraft:wooden_fences",
                "minecraft:logs")) {
            assertTrue(VanillaMaterialTags.DEFAULT.candidates(tag).size() >= 2, tag);
        }
        assertTrue(VanillaMaterialTags.DEFAULT.candidates("mod:unknown").isEmpty());
    }
}
