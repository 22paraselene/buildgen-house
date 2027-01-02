package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.SlotRule;
import com.buildgen.style.StylePack;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Rectangular blacksmith annex bitten by the host: full rectangle minus host
 * footprint, complete rectangular roof/eave except bites, entry distance,
 * 2F roof takeover / column piercing, furniture auto-fit with two clearance
 * rows, smelter priority and glyph templates.
 */
class ShackBlacksmithTest {
    private static final List<String> FIXTURES = List.of("anvil", "forging_furnace",
            "smelting_furnace", "smithing_table");
    private static final long[] GENERATED = {0, 2, 5, 100, 3, 4, 6, 11, 12, 29, 104, 109};

    private static GenerationContext context(long seed) {
        return new GenerationContext("residential", "plains", seed, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile());
    }

    private record Placed(int x, int y, int z, BlockSpec state, String owner, int priority) {
    }

    private record Built(HouseGenerator.HouseAssembly assembly, int floorY, ShackPlan plan,
            List<Placed> all, List<Placed> placed, Map<String, List<Placed>> byOwner) {
    }

    private static long key(int x, int z) {
        return CellSet.columnKey(x, z);
    }

    private static int xOf(long key) {
        return (int) (key >> 32);
    }

    private static int zOf(long key) {
        return (int) key;
    }

    private static boolean shackOwner(String owner) {
        return owner.startsWith(ShackComponent.OWNER);
    }

    private static Built build(long seed) {
        return build(context(seed));
    }

    private static Built buildBlacksmith(long seed) {
        BuildingConfig config = BuildingBlueprintRegistry.configFor("blacksmith");
        return build(new GenerationContext("blacksmith", config.category(), config.styleId(),
                seed, new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
    }

    private static Built build(GenerationContext context) {
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
        int floorY = assembly.ground().floor().floorY();
        ShackPlan plan = ShackComponent.lastPlanned().orElse(null);
        List<Placed> all = new ArrayList<>();
        for (BlockIntent intent : assembly.plan().localIntents()) {
            all.add(new Placed(intent.pos().right(), intent.pos().y() + floorY,
                    intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET, intent.state(),
                    intent.owner(), intent.priority()));
        }
        List<Placed> placed = all.stream().filter(p -> shackOwner(p.owner())).toList();
        Map<String, List<Placed>> byOwner = new TreeMap<>();
        for (Placed p : placed) {
            byOwner.computeIfAbsent(p.owner(), ignored -> new ArrayList<>()).add(p);
        }
        return new Built(assembly, floorY, plan, all, placed, byOwner);
    }

    private static List<Placed> owner(Built built, String id) {
        return built.byOwner().getOrDefault(ShackComponent.FURNITURE_OWNER + id, List.of());
    }

    /**
     * Roof open columns: exact upper-room projection plus genuine 2F structure
     * columns (upper walls/slab/corner posts, chimneys). Ground-floor gable
     * corner posts ("corner.post" at y+5), overhang support_posts braces, roof
     * eaves and exterior lights are deliberately NOT footprint: the canopy
     * covers them, while upper support tokens above y+5 pierce it.
     */
    private static Set<Long> roofBite(Built built) {
        Set<Long> out = new HashSet<>();
        built.assembly().upper().ifPresent(upper -> {
            for (CellSet.Cell cell : HouseBlockPlanner.upperFloorColumns(upper)) {
                out.add(key(cell.x(), cell.z()));
            }
        });
        for (Placed p : built.all()) {
            if (shackOwner(p.owner()) || p.y() < built.floorY() + 5) {
                continue;
            }
            String o = p.owner();
            boolean pierces = o.startsWith("component.chimney")
                    || o.startsWith("corner.post.upper")
                    || o.startsWith("floor.upper")
                    || (o.equals("wall") && p.y() >= built.floorY() + 6)
                    || o.startsWith("component.stair_rooms");
            if (pierces) {
                out.add(key(p.x(), p.z()));
            }
        }
        return out;
    }

    /**
     * Host main-roof/ceiling/corner/eave columns at the exact canopy row that
     * are not allowed 2F/penetration holes: the shack roof must leave them to
     * the host instead of overwriting them. support_posts y+5 is the one
     * allowed cover/pierce case.
     */
    private static Set<Long> protectedRoofCols(Built built) {
        Set<Long> out = new HashSet<>();
        Set<Long> upper = roofBite(built);
        for (Placed p : built.all()) {
            if (shackOwner(p.owner()) || p.y() != built.floorY() + 5
                    || p.owner().startsWith("component.support_posts")) {
                continue;
            }
            long k = key(p.x(), p.z());
            if (!upper.contains(k)) {
                out.add(k);
            }
        }
        return out;
    }

    private static Set<Long> roofOpen(Built built) {
        Set<Long> out = new HashSet<>(roofBite(built));
        out.addAll(protectedRoofCols(built));
        return out;
    }

    private static Set<Long> eaveBlocked(Built built) {
        Set<Long> out = doorAbove4(built);
        Set<Long> upper = roofBite(built);
        for (Placed p : built.all()) {
            if (shackOwner(p.owner()) || p.y() != built.floorY() + 4) {
                continue;
            }
            long k = key(p.x(), p.z());
            if (!upper.contains(k)) {
                out.add(k);
            }
        }
        return out;
    }

    private static Set<Long> doorAbove4(Built built) {
        Set<Long> out = new HashSet<>();
        for (Placed p : built.all()) {
            if (!shackOwner(p.owner()) && p.y() >= built.floorY() + 4
                    && p.owner().startsWith("door.")) {
                out.add(key(p.x(), p.z()));
            }
        }
        return out;
    }

    private static Set<Long> positions(List<Placed> cells) {
        Set<Long> out = new HashSet<>();
        for (Placed p : cells) {
            out.add(key(p.x(), p.z()));
        }
        return out;
    }

    private static Set<Long> keys(CellSet cells) {
        Set<Long> out = new HashSet<>();
        for (CellSet.Cell cell : cells) {
            out.add(key(cell.x(), cell.z()));
        }
        return out;
    }

    private static long arrowGlyphCount(ComponentProfile profile) {
        long count = 0;
        for (String row : profile.widths().get(0).sections().stream()
                .flatMap(s -> s.grid().stream()).toList()) {
            for (char glyph : row.toCharArray()) {
                if ("↑↓←→⇑⇒⇐".indexOf(glyph) >= 0 || glyph == '⇓') {
                    count++;
                }
            }
        }
        return count;
    }

    // ---------------------------------------------------------------- configs

    @Test
    void shackTemplatesAreWallBaselineWithTwoTrailingAirRowsAndGlyphStairs() {
        StylePack pack = ConfigLoader.loadBundledStylePack("plains");
        Map<String, int[]> expected = Map.of(
                "anvil", new int[]{4, 3, 1, 5},
                "forging_furnace", new int[]{4, 4, 3, 6},
                "smelting_furnace", new int[]{3, 3, 7, 5},
                "smithing_table", new int[]{2, 1, 1, 3});
        List<ShackComponent.FurniturePiece> pieces = ShackComponent.pieces(pack, FIXTURES);
        assertEquals(Set.copyOf(FIXTURES), pieces.stream().map(ShackComponent.FurniturePiece::id)
                .collect(java.util.stream.Collectors.toSet()));
        for (ShackComponent.FurniturePiece piece : pieces) {
            int[] dims = expected.get(piece.id());
            assertEquals(dims[0], piece.width(), piece.id() + " width");
            assertEquals(dims[1], piece.depth(), piece.id() + " body depth");
            assertEquals(dims[2], piece.height(), piece.id() + " height above floor");
            assertEquals(dims[3], piece.reservedDepth(), piece.id() + " reserved depth");
            assertEquals(piece.depth() + 2, piece.reservedDepth(), piece.id());
            ComponentProfile profile = piece.profile();
            assertEquals("shack", profile.placement());
            assertEquals(ComponentProfile.TokenKind.AIR, profile.actionAt('~').kind());
            ComponentProfile.WidthProfile variant = profile.widths().get(0);
            int minOffset = variant.sections().stream().mapToInt(
                    ComponentProfile.SectionSpec::offset).min().orElseThrow();
            assertEquals(1, minOffset, piece.id() + " bottom row maps to FLOOR+1 (wall baseline)");
            long bottomSolid = 0;
            for (ComponentProfile.SectionSpec section : variant.sections()) {
                if (section.offset() != 1) {
                    continue;
                }
                for (String row : section.grid()) {
                    for (char glyph : row.toCharArray()) {
                        ComponentProfile.TokenKind kind = profile.actionAt(glyph).kind();
                        if (kind != ComponentProfile.TokenKind.NONE
                                && kind != ComponentProfile.TokenKind.AIR) {
                            bottomSolid++;
                        }
                    }
                }
            }
            assertTrue(bottomSolid > 0, piece.id() + " bottom FLOOR+1 row carries real furniture tokens");
            String raw = resourceText("/buildgen/configs/styles/plains/annex_templates/blacksmith/"
                    + piece.id() + ".json").replace(" ", "");
            assertFalse(raw.contains("floorBaseline"),
                    piece.id() + ".json must not declare a floorBaseline field");
            assertFalse(raw.contains("GROUND"),
                    piece.id() + ".json stays on the wall-face baseline, not GROUND");
        }
        assertTrue(pack.furnitureTemplates().keySet().stream().noneMatch(FIXTURES::contains)
                        && pack.furnitureTemplates().values().stream()
                                .noneMatch(profile -> "shack".equals(profile.placement())),
                "ordinary furnitureTemplates() never contains shack templates");
        assertTrue(pack.shackFurnitureTemplates().keySet().containsAll(FIXTURES),
                "the dedicated annex_templates list keeps the blacksmith fixtures available");
        ComponentProfile forging = pack.shackFurnitureTemplates().get("forging_furnace");
        ComponentProfile smelting = pack.shackFurnitureTemplates().get("smelting_furnace");
        assertEquals(MaterialSlot.of("COBBLED_DEEPSLATE_STAIRS"),
                forging.glyphSlots().get(ComponentProfile.GlyphFamily.STAIR));
        assertEquals(MaterialSlot.of("COBBLED_DEEPSLATE_STAIRS"),
                smelting.glyphSlots().get(ComponentProfile.GlyphFamily.STAIR));
        assertEquals(ComponentProfile.TokenKind.STAIR, forging.actionAt('↑').kind());
        assertEquals(MaterialSlot.of("COBBLED_DEEPSLATE_STAIRS"), forging.actionAt('↑').slot());
        assertTrue(forging.actionAt('↑').block() == null, "arrows are glyph-driven");
        long forgingExplicit = forging.tokens().values().stream()
                .filter(a -> a.kind() == ComponentProfile.TokenKind.STAIR).count();
        assertEquals(6, forgingExplicit, "only six deepslate-tile stairs stay explicit");
        assertTrue(forging.tokens().values().stream()
                .filter(a -> a.kind() == ComponentProfile.TokenKind.STAIR)
                .allMatch(a -> a.slot().equals(MaterialSlot.of("DEEPSLATE_TILE_STAIRS"))));
        assertEquals(0, smelting.tokens().values().stream()
                .filter(a -> a.kind() == ComponentProfile.TokenKind.STAIR).count(),
                "smelting furnace stairs are entirely glyphs");
        assertTrue(arrowGlyphCount(smelting) >= 8);
        assertTrue(arrowGlyphCount(forging) >= 10);
        // Offsets 4..6 carry the flue from offset 3; its rim is explicit at 7.
        ComponentProfile.WidthProfile smeltVariant = smelting.widths().get(0);
        assertEquals(List.of(1, 2, 3, 7),
                smeltVariant.sections().stream().map(ComponentProfile.SectionSpec::offset).toList(),
                "smelting sections are explicit FLOOR-relative rows starting at FLOOR+1");
        String smeltRaw = resourceText(
                "/buildgen/configs/styles/plains/annex_templates/blacksmith/smelting_furnace.json");
        assertFalse(smeltRaw.replace(" ", "").contains("\"view\""),
                "smelting_furnace.json must not write view:\"wall\"");
        assertFalse(smeltRaw.replace(" ", "").contains("\"layers\""),
                "smelting uses sections grids, not wall-view layers");
        assertTrue(smeltRaw.replace(" ", "").contains("\"sections\""),
                "smelting_furnace.json declares legacy sections");
        for (int offset : new int[]{3, 7}) {
            final int rowOffset = offset;
            ComponentProfile.SectionSpec layer = smeltVariant.sections().stream()
                    .filter(s -> s.offset() == rowOffset).findFirst().orElseThrow();
            long solid = layer.grid().stream().flatMap(r -> r.chars().boxed()).filter(ch -> {
                ComponentProfile.TokenKind kind = smelting.actionAt((char) (int) ch).kind();
                return kind != ComponentProfile.TokenKind.NONE
                        && kind != ComponentProfile.TokenKind.AIR;
            }).count();
            assertTrue(solid > 0, "smelting flue has real tokens at FLOOR+offset +" + offset);
        }
        for (ComponentProfile.SectionSpec section : smeltVariant.sections()) {
            assertEquals(5, section.grid().size(),
                    "each smelting section reserves depths 0..2 plus two trailing AIR clearance rows");
            assertTrue(section.anchors().isEmpty(), "anchors stay omitted (all ordinary storeys)");
        }
        // floorBaseline is not part of the template contract: any occurrence is
        // rejected by strict root-key validation, never silently interpreted.
        String forgingRaw = resourceText(
                "/buildgen/configs/styles/plains/annex_templates/blacksmith/forging_furnace.json");
        assertFalse(forgingRaw.replace(" ", "").contains("\"view\""),
                "forging_furnace.json must not write view:\"wall\"");
        assertFalse(forgingRaw.replace(" ", "").contains("\"layers\""),
                "forging furnace uses sections grids, not wall-view layers");
        assertTrue(forgingRaw.replace(" ", "").contains("\"sections\""),
                "forging furnace declares legacy wall-face sections");
        ComponentProfile.WidthProfile forgeVariant = forging.widths().get(0);
        assertEquals(List.of(1, 2, 3),
                forgeVariant.sections().stream().map(ComponentProfile.SectionSpec::offset).toList(),
                "forging furnace body stays at FLOOR+1..+3");
        for (ComponentProfile.SectionSpec section : forgeVariant.sections()) {
            assertEquals(6, section.grid().size(),
                    "forging furnace rows cover depths 0..3 plus two trailing AIR clearance rows");
            assertTrue(section.anchors().isEmpty(), "forging furnace applies to all ordinary storeys");
        }
        var shack = pack.roomStructures().get("shack");
        assertTrue(shack.slices().stream().anyMatch(slice ->
                slice.region() == com.buildgen.config.RoomStructureProfile.Region.POSTS
                        && slice.corner().grid().stream().anyMatch(row -> row.chars().anyMatch(
                                glyph -> MaterialSlot.CORNER_POST.equals(shack.actionAt((char) glyph).slot())))),
                "the annex structure supplies the corner posts");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseFurnitureTemplate(
                forgingRaw.replace("\"kind\": \"furniture\",",
                        "\"kind\": \"furniture\",\n  \"floorBaseline\": \"GROUND\",")),
                "unknown floorBaseline root key must be rejected strictly");
        assertThrows(ConfigException.class, () -> ConfigLoader.parseFurnitureTemplate(
                smeltRaw.replace("\"kind\": \"furniture\",",
                        "\"kind\": \"furniture\",\n  \"floorBaseline\": \"GROUND\",")),
                "floorBaseline on smelting must be rejected strictly");
        ComponentProfile bed = pack.furnitureTemplates().get("bed_set");
        assertEquals(1, bed.widths().get(0).sections().stream().mapToInt(
                ComponentProfile.SectionSpec::offset).min().orElseThrow(),
                "ordinary room furniture keeps FLOOR+1");
    }

    private static String resourceText(String path) {
        try (java.io.InputStream in = ShackBlacksmithTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "resource " + path);
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void fixedStairSlotsAndHouseEnableShackByDefault() {
        var material = ConfigLoader.loadBundledMaterial("plains");
        SlotRule cobbled = material.slots().get(MaterialSlot.of("COBBLED_DEEPSLATE_STAIRS"));
        assertNotNull(cobbled);
        assertEquals("minecraft:cobbled_deepslate_stairs", cobbled.pinned().id());
        SlotRule tile = material.slots().get(MaterialSlot.of("DEEPSLATE_TILE_STAIRS"));
        assertNotNull(tile);
        assertEquals("minecraft:deepslate_tile_stairs", tile.pinned().id());
        BuildingConfig house = ConfigLoader.loadBundledBuilding("house");
        var rule = house.components().get("shack");
        assertNotNull(rule);
        assertTrue(rule.enabled());
        assertEquals(100, rule.chance());
        assertTrue(rule.count().max() >= 1);
    }

    @Test
    void twoAdjacentHostBackedSidesOutrankSingleOrOppositeWallContact() {
        assertEquals(0, ShackFurniturePacker.adjacentHostFaceBonus(8, 0, 0, 0),
                "one long wall alone earns no corner preference");
        assertEquals(0, ShackFurniturePacker.adjacentHostFaceBonus(8, 0, 8, 0),
                "opposite walls are not a corner");
        assertEquals(20, ShackFurniturePacker.adjacentHostFaceBonus(1, 0, 0, 8),
                "adjacent sides are limited by the weaker side");
        assertEquals(80, ShackFurniturePacker.adjacentHostFaceBonus(4, 0, 0, 5));
        assertEquals(40, ShackFurniturePacker.adjacentHostFaceBonus(5, 2, 4, 1),
                "the best adjacent pair scores once, not the sum of every pair");
        assertEquals(120, ShackFurniturePacker.adjacentHostFaceBonus(0, 9, 7, 0),
                "the two-side preference saturates at six contacts per side");
    }

    @Test
    void realBlacksmithShacksUseFloorBackedOnTwoAdjacentSides() {
        for (long seed : GENERATED) {
            Built built = buildBlacksmith(seed);
            ShackPlan plan = built.plan();
            CellSet structural = built.assembly().groundShell().structuralCells();
            int north = 0;
            int east = 0;
            int south = 0;
            int west = 0;
            for (CellSet.Cell cell : plan.floor()) {
                int x = cell.x();
                int z = cell.z();
                if (structural.contains(x, z - 1)) {
                    north++;
                }
                if (structural.contains(x + 1, z)) {
                    east++;
                }
                if (structural.contains(x, z + 1)) {
                    south++;
                }
                if (structural.contains(x - 1, z)) {
                    west++;
                }
            }
            int weakerSide = Math.max(
                    Math.max(Math.min(north, west), Math.min(north, east)),
                    Math.max(Math.min(south, west), Math.min(south, east)));
            assertTrue(weakerSide >= 2, "seed " + seed + " shed floor should be house-backed "
                    + "along two adjacent sides, contacts N/E/S/W="
                    + north + "/" + east + "/" + south + "/" + west);
        }
    }

    // ----------------------------------------------------- generated real seeds

    @Test
    void shacksAreRectanglesWithEntryGapBittenByHostAndCompletePerimeterRoof() {
        for (long seed : GENERATED) {
            Built built = build(seed);
            ShackPlan plan = built.plan();
            assertNotNull(plan, "seed " + seed + " should place a rectangular annex");
            assertFalse(built.placed().isEmpty());
            RectInt rect = plan.rectangle();
            int ex = built.assembly().ground().entranceAnchor().x();
            int ez = built.assembly().ground().entranceAnchor().z();
            CellSet structural = built.assembly().groundShell().structuralCells();
            CellSet landing = built.assembly().ground().entryLanding();
            int area = (rect.x1() - rect.x0()) * (rect.z1() - rect.z0());
            assertTrue(area >= 9 * 9 && area <= 13 * 13, "rect is one 9..13 square-ish candidate: " + rect);
            assertTrue(rect.x0() - 1 >= HouseGenerator.SITE.bounds().orElseThrow().x0()
                    && rect.x1() <= HouseGenerator.SITE.bounds().orElseThrow().x1());
            assertTrue(rect.z0() - 1 >= HouseGenerator.SITE.bounds().orElseThrow().z0()
                    && rect.z1() <= HouseGenerator.SITE.bounds().orElseThrow().z1());

            // 1. Entry gap: the entire shed wall/corner/roof stays at least
            // MIN_ENTRY_GAP from the entrance anchor (two free cells beside door).
            for (int x = rect.x0(); x < rect.x1(); x++) {
                for (int z = rect.z0(); z < rect.z1(); z++) {
                    int cheb = Math.max(Math.abs(x - ex), Math.abs(z - ez));
                    assertTrue(cheb >= ShackFurniturePacker.MIN_ENTRY_GAP,
                            "seed " + seed + " rectangle cell " + x + "," + z
                                    + " stays away from the entrance; cheb=" + cheb);
                    assertFalse(landing.contains(x, z), "rectangle never overlaps the entry landing");
                }
            }
            for (Placed p : built.placed()) {
                int cheb = Math.max(Math.abs(p.x() - ex), Math.abs(p.z() - ez));
                if (shackOwner(p.owner())) {
                    assertTrue(cheb >= ShackFurniturePacker.MIN_ENTRY_GAP - 1,
                            "seed " + seed + " shack blocks/eave stay off the door edge");
                }
            }

            // 2. Difference set: host footprint bites the rectangle; shed only
            // owns cells outside the ground structural footprint.
            int bite = 0;
            for (int x = rect.x0(); x < rect.x1(); x++) {
                for (int z = rect.z0(); z < rect.z1(); z++) {
                    if (structural.contains(x, z)) {
                        bite++;
                    }
                }
            }
            assertTrue(bite > 0, "seed " + seed + " host must bite into the rectangle");
            Set<Long> structuralInside = new HashSet<>();
            for (CellSet.Cell cell : structural) {
                if (cell.x() >= rect.x0() && cell.x() < rect.x1()
                        && cell.z() >= rect.z0() && cell.z() < rect.z1()) {
                    structuralInside.add(key(cell.x(), cell.z()));
                }
            }
            assertEquals(bite, structuralInside.size());
            for (Placed p : built.placed()) {
                assertFalse(structuralInside.contains(key(p.x(), p.z())),
                        "seed " + seed + " no shack block may overwrite the bitten host cells");
            }
            for (CellSet.Cell cell : plan.floor()) {
                assertFalse(plan.rectangle() == null || structural.contains(cell.x(), cell.z()));
                assertTrue(rect.x0() <= cell.x() && cell.x() < rect.x1()
                        && rect.z0() <= cell.z() && cell.z() < rect.z1());
            }

            // 3. Roof open columns = exact 2F room projection + true penetrations
            // + host main-roof/ceiling/corner/eave columns at the same canopy row
            // (which the shack must never overwrite). Support-post main columns
            // are covered; upper y+6 support pieces pierce above the roof.
            Set<Long> upperBite = roofBite(built);
            Set<Long> doorBite = doorAbove4(built);
            Set<Long> open = roofOpen(built);
            Set<Long> eaveKeep = eaveBlocked(built);
            Set<Long> expectedRoof = new HashSet<>();
            for (int x = rect.x0(); x < rect.x1(); x++) {
                for (int z = rect.z0(); z < rect.z1(); z++) {
                    long k = key(x, z);
                    if (!structural.contains(x, z) && !open.contains(k)) {
                        expectedRoof.add(k);
                    }
                }
            }
            assertEquals(expectedRoof, keys(plan.roofMain()),
                    "seed " + seed + " main canopy is exactly rectangle minus host/2F columns");
            Set<Long> expectedLip = new HashSet<>();
            RectInt site = HouseGenerator.SITE.bounds().orElseThrow();
            for (int x = rect.x0() - 1; x <= rect.x1(); x++) {
                for (int z = rect.z0() - 1; z <= rect.z1(); z++) {
                    boolean ring = x == rect.x0() - 1 || x == rect.x1()
                            || z == rect.z0() - 1 || z == rect.z1();
                    long k = key(x, z);
                    if (ring && site.contains(x, z) && !structural.contains(x, z)
                            && !landing.contains(x, z) && !upperBite.contains(k)
                            && !doorBite.contains(k) && !eaveKeep.contains(k)) {
                        expectedLip.add(k);
                    }
                }
            }
            assertEquals(expectedLip, keys(plan.eaveLip()),
                    "seed " + seed + " eave is the full rectangular ring minus bites");
            assertFalse(plan.roofMain().isEmpty());
            assertFalse(plan.eaveLip().isEmpty());
            for (var panel : plan.roofMain().components4()) {
                assertTrue(plan.posts().stream().anyMatch(p -> panel.contains(p.x(), p.z()))
                        || !panel.dilate4().intersection(structural).isEmpty()
                        || keys(panel.dilate4()).stream().anyMatch(open::contains), "unsupported panel seed " + seed);
            }
            assertTrue(keys(plan.bodies().difference(plan.roofMain())).stream().allMatch(open::contains));
            for (CellSet.Cell lipCell : plan.eaveLip()) {
                long lip = key(lipCell.x(), lipCell.z());
                assertFalse(plan.roofMain().contains(lipCell.x(), lipCell.z()));
                int lx = xOf(lip);
                int lz = zOf(lip);
                assertTrue(lx == rect.x0() - 1 || lx == rect.x1()
                        || lz == rect.z0() - 1 || lz == rect.z1(), "lip stays on rectangular outer ring");
                // The lip is exactly the rectangular outer ring minus host/2F
                // bites; verify it hugs the rectangle perimeter (not a ragged union).
                assertTrue(lx == rect.x0() - 1 || lx == rect.x1()
                        || lz == rect.z0() - 1 || lz == rect.z1());
            }
            // Roof intents: bottom on every main cell at floorY+5, top on every
            // lip cell at floorY+4, nothing else; never a per-column ragged gap.
            Set<Long> roofBottom = new HashSet<>();
            Set<Long> roofTop = new HashSet<>();
            for (Placed p : built.placed()) {
                if (!p.owner().equals(ShackComponent.ROOF_OWNER)) {
                    continue;
                }
                assertEquals("minecraft:dark_oak_slab", p.state().id());
                assertEquals("false", p.state().properties().get("waterlogged"));
                assertEquals(ShackComponent.ROOF_PRIORITY, p.priority());
                if ("bottom".equals(p.state().properties().get("type"))) {
                    assertEquals(built.floorY() + 5, p.y());
                    roofBottom.add(key(p.x(), p.z()));
                } else {
                    assertEquals("top", p.state().properties().get("type"));
                    assertEquals(built.floorY() + 4, p.y());
                    roofTop.add(key(p.x(), p.z()));
                }
            }
            assertEquals(keys(plan.roofMain()), roofBottom);
            assertEquals(keys(plan.eaveLip()), roofTop);
            for (Placed p : built.placed()) {
                if (p.owner().equals(ShackComponent.ROOF_OWNER)) {
                    assertFalse(upperBite.contains(key(p.x(), p.z())),
                            "seed " + seed + " no shed roof over host roof/2F columns");
                }
            }

            // Floor is exactly the usable rectangle difference; only cobble + posts.
            Set<Long> expectedFloor = new HashSet<>();
            for (int x = rect.x0(); x < rect.x1(); x++) {
                for (int z = rect.z0(); z < rect.z1(); z++) {
                    if (!structural.contains(x, z) && !landing.contains(x, z)
                            && groundClear(built, x, z)) {
                        expectedFloor.add(key(x, z));
                    }
                }
            }
            assertEquals(expectedFloor, keys(plan.floor()),
                    "seed " + seed + " shed floor is the usable part of the rectangle");
            Set<Long> posts = new HashSet<>();
            for (Placed p : built.placed()) {
                if (p.owner().equals(ShackComponent.STRUCTURE_OWNER)
                        && p.state().id().equals("minecraft:spruce_log") && p.y() == built.floorY()) {
                    posts.add(key(p.x(), p.z()));
                }
            }
            assertTrue(posts.size() >= 2 && posts.size() <= 4,
                    "seed " + seed + " full rectangle corner posts minus bitten corners: "
                            + posts.size());
            assertEquals(Set.copyOf(plan.posts()).stream().map(c -> key(c.x(), c.z()))
                    .collect(java.util.stream.Collectors.toSet()), posts);
            for (long post : posts) {
                for (int dy = 0; dy < 5; dy++) {
                    int yy = built.floorY() + dy;
                    assertTrue(built.placed().stream().anyMatch(p -> p.x() == xOf(post)
                            && p.z() == zOf(post) && p.y() == yy
                            && p.owner().equals(ShackComponent.STRUCTURE_OWNER)
                            && p.state().id().equals("minecraft:spruce_log")
                            && "y".equals(p.state().properties().get("axis"))));
                }
            }
            long cobble = built.placed().stream()
                    .filter(p -> p.owner().equals(ShackComponent.STRUCTURE_OWNER)
                            && p.state().id().equals("minecraft:cobblestone")).count();
            assertEquals(plan.floor().size() - posts.size(), cobble,
                    "cobble covers usable cells except post bases");
            assertEquals(cobble + posts.size() * 5,
                    built.byOwner().get(ShackComponent.STRUCTURE_OWNER).size(),
                    "floor plus one five-high post per surviving rectangle corner; no shack walls");
        }
    }

    private static boolean groundClear(Built built, int x, int z) {
        for (int dy = 0; dy < 5; dy++) {
            int yy = built.floorY() + dy;
            for (Placed p : built.all()) {
                if (shackOwner(p.owner())) {
                    continue;
                }
                if (p.x() != x || p.z() != z || p.y() != yy) {
                    continue;
                }
                String o = p.owner();
                boolean soft = o.startsWith("roof") || o.equals("porch")
                        || o.equals("component.exterior_wall_light")
                        || (o.equals("wall") && p.state().id().endsWith("_stairs"));
                if (!soft) {
                    return false;
                }
            }
        }
        return true;
    }

    @Test
    void secondStoreyTakesOverRoofAndColumnsPierceWhileFloorStaysShed() {
        boolean anySmallUnderUpper = false;
        for (long seed : new long[]{3, 4, 6, 11, 12, 29, 104, 109}) {
            Built built = build(seed);
            ShackPlan plan = built.plan();
            assertNotNull(plan);
            assertTrue(built.assembly().upperShell().isPresent(), "seed " + seed + " is two storeys");
            Set<Long> upperBite = roofBite(built);
            // The chosen rectangle may lie wholly outside the 2F projection; what
            // matters is that its usable floor still hosts every furniture piece.
            Set<Long> furnitureFloor = keys(plan.floor());
            assertFalse(furnitureFloor.isEmpty(), "seed " + seed + " keeps usable shed floor");
            assertEquals(4, plan.placements().size(), "seed " + seed + " packs all four shack fixtures");
            for (ShackFurniturePacker.Placement placement : plan.placements()) {
                for (CellSet.Cell cell : placement.reservedCells()) {
                    assertTrue(furnitureFloor.contains(key(cell.x(), cell.z())),
                            "seed " + seed + " " + placement.piece().id()
                                    + " reserved footprint stays on usable shed floor at "
                                    + cell.x() + "," + cell.z());
                }
            }
            // Roof omits every 2F room projection / vertical column.
            for (long k : keys(plan.roofMain())) {
                assertFalse(upperBite.contains(k),
                        "seed " + seed + " main roof omits exact 2F projection/columns at "
                                + xOf(k) + "," + zOf(k) + " owners="
                                + built.all().stream().filter(p -> p.x() == xOf(k)
                                        && p.z() == zOf(k) && p.y() >= built.floorY() + 5
                                        && !shackOwner(p.owner()))
                                .map(p -> p.owner() + "@" + p.y()).distinct().toList());
            }
            for (long k : keys(plan.eaveLip())) {
                assertFalse(upperBite.contains(k),
                        "seed " + seed + " eave omits exact 2F projection/columns");
            }
            Set<Long> upperNonRoof = roofBite(built);
            int pierced = 0;
            for (long k : upperNonRoof) {
                if (xOf(k) >= plan.rectangle().x0() && xOf(k) < plan.rectangle().x1()
                        && zOf(k) >= plan.rectangle().z0() && zOf(k) < plan.rectangle().z1()) {
                    pierced++;
                    assertFalse(keys(plan.roofMain()).contains(k),
                            "seed " + seed + " true 2F structure penetrates roof at " + xOf(k) + "," + zOf(k));
                    assertFalse(keys(plan.eaveLip()).contains(k));
                    assertTrue(built.all().stream().anyMatch(p -> !shackOwner(p.owner())
                                    && p.x() == xOf(k) && p.z() == zOf(k)
                                    && p.y() >= built.floorY() + 5),
                            "seed " + seed + " roof open column is backed by real host structure at "
                                    + xOf(k) + "," + zOf(k));
                }
            }
            assertTrue(pierced > 0, "seed " + seed + " has true 2F structure inside the rectangle");
            // Big furnaces avoid the same exact penetration/projection columns; small
            // fixtures may stay under the 2F rooms/roof.
            for (String big : List.of("forging_furnace", "smelting_furnace")) {
                var placement = plan.placement(big).orElseThrow();
                for (CellSet.Cell cell : placement.reservedCells()) {
                    assertFalse(upperNonRoof.contains(key(cell.x(), cell.z())),
                            "seed " + seed + " " + big + " avoids 2F projection/penetration");
                }
            }
            for (String small : List.of("anvil", "smithing_table")) {
                var placement = plan.placement(small).orElseThrow();
                for (CellSet.Cell cell : placement.reservedCells()) {
                    if (upperNonRoof.contains(key(cell.x(), cell.z()))) {
                        anySmallUnderUpper = true;
                    }
                }
            }
            // Existing true 2F tokens survive next to the shed roof (compiled plan).
            List<WorldIntent> compiled = BlockIntentCompiler.compile(built.assembly().plan(),
                    context(seed));
            long piercedColumns = compiled.stream()
                    .filter(i -> !shackOwner(i.owner()))
                    .filter(i -> i.pos().y() >= built.floorY() + 5)
                    .map(i -> key(i.pos().x(), -i.pos().z() - HouseBlockPlanner.FORWARD_OFFSET))
                    .filter(k -> xOf(k) >= plan.rectangle().x0() && xOf(k) < plan.rectangle().x1()
                            && zOf(k) >= plan.rectangle().z0() && zOf(k) < plan.rectangle().z1())
                    .distinct().count();
            assertTrue(piercedColumns > 0, "seed " + seed + " compiled 2F structure passes through the shack");
        }
        assertTrue(anySmallUnderUpper,
                "anvil/smithing_table still use available floor under the 2F projection");
    }

    @Test
    void furnitureAutoFitsInsideDifferenceWithTwoClearanceRowsAndBigUnitsAvoidUpperProjection() {
        for (long seed : GENERATED) {
            Built built = build(seed);
            ShackPlan plan = built.plan();
            assertNotNull(plan);
            assertEquals(Set.copyOf(FIXTURES), built.byOwner().keySet().stream()
                    .filter(o -> o.startsWith(ShackComponent.FURNITURE_OWNER))
                    .map(o -> o.substring(ShackComponent.FURNITURE_OWNER.length()))
                    .collect(java.util.stream.Collectors.toSet()), "seed " + seed);
            assertEquals(3, owner(built, "anvil").size());
            assertEquals(32, owner(built, "forging_furnace").size());
            List<Placed> smelting = owner(built, "smelting_furnace");
            assertEquals(38, smelting.stream().filter(p -> !p.state().equals(BlockSpec.AIR)).count(),
                    "seed " + seed + " smelting keeps its 38 solid furnace/flue-rim blocks");
            assertEquals(5, smelting.stream().filter(p -> p.state().equals(BlockSpec.AIR)).count(),
                    "seed " + seed + " smelting clears its hollow flue shaft through y+3..y+7");
            assertEquals(2, owner(built, "smithing_table").size());
            for (Placed p : built.placed()) {
                if (p.owner().equals(ShackComponent.FURNITURE_OWNER + "smelting_furnace")
                        && p.state().equals(BlockSpec.AIR)) {
                    continue;
                }
                assertFalse(p.state().id().equals("minecraft:air"),
                        "seed " + seed + " only the smelting flue body AIR is written");
            }
            // Reserved footprints are disjoint and equal body + two full clearance rows.
            Set<Long> allReserved = new HashSet<>();
            Map<String, ShackFurniturePacker.Placement> placements = new HashMap<>();
            for (ShackFurniturePacker.Placement placement : plan.placements()) {
                placements.put(placement.piece().id(), placement);
                CellSet reserved = placement.reservedCells();
                CellSet body = placement.bodyCells();
                CellSet clear = placement.clearanceCells();
                assertEquals(body.size() + clear.size(), reserved.size());
                assertEquals(body.size() + placement.piece().width() * 2, reserved.size(),
                        placement.piece().id() + " reserve exactly two full clearance rows");
                assertTrue(keys(plan.floor()).containsAll(keys(reserved)),
                        "seed " + seed + " reserved footprint lies on shed floor");
                assertTrue(keys(placement.clearanceCells()).stream()
                        .noneMatch(k -> built.byOwner().getOrDefault(
                                ShackComponent.FURNITURE_OWNER + placement.piece().id(), List.of())
                                .stream().anyMatch(p -> p.x() == xOf(k) && p.z() == zOf(k))),
                        "clearance rows contain no body tokens");
                for (long k : keys(reserved)) {
                    assertTrue(allReserved.add(k), "seed " + seed + " reserved footprints must not overlap");
                    assertFalse(keys(plan.eaveLip()).contains(k) && !keys(plan.floor()).contains(k));
                }
                for (CellSet.Cell cell : reserved) {
                    assertTrue(plan.rectangle().x0() <= cell.x() && cell.x() < plan.rectangle().x1()
                            && plan.rectangle().z0() <= cell.z() && cell.z() < plan.rectangle().z1());
                }
                // No body cell covers a post cell.
                for (CellSet.Cell post : plan.posts()) {
                    assertFalse(placement.bodyCells().contains(post.x(), post.z()));
                }
            }
            assertTrue(allReserved.containsAll(keys(plan.reserved())));
            assertEquals(keys(plan.reserved()), allReserved);
            // Both furnace-line pieces must back onto a real host wall cell OR
            // the shed's own rectangle boundary (virtual wall line); never a
            // free-standing interior placement.
            CellSet wallCells = built.assembly().groundShell().wallCells();
            for (String big : List.of("forging_furnace", "smelting_furnace")) {
                ShackFurniturePacker.Placement p = placements.get(big);
                assertTrue(p.wallBacked(), "seed " + seed + " " + big
                        + " is flagged as backed by a real wall or shed boundary line");
                for (int col = 0; col < p.piece().width(); col++) {
                    int backX = p.x(0, col);
                    int backZ = p.z(0, col);
                    int behindX = backX - p.inward().getStepX();
                    int behindZ = backZ - p.inward().getStepZ();
                    boolean realWall = wallCells.contains(behindX, behindZ);
                    boolean shedBoundary = !plan.rectangle().contains(behindX, behindZ);
                    assertTrue(realWall || shedBoundary, "seed " + seed + " " + big
                            + " back column " + backX + "," + backZ
                            + " floats: behind " + behindX + "," + behindZ
                            + " is neither real wallCells nor outside the shed rectangle");
                }
            }
            // Big units avoid 2F projection; small units may occupy under-2F floor.
            if (built.assembly().upperShell().isPresent()) {
                Set<Long> upper = roofBite(built);
                for (String big : List.of("forging_furnace", "smelting_furnace")) {
                    for (CellSet.Cell cell : placements.get(big).reservedCells()) {
                        assertFalse(upper.contains(key(cell.x(), cell.z())),
                                "seed " + seed + " " + big + " reserved footprint avoids 2F projection");
                    }
                }
            }
            // Entry + all clearance rows reachable from the real landing through
            // the gap/shed floor, with bodies and posts (and door frame) blocking.
            Set<Long> bodyKeys = new HashSet<>();
            for (ShackFurniturePacker.Placement placement : plan.placements()) {
                bodyKeys.addAll(keys(placement.bodyCells()));
            }
            Set<Long> postKeys = keys(CellSet.builder().build());
            postKeys.clear();
            for (CellSet.Cell post : plan.posts()) {
                postKeys.add(key(post.x(), post.z()));
            }
            Set<Long> floorKeys = keys(plan.floor());
            Set<Long> walkBlock = new HashSet<>();
            for (Placed p : built.all()) {
                if (!shackOwner(p.owner()) && p.y() == built.floorY() + 1
                        && hardWalk(p.owner())) {
                    walkBlock.add(key(p.x(), p.z()));
                }
            }
            CellSet structural = built.assembly().groundShell().structuralCells();
            CellSet landing = built.assembly().ground().entryLanding();
            RectInt site = HouseGenerator.SITE.bounds().orElseThrow();
            Set<Long> seen = new HashSet<>();
            ArrayDeque<Long> queue = new ArrayDeque<>();
            for (CellSet.Cell cell : landing) {
                long k = key(cell.x(), cell.z());
                if (seen.add(k)) {
                    queue.add(k);
                }
            }
            int[][] steps = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            while (!queue.isEmpty()) {
                long at = queue.removeFirst();
                int x = xOf(at);
                int z = zOf(at);
                for (int[] step : steps) {
                    int nx = x + step[0];
                    int nz = z + step[1];
                    long nk = key(nx, nz);
                    if (seen.contains(nk)) {
                        continue;
                    }
                    boolean passable = landing.contains(nx, nz)
                            || (site.contains(nx, nz) && !structural.contains(nx, nz)
                            && !bodyKeys.contains(nk) && !postKeys.contains(nk)
                            && !walkBlock.contains(nk));
                    if (passable && seen.add(nk)) {
                        queue.addLast(nk);
                    }
                }
            }
            for (ShackFurniturePacker.Placement placement : plan.placements()) {
                for (CellSet.Cell cell : placement.clearanceCells()) {
                    assertTrue(seen.contains(key(cell.x(), cell.z())),
                            "seed " + seed + " " + placement.piece().id() + " clearance at "
                                    + cell.x() + "," + cell.z() + " is reachable from the landing");
                }
            }
            int reachableFloor = 0;
            int requiredFloor = 0;
            for (long k : floorKeys) {
                if (!bodyKeys.contains(k) && !postKeys.contains(k) && !walkBlock.contains(k)) {
                    requiredFloor++;
                    if (seen.contains(k)) {
                        reachableFloor++;
                    }
                }
            }
            assertEquals(requiredFloor, reachableFloor,
                    "seed " + seed + " every non-body, non-post, walkable floor/passage cell "
                            + "is reachable from the landing");
            // Interior connectivity: walkable shed floor (bodies/posts removed)
            // is ONE component from the entrance, so furniture never walls off a
            // pocket behind itself.
            CellSet.Builder walkableBuilder = CellSet.builder();
            for (long k : floorKeys) {
                if (!bodyKeys.contains(k) && !postKeys.contains(k)) {
                    walkableBuilder.add(new RectInt(xOf(k), xOf(k) + 1, zOf(k), zOf(k) + 1));
                }
            }
            CellSet walkable = walkableBuilder.build();
            assertFalse(walkable.isEmpty(), "seed " + seed + " has walkable shed floor");
            Set<Long> interior = RoomInteriorSupport.flood4(walkable,
                    List.of(walkable.iterator().next()));
            assertEquals(walkable.size(), interior.size(), "seed " + seed
                    + " interior walkable floor must be one connected component; "
                    + "a furniture cluster walled off " + (walkable.size() - interior.size()) + " cells");
            // Three (or four) non-building open sides: every rectangle side that
            // is not fully bitten by the host has at least one walkable perimeter
            // cell in that same interior component. All walkable cells already
            // form one component, so the open fronts are pairwise connected.
            RectInt rect = plan.rectangle();
            int openSides = 0;
            for (int side = 0; side < 4; side++) {
                int usableOnSide = 0;
                int walkableOnSide = 0;
                for (int x = rect.x0(); x < rect.x1(); x++) {
                    for (int z = rect.z0(); z < rect.z1(); z++) {
                        boolean onSide = switch (side) {
                            case 0 -> z == rect.z0();
                            case 1 -> z == rect.z1() - 1;
                            case 2 -> x == rect.x0();
                            default -> x == rect.x1() - 1;
                        };
                        if (!onSide || !floorKeys.contains(key(x, z))) {
                            continue;
                        }
                        usableOnSide++;
                        if (walkable.contains(x, z)) {
                            walkableOnSide++;
                        }
                    }
                }
                if (usableOnSide == 0) {
                    continue;
                }
                openSides++;
                assertTrue(walkableOnSide > 0, "seed " + seed + " side " + side
                        + " is not fully bitten but has no walkable open-front cell");
            }
            assertTrue(openSides >= 3, "seed " + seed + " keeps at least three non-building wall sides open: "
                    + openSides);
        }
    }

    private static boolean hardWalk(String owner) {
        return !(owner.startsWith("roof") || owner.equals("porch")
                || owner.equals("component.exterior_wall_light"));
    }

    private static long compiledPlanKey(WorldIntent intent) {
        // Test contexts all face NORTH: world x = plan x, world z = -(plan z + 4).
        return key(intent.pos().x(), -intent.pos().z() - HouseBlockPlanner.FORWARD_OFFSET);
    }

    @Test
    void compiledRoofCoversSupportColumnsWhileMode2FittingsAndDelayedWindowsStayEffective() {
        StylePack pack = ConfigLoader.loadBundledStylePack("plains");
        ComponentProfile support = pack.component("support_posts");
        for (String must : List.of("STAIR", "$", "h", "v")) {
            assertNotNull(support.replaceModes(), "support_posts keeps authored replaceModes");
        }
        for (char authored : new char[]{'$', 'h', 'v'}) {
            assertEquals(2, support.replaceMode(authored),
                    "support_posts token '" + authored + "' is non-replacing mode 2");
        }
        for (char arrow : "↑↓←→⇑⇓⇒⇐┌┐└┘─│╔╗╚╝".toCharArray()) {
            assertEquals(2, support.replaceMode(arrow),
                    "support_posts STAIR family glyph '" + arrow + "' expands to mode 2");
        }
        for (String row : support.widths().get(0).sections().stream()
                .flatMap(s -> s.grid().stream()).toList()) {
            for (char glyph : row.toCharArray()) {
                // F (foundation), G (glowstone) and ● (corner-post log) stay
                // replaceable structural tokens; every stair/brace/trapdoor token
                // is authored mode 2.
                if (glyph != '.' && glyph != 'F' && glyph != 'G' && glyph != '●') {
                    assertEquals(2, support.replaceMode(glyph),
                            "support_posts token '" + glyph + "' is non-replacing mode 2");
                }
            }
        }
        for (String id : List.of("exterior_wall_light", "terrace_railing_light", "wall_light")) {
            ComponentProfile profile = pack.component(id);
            for (String row : profile.widths().get(0).sections().stream()
                    .flatMap(s -> s.grid().stream()).toList()) {
                for (char glyph : row.toCharArray()) {
                    if (glyph != '.') {
                        assertEquals(2, profile.replaceMode(glyph),
                                id + " fitting token '" + glyph + "' is mode 2");
                    }
                }
            }
        }
        assertEquals(HouseComponent.Phase.AFTER_OPENINGS,
                HouseComponents.find(ShackComponent.ID).orElseThrow().phase(),
                "shack lands first in AFTER_OPENINGS, before window selection");
        assertEquals(HouseComponent.Phase.AFTER_OPENINGS,
                HouseComponents.find(WindowComponent.ID).orElseThrow().phase());
        assertEquals(HouseComponent.Phase.AFTER_OPENINGS,
                HouseComponents.find(ExteriorWallLightComponent.ID).orElseThrow().phase());
        assertEquals(HouseComponent.Phase.AFTER_FURNITURE,
                HouseComponents.find(WallLightComponent.ID).orElseThrow().phase());

        boolean anySupportAboveRoof = false;
        boolean anyGable = false;
        boolean anyUpperWindowsAboveShack = false;
        for (long seed : new long[]{0, 2, 5, 100, 3, 4, 6, 11, 12, 29, 104, 109}) {
            Built built = build(seed);
            ShackPlan plan = built.plan();
            assertNotNull(plan);
            int fy = built.floorY();
            RectInt rect = plan.rectangle();
            List<WorldIntent> compiled = BlockIntentCompiler.compile(built.assembly().plan(),
                    context(seed));
            Set<Long> roofMain = keys(plan.roofMain());
            Set<Long> eaveLip = keys(plan.eaveLip());
            Set<Long> smeltY5 = new HashSet<>();
            for (Placed p : owner(built, "smelting_furnace")) {
                if (p.y() == fy + 5) {
                    smeltY5.add(key(p.x(), p.z()));
                }
            }
            for (long k : smeltY5) {
                assertTrue(roofMain.contains(k),
                        "seed " + seed + " smelting flue y+5 cell is on the shack roof footprint");
            }
            Set<Long> compRoofBottom = new HashSet<>();
            Set<Long> compRoofTop = new HashSet<>();
            long compRoofCount = 0;
            for (WorldIntent wi : compiled) {
                if (!wi.owner().equals(ShackComponent.ROOF_OWNER)) {
                    continue;
                }
                compRoofCount++;
                long k = compiledPlanKey(wi);
                if ("bottom".equals(wi.state().properties().get("type"))) {
                    assertEquals(fy + 5, wi.pos().y());
                    compRoofBottom.add(k);
                } else {
                    assertEquals("top", wi.state().properties().get("type"));
                    assertEquals(fy + 4, wi.pos().y());
                    compRoofTop.add(k);
                }
            }
            long localRoofCount = built.all().stream()
                    .filter(p -> p.owner().equals(ShackComponent.ROOF_OWNER)).count();
            assertEquals(localRoofCount - smeltY5.size(), compRoofCount,
                    "seed " + seed + " BlockIntentCompiler keeps every roof intent except the "
                            + "cells pierced by the higher-priority smelting flue at y+5");
            Set<Long> expectedBottom = new HashSet<>(roofMain);
            expectedBottom.removeAll(smeltY5);
            assertEquals(expectedBottom, compRoofBottom,
                    "seed " + seed + " final compiled main roof covers every roofMain column "
                            + "(including 2F support-post columns), except smelt piercing/true penetrations");
            assertEquals(eaveLip, compRoofTop, "seed " + seed + " compiled eave survives completely");
            // Compiled roof absence inside the rectangle == only true host bites /
            // penetrations, never ground gable corner posts or support braces alone.
            Set<Long> expectedOpen = roofOpen(built);
            for (int x = rect.x0(); x < rect.x1(); x++) {
                for (int z = rect.z0(); z < rect.z1(); z++) {
                    long k = key(x, z);
                    boolean groundStructure = built.assembly().groundShell()
                            .structuralCells().contains(x, z);
                    boolean roofPlanned = !groundStructure && !expectedOpen.contains(k);
                    boolean shouldHaveRoof = roofPlanned && !smeltY5.contains(k);
                    assertEquals(shouldHaveRoof, compRoofBottom.contains(k),
                            "seed " + seed + " compiled roof at " + x + "," + z
                                    + " follows real 1F structure + 2F/chimney/host-roof bites, "
                                    + "minus smelt piercing");
                    if (roofPlanned) {
                        WorldIntent at = compiled.stream().filter(wi -> wi.pos().y() == fy + 5
                                        && compiledPlanKey(wi) == k).findFirst().orElse(null);
                        assertNotNull(at, "compiled roof cell must exist");
                        if (smeltY5.contains(k)) {
                            assertEquals(ShackComponent.FURNITURE_OWNER + "smelting_furnace",
                                    at.owner(), "seed " + seed + " smelt +40 pierces the roof at "
                                            + x + "," + z);
                            assertEquals(ShackComponent.SMELTING_PRIORITY, at.priority());
                        } else {
                            assertEquals(ShackComponent.ROOF_OWNER, at.owner(),
                                    "seed " + seed + " roof wins over earlier mode-2 support tokens at "
                                            + x + "," + z);
                        }
                    }
                }
            }
            // Host main roof / ceiling / gable corner columns at the canopy row
            // are never overwritten by the shack roof: they stay host-owned (or
            // untouched), and none is in the compiled shack roof set.
            for (long k : protectedRoofCols(built)) {
                WorldIntent at = compiled.stream().filter(wi -> wi.pos().y() == fy + 5
                        && compiledPlanKey(wi) == k).findFirst().orElse(null);
                assertNotNull(at, "seed " + seed + " protected host roof column remains present at y+5");
                assertFalse(at.owner().startsWith(ShackComponent.OWNER),
                        "seed " + seed + " shack roof cannot overwrite host roof/corner/ceiling at "
                                + xOf(k) + "," + zOf(k));
            }
            // Support posts: tokens on a roof cell at y+5 are skipped/replaced by
            // the higher-priority canopy; upper y+6 tokens above the roof survive
            // and pierce it. All support tokens outside the roof footprint survive.
            List<Placed> localSupport = built.all().stream()
                    .filter(p -> p.owner().startsWith("component.support_posts")).toList();
            Set<String> compiledSupport = new HashSet<>();
            for (WorldIntent wi : compiled) {
                if (wi.owner().startsWith("component.support_posts")) {
                    compiledSupport.add(wi.pos().x() + "," + wi.pos().y() + ","
                            + (-wi.pos().z() - HouseBlockPlanner.FORWARD_OFFSET));
                }
            }
            if (!localSupport.isEmpty()) {
                assertFalse(compiledSupport.isEmpty(),
                        "seed " + seed + " support posts still write their fillable positions");
                int lostAtRoof = 0;
                int upperAboveRoofLocal = 0;
                int upperAboveRoofCompiled = 0;
                for (Placed p : localSupport) {
                    long xz = key(p.x(), p.z());
                    boolean onMain = roofMain.contains(xz);
                    boolean onLip = eaveLip.contains(xz);
                    if ((onMain && p.y() == fy + 5) || (onLip && p.y() == fy + 4)) {
                        lostAtRoof++;
                        assertFalse(compiledSupport.contains(p.x() + "," + p.y() + "," + p.z()),
                                "mode-2 support token must not beat the roof at y"
                                        + (p.y() - fy));
                    } else if (onMain && p.y() >= fy + 6) {
                        upperAboveRoofLocal++;
                        if (compiledSupport.contains(p.x() + "," + p.y() + "," + p.z())) {
                            upperAboveRoofCompiled++;
                        }
                        assertTrue(compiledSupport.contains(p.x() + "," + p.y() + "," + p.z()),
                                "seed " + seed + " support post above roof pierces at y"
                                        + (p.y() - fy));
                    } else {
                        assertTrue(compiledSupport.contains(p.x() + "," + p.y() + "," + p.z()),
                                "seed " + seed + " support token outside roof survives at "
                                        + p.x() + "," + (p.y() - fy) + "," + p.z());
                    }
                }
                assertEquals(localSupport.size() - lostAtRoof, compiledSupport.size(),
                        "seed " + seed + " only support tokens overlapped by main roof (y+5) or "
                                + "eave lip (y+4) are replaced");
                assertEquals(upperAboveRoofLocal, upperAboveRoofCompiled);
                if (upperAboveRoofLocal > 0) {
                    anySupportAboveRoof = true;
                }
            }
            // Lights (exterior/terrace/wall) are all mode 2 and survive after the
            // shack; no light token replaces roof or is lost in final compilation.
            for (String prefix : List.of("component.exterior_wall_light",
                    "component.terrace_railing_light", "component.wall_light")) {
                long local = built.all().stream()
                        .filter(p -> p.owner().startsWith(prefix)).count();
                long comp = compiled.stream()
                        .filter(i -> i.owner().startsWith(prefix)).count();
                assertEquals(local, comp, "seed " + seed + " " + prefix + " tokens survive");
            }
            // Delayed wall windows survive. Ground-storey windows still avoid
            // the shack component ring; upper-storey windows are above the
            // ground-only annex and may sit on the wall above it.
            List<Placed> localWallWindows = built.all().stream()
                    .filter(p -> p.owner().equals("component.windows")).toList();
            long compiledWallWindows = compiled.stream()
                    .filter(i -> i.owner().equals("component.windows")).count();
            assertEquals(localWallWindows.size(), compiledWallWindows,
                    "seed " + seed + " wall window tokens survive compilation");
            assertFalse(localWallWindows.isEmpty(), "seed " + seed + " still has wall windows");
            Set<Long> shackColumns = new HashSet<>();
            for (Placed p : built.placed()) {
                if (p.owner().startsWith(ShackComponent.OWNER)) {
                    shackColumns.add(key(p.x(), p.z()));
                }
            }
            int upperStartY = built.floorY() + built.assembly().ground().program().storeyHeight();
            int upperWindowsAboveShack = 0;
            for (Placed w : localWallWindows) {
                boolean near = false;
                for (long sk : shackColumns) {
                    int dx = Math.abs(w.x() - xOf(sk));
                    int dz = Math.abs(w.z() - zOf(sk));
                    if (Math.max(dx, dz) <= 1) {
                        near = true;
                        break;
                    }
                }
                if (w.y() >= upperStartY) {
                    if (near) {
                        upperWindowsAboveShack++;
                    }
                } else {
                    assertFalse(near, "seed " + seed + " ground wall window at "
                            + w.x() + "," + w.z() + " overlaps a shack component column");
                }
            }
            if (upperWindowsAboveShack > 0) {
                anyUpperWindowsAboveShack = true;
            }
            // Gable windows are still selected by the same component and survive
            // compilation (unaffected by shack occupancy).
            long localGable = built.all().stream()
                    .filter(p -> p.owner().equals("component.windows.gable")).count();
            long compGable = compiled.stream()
                    .filter(i -> i.owner().equals("component.windows.gable")).count();
            assertEquals(localGable, compGable, "seed " + seed + " gable windows unchanged");
            if (localGable > 0) {
                anyGable = true;
            }
        }
        assertTrue(anySupportAboveRoof,
                "real 2F seeds keep support-post pieces above the canopy so columns pierce the roof");
        assertTrue(anyGable, "some seeds still carry gable windows");
        assertTrue(anyUpperWindowsAboveShack,
                "two-storey samples keep upper windows on walls above the ground-only shack");
    }

    @Test
    void rectanglesAdaptToContoursCornersAndSidesInsteadOfOneFixedAnnex() {
        Set<String> rects = new LinkedHashSet<>();
        Set<String> sizes = new LinkedHashSet<>();
        boolean left = false;
        boolean right = false;
        boolean extendsBehindFront = false;
        for (long seed : GENERATED) {
            Built built = build(seed);
            ShackPlan plan = built.plan();
            assertNotNull(plan);
            RectInt r = plan.rectangle();
            rects.add(r.x0() + "," + r.z0() + ".." + r.x1() + "," + r.z1());
            sizes.add((r.x1() - r.x0()) + "x" + (r.z1() - r.z0()));
            int ex = built.assembly().ground().entranceAnchor().x();
            int ez = built.assembly().ground().entranceAnchor().z();
            if (r.x1() - 1 < ex) {
                left = true;
            }
            if (r.x0() > ex) {
                right = true;
            }
            if (r.z1() - 1 > ez + 2) {
                extendsBehindFront = true;
            }
            // The rectangle is actually a rectangle, not the old stepped union:
            // all four outer ring corners are authored as ring candidates even
            // where the host bites a corner of the interior.
            for (int x = r.x0(); x < r.x1(); x++) {
                for (int z = r.z0(); z < r.z1(); z++) {
                    assertTrue(Math.max(Math.abs(x - ex), Math.abs(z - ez))
                            >= ShackFurniturePacker.MIN_ENTRY_GAP);
                }
            }
        }
        assertTrue(rects.size() >= 8, "rectangles differ across contours: " + rects);
        assertTrue(sizes.size() >= 4, "rectangle size adapts to difference/bites: " + sizes);
        assertTrue(left && right, "shacks generate on both left and right of the entrance");
        assertTrue(extendsBehindFront, "some candidates sit at a side/corner rather than only the front row");
    }

    @Test
    void smeltingFurnacePiercesRoofAtHigherPriorityAndCompilesWithoutConflicts() {
        assertTrue(ShackComponent.SMELTING_PRIORITY > ShackComponent.FURNITURE_PRIORITY);
        assertTrue(ShackComponent.FURNITURE_PRIORITY > ShackComponent.STRUCTURE_PRIORITY);
        assertTrue(ShackComponent.STRUCTURE_PRIORITY > ShackComponent.ROOF_PRIORITY);
        assertTrue(ShackComponent.ROOF_PRIORITY > HouseBlockPlanner.COMPONENT_PRIORITY);
        for (long seed : new long[]{0, 3, 4}) {
            Built built = build(seed);
            List<Placed> smeltAll = owner(built, "smelting_furnace");
            List<Placed> smelt = smeltAll.stream().filter(p -> !p.state().equals(BlockSpec.AIR)).toList();
            List<Placed> flueAir = smeltAll.stream().filter(p -> p.state().equals(BlockSpec.AIR)).toList();
            assertEquals(38, smelt.size(), "smelting furnace real blocks");
            assertEquals(5, flueAir.size(), "smelting furnace body-interior AIR carves the shaft");
            int fy = built.floorY();
            Map<Integer, Integer> perOffset = new TreeMap<>();
            for (Placed p : smelt) {
                assertTrue(p.y() >= fy + 1 && p.y() <= fy + 7,
                        "smelting real blocks occupy FLOOR+1..FLOOR+7 only");
                perOffset.merge(p.y() - fy, 1, Integer::sum);
            }
            assertEquals(Map.of(1, 9, 2, 9, 3, 4, 4, 4, 5, 4, 6, 4, 7, 4), perOffset,
                    "missing flue rows 4..6 repeat row 3 until the explicit rim at y+7");
            ShackFurniturePacker.Placement smeltPlacement = built.plan().placement("smelting_furnace").orElseThrow();
            int shaftX = smeltPlacement.x(1, 1);
            int shaftZ = smeltPlacement.z(1, 1);
            Map<Integer, Integer> flueRows = new TreeMap<>();
            for (Placed p : flueAir) {
                assertEquals(shaftX, p.x(), "flue air stays in the 3x3 ring centre column");
                assertEquals(shaftZ, p.z(), "flue air stays in the 3x3 ring centre column");
                flueRows.merge(p.y() - fy, 1, Integer::sum);
                assertEquals(ShackComponent.SMELTING_PRIORITY, p.priority(),
                        "the flue air outranks canopy and every ordinary component");
            }
            assertEquals(Map.of(3, 1, 4, 1, 5, 1, 6, 1, 7, 1), flueRows,
                    "hollow shaft runs from furnace top FLOOR+3 through roof rows to the rim row FLOOR+7");
            for (String lowId : List.of("anvil", "smithing_table")) {
                for (Placed p : owner(built, lowId)) {
                    assertEquals(fy + 1, p.y(), lowId + " stands on FLOOR+1");
                }
            }
            for (Placed p : owner(built, "forging_furnace")) {
                assertTrue(p.y() >= fy + 1 && p.y() <= fy + 3,
                        "forging furnace keeps its FLOOR+1..+3 block heights");
            }
            for (Placed p : smelt) {
                assertEquals(ShackComponent.SMELTING_PRIORITY, p.priority(),
                        "every real smelting-furnace token outranks roof and ordinary components");
                assertFalse(p.state().id().equals("minecraft:air"));
            }
            for (Placed p : built.byOwner().getOrDefault(ShackComponent.ROOF_OWNER, List.of())) {
                assertEquals(ShackComponent.ROOF_PRIORITY, p.priority());
            }
            // The canopy slab at the shaft column is really pierced, not merely outweighed locally.
            for (int row : new int[]{fy + 4, fy + 5}) {
                LocalPos local = new LocalPos(shaftX, row - fy, shaftZ + HouseBlockPlanner.FORWARD_OFFSET);
                BlockIntent roof = built.assembly().plan().localIntents().stream()
                        .filter(i -> i.owner().equals(ShackComponent.ROOF_OWNER) && i.pos().equals(local))
                        .findFirst().orElse(null);
                if (row == fy + 5) {
                    assertNotNull(roof, "main roof slab planned at shaft centre before the flue carve");
                } else {
                    assertNull(roof, "eave lip is outside the rectangle, not at the shaft centre");
                }
            }
            BlockSpec roofState = BlockSpec.slab("minecraft:dark_oak_slab", true);
            BlockSpec smeltState = BlockSpec.of("minecraft:cobbled_deepslate");
            assertTrue(BlockIntentMerger.replaces(roofState, ShackComponent.ROOF_OWNER,
                    ShackComponent.ROOF_PRIORITY, false, smeltState,
                    ShackComponent.FURNITURE_OWNER + "smelting_furnace",
                    ShackComponent.SMELTING_PRIORITY, false, "smelter-through-roof"));
            assertTrue(BlockIntentMerger.replaces(roofState, ShackComponent.ROOF_OWNER,
                    ShackComponent.ROOF_PRIORITY, false, BlockSpec.AIR,
                    ShackComponent.FURNITURE_OWNER + "smelting_furnace",
                    ShackComponent.SMELTING_PRIORITY, false, "smelter-air-through-roof"));
            assertFalse(BlockIntentMerger.replaces(smeltState,
                    ShackComponent.FURNITURE_OWNER + "smelting_furnace",
                    ShackComponent.SMELTING_PRIORITY, false, roofState, ShackComponent.ROOF_OWNER,
                    ShackComponent.ROOF_PRIORITY, false, "roof-over-smelter"));
            GenerationContext ctx = context(seed);
            List<WorldIntent> compiled = BlockIntentCompiler.compile(built.assembly().plan(), ctx);
            Map<GridPos, WorldIntent> byPos = new java.util.HashMap<>();
            for (WorldIntent wi : compiled) {
                byPos.put(wi.pos(), wi);
            }
            long smeltCompiled = compiled.stream()
                    .filter(i -> i.owner().equals(ShackComponent.FURNITURE_OWNER + "smelting_furnace"))
                    .count();
            assertEquals(smeltAll.size(), smeltCompiled,
                    "BlockIntentCompiler keeps every smelting-furnace token (no conflict loss)");
            for (int row = fy + 3; row <= fy + 7; row++) {
                LocalPos local = new LocalPos(shaftX, row - fy, shaftZ + HouseBlockPlanner.FORWARD_OFFSET);
                WorldIntent at = byPos.get(ctx.orientation().toWorld(ctx.origin(), local));
                assertNotNull(at, "compiled flue shaft cell exists at y+" + (row - fy));
                assertEquals(BlockSpec.AIR, at.state(),
                        "compiled shaft cell is hollow at y+" + (row - fy));
                assertEquals(ShackComponent.FURNITURE_OWNER + "smelting_furnace", at.owner());
                assertEquals(ShackComponent.SMELTING_PRIORITY, at.priority());
            }
            WorldIntent roofAtShaft = byPos.get(ctx.orientation().toWorld(ctx.origin(),
                    new LocalPos(shaftX, 5, shaftZ + HouseBlockPlanner.FORWARD_OFFSET)));
            assertEquals(BlockSpec.AIR, roofAtShaft.state(),
                    "main canopy slab at shaft centre is pierced in the compiled plan");
            assertTrue(compiled.stream().filter(i -> shackOwner(i.owner()))
                    .filter(i -> i.state().id().equals("minecraft:air"))
                    .allMatch(i -> i.owner().equals(ShackComponent.FURNITURE_OWNER + "smelting_furnace")),
                    "only the smelting flue body AIR reaches compilation; clearance rows stay reservation-only");
        }
    }

    /**
     * Regression for the two real-game reports:
     * (1) random seeds hit an equal-priority cabinet corner-placeholder vs
     *     chimney AIR conflict. The planner now re-checks the shared world before
     *     writing a corner placeholder; whole-plan compile must never throw.
     * (2) the reported giant negative seed exceeds signed long; the 19-digit
     *     value below is the one that reproduced the 1F-downgrade build on the
     *     previous HEAD (2F attempt failed and fell back to 1F). It now builds
     *     normally; all seeds compile with no conflicts.
     */
    @Test
    void randomConflictSeedsAndExplicitNegativeSeedCompileWithoutFailures() {
        long[] seeds = {
                2922888740691765078L,
                64435589732603273L,
                4943985395278562861L,
                -7644784895247527029L,
                -8418752208640172221L,
                -2579397302363505770L,
                -7347228949925506085L
        };
        for (long seed : seeds) {
            long start = System.currentTimeMillis();
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(seed));
            assertNotNull(assembly.plan(), "seed " + seed + " plans");
            List<WorldIntent> compiled = BlockIntentCompiler.compile(assembly.plan(),
                    context(seed));
            assertFalse(compiled.isEmpty(), "seed " + seed + " compiles");
            assertTrue(compiled.stream().noneMatch(i -> i.state().id().equals("minecraft:air")
                            && i.owner().equals(ShackComponent.ROOF_OWNER)),
                    "seed " + seed + " compiles without AIR/roof conflicts");
            long elapsed = System.currentTimeMillis() - start;
            assertTrue(elapsed < 30_000, "seed " + seed + " must not stall the command: " + elapsed + "ms");
        }
        HouseGenerator.HouseAssembly explicit = HouseGenerator.assemble(
                context(-2579397302363505770L));
        assertTrue(explicit.plan().floors() >= 1);
        assertNotNull(ShackComponent.lastPlanned().orElse(null),
                "explicit seed still hosts a shack after switching to a roof-safe rectangle");
        ShackPlan plan = ShackComponent.lastPlanned().orElseThrow();
        int fy = explicit.ground().floor().floorY();
        // 1F/2F host roofs, ceilings, gable corner posts and chimney must stay
        // intact: the selected rectangle never puts shack roof on their y+5 rows.
        Set<Long> hostRoofRows = new HashSet<>();
        for (BlockIntent intent : explicit.plan().localIntents()) {
            if (intent.owner().startsWith(ShackComponent.OWNER)
                    || intent.owner().startsWith("component.support_posts")) {
                continue;
            }
            int y = intent.pos().y() + fy;
            if (y == fy + 5) {
                hostRoofRows.add(key(intent.pos().right(),
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET));
            }
        }
        Set<Long> shackRoof = keys(plan.roofMain());
        for (long k : shackRoof) {
            assertFalse(hostRoofRows.contains(k),
                    "explicit seed shack roof never overwrites host y+5 roof/corner at "
                            + xOf(k) + "," + zOf(k));
        }
    }
}
