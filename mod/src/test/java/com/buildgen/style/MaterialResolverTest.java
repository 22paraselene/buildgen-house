package com.buildgen.style;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.WoodTypes;
import com.buildgen.plan.BlockSpec;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The resolver is the only place that decides which block fills a slot. */
class MaterialResolverTest {

    private static final BlockSpec FALLBACK = BlockSpec.of("minecraft:cobblestone");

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
        assertEquals("minecraft:stone", first.foundation().id());
        assertEquals("minecraft:snow_block", first.wall().id());
        assertEquals("minecraft:spruce_log", first.cornerPost().id());
        assertEquals("minecraft:oak_planks", first.floor().id());
        assertEquals("minecraft:dark_oak_planks", first.roof().id());
        assertEquals("minecraft:dark_oak_stairs", first.roofStairs().id());
        assertEquals("minecraft:dark_oak_slab", first.roofSlab().id());
        assertEquals(first.roofStairs(), first.roofEaveStairs());
        assertEquals(first.roofStairs(), first.roofRidgeStairs());
        assertEquals(first.roofSlab(), first.roofRidgeSlab());
        assertEquals(first.roofSlab(), first.roofFlatSlab());
        assertEquals(first.roof(), first.roofSeamBlock());
        assertEquals("minecraft:dark_oak_door", first.door().id());
        assertEquals("minecraft:light_blue_stained_glass_pane", first.glassPane().id());
        assertEquals("minecraft:tripwire", first.valleyMarker().id());
        // Custom slots are only reachable by name; CHEST is the fixed slot for
        // auto chest templates and SOFA_SLAB the fixed slab companion of SOFA.
        assertEquals("minecraft:chest", first.require(MaterialSlot.of("CHEST")).id());
        assertEquals("pinned", first.source(MaterialSlot.of("CHEST")));
        // Wood-bearing furniture lists follow the wood selected for this building.
        String chosen = MaterialResolver.chooseWood(0L, new PlainsStyleProfile().woods());
        assertEquals("minecraft:" + chosen + "_slab",
                first.require(MaterialSlot.of("SOFA_SLAB")).id());
        assertEquals("list", first.source(MaterialSlot.of("SOFA_SLAB")));
        assertEquals(73, new PlainsStyleProfile().materials().rules().size(),
                "bundled plains ships 73 material slots");
        for (String name : List.of("CABINET", "WALLCABINET", "CUPBOARD",
                "CABINET_TABLE", "BOOKSHELF", "KITCHEN_BASE", "KITCHEN_WALL",
                "STOVE", "CUTTING_BOARD", "BASKET", "COOKING_POT",
                "SMOKER", "KITCHEN_UTILITY", "SHELVES")) {
            assertTrue(new PlainsStyleProfile().materials().rules().containsKey(
                    MaterialSlot.of(name)), "custom slot " + name);
        }
        assertEquals("minecraft:barrel", first.require(MaterialSlot.of("CABINET")).id());
        assertEquals("list", first.source(MaterialSlot.of("CABINET")),
                "CABINET pools barrel as an id, so even an empty AF tag pool is a non-empty list");
        assertEquals("minecraft:barrel", first.require(MaterialSlot.of("KITCHEN_BASE")).id());
        assertEquals("fallback", first.source(MaterialSlot.of("KITCHEN_BASE")));
        assertEquals("minecraft:barrel", first.require(MaterialSlot.of("KITCHEN_WALL")).id());
        assertFalse(first.has(MaterialSlot.of("CUTTING_BOARD")));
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
    void afListSlotsFollowTheChosenWoodType() {
        MaterialRules rules = legacyRules();
        MaterialTags af = afTags();
        List<String> customSlots = List.of("SOFA", "CHAIR", "TABLE", "NIGHTSTAND", "BED",
                "CURTAIN", "SOFA_SLAB", "CABINET", "WALLCABINET", "CUPBOARD",
                "CABINET_TABLE", "BOOKSHELF", "KITCHEN_BASE", "KITCHEN_WALL");
        // Per-building unified picks from the filtered pools:
        // CABINET = [oak_drawer, oak_table, barrel],
        // WALLCABINET = [oak_drawer, oak_shelf, air, barrel],
        // CUPBOARD = [oak_shelf, barrel, cauldron].
        Set<String> oakCabinetPool = Set.of(
                "farmersdelight:oak_cabinet", "minecraft:barrel");
        Set<String> oakWallPool = Set.of(
                "another_furniture:oak_drawer", "another_furniture:oak_shelf",
                "minecraft:air", "minecraft:barrel");
        Set<String> oakCupboardPool = Set.of(
                "another_furniture:oak_shelf", "minecraft:barrel", "minecraft:cauldron");

        // Default whitelist = oak: every wood-bearing AF list pick is oak, and the
        // unified cabinet picks come from the filtered pools (barrel is non-wood).
        for (long seed = 0; seed < 8; seed++) {
            MaterialPalette palette = MaterialResolver.resolve(rules, af, seed);
            assertEquals("another_furniture:oak_chair",
                    palette.require(MaterialSlot.of("CHAIR")).id(), "seed " + seed);
            assertEquals("another_furniture:oak_table",
                    palette.require(MaterialSlot.of("TABLE")).id(), "seed " + seed);
            assertEquals("another_furniture:oak_drawer",
                    palette.require(MaterialSlot.of("NIGHTSTAND")).id(), "seed " + seed);
            assertTrue(oakCabinetPool.contains(
                            palette.require(MaterialSlot.of("CABINET")).id()),
                    "seed " + seed + " CABINET " + palette.require(MaterialSlot.of("CABINET")).id());
            assertEquals("list", palette.source(MaterialSlot.of("CABINET")));
            assertTrue(oakWallPool.contains(
                            palette.require(MaterialSlot.of("WALLCABINET")).id()),
                    "seed " + seed + " WALLCABINET");
            assertEquals("list", palette.source(MaterialSlot.of("WALLCABINET")));
            assertTrue(oakCupboardPool.contains(
                            palette.require(MaterialSlot.of("CUPBOARD")).id()),
                    "seed " + seed + " CUPBOARD");
            assertEquals("list", palette.source(MaterialSlot.of("CUPBOARD")));
            assertEquals("another_furniture:oak_table",
                    palette.require(MaterialSlot.of("CABINET_TABLE")).id(), "seed " + seed);
            assertEquals("minecraft:oak_slab",
                    palette.require(MaterialSlot.of("SOFA_SLAB")).id(), "seed " + seed);
            assertEquals("list", palette.source(MaterialSlot.of("SOFA_SLAB")));
            String shelf = palette.require(MaterialSlot.of("BOOKSHELF")).id();
            assertTrue(Set.of("minecraft:bookshelf", "minecraft:chiseled_bookshelf",
                            "another_furniture:oak_shelf").contains(shelf),
                    "seed " + seed + " bookshelf pick " + shelf);
            assertTrue(palette.require(MaterialSlot.of("SOFA")).id().endsWith("_sofa"),
                    "non-wood sofas stay unrestricted");
            assertTrue(palette.require(MaterialSlot.of("BED")).id().endsWith("_bed"));
            assertTrue(palette.require(MaterialSlot.of("CURTAIN")).id().endsWith("_curtain"));
            assertTrue(Set.of("minecraft:barrel", "another_furniture:oak_drawer",
                    "farmersdelight:oak_cabinet").contains(
                    palette.require(MaterialSlot.of("KITCHEN_BASE")).id()));
            assertTrue(Set.of("minecraft:barrel", "farmersdelight:oak_cabinet").contains(
                    palette.require(MaterialSlot.of("KITCHEN_WALL")).id()));
            assertEquals("farmersdelight:cutting_board",
                    palette.require(MaterialSlot.of("CUTTING_BOARD")).id());
            for (String name : customSlots) {
                MaterialSlot slot = MaterialSlot.of(name);
                if (!palette.has(slot)) {
                    continue;
                }
                String wood = WoodTypes.woodOf(palette.require(slot).id());
                if (wood != null) {
                    assertEquals("oak", wood, "default oak: slot " + name + " seed " + seed);
                }
            }
        }

        // spruce-only whitelist: all wood-bearing list picks become spruce.
        MaterialPalette spruce = MaterialResolver.resolve(rules, af, 5L, List.of("spruce"));
        assertEquals("another_furniture:spruce_chair",
                spruce.require(MaterialSlot.of("CHAIR")).id());
        assertEquals("another_furniture:spruce_table",
                spruce.require(MaterialSlot.of("TABLE")).id());
        assertEquals("another_furniture:spruce_drawer",
                spruce.require(MaterialSlot.of("NIGHTSTAND")).id());
        assertTrue(Set.of("farmersdelight:spruce_cabinet", "minecraft:barrel")
                        .contains(spruce.require(MaterialSlot.of("CABINET")).id()));
        assertEquals("another_furniture:spruce_drawer",
                spruce.require(MaterialSlot.of("DRAWER")).id());
        assertTrue(Set.of("another_furniture:spruce_drawer",
                        "another_furniture:spruce_shelf", "minecraft:air", "minecraft:barrel")
                        .contains(spruce.require(MaterialSlot.of("WALLCABINET")).id()));
        assertTrue(Set.of("another_furniture:spruce_shelf", "minecraft:barrel",
                        "minecraft:cauldron")
                        .contains(spruce.require(MaterialSlot.of("CUPBOARD")).id()));
        assertEquals("another_furniture:spruce_table",
                spruce.require(MaterialSlot.of("CABINET_TABLE")).id());
        assertEquals("minecraft:spruce_slab",
                spruce.require(MaterialSlot.of("SOFA_SLAB")).id());
        assertEquals("list", spruce.source(MaterialSlot.of("SOFA_SLAB")));
        assertTrue(Set.of("minecraft:bookshelf", "minecraft:chiseled_bookshelf",
                        "another_furniture:spruce_shelf").contains(
                        spruce.require(MaterialSlot.of("BOOKSHELF")).id()));
        assertTrue(spruce.require(MaterialSlot.of("SOFA")).id().endsWith("_sofa"),
                "the dyed sofa is not a wood candidate");
        assertAllWoodPicksAre(spruce, "spruce", customSlots);
        assertTrue(Set.of("minecraft:barrel", "another_furniture:spruce_drawer",
                "farmersdelight:spruce_cabinet").contains(
                spruce.require(MaterialSlot.of("KITCHEN_BASE")).id()));

        // cherry-only whitelist: all wood-bearing list picks become cherry.
        MaterialPalette cherry = MaterialResolver.resolve(rules, af, 5L, List.of("cherry"));
        assertEquals("another_furniture:cherry_chair",
                cherry.require(MaterialSlot.of("CHAIR")).id());
        assertEquals("another_furniture:cherry_table",
                cherry.require(MaterialSlot.of("TABLE")).id());
        assertTrue(Set.of("farmersdelight:cherry_cabinet", "minecraft:barrel")
                        .contains(cherry.require(MaterialSlot.of("CABINET")).id()));
        assertTrue(Set.of("another_furniture:cherry_drawer",
                        "another_furniture:cherry_shelf", "minecraft:air", "minecraft:barrel")
                        .contains(cherry.require(MaterialSlot.of("WALLCABINET")).id()));
        assertTrue(Set.of("another_furniture:cherry_shelf", "minecraft:barrel",
                        "minecraft:cauldron")
                        .contains(cherry.require(MaterialSlot.of("CUPBOARD")).id()));
        assertEquals("minecraft:cherry_slab",
                cherry.require(MaterialSlot.of("SOFA_SLAB")).id());
        assertTrue(Set.of("minecraft:bookshelf", "minecraft:chiseled_bookshelf",
                        "another_furniture:cherry_shelf").contains(
                        cherry.require(MaterialSlot.of("BOOKSHELF")).id()));
        assertAllWoodPicksAre(cherry, "cherry", customSlots);
        assertTrue(Set.of("minecraft:barrel", "farmersdelight:cherry_cabinet").contains(
                cherry.require(MaterialSlot.of("KITCHEN_WALL")).id()));
    }

    private static void assertAllWoodPicksAre(
            MaterialPalette palette, String wood, List<String> customSlots) {
        for (String name : customSlots) {
            MaterialSlot slot = MaterialSlot.of(name);
            if (!palette.has(slot)) {
                continue;
            }
            String pickedWood = WoodTypes.woodOf(palette.require(slot).id());
            if (pickedWood != null) {
                assertEquals(wood, pickedWood, "slot " + name + " id "
                        + palette.require(slot).id());
            }
        }
    }

    @Test
    void vanillaListFallbacksFollowTheWoodWhitelist() {
        MaterialRules rules = legacyRules();
        MaterialPalette oak = MaterialResolver.resolve(
                rules, VanillaMaterialTags.DEFAULT, 11L);
        assertEquals("minecraft:oak_stairs", oak.require(MaterialSlot.of("SOFA")).id());
        assertEquals("fallback", oak.source(MaterialSlot.of("SOFA")));
        assertEquals("minecraft:oak_stairs", oak.require(MaterialSlot.of("CHAIR")).id());
        assertEquals("fallback", oak.source(MaterialSlot.of("CHAIR")));
        assertEquals("minecraft:scaffolding", oak.require(MaterialSlot.of("TABLE")).id());
        assertEquals("fallback", oak.source(MaterialSlot.of("TABLE")));
        assertEquals("minecraft:barrel", oak.require(MaterialSlot.of("NIGHTSTAND")).id());
        assertEquals("fallback", oak.source(MaterialSlot.of("NIGHTSTAND")));
        assertEquals("minecraft:barrel", oak.require(MaterialSlot.of("CABINET")).id());
        assertEquals("list", oak.source(MaterialSlot.of("CABINET")),
                "CABINET ids include barrel, so the vanilla pool is [barrel]");
        assertTrue(Set.of("minecraft:air", "minecraft:barrel").contains(
                oak.require(MaterialSlot.of("WALLCABINET")).id()));
        assertEquals("list", oak.source(MaterialSlot.of("WALLCABINET")));
        assertTrue(Set.of("minecraft:barrel", "minecraft:cauldron").contains(
                oak.require(MaterialSlot.of("CUPBOARD")).id()));
        assertEquals("list", oak.source(MaterialSlot.of("CUPBOARD")));
        assertEquals("minecraft:barrel", oak.require(MaterialSlot.of("CABINET_TABLE")).id());
        assertEquals("fallback", oak.source(MaterialSlot.of("CABINET_TABLE")));
        assertEquals("minecraft:oak_slab", oak.require(MaterialSlot.of("SOFA_SLAB")).id());
        assertEquals("list", oak.source(MaterialSlot.of("SOFA_SLAB")));
        assertEquals("list", oak.source(MaterialSlot.of("BOOKSHELF")));
        assertTrue(Set.of("minecraft:bookshelf", "minecraft:chiseled_bookshelf").contains(
                oak.require(MaterialSlot.of("BOOKSHELF")).id()));
        assertFalse(oak.has(MaterialSlot.of("CURTAIN")));

        // spruce whitelist: {wood} fallback templates resolve to spruce.
        MaterialPalette spruce = MaterialResolver.resolve(
                rules, VanillaMaterialTags.DEFAULT, 11L, List.of("spruce"));
        assertEquals("minecraft:spruce_stairs", spruce.require(MaterialSlot.of("SOFA")).id());
        assertEquals("fallback", spruce.source(MaterialSlot.of("SOFA")));
        assertEquals("minecraft:spruce_stairs", spruce.require(MaterialSlot.of("CHAIR")).id());
        assertEquals("fallback", spruce.source(MaterialSlot.of("CHAIR")));
        assertEquals("minecraft:spruce_slab",
                spruce.require(MaterialSlot.of("SOFA_SLAB")).id());
        assertEquals("list", spruce.source(MaterialSlot.of("SOFA_SLAB")));
        assertEquals("minecraft:barrel", spruce.require(MaterialSlot.of("CABINET")).id());
        assertEquals("list", spruce.source(MaterialSlot.of("CABINET")));
        assertTrue(Set.of("minecraft:barrel", "minecraft:cauldron").contains(
                spruce.require(MaterialSlot.of("CUPBOARD")).id()));
        assertTrue(Set.of("minecraft:bookshelf", "minecraft:chiseled_bookshelf").contains(
                spruce.require(MaterialSlot.of("BOOKSHELF")).id()));

        // cherry whitelist: stairs/slab pools and fallbacks follow cherry.
        MaterialPalette cherry = MaterialResolver.resolve(
                rules, VanillaMaterialTags.DEFAULT, 11L, List.of("cherry"));
        assertEquals("minecraft:cherry_stairs", cherry.require(MaterialSlot.of("CHAIR")).id());
        assertEquals("minecraft:cherry_slab", cherry.require(MaterialSlot.of("SOFA_SLAB")).id());
        assertEquals("list", cherry.source(MaterialSlot.of("SOFA_SLAB")));
    }

    @Test
    void builtInFurnitureFallbacksFollowTheSelectedStyleWood() {
        StylePack plains = new PlainsStyleProfile();
        Set<String> seen = new LinkedHashSet<>();
        Set<String> seenBeds = new LinkedHashSet<>();
        boolean sawVanillaMissingWood = false;
        for (long seed = 0; seed < 32; seed++) {
            String chosen = MaterialResolver.chooseWood(seed, plains.woods());
            String color = MaterialResolver.chooseColor(
                    seed, plains.materials().allowedColors());
            MaterialPalette palette = MaterialResolver.resolveStyle(
                    plains, VanillaMaterialTags.DEFAULT, seed, Map.of());
            assertEquals("minecraft:" + chosen + "_stairs",
                    palette.require(MaterialSlot.of("SOFA")).id(), "seed " + seed);
            assertEquals("minecraft:" + chosen + "_stairs",
                    palette.require(MaterialSlot.of("CHAIR")).id(), "seed " + seed);
            assertEquals("minecraft:" + chosen + "_slab",
                    palette.require(MaterialSlot.of("SOFA_SLAB")).id(), "seed " + seed);
            if (Set.of("bamboo", "crimson", "warped").contains(chosen)) {
                sawVanillaMissingWood = true;
                assertEquals("fallback", palette.source(MaterialSlot.of("SOFA")));
                assertEquals("fallback", palette.source(MaterialSlot.of("CHAIR")));
                assertEquals("fallback", palette.source(MaterialSlot.of("SOFA_SLAB")));
            }
            assertEquals("minecraft:stripped_birch_log",
                    palette.require(MaterialSlot.of("STRIPPEDA")).id());
            assertEquals("minecraft:birch_stairs",
                    palette.require(MaterialSlot.STAIRS).id());
            assertEquals("minecraft:spruce_door",
                    palette.require(MaterialSlot.of("WARDROBE_DOOR")).id());
            assertEquals("minecraft:spruce_trapdoor",
                    palette.require(MaterialSlot.of("WARDROBE_PANEL")).id());
            assertEquals("minecraft:" + color + "_bed",
                    palette.require(MaterialSlot.of("BED")).id(), "seed " + seed);
            seen.add(chosen);
            seenBeds.add(color);
        }
        assertTrue(seen.size() > 1, "seeds must exercise more than one selected wood");
        assertTrue(seenBeds.size() > 1, "seeds must exercise more than one selected dye");
        assertTrue(sawVanillaMissingWood,
                "vanilla pools without the selected wood must use style-backed fallbacks");
    }

    @Test
    void emptyListPoolUsesTheStyleTemplateInsteadOfAnUnfilteredTag() {
        MaterialRules rules = legacyRules();
        MaterialTags af = afTags();
        // The fake AF tags only contain oak/spruce/cherry; vanilla wooden_slabs
        // only oak..cherry. With crimson every wood candidate is filtered out,
        // so a list slot must resolve its template for the selected wood rather
        // than pick an unfiltered tag block.
        MaterialPalette crimsonAf = MaterialResolver.resolve(
                rules, af, 5L, List.of("crimson"));
        assertEquals("minecraft:crimson_stairs",
                crimsonAf.require(MaterialSlot.of("CHAIR")).id(),
                "an exhausted AF list pool must resolve the CHAIR template");
        assertEquals("fallback", crimsonAf.source(MaterialSlot.of("CHAIR")));
        assertEquals("minecraft:crimson_slab",
                crimsonAf.require(MaterialSlot.of("SOFA_SLAB")).id(),
                "an exhausted wooden_slabs list pool must resolve the SOFA_SLAB template");
        assertEquals("fallback", crimsonAf.source(MaterialSlot.of("SOFA_SLAB")));
        assertEquals("minecraft:barrel",
                crimsonAf.require(MaterialSlot.of("CABINET")).id(),
                "CABINET's barrel id keeps its pool non-empty even when AF tags are filtered out");
        assertEquals("list", crimsonAf.source(MaterialSlot.of("CABINET")));

        MaterialPalette vanillaCrimson = MaterialResolver.resolve(
                rules, VanillaMaterialTags.DEFAULT, 5L, List.of("crimson"));
        assertEquals("minecraft:crimson_slab",
                vanillaCrimson.require(MaterialSlot.of("SOFA_SLAB")).id());
        assertEquals("fallback", vanillaCrimson.source(MaterialSlot.of("SOFA_SLAB")));
    }

    @Test
    void literalFallbacksKeepTheirExactBlockId() {
        MaterialRules rules = rulesWith(MaterialSlot.of("SOFA"), SlotRule.list(
                List.of(), List.of("another_furniture:sofas"),
                BlockSpec.of("minecraft:oak_stairs")));
        assertEquals("spruce", MaterialResolver.chooseWood(5L, List.of("spruce")));
        MaterialPalette wood = MaterialResolver.resolve(
                rules, tag -> List.of(), 5L, List.of("spruce"));
        assertEquals("minecraft:oak_stairs",
                wood.require(MaterialSlot.of("SOFA")).id(),
                "a literal oak fallback must not be renamed for a spruce building");

        MaterialRules exact = rulesWith(MaterialSlot.of("BED"), SlotRule.list(
                List.of(), List.of(), BlockSpec.of("minecraft:red_bed")));
        boolean sawAnotherColor = false;
        for (long seed = 0; seed < 32; seed++) {
            String chosen = MaterialResolver.chooseColor(seed, List.of());
            sawAnotherColor |= !chosen.equals("red");
            MaterialPalette palette = MaterialResolver.resolve(
                    exact, VanillaMaterialTags.DEFAULT, seed, List.of("spruce"));
            assertEquals("minecraft:red_bed",
                    palette.require(MaterialSlot.of("BED")).id(), "seed " + seed);
            assertEquals("fallback", palette.source(MaterialSlot.of("BED")));
        }
        assertTrue(sawAnotherColor, "the literal fallback test must cover a non-red dye choice");
    }

    @Test
    void fallbackTemplatesValidatePlaceholderAndBlockSyntax() {
        assertEquals("minecraft:spruce_trapdoor",
                FallbackTemplate.of("minecraft:{wood}_trapdoor")
                        .resolve("spruce", "red").id());
        assertEquals("minecraft:blue_bed",
                FallbackTemplate.of("minecraft:{color}_bed")
                        .resolve("spruce", "blue").id());
        assertFalse(FallbackTemplate.declares("minecraft:barrel"));
        assertTrue(FallbackTemplate.declares("minecraft:{WOOD}_stairs"));
        for (String bad : List.of("minecraft:stone", "minecraft:{variant}_stairs!",
                "minecraft:{wood}_{color}_door", "minecraft:{wood}_stairs!")) {
            assertThrows(IllegalArgumentException.class, () -> FallbackTemplate.of(bad), bad);
        }
    }

    @Test
    void chooseWoodPicksOneAllowedWoodPerBuilding() {
        assertEquals("oak", MaterialResolver.chooseWood(0L, null));
        assertEquals("oak", MaterialResolver.chooseWood(0L, List.of()));
        assertEquals("oak", MaterialResolver.chooseWood(0L, List.of("stone")),
                "invalid entries alone leave the default oak");
        assertEquals("spruce", MaterialResolver.chooseWood(123L, List.of("spruce")));
        assertEquals("spruce", MaterialResolver.chooseWood(123L, List.of(" SPRUCE ")));
        List<String> allowed = List.of("oak", "spruce", "cherry");
        Set<String> seen = new LinkedHashSet<>();
        for (long seed = 0; seed < 64; seed++) {
            String wood = MaterialResolver.chooseWood(seed, allowed);
            assertTrue(allowed.contains(wood), "seed " + seed + " wood " + wood);
            assertEquals(wood, MaterialResolver.chooseWood(seed, allowed),
                    "seed " + seed + " must choose deterministically");
            seen.add(wood);
        }
        assertEquals(Set.of("oak", "spruce", "cherry"), seen,
                "a multi-wood whitelist reaches every allowed wood across seeds");

        // One chosen wood per building: every wood-bearing list slot matches the
        // same `materials.wood` roll for that seed.
        MaterialRules rules = legacyRules();
        for (long seed = 0; seed < 20; seed++) {
            String chosen = MaterialResolver.chooseWood(seed, allowed);
            MaterialPalette palette = MaterialResolver.resolve(rules, afTags(), seed, allowed);
            assertEquals("another_furniture:" + chosen + "_chair",
                    palette.require(MaterialSlot.of("CHAIR")).id(), "seed " + seed);
            assertEquals("another_furniture:" + chosen + "_table",
                    palette.require(MaterialSlot.of("CABINET_TABLE")).id(), "seed " + seed);
            assertEquals("minecraft:" + chosen + "_slab",
                    palette.require(MaterialSlot.of("SOFA_SLAB")).id(), "seed " + seed);
            assertAllWoodPicksAre(palette, chosen, List.of("SOFA", "CHAIR", "TABLE",
                    "NIGHTSTAND", "SOFA_SLAB", "CABINET", "WALLCABINET", "CUPBOARD",
                    "CABINET_TABLE", "BOOKSHELF"));
        }
    }

    @Test
    void structuralSlotsIgnoreTheWoodWhitelist() {
        MaterialRules rules = new PlainsStyleProfile().materials();
        MaterialPalette oak = MaterialResolver.resolve(
                rules, VanillaMaterialTags.DEFAULT, 3L);
        MaterialPalette spruce = MaterialResolver.resolve(
                rules, VanillaMaterialTags.DEFAULT, 3L, List.of("spruce"));
        MaterialPalette cherry = MaterialResolver.resolve(
                rules, VanillaMaterialTags.DEFAULT, 3L, List.of("cherry"));
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.optional() || !slot.isStandard()) {
                continue;
            }
            assertEquals(oak.require(slot), spruce.require(slot),
                    "structural slot " + slot + " must ignore wood=spruce");
            assertEquals(oak.require(slot), cherry.require(slot),
                    "structural slot " + slot + " must ignore wood=cherry");
        }
        assertEquals("minecraft:oak_planks", spruce.floor().id());
        assertEquals("minecraft:spruce_log", spruce.cornerPost().id());
        assertEquals("minecraft:dark_oak_planks", spruce.roof().id());
        assertEquals("minecraft:dark_oak_door", spruce.door().id());
        assertEquals("minecraft:birch_stairs", spruce.stairs().id());
        assertEquals("minecraft:birch_slab", spruce.slab().id());
    }

    @Test
    void randomCandidatesExposeTheWholeFilteredListPool() {
        MaterialRules rules = legacyRules();
        MaterialTags af = afTags();
        MaterialSlot cabinet = MaterialSlot.of("CABINET");
        MaterialSlot wallCabinet = MaterialSlot.of("WALLCABINET");
        MaterialSlot cupboard = MaterialSlot.of("CUPBOARD");

        // AF + default oak: the whole filtered list pool is exposed (sorted by id),
        // including non-wood barrel and air ids; the unified pick is one of them.
        MaterialPalette oak = MaterialResolver.resolve(rules, af, 3L);
        assertEquals(List.of("farmersdelight:oak_cabinet", "minecraft:barrel"),
                ids(oak.randomCandidates(cabinet)));
        assertEquals(List.of("another_furniture:oak_drawer",
                        "another_furniture:oak_shelf", "minecraft:air", "minecraft:barrel"),
                ids(oak.randomCandidates(wallCabinet)));
        assertEquals(List.of("another_furniture:oak_shelf", "minecraft:barrel",
                        "minecraft:cauldron"),
                ids(oak.randomCandidates(cupboard)));
        assertTrue(ids(oak.randomCandidates(cabinet)).contains(oak.require(cabinet).id()));
        assertTrue(ids(oak.randomCandidates(wallCabinet))
                .contains(oak.require(wallCabinet).id()));
        assertTrue(ids(oak.randomCandidates(cupboard)).contains(oak.require(cupboard).id()));

        // Wood filtering removes every non-chosen wood from the pool.
        MaterialPalette spruce = MaterialResolver.resolve(rules, af, 3L, List.of("spruce"));
        assertEquals(List.of("farmersdelight:spruce_cabinet", "minecraft:barrel"),
                ids(spruce.randomCandidates(cabinet)));
        assertEquals(List.of("another_furniture:spruce_drawer",
                        "another_furniture:spruce_shelf", "minecraft:air", "minecraft:barrel"),
                ids(spruce.randomCandidates(wallCabinet)));
        assertEquals(List.of("another_furniture:spruce_shelf", "minecraft:barrel",
                        "minecraft:cauldron"),
                ids(spruce.randomCandidates(cupboard)));
        assertTrue(spruce.randomCandidates(cabinet).stream()
                .noneMatch(block -> block.id().contains(":oak_")));

        // Vanilla catalog: non-wood ids stay, AF tags are empty.
        MaterialPalette vanilla = MaterialResolver.resolve(
                rules, VanillaMaterialTags.DEFAULT, 11L);
        assertEquals(List.of("minecraft:barrel"), ids(vanilla.randomCandidates(cabinet)));
        assertEquals(List.of("minecraft:air", "minecraft:barrel"),
                ids(vanilla.randomCandidates(wallCabinet)));
        assertEquals(List.of("minecraft:barrel", "minecraft:cauldron"),
                ids(vanilla.randomCandidates(cupboard)));
        assertEquals(List.of("minecraft:bookshelf", "minecraft:chiseled_bookshelf"),
                ids(vanilla.randomCandidates(MaterialSlot.of("BOOKSHELF"))));
        assertEquals(List.of("minecraft:oak_slab"),
                ids(vanilla.randomCandidates(MaterialSlot.of("SOFA_SLAB"))));
        assertEquals(List.of("minecraft:barrel"),
                ids(vanilla.randomCandidates(MaterialSlot.of("CABINET_TABLE"))),
                "an empty list pool degrades to its single (non-wood) fallback");
        // An empty pool exposes the wood template's resolved fallback block.
        MaterialPalette crimson = MaterialResolver.resolve(
                rules, VanillaMaterialTags.DEFAULT, 5L, List.of("crimson"));
        assertEquals(List.of("minecraft:crimson_slab"),
                ids(crimson.randomCandidates(MaterialSlot.of("SOFA_SLAB"))));
        assertEquals(List.of("minecraft:crimson_stairs"),
                ids(crimson.randomCandidates(MaterialSlot.of("CHAIR"))));
        // An empty pool without fallback exposes no candidate.
        assertTrue(vanilla.randomCandidates(MaterialSlot.of("CURTAIN")).isEmpty());
        assertTrue(ids(vanilla.randomCandidates(MaterialSlot.of("CURTAIN"))).isEmpty());
        assertEquals(List.of("minecraft:barrel"),
                ids(vanilla.randomCandidates(MaterialSlot.of("KITCHEN_BASE"))));
        assertEquals(List.of("minecraft:barrel"),
                ids(vanilla.randomCandidates(MaterialSlot.of("KITCHEN_WALL"))));
        assertEquals(List.of("minecraft:cauldron"),
                ids(vanilla.randomCandidates(MaterialSlot.of("BASKET"))));
        assertEquals(List.of("minecraft:furnace"),
                ids(vanilla.randomCandidates(MaterialSlot.of("STOVE"))));
        assertEquals(List.of("minecraft:air"),
                ids(vanilla.randomCandidates(MaterialSlot.of("COOKING_POT"))));
        assertEquals(List.of("minecraft:smoker"),
                ids(vanilla.randomCandidates(MaterialSlot.of("SMOKER"))));
        assertEquals(List.of("minecraft:cauldron", "minecraft:composter"),
                ids(vanilla.randomCandidates(MaterialSlot.of("KITCHEN_UTILITY"))));

        // Fixed/tag/family/weighted slots expose the single resolved block.
        assertEquals(List.of(vanilla.floor()), vanilla.randomCandidates(MaterialSlot.FLOOR));
        assertEquals(List.of(vanilla.wall()), vanilla.randomCandidates(MaterialSlot.WALL));
        assertEquals(List.of(vanilla.roof()),
                vanilla.randomCandidates(MaterialSlot.ROOF_SURFACE));
        MaterialPalette tagged = MaterialResolver.resolve(
                rulesWith(MaterialSlot.ROOF_SURFACE,
                        SlotRule.tagged(List.of("minecraft:planks"), FALLBACK)),
                VanillaMaterialTags.DEFAULT, 3L);
        assertEquals(List.of(tagged.roof()),
                tagged.randomCandidates(MaterialSlot.ROOF_SURFACE));
        // The compatibility 2-arg palette has no pools and returns resolved blocks.
        MaterialPalette noPools = new MaterialPalette(vanilla.blocks(), Map.of());
        assertEquals(List.of(vanilla.floor()), noPools.randomCandidates(MaterialSlot.FLOOR));
        assertTrue(noPools.randomCandidates(MaterialSlot.of("CURTAIN")).isEmpty());
    }

    @Test
    void listSlotsKeepTheirDeclaredFallbackEvenWhenACandidateIsChosen() {
        MaterialSlot sofaSlot = MaterialSlot.of("SOFA");
        BlockSpec stairs = BlockSpec.of("minecraft:oak_stairs");
        MaterialRules rules = rulesWith(sofaSlot,
                SlotRule.list(List.of("mcwfurnitures:white_couch"), List.of(), stairs));
        MaterialTags withCouch = new MaterialTags() {
            @Override
            public List<BlockSpec> candidates(String tag) {
                return List.of();
            }

            @Override
            public List<BlockSpec> blockCandidates(String blockId) {
                return "mcwfurnitures:white_couch".equals(blockId)
                        ? List.of(BlockSpec.of(blockId)) : List.of();
            }
        };
        MaterialPalette chosen = MaterialResolver.resolve(rules, withCouch, 17L);
        assertEquals("mcwfurnitures:white_couch", chosen.require(sofaSlot).id());
        assertEquals("list", chosen.source(sofaSlot));
        assertEquals(stairs, chosen.fallback(sofaSlot),
                "a state-incompatible mapped candidate still needs the configured fallback");
        assertEquals(List.of("mcwfurnitures:white_couch"),
                ids(chosen.randomCandidates(sofaSlot)));

        MaterialTags withoutCouch = new MaterialTags() {
            @Override
            public List<BlockSpec> candidates(String tag) {
                return List.of();
            }

            @Override
            public List<BlockSpec> blockCandidates(String blockId) {
                return List.of();
            }
        };
        MaterialPalette missing = MaterialResolver.resolve(rules, withoutCouch, 17L);
        assertEquals(stairs, missing.require(sofaSlot));
        assertEquals("fallback", missing.source(sofaSlot));
        assertEquals(stairs, missing.fallback(sofaSlot));
        assertEquals(List.of(stairs), missing.randomCandidates(sofaSlot));
        assertNull(new MaterialPalette(missing.blocks(), Map.of())
                        .fallback(MaterialSlot.of("CURTAIN")),
                "a slot without a declared fallback has none to offer state resolution");
    }

    private static List<String> ids(List<BlockSpec> blocks) {
        return blocks.stream().map(BlockSpec::id).toList();
    }

    /** Concrete legacy surface for exercising the original seed/wood list semantics. */
    private static MaterialRules legacyRules() {
        return MaterialRules.of(new PlainsStyleProfile().materials().rules());
    }

    private static MaterialTags afTags() {
        return new MaterialTags() {
            @Override
            public List<BlockSpec> candidates(String tag) {
                return switch (tag) {
                    case "another_furniture:chairs" -> woodPieces("chair");
                    case "another_furniture:tables" -> woodPieces("table");
                    case "another_furniture:drawers" -> woodPieces("drawer");
                    case "another_furniture:shelves" -> woodPieces("shelf");
                    case "another_furniture:sofas" -> List.of(
                            BlockSpec.of("another_furniture:white_sofa"),
                            BlockSpec.of("another_furniture:red_sofa"),
                            BlockSpec.of("another_furniture:blue_sofa"));
                    case "another_furniture:curtains" -> List.of(
                            BlockSpec.of("another_furniture:white_curtain"),
                            BlockSpec.of("another_furniture:blue_curtain"));
                    case "farmersdelight:cabinets/wooden" -> fdCabinets();
                    default -> VanillaMaterialTags.DEFAULT.candidates(tag);
                };
            }

            @Override
            public List<BlockSpec> blockCandidates(String blockId) {
                return blockId != null && (blockId.startsWith("minecraft:")
                        || blockId.startsWith("another_furniture:")
                        || blockId.startsWith("farmersdelight:"))
                        ? List.of(BlockSpec.of(blockId)) : List.of();
            }
        };
    }

    private static List<BlockSpec> woodPieces(String piece) {
        return List.of(
                BlockSpec.of("another_furniture:oak_" + piece),
                BlockSpec.of("another_furniture:spruce_" + piece),
                BlockSpec.of("another_furniture:cherry_" + piece));
    }

    private static List<BlockSpec> fdCabinets() {
        return List.of(
                BlockSpec.of("farmersdelight:oak_cabinet"),
                BlockSpec.of("farmersdelight:spruce_cabinet"),
                BlockSpec.of("farmersdelight:cherry_cabinet"));
    }

    @Test
    void sharedMaterialRolesKeepPlainsAccentsAndAllowBuildingOverrides() {
        StylePack plains = new PlainsStyleProfile();
        MaterialPalette original = MaterialResolver.resolveStyle(
                plains, VanillaMaterialTags.DEFAULT, 5L, Map.of());
        assertEquals("minecraft:stripped_birch_log",
                original.require(MaterialSlot.of("STRIPPEDA")).id());
        assertEquals("minecraft:stripped_dark_oak_log",
                original.require(MaterialSlot.of("STRIPPEDB")).id());
        assertEquals("minecraft:birch_stairs", original.stairs().id());
        assertEquals("minecraft:spruce_log", original.cornerPost().id());
        assertEquals("minecraft:dark_oak_planks", original.roof().id());
        assertEquals("minecraft:dark_oak_door", original.door().id());
        assertEquals("minecraft:stripped_oak_log", plains.materials().require(
                MaterialSlot.ATTIC_TRIM).pinned().id());
        String selected = MaterialResolver.chooseWood(5L, plains.woods());
        assertEquals("minecraft:" + selected + "_stairs", original.require(
                MaterialSlot.of("SOFA")).id());
        assertEquals("minecraft:" + selected + "_stairs", original.require(
                MaterialSlot.of("CHAIR")).id());
        assertEquals("minecraft:" + selected + "_slab", original.require(
                MaterialSlot.of("SOFA_SLAB")).id());

        MaterialPalette furnished = MaterialResolver.resolveStyle(plains,
                VanillaMaterialTags.DEFAULT, 5L, Map.of("furniture", "spruce"));
        assertEquals("minecraft:spruce_stairs", furnished.require(
                MaterialSlot.of("SOFA")).id());
        assertEquals("minecraft:spruce_slab", furnished.require(
                MaterialSlot.of("SOFA_SLAB")).id());
        assertEquals("minecraft:birch_stairs", furnished.stairs().id(),
                "a furniture override must not overwrite the birch accent");
        assertThrows(com.buildgen.config.ConfigException.class,
                () -> MaterialResolver.resolveStyle(plains, VanillaMaterialTags.DEFAULT, 5L,
                        Map.of("furniture", "not_a_wood")));
    }

    @Test
    void sharedWoodFamilyCoversAllShapesAndCompleteFallback() {
        MaterialRules rules = new PlainsStyleProfile().materials();
        MaterialFamilies.Family wood = rules.catalog().families().get("wood");
        assertEquals(Set.copyOf(WoodTypes.VANILLA_WOODS), wood.variants().keySet());
        for (String shape : List.of("LOG", "PLANKS", "STAIRS", "SLAB",
                "DOOR", "TRAPDOOR", "FENCE", "FENCE_GATE", "SIGN", "WALL_SIGN",
                "HANGING_SIGN", "WALL_HANGING_SIGN", "BUTTON", "PRESSURE_PLATE")) {
            assertEquals("minecraft:birch_" + shape.toLowerCase(java.util.Locale.ROOT),
                    wood.resolve("birch", shape, "default"));
        }
        assertEquals("minecraft:stripped_birch_log",
                wood.resolve("birch", "STRIPPED_LOG", "default"));
        assertEquals("minecraft:stripped_birch_wood",
                wood.resolve("birch", "STRIPPED_WOOD", "default"));
        assertEquals("minecraft:crimson_stem", wood.resolve("crimson", "LOG", "default"));
        assertEquals("minecraft:stripped_warped_hyphae",
                wood.resolve("warped", "STRIPPED_WOOD", "default"));
        assertEquals("minecraft:bamboo_block", wood.resolve("bamboo", "LOG", "default"));
        assertEquals("minecraft:oak_wood", wood.resolve("bamboo", "WOOD", "default"),
                "bamboo lacks a bark-all wood shape and must use the complete fallback");
    }

    @Test
    void incompleteStoneVariantsUseStoneBrickShapesOnlyWhereMissing() {
        StylePack plains = new PlainsStyleProfile();
        MaterialPalette cracked = MaterialResolver.resolveStyle(plains,
                VanillaMaterialTags.DEFAULT, 5L, Map.of("stone", "cracked_stone_bricks"));
        assertEquals("minecraft:cracked_stone_bricks", cracked.require(
                MaterialSlot.of("WALLB")).id());
        assertEquals("minecraft:stone_brick_stairs", cracked.require(
                MaterialSlot.CHIMNEY_STAIRS).id());
        assertEquals("minecraft:stone_brick_slab", cracked.require(
                MaterialSlot.CHIMNEY_SLAB).id());
        assertEquals("minecraft:stone_brick_wall", cracked.require(
                MaterialSlot.of("STONE_WALL")).id());

        MaterialPalette stone = MaterialResolver.resolveStyle(plains,
                VanillaMaterialTags.DEFAULT, 5L, Map.of("stone", "stone"));
        assertEquals("minecraft:stone", stone.require(MaterialSlot.of("WALLB")).id());
        assertEquals("minecraft:stone_stairs", stone.require(
                MaterialSlot.CHIMNEY_STAIRS).id());
        assertEquals("minecraft:stone_brick_wall", stone.require(
                MaterialSlot.of("STONE_WALL")).id(),
                "vanilla stone has stairs/slab but the missing wall falls back to stone bricks");
        assertThrows(com.buildgen.config.ConfigException.class,
                () -> MaterialResolver.resolveStyle(plains, VanillaMaterialTags.DEFAULT, 5L,
                        Map.of("stone", "no_such_stone")));
    }

    @Test
    void styleColorsRestrictSharedColoredListSlotsToOneChoicePerHouse() {
        MaterialRules base = new PlainsStyleProfile().materials();
        MaterialRules red = MaterialRules.merged(base.explicitSlots(), base.catalog(),
                Map.of("furniture", "oak"), base.allowedWoods(), "oak", List.of("red"));
        MaterialPalette palette = MaterialResolver.resolve(
                red.forWood("oak", Map.of()), afTags(), 7L, base.allowedWoods());
        assertEquals("another_furniture:red_sofa",
                palette.require(MaterialSlot.of("SOFA")).id());
        assertEquals(List.of("another_furniture:red_sofa"),
                ids(palette.randomCandidates(MaterialSlot.of("SOFA"))));
        assertFalse(palette.has(MaterialSlot.of("CURTAIN")),
                "red is allowed but the fake catalog has no red curtain");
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
