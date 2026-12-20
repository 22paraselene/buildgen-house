package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BlockSelector;
import com.buildgen.config.ColorTable;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.style.BlockCatalog;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.VanillaMaterialTags;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Block color classification, the per-group/unified color choice and the
 * whole-house color budget: only the 16 vanilla wool colors are counted and
 * restricted by the style list; wood tones are deterministic; extra mod colors
 * are always available and free.
 */
class ColorPlanTest {
    private static final ColorTable COLORS = ConfigLoader.loadBundledColors();

    private static final class FurnitureCatalog implements BlockCatalog {
        private final Map<String, List<String>> tags = new LinkedHashMap<>();

        FurnitureCatalog() {
            tags.put("another_furniture:sofas",
                    List.of("another_furniture:white_sofa", "another_furniture:red_sofa",
                            "another_furniture:blue_sofa"));
            tags.put("another_furniture:tables",
                    List.of("another_furniture:oak_table", "another_furniture:spruce_table",
                            "another_furniture:birch_table"));
            tags.put("another_furniture:curtains",
                    List.of("another_furniture:white_curtain",
                            "another_furniture:red_curtain"));
        }

        @Override
        public boolean available(String blockId) {
            return blockId.startsWith("minecraft:")
                    || blockId.startsWith("another_furniture:");
        }

        @Override
        public List<String> tagIds(String tag) {
            return tags.getOrDefault(tag, List.of());
        }
    }

    @Test
    void blockIdsClassifyIntoDyeAndWoodFamilies() {
        assertEquals(new ColorTable.Color("dye", "red"), COLORS.of("minecraft:red_wool"));
        assertEquals(new ColorTable.Color("dye", "red"), COLORS.of("minecraft:red_bed"));
        assertEquals(new ColorTable.Color("dye", "red"), COLORS.of("minecraft:red_terracotta"));
        assertEquals(new ColorTable.Color("dye", "light_blue"),
                COLORS.of("minecraft:light_blue_stained_glass_pane"));
        assertEquals(new ColorTable.Color("dye", "blue"), COLORS.of("minecraft:blue_wool"));
        assertEquals(new ColorTable.Color("dye", "white"),
                COLORS.of("another_furniture:white_sofa"));
        assertEquals(new ColorTable.Color("dye", "white"),
                COLORS.of("another_furniture:white_curtain"));
        assertEquals(new ColorTable.Color("wood", "oak"),
                COLORS.of("another_furniture:oak_table"));
        assertEquals(new ColorTable.Color("wood", "dark_oak"),
                COLORS.of("another_furniture:dark_oak_table"));
        assertEquals(new ColorTable.Color("wood", "oak"), COLORS.of("minecraft:oak_planks"));
        assertNull(COLORS.of("minecraft:scaffolding"));
        assertNull(COLORS.of("minecraft:barrel"));
        assertNull(COLORS.of("minecraft:stripped_oak_log"));
        assertNull(COLORS.of("minecraft:glass_pane"));
        assertEquals(16, ColorTable.VANILLA_COLORS.size());
        assertEquals(16, COLORS.colorsOf("dye").size());
        assertEquals(List.of("white", "orange", "magenta", "light_blue", "yellow", "lime",
                        "pink", "gray", "light_gray", "cyan", "purple", "blue", "brown",
                        "green", "red", "black"),
                ColorTable.VANILLA_COLORS);

        ColorTable custom = ConfigLoader.parseColors("""
                {"families":{"dye":["white","red"],"cloth":["linen","velvet"]},
                 "blocks":{"mod:lamp":"linen"}}""");
        assertEquals(new ColorTable.Color("cloth", "linen"), custom.of("mod:lamp"));
        assertEquals(new ColorTable.Color("cloth", "linen"), custom.of("mod:linen_chair"));
        assertEquals(new ColorTable.Color("dye", "red"), custom.of("minecraft:red_bed"));
        assertNull(custom.of("minecraft:blue_wool"), "override table replaces the built-in families");
        assertThrows(ConfigException.class,
                () -> ConfigLoader.parseColors("{\"blocks\":{\"a:b\":\"nope\"}}"));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseColors(
                "{\"families\":{\"a\":[\"red\"],\"b\":[\"red\"]}}"));
    }

    @Test
    void bundledStyleDefaultsAllowEveryDyeAndKeepItsFourWoodWhitelist() {
        PlainsStyleProfile plains = new PlainsStyleProfile();
        assertTrue(plains.colors().isEmpty(), "omitted style colors mean all colors");
        assertEquals(3, plains.maxColors(), "default per-building color cap");
        assertEquals(List.of("oak", "dark_oak", "spruce", "birch"), plains.woods(),
                "bundled plains whitelists its four directly specified woods; omitted wood in a "
                        + "loaded style means all eleven, while legacy ColorPlan keeps its own oak default");
    }

    @Test
    void styleColorsMayOnlyListTheSixteenVanillaWoolColors() {
        assertThrows(IllegalArgumentException.class,
                () -> new ColorPlan(COLORS, List.of("oak"), 2, 1L),
                "wood tones are never listed in style colors");
        assertThrows(IllegalArgumentException.class,
                () -> new ColorPlan(COLORS, List.of("coral"), 2, 1L));
        // The wood whitelist accepts only the eleven vanilla wood types; an
        // omitted/empty whitelist means oak only.
        assertThrows(IllegalArgumentException.class,
                () -> new ColorPlan(COLORS, List.of(), 2, 1L, List.of("stone")));
        assertThrows(IllegalArgumentException.class,
                () -> new ColorPlan(COLORS, List.of(), 2, 1L, List.of("oak", "coral")));
        ColorPlan defaultWood = new ColorPlan(COLORS, List.of(), 2, 1L, List.of());
        assertEquals(List.of("oak"), defaultWood.allowedWoods());
        assertEquals("oak", defaultWood.preferredWood());
        assertTrue(defaultWood.allowsWood("oak"));
        assertFalse(defaultWood.allowsWood("spruce"));
        ColorPlan spruceWood = new ColorPlan(COLORS, List.of(), 2, 1L, List.of("spruce"));
        assertEquals(List.of("spruce"), spruceWood.allowedWoods());
        assertEquals("spruce", spruceWood.preferredWood());
        assertTrue(spruceWood.allowsWood("spruce"));
        assertFalse(spruceWood.allowsWood("oak"));
        ColorPlan multiWood = new ColorPlan(COLORS, List.of(), 2, 1L,
                List.of("OAK", "spruce", "oak"));
        assertEquals(List.of("oak", "spruce"), multiWood.allowedWoods(),
                "wood names are normalized/deduplicated and keep whitelist order");
        assertEquals("oak", multiWood.preferredWood(), "the first whitelist wood is preferred");
        assertTrue(multiWood.allowsWood("spruce"));
        ColorPlan ok = new ColorPlan(COLORS, List.of("red", "light_blue"), 3, 1L);
        assertEquals(List.of("red", "light_blue"), ok.availableColors());
    }

    @Test
    void oneGroupUsesOneColorPerFamily() {
        ColorPlan plan = new ColorPlan(COLORS, List.of(), 3, 42L);
        plan.beginGroup();
        String dye = plan.useFamily("dye", List.of("red", "white", "blue"), 11L);
        assertNotNull(dye);
        assertTrue(Set.of("red", "white", "blue").contains(dye));
        assertEquals(dye, plan.useFamily("dye", List.of("red", "white", "blue"), 12L),
                "a second token of the same family in the same group reuses the color");
        assertNull(plan.useFamily("wood", List.of(), 13L), "no option colors means no color");
        String wood = plan.useFamily("wood", List.of("spruce", "oak"), 14L);
        assertEquals("oak", wood,
                "with the default oak whitelist oak wins even when spruce is first");
        assertEquals(Map.of("dye", dye, "wood", wood), plan.groupColors());
        plan.beginGroup();
        assertTrue(plan.groupColors().isEmpty(), "a new group starts with no family color");
    }

    @Test
    void woodTonesAreNotRandomizedAndNeverCount() {
        ColorPlan plan = new ColorPlan(COLORS, List.of("red"), 1, 42L);
        plan.beginGroup();
        String first = plan.useFamily("wood", List.of("spruce", "oak", "birch"), 1L);
        assertEquals("oak", first,
                "default oak whitelist wins over earlier non-allowed options, independent of seed");
        plan.beginGroup();
        assertEquals("oak", plan.useFamily("wood", List.of("spruce", "oak"), 2L));
        plan.beginGroup();
        assertEquals("oak", plan.useFamily("wood", List.of("oak", "spruce"), 3L),
                "each group takes its own first available wood option");
        assertTrue(plan.usedColors().isEmpty(),
                "wood tones are not counted toward maxColors and ignore style colors");
        // Within one group a wood token whose candidates do not contain the
        // group's wood color cannot use another wood color.
        plan.beginGroup();
        String groupWood = plan.useFamily("wood", List.of("oak"), 4L);
        assertEquals("oak", groupWood);
        assertEquals("oak", plan.useFamily("wood", List.of("spruce", "oak"), 5L),
                "same group reuses the chosen wood");

        // A spruce-only whitelist picks spruce from the same candidate lists and
        // rejects candidate lists that contain no allowed wood type.
        ColorPlan spruceOnly = new ColorPlan(COLORS, List.of("red"), 1, 42L,
                List.of("spruce"));
        spruceOnly.beginGroup();
        assertEquals("spruce", spruceOnly.useFamily("wood",
                List.of("spruce", "oak", "birch"), 1L));
        spruceOnly.beginGroup();
        assertEquals("spruce", spruceOnly.useFamily("wood", List.of("oak", "spruce"), 2L),
                "allowed wood wins even when it comes after a disallowed option");
        spruceOnly.beginGroup();
        assertNull(spruceOnly.useFamily("wood", List.of("oak", "birch"), 3L),
                "no allowed wood option means no wood color");
        assertFalse(spruceOnly.groupColors().containsKey("wood"));
        assertTrue(spruceOnly.usedColors().isEmpty());
        assertTrue(spruceOnly.preferredWood().equals("spruce"));

        // With several allowed woods the first allowed option in candidate order wins.
        ColorPlan oakOrSpruce = new ColorPlan(COLORS, List.of(), 3, 7L,
                List.of("oak", "spruce"));
        oakOrSpruce.beginGroup();
        assertEquals("spruce", oakOrSpruce.useFamily("wood",
                List.of("spruce", "oak"), 1L));
        oakOrSpruce.beginGroup();
        assertEquals("oak", oakOrSpruce.useFamily("wood", List.of("oak", "spruce"), 2L));
        oakOrSpruce.beginGroup();
        assertEquals("spruce", oakOrSpruce.useFamily("wood",
                List.of("birch", "spruce", "oak"), 3L));
    }

    @Test
    void houseBudgetCountsOnlyTheSixteenVanillaColors() {
        ColorPlan plan = new ColorPlan(COLORS, List.of(), 3, 42L);
        plan.beginGroup();
        String first = plan.useFamily("dye", ColorTable.DYE_COLORS, 11L);
        assertNotNull(first);
        plan.beginGroup();
        String wood = plan.useFamily("wood", ColorTable.WOOD_COLORS, 12L);
        assertEquals("oak", wood);
        assertEquals(1, plan.usedColors().size(),
                "the wood group does not consume a color slot: " + plan.usedColors());
        for (int i = 0; i < 30; i++) {
            plan.beginGroup();
            assertNotNull(plan.useFamily("dye", ColorTable.DYE_COLORS, 100L + i));
            assertNotNull(plan.useFamily("wood", ColorTable.WOOD_COLORS, 200L + i));
            assertTrue(plan.usedColors().size() <= 3,
                    "house colors must stay within maxColors: " + plan.usedColors());
        }
        assertEquals(3, plan.usedColors().size(),
                "three distinct vanilla colors are used before reuse");
        assertTrue(plan.usedColors().stream().allMatch(ColorTable::isVanilla),
                "only the 16 vanilla wool colors are counted: " + plan.usedColors());
        assertTrue(plan.usedColors().stream()
                .allMatch(color -> "dye".equals(COLORS.familyOf(color))));
    }

    @Test
    void styleListRestrictsVanillaColorsOnly() {
        ColorPlan restricted = new ColorPlan(COLORS, List.of("red", "white"), 2, 7L);
        restricted.beginGroup();
        String dye = restricted.useFamily("dye", ColorTable.DYE_COLORS, 1L);
        assertTrue(dye.equals("red") || dye.equals("white"), "only allowed vanilla colors: " + dye);
        String wood = restricted.useFamily("wood", List.of("spruce", "oak"), 2L);
        assertEquals("oak", wood,
                "wood ignores the style colors list and obeys the default oak whitelist");
        for (int i = 0; i < 20; i++) {
            restricted.beginGroup();
            String nextDye = restricted.useFamily("dye", ColorTable.DYE_COLORS, 10L + i);
            String nextWood = restricted.useFamily("wood", List.of("oak", "spruce"), 50L + i);
            assertTrue(nextDye.equals("red") || nextDye.equals("white"));
            assertEquals("oak", nextWood);
        }
        assertTrue(restricted.usedColors().stream()
                .allMatch(color -> List.of("red", "white").contains(color)));
        assertEquals(2, restricted.usedColors().size(),
                "the 2 allowed vanilla colors are both used before reuse");

        ColorPlan one = new ColorPlan(COLORS, List.of(), 1, 5L);
        one.beginGroup();
        assertNotNull(one.useFamily("dye", ColorTable.DYE_COLORS, 1L));
        assertNotNull(one.useFamily("wood", ColorTable.WOOD_COLORS, 2L),
                "wood is free even when the vanilla budget is full");
        one.beginGroup();
        assertNotNull(one.useFamily("dye", ColorTable.DYE_COLORS, 3L));
        assertEquals(1, one.usedColors().size(),
                "a full budget reuses the used vanilla color instead of adding a new one");
    }

    @Test
    void extraModColorsAreAlwaysAvailableAndNotCounted() {
        Map<String, List<String>> families = new LinkedHashMap<>(COLORS.families());
        List<String> dyeFamily = new ArrayList<>(COLORS.colorsOf("dye"));
        dyeFamily.add("coral");
        families.put("dye", dyeFamily);
        ColorTable extended = new ColorTable(families, Map.of());

        // A vanilla color that the style list excludes cannot be used, but the
        // extra mod color in the same family still can.
        ColorPlan blocked = new ColorPlan(extended, List.of("red"), 1, 11L);
        blocked.beginGroup();
        assertEquals("coral", blocked.useFamily("dye", List.of("white", "coral"), 1L),
                "extra mod colors bypass the style allowed list");
        assertTrue(blocked.usedColors().isEmpty(),
                "extra mod colors do not count toward maxColors");

        // With the vanilla budget full, the extra mod color is still usable.
        ColorPlan full = new ColorPlan(extended, List.of(), 1, 12L);
        full.beginGroup();
        assertEquals("red", full.useFamily("dye", List.of("red"), 1L));
        assertEquals(1, full.usedColors().size());
        full.beginGroup();
        assertEquals("coral", full.useFamily("dye", List.of("white", "coral"), 2L),
                "extra mod colors are always available even with a full vanilla budget");
        assertEquals(1, full.usedColors().size());
        // A vanilla color could still be chosen when budget allows; it counts.
        ColorPlan mixed = new ColorPlan(extended, List.of(), 3, 13L);
        mixed.beginGroup();
        String pick = mixed.useFamily("dye", List.of("red", "coral"), 3L);
        assertTrue(pick.equals("red") || pick.equals("coral"));
        if (pick.equals("red")) {
            assertEquals(Set.of("red"), mixed.usedColors());
        } else {
            assertTrue(mixed.usedColors().isEmpty());
        }
    }

    @Test
    void failedPlacementsRollColorsBack() {
        ColorPlan plan = new ColorPlan(COLORS, List.of(), 3, 9L);
        plan.beginGroup();
        String dye = plan.useFamily("dye", ColorTable.DYE_COLORS, 1L);
        assertNotNull(dye);
        ColorPlan.Snapshot snapshot = plan.snapshot();
        plan.beginGroup();
        assertNotNull(plan.useFamily("dye", ColorTable.DYE_COLORS, 2L));
        assertEquals(2, plan.usedColors().size());
        plan.restore(snapshot);
        assertEquals(1, plan.usedColors().size(), "rolled-back group must not consume the budget");
        assertTrue(plan.usedColors().contains(dye));
    }

    @Test
    void selectorsShareOneColorAcrossGlyphsAndKeepWoodDeterministic() {
        FurnitureCatalog catalog = new FurnitureCatalog();
        BlockSelector sofa = new BlockSelector(
                List.of(BlockSelector.Candidate.tag("another_furniture:sofas", 1)),
                "minecraft:birch_stairs");
        ColorPlan plan = new ColorPlan(COLORS, List.of(), 3, 123L);
        plan.beginGroup();
        String first = sofa.resolve(catalog, 1L, plan);
        String second = sofa.resolve(catalog, 2L, plan);
        assertNotNull(first);
        assertNotNull(second);
        assertTrue(first.endsWith("_sofa"));
        assertEquals(first, second,
                "different glyph seeds in one group pick the same colored block");
        assertEquals(plan.groupColors().get("dye"), COLORS.of(first).color());

        // A style that allows only red lets the red sofa win.
        ColorPlan redOnly = new ColorPlan(COLORS, List.of("red"), 1, 5L);
        redOnly.beginGroup();
        assertEquals("another_furniture:red_sofa",
                sofa.resolve(catalog, 3L, redOnly));

        // Wood candidates take the first available wood in candidate order: an
        // explicit oak id followed by the mod tag always yields oak.
        BlockSelector table = new BlockSelector(List.of(
                BlockSelector.Candidate.ids(List.of("another_furniture:oak_table"), 1),
                BlockSelector.Candidate.tag("another_furniture:tables", 1)),
                "minecraft:scaffolding");
        ColorPlan mixed = new ColorPlan(COLORS, List.of(), 3, 17L);
        mixed.beginGroup();
        String tableBlock = table.resolve(catalog, 7L, mixed);
        assertEquals("another_furniture:oak_table", tableBlock);
        String sofaBlock = sofa.resolve(catalog, 8L, mixed);
        assertNotNull(sofaBlock);
        assertTrue(sofaBlock.endsWith("_sofa"));
        assertEquals(1, mixed.usedColors().size(),
                "only the dye color counts; oak is a free, deterministic wood tone");

        // Vanilla catalog: the mod tags are empty and the colored fallback is
        // remapped to the default allowed oak wood, not restricted by style colors.
        ColorPlan redStyle = new ColorPlan(COLORS, List.of("red"), 1, 6L);
        redStyle.beginGroup();
        assertEquals("minecraft:oak_stairs",
                sofa.resolve(VanillaMaterialTags.DEFAULT, 4L, redStyle));
        assertTrue(redStyle.usedColors().isEmpty(),
                "a colored wood fallback is not counted as a vanilla color");

        // A spruce-only whitelist filters non-spruce wood candidates and remaps
        // a birch wood fallback to spruce.
        ColorPlan spruceOnly = new ColorPlan(COLORS, List.of(), 3, 6L, List.of("spruce"));
        spruceOnly.beginGroup();
        assertEquals("another_furniture:spruce_table",
                table.resolve(catalog, 7L, spruceOnly),
                "non-allowed wood candidates are filtered out before selection");
        assertTrue(spruceOnly.usedColors().isEmpty());
        assertEquals("minecraft:spruce_stairs",
                sofa.resolve(VanillaMaterialTags.DEFAULT, 4L, spruceOnly),
                "a disallowed wood fallback is remapped to the preferred allowed wood");
        assertEquals("minecraft:spruce_stairs",
                BlockSelector.fallbackOnly("minecraft:birch_stairs")
                        .resolve(catalog, 1L, spruceOnly),
                "wood fallback remap covers pure fallback selectors too");
        assertEquals("another_furniture:spruce_table",
                BlockSelector.fallbackOnly("another_furniture:birch_table")
                        .resolve(catalog, 1L, spruceOnly),
                "mod wood fallback ids are remapped by the same wood word");
        // The preferred wood remap is applied even when the fallback itself is
        // oak (default whitelist) or a non-allowed wood.
        ColorPlan oakOnly = new ColorPlan(COLORS, List.of(), 3, 6L);
        oakOnly.beginGroup();
        assertEquals("minecraft:oak_stairs",
                BlockSelector.fallbackOnly("minecraft:birch_stairs")
                        .resolve(catalog, 1L, oakOnly));
        ColorPlan birchOnly = new ColorPlan(COLORS, List.of(), 3, 6L, List.of("birch"));
        birchOnly.beginGroup();
        assertEquals("minecraft:birch_stairs",
                BlockSelector.fallbackOnly("minecraft:birch_stairs")
                        .resolve(catalog, 1L, birchOnly),
                "a fallback already on an allowed wood stays unchanged");

        // Wood candidates outside the whitelist are ignored: a colored option
        // that cannot be used degrades to an uncolored candidate or the fallback.
        BlockSelector tableAndStone = new BlockSelector(List.of(
                BlockSelector.Candidate.ids(List.of(
                        "another_furniture:spruce_table", "minecraft:stone"), 1)),
                "minecraft:oak_stairs");
        ColorPlan plainOak = new ColorPlan(COLORS, List.of(), 3, 1L);
        plainOak.beginGroup();
        assertEquals("minecraft:stone", tableAndStone.resolve(catalog, 1L, plainOak),
                "a disallowed wood candidate is ignored in favour of an uncolored option");
        ColorPlan sprucePlan = new ColorPlan(COLORS, List.of(), 3, 1L, List.of("spruce"));
        sprucePlan.beginGroup();
        assertEquals("another_furniture:spruce_table",
                tableAndStone.resolve(catalog, 1L, sprucePlan),
                "the allowed wood candidate survives when the whitelist matches");
        BlockSelector woodOnly = new BlockSelector(List.of(
                BlockSelector.Candidate.ids(List.of("another_furniture:birch_table"), 1)),
                "minecraft:cherry_stairs");
        ColorPlan cherryPlan = new ColorPlan(COLORS, List.of(), 3, 1L, List.of("cherry"));
        cherryPlan.beginGroup();
        assertEquals("minecraft:cherry_stairs",
                woodOnly.resolve(catalog, 1L, cherryPlan),
                "no allowed colored candidate degrades to the remapped fallback");

        // Uncolored candidates are untouched by the color logic.
        BlockSelector stone = new BlockSelector(
                List.of(BlockSelector.Candidate.ids(List.of("minecraft:stone"), 1)), null);
        ColorPlan plain = new ColorPlan(COLORS, List.of("red"), 1, 1L);
        plain.beginGroup();
        assertEquals("minecraft:stone", stone.resolve(catalog, 1L, plain));
        // The unmanaged overload keeps the old seed behavior.
        assertNotNull(sofa.resolve(catalog, 1L));
    }
}
