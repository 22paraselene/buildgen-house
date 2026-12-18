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

/**
 * List material mode: every available explicit id and every candidate of every
 * listed tag are pooled, one block is picked per slot for the whole building,
 * and only an empty pool falls back (or leaves a fallback-less custom slot
 * absent). Ordered tag/family rules keep their first-non-empty tag behaviour.
 */
class MaterialListResolverTest {

    private static final BlockSpec FALLBACK = BlockSpec.of("minecraft:cobblestone");

    private static final MaterialSlot SEAT = MaterialSlot.of("LIST_SLOT");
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

    /** Catalog with an explicit availability set and explicit tag tables. */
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
                    "mod:red_sofa", "mod:blue_sofa", "mod:oak_chair", "mod:spruce_chair",
                    "mod:oak_table", "mod:spruce_table", "mod:white_curtain"),
            Map.of(
                    "mod:sofas", List.of("mod:red_sofa", "mod:blue_sofa"),
                    "mod:chairs", List.of("mod:oak_chair", "mod:spruce_chair"),
                    "mod:tables", List.of("mod:oak_table", "mod:spruce_table"),
                    "mod:curtains", List.of("mod:white_curtain")));

    @Test
    void listPoolUnionsAvailableIdsAndEveryListedTagAndPicksOnePerBuilding() {
        MaterialRules rules = rulesWith(SEAT, SlotRule.list(
                List.of("minecraft:oak_stairs", "mod:missing"),
                List.of("mod:sofas", "mod:chairs"),
                FALLBACK));
        // The default oak whitelist filters out the spruce chair candidate;
        // non-wood sofas and the oak stair id stay in the pool.
        Set<String> expected = Set.of("minecraft:oak_stairs", "mod:red_sofa", "mod:blue_sofa",
                "mod:oak_chair");
        Set<String> seen = new LinkedHashSet<>();
        for (long seed = 0; seed < 100; seed++) {
            MaterialPalette once = MaterialResolver.resolve(rules, CATALOG, seed);
            MaterialPalette twice = MaterialResolver.resolve(rules, CATALOG, seed);
            String id = once.require(SEAT).id();
            assertEquals(id, twice.require(SEAT).id(),
                    "the same seed must always resolve the same pick");
            assertEquals("list", once.source(SEAT));
            assertTrue(expected.contains(id),
                    "seed " + seed + " picked a block outside the pool: " + id);
            seen.add(id);
        }
        assertEquals(expected, seen,
                "available ids and the candidates of every listed tag all enter the pool");
        // Every slot resolves to one block per palette: repeated lookups stay the same.
        MaterialPalette stable = MaterialResolver.resolve(rules, CATALOG, 3L);
        assertEquals(stable.require(SEAT), stable.require(SEAT));
    }

    @Test
    void listPoolsEveryTagWhileOrderedTagModeStopsAtTheFirstNonEmptyTag() {
        // List mode: both tags are non-empty, so chairs are also candidates.
        MaterialRules listRules = rulesWith(SEAT, SlotRule.list(
                List.of("mod:missing"), List.of("mod:sofas", "mod:chairs"), FALLBACK));
        Set<String> listed = new LinkedHashSet<>();
        for (long seed = 0; seed < 100; seed++) {
            MaterialPalette palette = MaterialResolver.resolve(listRules, CATALOG, seed);
            assertEquals("list", palette.source(SEAT));
            listed.add(palette.require(SEAT).id());
        }
        assertEquals(Set.of("mod:red_sofa", "mod:blue_sofa",
                "mod:oak_chair"), listed,
                "a list rule pools all listed tags instead of stopping at the first "
                        + "(the default oak whitelist keeps only the oak chair)");

        // Ordered tag mode: only the first non-empty tag supplies candidates.
        MaterialRules tagRules = rulesWith(SEAT, SlotRule.tagged(
                List.of("mod:empty_tag", "mod:sofas", "mod:chairs"), FALLBACK));
        Set<String> chained = new LinkedHashSet<>();
        for (long seed = 0; seed < 100; seed++) {
            MaterialPalette palette = MaterialResolver.resolve(tagRules, CATALOG, seed);
            assertEquals("tag:mod:sofas", palette.source(SEAT),
                    "tag mode walks the chain and stops at the first non-empty tag");
            chained.add(palette.require(SEAT).id());
        }
        assertEquals(Set.of("mod:red_sofa", "mod:blue_sofa"), chained,
                "later tags never contribute to the tag/family chain");
        assertFalse(SlotRule.tagged(List.of("mod:sofas"), FALLBACK).list());
        assertFalse(SlotRule.family("seats", List.of("mod:sofas"), FALLBACK).list());
    }

    @Test
    void listFallsBackOnlyWhenTheWholePoolIsEmpty() {
        // All ids unavailable and all tags empty → fallback.
        MaterialRules empty = rulesWith(SEAT, SlotRule.list(
                List.of("mod:missing", "minecraft:absent"),
                List.of("mod:missing_tag", "minecraft:absent_tag"), FALLBACK));
        for (long seed = 0; seed < 8; seed++) {
            MaterialPalette palette = MaterialResolver.resolve(empty, CATALOG, seed);
            assertEquals(FALLBACK, palette.require(SEAT), "seed " + seed);
            assertEquals("fallback", palette.source(SEAT));
        }
        // Unavailable ids do not force the fallback while a tag still has candidates.
        MaterialRules tagPool = rulesWith(SEAT, SlotRule.list(
                List.of("mod:missing"), List.of("mod:missing_tag", "mod:tables"), FALLBACK));
        Set<String> tables = new LinkedHashSet<>();
        for (long seed = 0; seed < 100; seed++) {
            MaterialPalette palette = MaterialResolver.resolve(tagPool, CATALOG, seed);
            assertEquals("list", palette.source(SEAT));
            assertFalse(palette.require(SEAT).equals(FALLBACK));
            tables.add(palette.require(SEAT).id());
        }
        assertEquals(Set.of("mod:oak_table"), tables,
                "the default oak whitelist filters the spruce table candidate");
        // A list rule with only an explicit id works too (no tags at all).
        MaterialRules idsOnly = rulesWith(SEAT, SlotRule.list(
                List.of("minecraft:oak_stairs"), List.of(), FALLBACK));
        MaterialPalette picked = MaterialResolver.resolve(idsOnly, CATALOG, 5L);
        assertEquals("minecraft:oak_stairs", picked.require(SEAT).id());
        assertEquals("list", picked.source(SEAT));
    }

    @Test
    void listWithoutFallbackLeavesAMissingCustomSlotAbsent() {
        MaterialRules rules = rulesWith(CURTAIN, SlotRule.list(
                List.of("mod:missing_curtain"), List.of("mod:curtains"), null));
        MaterialPalette absent = MaterialResolver.resolve(
                rules, VanillaMaterialTags.DEFAULT, 4L);
        assertFalse(absent.has(CURTAIN), "empty pool + no fallback → slot absent");
        assertNull(absent.find(CURTAIN));
        assertNull(absent.source(CURTAIN));
        assertThrows(IllegalArgumentException.class, () -> absent.require(CURTAIN));
        assertTrue(absent.has(MaterialSlot.WALL), "standard slots still resolve");
        assertFalse(absent.blocks().containsKey(CURTAIN));

        MaterialPalette present = MaterialResolver.resolve(rules, CATALOG, 4L);
        assertTrue(present.has(CURTAIN));
        assertEquals("mod:white_curtain", present.require(CURTAIN).id());
        assertEquals("list", present.source(CURTAIN));
        assertTrue(present.blocks().containsKey(CURTAIN));
    }

    @Test
    void absentStandardSlotFailsPaletteConstruction() {
        Map<MaterialSlot, SlotRule> rules = pinnedDefaults();
        rules.put(MaterialSlot.DOOR, SlotRule.list(
                List.of("mod:missing_door"), List.of(), null));
        assertThrows(IllegalArgumentException.class,
                () -> MaterialResolver.resolve(MaterialRules.of(rules), CATALOG, 0L),
                "only custom slots may be absent; a standard slot must resolve");

        // The same missing candidate source is fine once it carries a fallback.
        rules.put(MaterialSlot.DOOR, SlotRule.list(
                List.of("mod:missing_door"), List.of(), BlockSpec.of("minecraft:oak_door")));
        MaterialPalette palette = MaterialResolver.resolve(MaterialRules.of(rules), CATALOG, 0L);
        assertEquals("minecraft:oak_door", palette.door().id());
        assertEquals("fallback", palette.source(MaterialSlot.DOOR));
    }

    @Test
    void idsUseTheCatalogAvailabilityThroughBlockCandidates() {
        assertEquals(List.of(BlockSpec.of("minecraft:stone")),
                VanillaMaterialTags.DEFAULT.blockCandidates("minecraft:stone"));
        assertEquals(List.of(), VanillaMaterialTags.DEFAULT.blockCandidates(" "));
        assertEquals(List.of(), VanillaMaterialTags.DEFAULT.blockCandidates(null));
        BlockCatalog oneBlock = new SetCatalog(Set.of("minecraft:stone"), Map.of());
        assertEquals(List.of(BlockSpec.of("minecraft:stone")),
                oneBlock.blockCandidates("minecraft:stone"));
        assertEquals(List.of(), oneBlock.blockCandidates("mod:anything"),
                "an unavailable id contributes no candidate");
        MaterialTags open = tag -> List.of();
        assertEquals(List.of(BlockSpec.of("mod:anything")),
                open.blockCandidates("mod:anything"),
                "the plain MaterialTags default accepts any non-blank id");
        assertEquals(List.of(), open.blockCandidates(" "));
    }

    @Test
    void slotRuleListFlagAndValidation() {
        SlotRule list = SlotRule.list(List.of("a:b"), List.of("mod:tag"), FALLBACK);
        assertTrue(list.list());
        assertTrue(list.isIdDriven());
        assertTrue(list.isTagDriven());
        assertNull(list.pinned());
        assertNull(list.family());
        assertFalse(SlotRule.tagged(List.of("mod:tag"), FALLBACK).list());
        assertFalse(SlotRule.family("fam", List.of("mod:tag"), FALLBACK).list());
        assertFalse(SlotRule.pinned(BlockSpec.of("minecraft:stone")).list());
        assertFalse(SlotRule.weighted(
                Map.of(BlockSpec.of("minecraft:stone"), 100), FALLBACK).list());
        SlotRule tagOnly = SlotRule.list(List.of(), List.of("mod:sofas"), null);
        assertTrue(tagOnly.list());
        assertTrue(tagOnly.ids().isEmpty());
        assertNull(tagOnly.fallback());

        SlotRule extensionSlot = SlotRule.list(List.of(), List.of(), FALLBACK);
        assertTrue(extensionSlot.list());
        assertTrue(extensionSlot.ids().isEmpty());
        assertTrue(extensionSlot.tags().isEmpty());
        assertEquals(FALLBACK, extensionSlot.fallback(),
                "an empty extension pool may resolve only through its vanilla fallback");
        assertThrows(IllegalArgumentException.class,
                () -> SlotRule.list(List.of(), List.of(), null),
                "an empty list pool without a fallback is still invalid");
        assertThrows(IllegalArgumentException.class,
                () -> SlotRule.list(List.of(" "), List.of(), FALLBACK));
        assertThrows(IllegalArgumentException.class,
                () -> SlotRule.list(List.of("a:b"), List.of(" "), null));
        assertThrows(IllegalArgumentException.class,
                () -> new SlotRule(null, List.of("a:b"), List.of(), null, Map.of(), null, false),
                "explicit ids require list mode");
        assertThrows(IllegalArgumentException.class,
                () -> new SlotRule(null, List.of("a:b"), List.of("mod:tag"), "fam",
                        Map.of(), null, true),
                "a list rule cannot join a family");
        assertThrows(IllegalArgumentException.class,
                () -> new SlotRule(null, List.of(), List.of(), null, Map.of(), null, true));
        assertThrows(IllegalArgumentException.class,
                () -> SlotRule.family("fam", List.of(), FALLBACK));
    }

    // -------------------------------------------------------- bundled slots

    /** Fake catalog with Another Furniture tags and vanilla tags from the static table. */
    private static final class FurnitureCatalog implements BlockCatalog {
        @Override
        public boolean available(String blockId) {
            return blockId.startsWith("minecraft:")
                    || blockId.startsWith("another_furniture:");
        }

        @Override
        public List<String> tagIds(String tag) {
            if (tag.startsWith("minecraft:")) {
                return VanillaMaterialTags.DEFAULT.tagIds(tag);
            }
            return switch (tag) {
                case "another_furniture:sofas" -> List.of(
                        "another_furniture:white_sofa", "another_furniture:red_sofa");
                case "another_furniture:chairs" -> List.of("another_furniture:oak_chair");
                case "another_furniture:tables" -> List.of(
                        "another_furniture:oak_table", "another_furniture:spruce_table");
                case "another_furniture:drawers" -> List.of("another_furniture:oak_drawer");
                case "another_furniture:curtains" -> List.of("another_furniture:white_curtain");
                default -> List.of();
            };
        }
    }

    @Test
    void bundledFurnitureSlotsResolveAgainstAFAndVanillaCatalogs() {
        StylePack pack = ConfigLoader.loadBundledStylePack("plains");

        // Vanilla catalog: every fallback slot lands on its vanilla fallback and
        // the curtain slot (no fallback) is absent.
        MaterialPalette vanilla = MaterialResolver.resolve(
                pack, VanillaMaterialTags.DEFAULT, 11L);
        assertEquals("minecraft:oak_stairs", vanilla.require(MaterialSlot.of("SOFA")).id());
        assertEquals("fallback", vanilla.source(MaterialSlot.of("SOFA")));
        assertEquals("minecraft:oak_stairs", vanilla.require(MaterialSlot.of("CHAIR")).id());
        assertEquals("fallback", vanilla.source(MaterialSlot.of("CHAIR")));
        assertEquals("minecraft:scaffolding", vanilla.require(MaterialSlot.of("TABLE")).id());
        assertEquals("fallback", vanilla.source(MaterialSlot.of("TABLE")));
        assertEquals("minecraft:barrel", vanilla.require(MaterialSlot.of("NIGHTSTAND")).id());
        assertEquals("fallback", vanilla.source(MaterialSlot.of("NIGHTSTAND")));
        assertEquals("minecraft:oak_slab", vanilla.require(MaterialSlot.of("SOFA_SLAB")).id());
        assertEquals("list", vanilla.source(MaterialSlot.of("SOFA_SLAB")),
                "SOFA_SLAB is a list rule over wooden_slabs filtered to oak");
        assertEquals("minecraft:barrel", vanilla.require(MaterialSlot.of("CABINET")).id());
        assertEquals("list", vanilla.source(MaterialSlot.of("CABINET")),
                "CABINET pools barrel as an explicit id, so vanilla keeps a [barrel] list pool");
        assertTrue(Set.of("minecraft:air", "minecraft:barrel").contains(
                vanilla.require(MaterialSlot.of("WALLCABINET")).id()),
                "WALLCABINET picks air or barrel from its vanilla ids pool");
        assertEquals("list", vanilla.source(MaterialSlot.of("WALLCABINET")));
        assertTrue(Set.of("minecraft:barrel", "minecraft:cauldron").contains(
                vanilla.require(MaterialSlot.of("CUPBOARD")).id()),
                "CUPBOARD picks barrel or cauldron from its vanilla ids pool");
        assertEquals("list", vanilla.source(MaterialSlot.of("CUPBOARD")));
        assertEquals("minecraft:barrel", vanilla.require(MaterialSlot.of("CABINET_TABLE")).id());
        assertEquals("fallback", vanilla.source(MaterialSlot.of("CABINET_TABLE")));
        assertEquals("minecraft:spruce_trapdoor",
                vanilla.require(MaterialSlot.of("WARDROBE_PANEL")).id(),
                "the empty panel extension pool starts on its warm-spruce trapdoor fallback");
        assertEquals("fallback", vanilla.source(MaterialSlot.of("WARDROBE_PANEL")));
        assertEquals("list", vanilla.source(MaterialSlot.of("BOOKSHELF")));
        assertTrue(Set.of("minecraft:bookshelf", "minecraft:chiseled_bookshelf").contains(
                vanilla.require(MaterialSlot.of("BOOKSHELF")).id()));
        // BED is a list rule whose tag is a vanilla tag, so it picks a bed.
        assertEquals("list", vanilla.source(MaterialSlot.of("BED")));
        String vanillaBed = vanilla.require(MaterialSlot.of("BED")).id();
        assertTrue(vanillaBed.startsWith("minecraft:") && vanillaBed.endsWith("_bed"),
                vanillaBed);
        assertFalse(vanilla.has(MaterialSlot.of("CURTAIN")));
        assertNull(vanilla.find(MaterialSlot.of("CURTAIN")));
        assertThrows(IllegalArgumentException.class,
                () -> vanilla.require(MaterialSlot.of("CURTAIN")));

        // Another Furniture catalog: the list slots pick mod blocks from their
        // tags; the seed selects one block per slot for the whole building.
        BlockCatalog af = new FurnitureCatalog();
        Set<String> sofas = new LinkedHashSet<>();
        Set<String> tables = new LinkedHashSet<>();
        Set<String> beds = new LinkedHashSet<>();
        Set<String> cabinets = new LinkedHashSet<>();
        Set<String> wallCabinets = new LinkedHashSet<>();
        Set<String> cupboards = new LinkedHashSet<>();
        for (long seed = 0; seed < 100; seed++) {
            MaterialPalette palette = MaterialResolver.resolve(pack, af, seed);
            MaterialPalette again = MaterialResolver.resolve(pack, af, seed);
            assertEquals(palette.require(MaterialSlot.of("SOFA")),
                    again.require(MaterialSlot.of("SOFA")), "seed " + seed);
            String sofa = palette.require(MaterialSlot.of("SOFA")).id();
            assertTrue(sofa.startsWith("another_furniture:") && sofa.endsWith("_sofa"), sofa);
            assertEquals("list", palette.source(MaterialSlot.of("SOFA")));
            sofas.add(sofa);
            assertEquals("another_furniture:oak_chair",
                    palette.require(MaterialSlot.of("CHAIR")).id());
            assertEquals("list", palette.source(MaterialSlot.of("CHAIR")));
            String table = palette.require(MaterialSlot.of("TABLE")).id();
            assertEquals("another_furniture:oak_table", table,
                    "default oak filters the spruce table candidate out of the list pool");
            assertEquals("list", palette.source(MaterialSlot.of("TABLE")));
            tables.add(table);
            assertEquals("another_furniture:oak_drawer",
                    palette.require(MaterialSlot.of("NIGHTSTAND")).id());
            assertEquals("list", palette.source(MaterialSlot.of("NIGHTSTAND")));
            String cabinet = palette.require(MaterialSlot.of("CABINET")).id();
            assertTrue(Set.of("another_furniture:oak_drawer",
                            "another_furniture:oak_table", "minecraft:barrel").contains(cabinet),
                    "seed " + seed + " CABINET " + cabinet);
            assertEquals("list", palette.source(MaterialSlot.of("CABINET")));
            cabinets.add(cabinet);
            String wallCabinet = palette.require(MaterialSlot.of("WALLCABINET")).id();
            assertTrue(Set.of("another_furniture:oak_drawer", "minecraft:air",
                            "minecraft:barrel").contains(wallCabinet),
                    "seed " + seed + " WALLCABINET " + wallCabinet);
            assertEquals("list", palette.source(MaterialSlot.of("WALLCABINET")));
            wallCabinets.add(wallCabinet);
            String cupboard = palette.require(MaterialSlot.of("CUPBOARD")).id();
            assertTrue(Set.of("minecraft:barrel", "minecraft:cauldron").contains(cupboard),
                    "seed " + seed + " CUPBOARD " + cupboard);
            assertEquals("list", palette.source(MaterialSlot.of("CUPBOARD")));
            cupboards.add(cupboard);
            assertEquals("another_furniture:oak_table",
                    palette.require(MaterialSlot.of("CABINET_TABLE")).id());
            assertEquals("list", palette.source(MaterialSlot.of("CABINET_TABLE")));
            assertTrue(Set.of("minecraft:bookshelf", "minecraft:chiseled_bookshelf")
                            .contains(palette.require(MaterialSlot.of("BOOKSHELF")).id()),
                    "the AF catalog has no shelves tag in this fake, so BOOKSHELF uses vanilla");
            assertEquals("another_furniture:white_curtain",
                    palette.require(MaterialSlot.of("CURTAIN")).id());
            assertEquals("list", palette.source(MaterialSlot.of("CURTAIN")));
            assertEquals("minecraft:oak_slab",
                    palette.require(MaterialSlot.of("SOFA_SLAB")).id());
            assertEquals("list", palette.source(MaterialSlot.of("SOFA_SLAB")));
            String bed = palette.require(MaterialSlot.of("BED")).id();
            assertEquals("list", palette.source(MaterialSlot.of("BED")));
            assertTrue(bed.startsWith("minecraft:") && bed.endsWith("_bed"), bed);
            beds.add(bed);
        }
        assertEquals(Set.of("another_furniture:white_sofa", "another_furniture:red_sofa"),
                sofas, "both sofa candidates are reachable across seeds");
        assertEquals(Set.of("another_furniture:oak_table"), tables,
                "with the default oak whitelist only the oak table candidate is reachable");
        assertEquals(Set.of("minecraft:barrel"), cabinets,
                "this fake catalog has no FD cabinet tag, so CABINET falls back to barrel");
        assertEquals(Set.of("another_furniture:oak_drawer", "minecraft:air",
                        "minecraft:barrel"), wallCabinets,
                "WALLCABINET reaches its drawer, air and barrel candidates");
        assertEquals(Set.of("minecraft:barrel", "minecraft:cauldron"), cupboards,
                "CUPBOARD reaches barrel and cauldron without AF shelves in this fake");
        assertEquals(16, beds.size(), "the vanilla bed tag offers all sixteen beds");
    }
}
