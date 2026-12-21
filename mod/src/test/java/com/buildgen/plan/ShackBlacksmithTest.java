package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentProfile;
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
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(seed));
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

    /** Roof bite: exact upper-room projection only (same value as the 1F roof pass). */
    private static Set<Long> roofBite(Built built) {
        Set<Long> out = new HashSet<>();
        built.assembly().upper().ifPresent(upper -> {
            for (CellSet.Cell cell : HouseBlockPlanner.upperFloorColumns(upper)) {
                out.add(key(cell.x(), cell.z()));
            }
        });
        for (Placed p : built.all()) {
            boolean structuralOwner = p.owner().startsWith("corner.post")
                    || p.owner().startsWith("component.support_posts")
                    || p.owner().equals("wall")
                    || p.owner().startsWith("floor.upper")
                    || p.owner().startsWith("ceiling.")
                    || p.owner().startsWith("component.stair_rooms")
                    || p.owner().startsWith("component.chimney");
            if (!shackOwner(p.owner()) && p.y() >= built.floorY() + 5 && structuralOwner) {
                out.add(key(p.x(), p.z()));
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
    void shackTemplatesAreGroundBaselineWithTwoTrailingAirRowsAndGlyphStairs() {
        StylePack pack = ConfigLoader.loadBundledStylePack("plains");
        Map<String, int[]> expected = Map.of(
                "anvil", new int[]{4, 3, 1, 5},
                "forging_furnace", new int[]{4, 4, 3, 6},
                "smelting_furnace", new int[]{3, 3, 4, 5},
                "smithing_table", new int[]{2, 1, 1, 3});
        List<ShackComponent.FurniturePiece> pieces = ShackComponent.pieces(pack);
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
            assertEquals(0, minOffset, piece.id() + " bottom grid row is world floorY");
            for (ComponentProfile.SectionSpec section : variant.sections()) {
                if (section.offset() != 0) {
                    continue;
                }
                for (String row : section.grid()) {
                    for (char glyph : row.toCharArray()) {
                        ComponentProfile.TokenKind kind = profile.actionAt(glyph).kind();
                        assertTrue(kind == ComponentProfile.TokenKind.NONE
                                        || kind == ComponentProfile.TokenKind.AIR,
                                piece.id() + " ground layer only holds empty/clearance cells");
                    }
                }
            }
            assertTrue(variant.sections().stream().flatMap(s -> s.grid().stream())
                    .anyMatch(row -> row.indexOf('~') >= 0), piece.id() + " authors ~ rows");
        }
        ComponentProfile forging = pack.furnitureTemplates().get("forging_furnace");
        ComponentProfile smelting = pack.furnitureTemplates().get("smelting_furnace");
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
        ComponentProfile bed = pack.furnitureTemplates().get("bed_set");
        assertEquals(1, bed.widths().get(0).sections().stream().mapToInt(
                ComponentProfile.SectionSpec::offset).min().orElseThrow(),
                "ordinary room furniture keeps FLOOR+1");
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

            // 3. Roof bite = exact 2F room projection union plus vertical non-roof
            // upper columns. 1F roof eaves outside that projection never bite.
            Set<Long> upperBite = roofBite(built);
            Set<Long> doorBite = doorAbove4(built);
            Set<Long> expectedRoof = new HashSet<>();
            for (int x = rect.x0(); x < rect.x1(); x++) {
                for (int z = rect.z0(); z < rect.z1(); z++) {
                    long k = key(x, z);
                    if (!structural.contains(x, z) && !upperBite.contains(k)) {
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
                            && !doorBite.contains(k)) {
                        expectedLip.add(k);
                    }
                }
            }
            assertEquals(expectedLip, keys(plan.eaveLip()),
                    "seed " + seed + " eave is the full rectangular ring minus bites");
            assertFalse(plan.roofMain().isEmpty());
            assertFalse(plan.eaveLip().isEmpty());
            assertTrue(plan.roofMain().isConnected(), "seed " + seed + " roof main stays connected");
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
                if (!p.owner().equals(ShackRoofPlanner.OWNER)) {
                    continue;
                }
                assertEquals("minecraft:dark_oak_slab", p.state().id());
                assertEquals("false", p.state().properties().get("waterlogged"));
                assertEquals(ShackRoofPlanner.PRIORITY, p.priority());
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
                if (p.owner().equals(ShackRoofPlanner.OWNER)) {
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
        for (long seed : new long[]{3, 4, 6, 11, 12, 29, 104, 109}) {
            Built built = build(seed);
            ShackPlan plan = built.plan();
            assertNotNull(plan);
            assertTrue(built.assembly().upperShell().isPresent(), "seed " + seed + " is two storeys");
            CellSet upperStructural = built.assembly().upperShell().orElseThrow().structuralCells();
            Set<Long> upperBite = roofBite(built);
            CellSet structural = built.assembly().groundShell().structuralCells();
            int ex = built.assembly().ground().entranceAnchor().x();
            // Under-2F cells remain shed floor: rectangle minus 1F structure.
            Set<Long> under2F = new HashSet<>();
            for (CellSet.Cell cell : plan.floor()) {
                if (upperStructural.contains(cell.x(), cell.z())) {
                    under2F.add(key(cell.x(), cell.z()));
                }
            }
            assertFalse(under2F.isEmpty(), "seed " + seed + " keeps usable shed space under 2F");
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
            Set<Long> upperNonRoof = new HashSet<>();
            for (Placed p : built.all()) {
                if (!shackOwner(p.owner()) && p.y() >= built.floorY() + 5
                        && (p.owner().startsWith("corner.post")
                                || p.owner().startsWith("component.support_posts")
                                || p.owner().equals("wall")
                                || p.owner().startsWith("floor.upper")
                                || p.owner().startsWith("ceiling."))) {
                    upperNonRoof.add(key(p.x(), p.z()));
                }
            }
            int pierced = 0;
            for (long k : upperNonRoof) {
                if (xOf(k) >= plan.rectangle().x0() && xOf(k) < plan.rectangle().x1()
                        && zOf(k) >= plan.rectangle().z0() && zOf(k) < plan.rectangle().z1()) {
                    pierced++;
                    assertFalse(keys(plan.roofMain()).contains(k),
                            "seed " + seed + " 2F column/floor column pierces roof at " + xOf(k) + "," + zOf(k));
                    assertFalse(keys(plan.eaveLip()).contains(k));
                }
            }
            assertTrue(pierced > 0, "seed " + seed + " has 2F columns/floors inside the rectangle");
            // Big furnaces avoid 2F projection; small fixtures may stay under 2F.
            Set<Long> upperProj = upperNonRoof;
            for (CellSet.Cell cell : upperStructural) {
                upperProj.add(key(cell.x(), cell.z()));
            }
            for (String big : List.of("forging_furnace", "smelting_furnace")) {
                var placement = plan.placement(big).orElseThrow();
                for (CellSet.Cell cell : placement.reservedCells()) {
                    assertFalse(upperStructural.contains(cell.x(), cell.z()),
                            "seed " + seed + " " + big + " body/clearance avoids 2F structural projection");
                    assertFalse(upperNonRoof.contains(key(cell.x(), cell.z())),
                            "seed " + seed + " " + big + " avoids 2F column projection");
                }
            }
            // Existing 2F tokens survive next to the shed roof (compiled plan).
            List<WorldIntent> compiled = BlockIntentCompiler.compile(built.assembly().plan(),
                    context(seed));
            long piercedColumns = compiled.stream()
                    .filter(i -> i.owner().equals("wall") || i.owner().equals("floor.upper")
                            || i.owner().startsWith("corner.post.upper")
                            || i.owner().startsWith("component.support_posts"))
                    .filter(i -> i.pos().y() >= built.floorY() + 5)
                    .map(i -> key(i.pos().x(), i.pos().z()))
                    .filter(k -> xOf(k) >= plan.rectangle().x0() && xOf(k) < plan.rectangle().x1()
                            && zOf(k) >= plan.rectangle().z0() && zOf(k) < plan.rectangle().z1())
                    .distinct().count();
            assertTrue(piercedColumns > 0, "seed " + seed + " compiled 2F structure passes through the shack");
        }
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
            assertEquals(26, owner(built, "smelting_furnace").size());
            assertEquals(2, owner(built, "smithing_table").size());
            for (Placed p : built.placed()) {
                assertFalse(p.state().id().equals("minecraft:air"),
                        "seed " + seed + " ~ clearance never written");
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
        }
    }

    private static boolean hardWalk(String owner) {
        return !(owner.startsWith("roof") || owner.equals("porch")
                || owner.equals("component.exterior_wall_light"));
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
        assertTrue(ShackComponent.STRUCTURE_PRIORITY > ShackRoofPlanner.PRIORITY);
        assertTrue(ShackRoofPlanner.PRIORITY > HouseBlockPlanner.COMPONENT_PRIORITY);
        for (long seed : new long[]{0, 3, 4}) {
            Built built = build(seed);
            List<Placed> smelt = owner(built, "smelting_furnace");
            assertEquals(26, smelt.size());
            for (Placed p : smelt) {
                assertEquals(ShackComponent.SMELTING_PRIORITY, p.priority(),
                        "every real smelting-furnace token outranks roof and ordinary components");
                assertFalse(p.state().id().equals("minecraft:air"));
            }
            for (Placed p : built.byOwner().getOrDefault(ShackRoofPlanner.OWNER, List.of())) {
                assertEquals(ShackRoofPlanner.PRIORITY, p.priority());
            }
            BlockSpec roofState = BlockSpec.slab("minecraft:dark_oak_slab", true);
            BlockSpec smeltState = BlockSpec.of("minecraft:cobbled_deepslate");
            assertTrue(BlockIntentMerger.replaces(roofState, ShackRoofPlanner.OWNER,
                    ShackRoofPlanner.PRIORITY, false, smeltState,
                    ShackComponent.FURNITURE_OWNER + "smelting_furnace",
                    ShackComponent.SMELTING_PRIORITY, false, "smelter-through-roof"));
            assertFalse(BlockIntentMerger.replaces(smeltState,
                    ShackComponent.FURNITURE_OWNER + "smelting_furnace",
                    ShackComponent.SMELTING_PRIORITY, false, roofState, ShackRoofPlanner.OWNER,
                    ShackRoofPlanner.PRIORITY, false, "roof-over-smelter"));
            List<WorldIntent> compiled = BlockIntentCompiler.compile(built.assembly().plan(),
                    context(seed));
            long smeltCompiled = compiled.stream()
                    .filter(i -> i.owner().equals(ShackComponent.FURNITURE_OWNER + "smelting_furnace"))
                    .count();
            assertEquals(smelt.size(), smeltCompiled,
                    "BlockIntentCompiler keeps every smelting-furnace token (no conflict loss)");
            assertTrue(compiled.stream().filter(i -> shackOwner(i.owner()))
                    .noneMatch(i -> i.state().id().equals("minecraft:air")));
        }
    }
}
