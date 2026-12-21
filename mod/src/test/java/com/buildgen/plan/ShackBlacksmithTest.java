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
import com.buildgen.geom.Side;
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
 * L-shaped blacksmith shack against the real exterior wall contour near the
 * entrance: wall-backed furnaces, far return-edge anvil/table, two clearance
 * rows, outline-driven floor/roof, smelter pierce priority and glyph configs.
 */
class ShackBlacksmithTest {
    private static final List<String> FIXTURES = List.of("anvil", "forging_furnace",
            "smelting_furnace", "smithing_table");
    private static final int[] GENERATED_SEEDS = {0, 1, 2, 5, 100, 101};

    private static GenerationContext context(long seed) {
        return new GenerationContext("residential", "plains", seed, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile());
    }

    private record Placed(int x, int y, int z, BlockSpec state, String owner, int priority) {
    }

    private record Built(HouseGenerator.HouseAssembly assembly, int floorY, List<Placed> all,
            List<Placed> placed, Map<String, List<Placed>> byOwner, Set<Long> floor,
            Set<Long> posts, Set<Long> lip, Set<Long> bodies) {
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

    private static Built build(long seed) {
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(seed));
        int floorY = assembly.ground().floor().floorY();
        List<Placed> all = new ArrayList<>();
        for (BlockIntent intent : assembly.plan().localIntents()) {
            all.add(new Placed(intent.pos().right(), intent.pos().y() + floorY,
                    intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET, intent.state(),
                    intent.owner(), intent.priority()));
        }
        List<Placed> placed = all.stream().filter(p -> p.owner().startsWith(ShackComponent.OWNER))
                .toList();
        Map<String, List<Placed>> byOwner = new TreeMap<>();
        for (Placed p : placed) {
            byOwner.computeIfAbsent(p.owner(), ignored -> new ArrayList<>()).add(p);
        }
        Set<Long> floor = new HashSet<>();
        Set<Long> lip = new HashSet<>();
        for (Placed p : placed) {
            if (!p.owner().equals(ShackRoofPlanner.OWNER)) {
                continue;
            }
            if ("bottom".equals(p.state().properties().get("type"))) {
                assertEquals(floorY + 5, p.y(), "main roof is bottom slabs at floorY+5");
                floor.add(key(p.x(), p.z()));
            } else {
                assertEquals("top", p.state().properties().get("type"));
                assertEquals(floorY + 4, p.y(), "entrance eave is top slabs at floorY+4");
                lip.add(key(p.x(), p.z()));
            }
        }
        Set<Long> posts = new LinkedHashSet<>();
        Set<Long> bodies = new HashSet<>();
        for (Placed p : placed) {
            if (p.owner().equals(ShackComponent.STRUCTURE_OWNER)
                    && p.state().id().equals("minecraft:spruce_log") && p.y() == floorY) {
                posts.add(key(p.x(), p.z()));
            }
            if (p.owner().startsWith(ShackComponent.FURNITURE_OWNER)) {
                bodies.add(key(p.x(), p.z()));
            }
        }
        return new Built(assembly, floorY, all, placed, byOwner, floor, posts, lip, bodies);
    }

    private static List<Placed> owner(Built built, String id) {
        return built.byOwner().getOrDefault(ShackComponent.FURNITURE_OWNER + id, List.of());
    }

    private static Set<Long> positions(List<Placed> cells) {
        Set<Long> out = new HashSet<>();
        for (Placed p : cells) {
            out.add(key(p.x(), p.z()));
        }
        return out;
    }

    private static RectInt bounds(Set<Long> cells) {
        int x0 = Integer.MAX_VALUE;
        int x1 = Integer.MIN_VALUE;
        int z0 = Integer.MAX_VALUE;
        int z1 = Integer.MIN_VALUE;
        for (long k : cells) {
            x0 = Math.min(x0, xOf(k));
            x1 = Math.max(x1, xOf(k));
            z0 = Math.min(z0, zOf(k));
            z1 = Math.max(z1, zOf(k));
        }
        return new RectInt(x0, x1 + 1, z0, z1 + 1);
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
            assertEquals(dims[3], piece.reservedDepth(), piece.id()
                    + " reserved depth = body depth + two ~ rows");
            assertEquals(piece.depth() + 2, piece.reservedDepth(), piece.id());
            ComponentProfile profile = piece.profile();
            assertEquals("shack", profile.placement());
            assertEquals(ComponentProfile.TemplateKind.FURNITURE, profile.kind());
            assertEquals(ComponentProfile.TokenKind.AIR, profile.actionAt('~').kind(),
                    piece.id() + " ~ is AIR");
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
            int highest = variant.sections().stream().mapToInt(
                    ComponentProfile.SectionSpec::offset).max().orElseThrow();
            assertEquals(piece.height(), highest, piece.id()
                    + " highest authored row matches NBT furniture top (except trailing AIR)");
            // The trailing two depth rows are authored as AIR clearance layers,
            // so they show up as ~ cells and never as solid furniture rows.
            assertTrue(variant.sections().stream().flatMap(s -> s.grid().stream())
                    .anyMatch(row -> row.indexOf('~') >= 0), piece.id() + " authors ~ rows");
        }
        ComponentProfile forging = pack.furnitureTemplates().get("forging_furnace");
        ComponentProfile smelting = pack.furnitureTemplates().get("smelting_furnace");
        assertEquals(MaterialSlot.of("COBBLED_DEEPSLATE_STAIRS"),
                forging.glyphSlots().get(ComponentProfile.GlyphFamily.STAIR));
        assertEquals(MaterialSlot.of("COBBLED_DEEPSLATE_STAIRS"),
                smelting.glyphSlots().get(ComponentProfile.GlyphFamily.STAIR));
        ComponentProfile.TokenAction forgingUp = forging.actionAt('↑');
        assertEquals(ComponentProfile.TokenKind.STAIR, forgingUp.kind());
        assertEquals(MaterialSlot.of("COBBLED_DEEPSLATE_STAIRS"), forgingUp.slot(),
                "arrows use glyphSlots.STAIR");
        assertNull(forgingUp.block(), "arrows are glyph-driven, not block tokens");
        // Forging mixes stair materials: only the six deepslate-tile state
        // tokens stay explicit; every cobbled stair is an arrow glyph.
        List<Character> forgingExplicitStairs = new ArrayList<>();
        for (Map.Entry<Character, ComponentProfile.TokenAction> entry
                : forging.tokens().entrySet()) {
            if (entry.getValue().kind() == ComponentProfile.TokenKind.STAIR) {
                forgingExplicitStairs.add(entry.getKey());
                assertEquals(MaterialSlot.of("DEEPSLATE_TILE_STAIRS"),
                        entry.getValue().slot(), "explicit stairs are tile stairs only");
            }
        }
        assertEquals(6, forgingExplicitStairs.size());
        assertTrue(Set.copyOf(forgingExplicitStairs).containsAll(Set.of('l', 'm', 'n', 'o', 'p', 'q')));
        long smeltingExplicitStairs = smelting.tokens().values().stream()
                .filter(a -> a.kind() == ComponentProfile.TokenKind.STAIR).count();
        assertEquals(0, smeltingExplicitStairs, "smelting furnace stairs are entirely glyphs");
        assertTrue(arrowGlyphCount(smelting) >= 8, "smelting furnace uses arrows across layers");
        assertTrue(arrowGlyphCount(forging) >= 10, "forging furnace uses arrows for cobbled stairs");
        assertTrue(smelting.tokens().values().stream().noneMatch(a -> a.kind()
                == ComponentProfile.TokenKind.STAIR), "smelting furnace has no state table for stairs");
        // Ordinary room/cabinet furniture keeps the historical FLOOR+1 baseline.
        ComponentProfile bed = pack.furnitureTemplates().get("bed_set");
        assertEquals(1, bed.widths().get(0).sections().stream().mapToInt(
                ComponentProfile.SectionSpec::offset).min().orElseThrow(),
                "room furniture still starts at FLOOR+1");
    }

    private static void assertNull(Object value, String message) {
        assertTrue(value == null, message);
    }

    private static long arrowGlyphCount(ComponentProfile profile) {
        long count = 0;
        for (String row : profile.widths().get(0).sections().stream()
                .flatMap(s -> s.grid().stream()).toList()) {
            for (char glyph : row.toCharArray()) {
                if ("↑↓←→⇑⇓⇒⇐".indexOf(glyph) >= 0) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    void fixedStairSlotsAndHouseEnableShackByDefault() {
        var material = ConfigLoader.loadBundledMaterial("plains");
        SlotRule cobbled = material.slots().get(MaterialSlot.of("COBBLED_DEEPSLATE_STAIRS"));
        assertNotNull(cobbled, "fixed cobbled deepslate stairs slot exists");
        assertEquals("minecraft:cobbled_deepslate_stairs", cobbled.pinned().id());
        SlotRule tile = material.slots().get(MaterialSlot.of("DEEPSLATE_TILE_STAIRS"));
        assertNotNull(tile, "fixed deepslate tile stairs slot exists");
        assertEquals("minecraft:deepslate_tile_stairs", tile.pinned().id());
        BuildingConfig house = ConfigLoader.loadBundledBuilding("house");
        var rule = house.components().get("shack");
        assertNotNull(rule, "house.json enables shack at the root");
        assertTrue(rule.enabled());
        assertEquals(100, rule.chance());
        assertTrue(rule.count().max() >= 1);
    }

    // ----------------------------------------------------- generated real seeds

    @Test
    void generatedShacksFormLShapesAttachedToRealWallsWithReservedClearance() {
        for (long seed : GENERATED_SEEDS) {
            Built built = build(seed);
            assertFalse(built.placed().isEmpty(), "seed " + seed + " should generate a compact L shack");
            assertEquals(Set.copyOf(FIXTURES), built.byOwner().keySet().stream()
                    .filter(o -> o.startsWith(ShackComponent.FURNITURE_OWNER))
                    .map(o -> o.substring(ShackComponent.FURNITURE_OWNER.length()))
                    .collect(java.util.stream.Collectors.toSet()), "seed " + seed);
            assertEquals(3, owner(built, "anvil").size(), "seed " + seed);
            assertEquals(32, owner(built, "forging_furnace").size(), "seed " + seed);
            assertEquals(26, owner(built, "smelting_furnace").size(), "seed " + seed);
            assertEquals(2, owner(built, "smithing_table").size(), "seed " + seed);

            // No AIR/~ intents and no second physical wall: only cobble/log/roof/furniture.
            for (Placed p : built.placed()) {
                assertFalse(p.state().id().equals("minecraft:air"),
                        "seed " + seed + " ~ clearance is never written");
                assertTrue(p.owner().equals(ShackComponent.STRUCTURE_OWNER)
                        || p.owner().equals(ShackRoofPlanner.OWNER)
                        || p.owner().startsWith(ShackComponent.FURNITURE_OWNER), p.owner());
            }
            List<Placed> structure = built.byOwner().getOrDefault(ShackComponent.STRUCTURE_OWNER,
                    List.of());
            assertTrue(structure.stream().filter(p -> p.y() == built.floorY())
                    .allMatch(p -> p.state().id().equals("minecraft:cobblestone")
                            || p.state().id().equals("minecraft:spruce_log")));
            assertEquals(2, built.posts().size(), "seed " + seed + " has two entry corner posts");
            for (long post : built.posts()) {
                for (int dy = 0; dy < 5; dy++) {
                    int yy = built.floorY() + dy;
                    assertTrue(built.placed().stream().anyMatch(p -> p.x() == xOf(post)
                            && p.z() == zOf(post) && p.y() == yy
                            && p.owner().equals(ShackComponent.STRUCTURE_OWNER)
                            && p.state().id().equals("minecraft:spruce_log")
                            && "y".equals(p.state().properties().get("axis"))),
                            "post column is five CORNER_POST logs");
                }
            }
            long cobble = structure.stream().filter(p -> p.state().id().equals("minecraft:cobblestone"))
                    .count();
            assertEquals(built.floor().size() - built.posts().size(), cobble,
                    "cobble covers the actual outline except post bases");
            assertEquals(cobble + 10, structure.size(), "floor plus 2x5 posts only, no shack walls");

            // Roof: main bottom slabs cover exactly the floor outline; the
            // entrance lip is a one-cell-thick top-slab band outside that outline.
            long roofBottom = built.placed().stream()
                    .filter(p -> p.owner().equals(ShackRoofPlanner.OWNER)
                            && "bottom".equals(p.state().properties().get("type"))).count();
            long roofTop = built.placed().stream()
                    .filter(p -> p.owner().equals(ShackRoofPlanner.OWNER)
                            && "top".equals(p.state().properties().get("type"))).count();
            assertEquals(built.floor().size(), roofBottom,
                    "main bottom-slab roof covers exactly the actual floor outline");
            assertEquals(built.lip().size(), roofTop,
                    "top-slab eave exists only along the entrance boundary lip");
            assertFalse(built.lip().isEmpty(), "seed " + seed + " has an entrance eave");
            for (long lip : built.lip()) {
                assertFalse(built.floor().contains(lip), "eave lip stays outside the floor");
                boolean adjacent = built.floor().contains(key(xOf(lip) + 1, zOf(lip)))
                        || built.floor().contains(key(xOf(lip) - 1, zOf(lip)))
                        || built.floor().contains(key(xOf(lip), zOf(lip) + 1))
                        || built.floor().contains(key(xOf(lip), zOf(lip) - 1));
                assertTrue(adjacent, "eave lip follows the outline boundary");
            }
            for (Placed roof : built.placed()) {
                if (roof.owner().equals(ShackRoofPlanner.OWNER)) {
                    assertEquals(roof.state().id(), "minecraft:dark_oak_slab");
                    assertEquals("false", roof.state().properties().get("waterlogged"));
                    assertEquals(ShackRoofPlanner.PRIORITY, roof.priority());
                }
            }

            // L outline: not a fixed 9x9 and not a filled giant rectangle.
            RectInt bbox = bounds(built.floor());
            int bboxArea = (bbox.x1() - bbox.x0()) * (bbox.z1() - bbox.z0());
            assertTrue(built.floor().size() < bboxArea * 0.85,
                    "seed " + seed + " floor is an irregular orthogonal outline, floor="
                            + built.floor().size() + " bbox=" + bbox);
            assertTrue(bboxArea - built.floor().size() >= 12,
                    "seed " + seed + " leaves a substantial notch instead of a big rectangle");
            assertTrue(Math.max(bbox.x1() - bbox.x0(), bbox.z1() - bbox.z0()) > 9
                            || Math.min(bbox.x1() - bbox.x0(), bbox.z1() - bbox.z0()) != 9,
                    "outline is not the retired fixed square");

            // Every furniture body cell lies on the shed floor, and bodies never overlap.
            Map<Long, String> bodyOwner = new HashMap<>();
            for (String id : FIXTURES) {
                for (long cell : positions(owner(built, id))) {
                    assertTrue(built.floor().contains(cell), "seed " + seed + " " + id
                            + " body on shed floor");
                    String other = bodyOwner.putIfAbsent(cell, id);
                    assertTrue(other == null || other.equals(id),
                            "seed " + seed + " furniture bodies overlap at " + cell);
                }
            }

            // Two large furnace-line fixtures are backed by real exterior walls
            // near the entrance and keep two real clearance rows in front.
            Side entrance = built.assembly().ground().entranceAnchor().side();
            int ex = built.assembly().ground().entranceAnchor().x();
            int ez = built.assembly().ground().entranceAnchor().z();
            CellSet wallCells = built.assembly().groundShell().wallCells();
            for (String big : List.of("forging_furnace", "smelting_furnace")) {
                int width = big.equals("forging_furnace") ? 4 : 3;
                int depth = big.equals("forging_furnace") ? 4 : 3;
                Set<Long> body = positions(owner(built, big));
                RectInt r = bounds(body);
                Direction outward = null;
                RectInt wallBack = null;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    boolean alongX = d.getAxis() == Direction.Axis.X;
                    int extentAlongD = alongX ? r.x1() - r.x0() : r.z1() - r.z0();
                    int extentAcross = alongX ? r.z1() - r.z0() : r.x1() - r.x0();
                    if (extentAlongD != depth || extentAcross != width) {
                        continue;
                    }
                    List<int[]> back = new ArrayList<>();
                    if (d == Direction.NORTH) {
                        for (int x = r.x0(); x < r.x1(); x++) back.add(new int[]{x, r.z1() - 1});
                    } else if (d == Direction.SOUTH) {
                        for (int x = r.x0(); x < r.x1(); x++) back.add(new int[]{x, r.z0()});
                    } else if (d == Direction.EAST) {
                        for (int z = r.z0(); z < r.z1(); z++) back.add(new int[]{r.x0(), z});
                    } else {
                        for (int z = r.z0(); z < r.z1(); z++) back.add(new int[]{r.x1() - 1, z});
                    }
                    boolean allWall = true;
                    int bx0 = Integer.MAX_VALUE, bx1 = Integer.MIN_VALUE;
                    int bz0 = Integer.MAX_VALUE, bz1 = Integer.MIN_VALUE;
                    for (int[] cell : back) {
                        int wx = cell[0] - d.getStepX();
                        int wz = cell[1] - d.getStepZ();
                        if (!wallCells.contains(wx, wz)) {
                            allWall = false;
                            break;
                        }
                        bx0 = Math.min(bx0, wx);
                        bx1 = Math.max(bx1, wx);
                        bz0 = Math.min(bz0, wz);
                        bz1 = Math.max(bz1, wz);
                    }
                    if (allWall) {
                        outward = d;
                        wallBack = new RectInt(bx0, bx1 + 1, bz0, bz1 + 1);
                        break;
                    }
                }
                assertNotNull(outward, "seed " + seed + " " + big
                        + " back row must sit against real exterior wall cells");
                assertNotNull(wallBack);
                for (int wx = wallBack.x0(); wx < wallBack.x1(); wx++) {
                    for (int wz = wallBack.z0(); wz < wallBack.z1(); wz++) {
                        int dist = Math.max(Math.abs(wx - ex), Math.abs(wz - ez));
                        assertTrue(dist <= 14, "seed " + seed + " " + big
                                + " must hug a wall near the entrance, dist=" + dist);
                    }
                }
                // Two full rows directly in front are on the shed floor, free of any body.
                for (int step = 1; step <= 2; step++) {
                    for (int along = 0; along < width; along++) {
                        int fx;
                        int fz;
                        if (outward == Direction.NORTH) {
                            fx = r.x0() + along;
                            fz = r.z0() - step;
                        } else if (outward == Direction.SOUTH) {
                            fx = r.x0() + along;
                            fz = r.z1() - 1 + step;
                        } else if (outward == Direction.EAST) {
                            fx = r.x1() - 1 + step;
                            fz = r.z0() + along;
                        } else {
                            fx = r.x0() - step;
                            fz = r.z0() + along;
                        }
                        long k = key(fx, fz);
                        assertTrue(built.floor().contains(k), "seed " + seed + " " + big
                                + " front clearance row must be covered by shed floor at " + fx + "," + fz);
                        assertFalse(built.bodies().contains(k), "seed " + seed + " " + big
                                + " front clearance cannot be occupied at " + fx + "," + fz);
                    }
                }
            }

            // Low fixtures sit on the return edge far from the entrance, facing
            // back toward it. Their two-row working clearance is on the floor and
            // no body occupies it. Their widths (4+2) determine the wing length.
            for (String small : List.of("anvil", "smithing_table")) {
                int width = small.equals("anvil") ? 4 : 2;
                int depth = small.equals("anvil") ? 3 : 1;
                Set<Long> body = positions(owner(built, small));
                RectInt r = bounds(body);
                assertEquals(depth, r.x1() - r.x0(), small + " depth runs along the entry axis");
                boolean westOfEntry = (r.x0() + r.x1() - 1) / 2.0 < ex;
                // The anvil's template is sparse (columns 0/2 have no standing
                // token), so reconstruct the full authored width from its facing:
                // facing east stacks columns toward the north, facing west toward
                // the south. The reserved clearance rows cover the full width.
                int z0 = westOfEntry ? r.z0() : r.z1() - width;
                int z1 = z0 + width;
                for (int step = 1; step <= 2; step++) {
                    for (int z = z0; z < z1; z++) {
                        int fx = westOfEntry ? r.x1() - 1 + step : r.x0() - step;
                        long k = key(fx, z);
                        assertTrue(built.floor().contains(k), "seed " + seed + " " + small
                                + " return-edge clearance must be floor at " + fx + "," + z);
                        assertFalse(built.bodies().contains(k), "seed " + seed + " " + small
                                + " return-edge clearance cannot be occupied at " + fx + "," + z);
                    }
                }
            }
            double smallMin = Double.MAX_VALUE;
            for (String small : List.of("anvil", "smithing_table")) {
                RectInt r = bounds(positions(owner(built, small)));
                smallMin = Math.min(smallMin, Math.abs((r.x0() + r.x1() - 1) / 2.0 - ex));
            }
            double bigMax = 0;
            for (String big : List.of("forging_furnace", "smelting_furnace")) {
                RectInt r = bounds(positions(owner(built, big)));
                bigMax = Math.max(bigMax, Math.abs((r.x0() + r.x1() - 1) / 2.0 - ex));
            }
            assertTrue(smallMin > bigMax, "seed " + seed + " low fixtures sit farther from the "
                    + "entrance than both wall-backed furnaces; small=" + smallMin + " big=" + bigMax);

            // Entry and every clearance/passage cell are reachable from the real
            // landing through the shed floor; bodies and posts are the only blockers.
            assertReachable(built, seed, entrance);
        }
    }

    private static void assertReachable(Built built, long seed, Side entrance) {
        CellSet landing = built.assembly().ground().entryLanding();
        Set<Long> blocked = new HashSet<>(built.bodies());
        blocked.addAll(built.posts());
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
                boolean passable = (built.floor().contains(nk) && !blocked.contains(nk))
                        || landing.contains(nx, nz);
                if (passable && seen.add(nk)) {
                    queue.addLast(nk);
                }
            }
        }
        assertTrue(seen.stream().anyMatch(k -> built.floor().contains(k)),
                "seed " + seed + " landing must connect into the shed floor");
        for (long floor : built.floor()) {
            if (!blocked.contains(floor)) {
                assertTrue(seen.contains(floor), "seed " + seed + " unreachable shed floor cell "
                        + xOf(floor) + "," + zOf(floor));
            }
        }
        // Explicit clearance cells are non-body floor cells, hence covered above;
        // double-check no body cell is treated as passage.
        for (long body : built.bodies()) {
            assertFalse(landing.contains(xOf(body), zOf(body)),
                    "seed " + seed + " furniture body must not stand on the entry landing");
        }
    }

    @Test
    void generatedOutlinesAdaptToDifferentContoursInsteadOfOneFixedShape() {
        Set<String> shapes = new LinkedHashSet<>();
        Set<Integer> sizes = new LinkedHashSet<>();
        for (long seed : GENERATED_SEEDS) {
            Built built = build(seed);
            RectInt bbox = bounds(built.floor());
            int width = bbox.x1() - bbox.x0();
            int depth = bbox.z1() - bbox.z0();
            shapes.add(width + "x" + depth + "@" + bbox.x0() + "," + bbox.z0());
            sizes.add(built.floor().size());
            // Roof follows the actual outline: no roof columns outside floor + lip.
            for (Placed p : built.placed()) {
                if (!p.owner().equals(ShackRoofPlanner.OWNER)) {
                    continue;
                }
                long k = key(p.x(), p.z());
                assertTrue(built.floor().contains(k) || built.lip().contains(k),
                        "roof stays on the actual outline or its entry lip");
            }
            // Floor cells are not a single rectangle; there is at least one
            // missing corner cell inside the bbox (stair-stepped orthogonal shape).
            int missing = 0;
            for (int x = bbox.x0(); x < bbox.x1(); x++) {
                for (int z = bbox.z0(); z < bbox.z1(); z++) {
                    if (!built.floor().contains(key(x, z))) {
                        missing++;
                    }
                }
            }
            assertTrue(missing > 0, "seed " + seed + " outline is not a filled rectangle");
        }
        assertTrue(shapes.size() >= 4, "different contours produce different L footprints: " + shapes);
        assertTrue(sizes.size() >= 4, "enlarged/stepped contours change floor area: " + sizes);
    }

    @Test
    void seedsWithoutACompactAttachableWallPairSkipInsteadOfDroppingTheShackFarAway() {
        for (long seed : new long[]{3, 4, 11}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(seed));
            long shackIntents = assembly.plan().localIntents().stream()
                    .filter(i -> i.owner().startsWith(ShackComponent.OWNER)).count();
            assertEquals(0, shackIntents, "seed " + seed + " has no compact L attachment and must skip; "
                    + "no furniture may be dropped far from the entrance");
            for (String id : FIXTURES) {
                assertTrue(assembly.plan().localIntents().stream()
                        .noneMatch(i -> i.owner().equals(ShackComponent.FURNITURE_OWNER + id)),
                        "seed " + seed + " must not place " + id + " without a shack");
            }
        }
    }

    @Test
    void smeltingFurnacePiercesRoofAtHigherPriorityAndCompilesWithoutConflicts() {
        assertTrue(ShackComponent.SMELTING_PRIORITY > ShackComponent.FURNITURE_PRIORITY);
        assertTrue(ShackComponent.FURNITURE_PRIORITY > ShackComponent.STRUCTURE_PRIORITY);
        assertTrue(ShackComponent.STRUCTURE_PRIORITY > ShackRoofPlanner.PRIORITY);
        assertTrue(ShackRoofPlanner.PRIORITY > HouseBlockPlanner.COMPONENT_PRIORITY);
        long seed = 0L;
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
        // The smelter outranks every ordinary registered component base priority
        // and every existing config-driven component can only climb by replacement.
        for (String id : HouseComponents.supportedIds()) {
            if (id.equals("shack")) {
                continue;
            }
            assertTrue(HouseBlockPlanner.COMPONENT_PRIORITY <= ShackComponent.SMELTING_PRIORITY);
        }
        BlockSpec roofState = BlockSpec.slab("minecraft:dark_oak_slab", true);
        BlockSpec smeltState = BlockSpec.of("minecraft:cobbled_deepslate");
        assertTrue(BlockIntentMerger.replaces(roofState, ShackRoofPlanner.OWNER,
                ShackRoofPlanner.PRIORITY, false, smeltState,
                ShackComponent.FURNITURE_OWNER + "smelting_furnace",
                ShackComponent.SMELTING_PRIORITY, false, "smelter-through-roof"),
                "a future raised smelter flue may pierce the shack roof");
        assertFalse(BlockIntentMerger.replaces(smeltState,
                        ShackComponent.FURNITURE_OWNER + "smelting_furnace",
                        ShackComponent.SMELTING_PRIORITY, false, roofState, ShackRoofPlanner.OWNER,
                        ShackRoofPlanner.PRIORITY, false, "roof-over-smelter"),
                "the shack roof never replaces smelter tokens");
        List<WorldIntent> compiled = BlockIntentCompiler.compile(built.assembly().plan(),
                context(seed));
        long smeltCompiled = compiled.stream()
                .filter(i -> i.owner().equals(ShackComponent.FURNITURE_OWNER + "smelting_furnace"))
                .count();
        assertEquals(smelt.size(), smeltCompiled,
                "BlockIntentCompiler keeps every smelting-furnace token (no conflict loss)");
        assertTrue(compiled.stream().anyMatch(i -> i.owner().equals(ShackRoofPlanner.OWNER)));
        assertTrue(compiled.stream().filter(i -> i.owner().startsWith(ShackComponent.OWNER))
                        .noneMatch(i -> i.state().id().equals("minecraft:air")),
                "compiled shack world intents never contain clearance AIR");
    }
}
