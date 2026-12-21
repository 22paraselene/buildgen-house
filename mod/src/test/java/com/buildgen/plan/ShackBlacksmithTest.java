package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Blacksmith templates converted from NBT + fixed-square shack with a search-based furniture layout. */
class ShackBlacksmithTest {
    private static final int W = 9;
    private static final int D = 9;

    private static GenerationContext context(long seed) {
        return new GenerationContext("residential", "plains", seed, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile());
    }

    private record Placed(int x, int y, int z, BlockSpec state, String owner) {
    }

    private static List<Placed> shackIntents(HousePlan plan, int floorY) {
        List<Placed> out = new ArrayList<>();
        for (BlockIntent intent : plan.localIntents()) {
            if (intent.owner().startsWith(ShackComponent.OWNER)) {
                out.add(new Placed(intent.pos().right(), intent.pos().y() + floorY,
                        intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET,
                        intent.state(), intent.owner()));
            }
        }
        return out;
    }

    private static List<Placed> owned(List<Placed> placed, String prefix) {
        return placed.stream().filter(p -> p.owner().startsWith(prefix)).toList();
    }

    private static String key(int a, int b) {
        return a + "," + b;
    }

    private static String stateText(BlockSpec state) {
        StringBuilder props = new StringBuilder();
        for (String name : new java.util.TreeSet<>(state.properties().keySet())) {
            if (!props.isEmpty()) {
                props.append(", ");
            }
            props.append(name).append('=').append(state.properties().get(name));
        }
        return state.id() + (props.isEmpty() ? "" : " {" + props + "}");
    }

    private static int countStates(Map<String, Integer> states, String prefix, String... contains) {
        int total = 0;
        for (Map.Entry<String, Integer> entry : states.entrySet()) {
            if (!entry.getKey().startsWith(prefix)) {
                continue;
            }
            boolean matches = true;
            for (String part : contains) {
                if (!entry.getKey().contains(part)) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                total += entry.getValue();
            }
        }
        return total;
    }

    @Test
    void fourFixturesOptIntoShackPlacementAndKeepNbtFootprintsAndStates() {
        var pack = com.buildgen.config.ConfigLoader.loadBundledStylePack("plains");
        List<ShackComponent.FurniturePiece> pieces = ShackComponent.pieces(pack);
        assertEquals(Set.of("anvil", "forging_furnace", "smelting_furnace", "smithing_table"),
                pieces.stream().map(ShackComponent.FurniturePiece::id)
                        .collect(java.util.stream.Collectors.toSet()));
        Map<String, int[]> footprint = new HashMap<>();
        for (ShackComponent.FurniturePiece piece : pieces) {
            assertEquals("shack", piece.profile().placement(), piece.id());
            assertEquals(ComponentProfile.TemplateKind.FURNITURE, piece.profile().kind());
            footprint.put(piece.id(), new int[]{piece.width(), piece.depth(), piece.height()});
        }
        assertEquals(4, footprint.get("anvil")[0]);
        assertEquals(3, footprint.get("anvil")[1]);
        assertEquals(1, footprint.get("anvil")[2]);
        assertEquals(2, footprint.get("smithing_table")[0]);
        assertEquals(1, footprint.get("smithing_table")[1]);
        assertEquals(3, footprint.get("smelting_furnace")[0]);
        assertEquals(3, footprint.get("smelting_furnace")[1]);
        assertEquals(4, footprint.get("smelting_furnace")[2]);
        assertEquals(4, footprint.get("forging_furnace")[0]);
        assertEquals(4, footprint.get("forging_furnace")[1]);
        assertEquals(3, footprint.get("forging_furnace")[2]);

        var anvil = pack.furnitureTemplates().get("anvil").widths().get(0);
        assertEquals(List.of(".A..", "...W", "...s"), anvil.sections().get(0).grid());
        var smithing = pack.furnitureTemplates().get("smithing_table").widths().get(0);
        assertEquals(List.of("GS"), smithing.sections().get(0).grid());
    }

    /** Footprint rectangle in shack coordinates (row=depth from back wall, col=tangent). */
    private static int[] footprintRect(ShackFurniturePacker.Placement p, int width) {
        ShackComponent.FurniturePiece piece = p.piece();
        return switch (p.wall()) {
            case BACK -> new int[]{p.startRow(), p.startRow() + piece.depth() - 1,
                    p.startCol(), p.startCol() + piece.width() - 1};
            case LEFT -> new int[]{p.startRow(), p.startRow() + piece.width() - 1, 0,
                    piece.depth() - 1};
            case RIGHT -> new int[]{p.startRow(), p.startRow() + piece.width() - 1,
                    width - piece.depth(), width - 1};
        };
    }

    private static Set<String> footprintCells(ShackFurniturePacker.Placement p, int width) {
        int[] r = footprintRect(p, width);
        Set<String> cells = new HashSet<>();
        for (int row = r[0]; row <= r[1]; row++) {
            for (int col = r[2]; col <= r[3]; col++) {
                cells.add(key(row, col));
            }
        }
        return cells;
    }

    private static int reachableFromEntry(int width, int depth, Set<String> blocked) {
        boolean[][] free = new boolean[depth][width];
        for (int r = 0; r < depth; r++) {
            for (int c = 0; c < width; c++) {
                free[r][c] = !blocked.contains(key(r, c))
                        && !(r == depth - 1 && (c == 0 || c == width - 1));
            }
        }
        boolean[][] seen = new boolean[depth][width];
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        for (int c = 1; c < width - 1; c++) {
            seen[depth - 1][c] = true;
            queue.add(new int[]{depth - 1, c});
        }
        int count = 0;
        while (!queue.isEmpty()) {
            int[] at = queue.removeFirst();
            count++;
            for (int[] step : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int r = at[0] + step[0];
                int c = at[1] + step[1];
                if (r >= 0 && r < depth && c >= 0 && c < width && free[r][c] && !seen[r][c]) {
                    seen[r][c] = true;
                    queue.add(new int[]{r, c});
                }
            }
        }
        return count;
    }

    private void assertPackedAlongWalls(int width, int depth, List<ShackComponent.FurniturePiece> pieces,
            List<ShackFurniturePacker.Placement> layout) {
        assertEquals(pieces.size(), layout.size());
        assertEquals(pieces.stream().map(ShackComponent.FurniturePiece::id).collect(
                        java.util.stream.Collectors.toSet()),
                layout.stream().map(p -> p.piece().id()).collect(java.util.stream.Collectors.toSet()));
        Set<String> all = new HashSet<>();
        for (ShackFurniturePacker.Placement p : layout) {
            int[] r = footprintRect(p, width);
            assertTrue(r[0] >= 0 && r[1] < depth && r[2] >= 0 && r[3] < width,
                    p.piece().id() + " leaves the shack at " + java.util.Arrays.toString(r));
            assertTrue(r[1] < depth - 2, "two entry rows stay free of furniture: " + p.piece().id());
            switch (p.wall()) {
                case BACK -> assertEquals(0, r[0], "BACK must sit on the back virtual wall line");
                case LEFT -> assertEquals(0, r[2], "LEFT must sit on the left virtual wall line");
                case RIGHT -> assertEquals(width - 1, r[3], "RIGHT must sit on the right virtual wall line");
            }
            Set<String> cells = footprintCells(p, width);
            for (String cell : cells) {
                assertTrue(all.add(cell), p.piece().id() + " overlaps another footprint at " + cell);
            }
        }
        int area = pieces.stream().mapToInt(p -> p.width() * p.depth()).sum();
        int reachable = reachableFromEntry(width, depth, all);
        assertEquals(width * depth - area - 2, reachable,
                "the furniture footprints leave one connected indoor space from the entry");
        // Each fixture has at least one working cell directly beyond its open face.
        for (ShackFurniturePacker.Placement p : layout) {
            int[] r = footprintRect(p, width);
            List<String> approach = new ArrayList<>();
            switch (p.wall()) {
                case BACK -> {
                    for (int c = r[2]; c <= r[3]; c++) {
                        approach.add(key(r[1] + 1, c));
                    }
                }
                case LEFT -> {
                    for (int row = r[0]; row <= r[1]; row++) {
                        approach.add(key(row, r[3] + 1));
                    }
                }
                case RIGHT -> {
                    for (int row = r[0]; row <= r[1]; row++) {
                        approach.add(key(row, r[2] - 1));
                    }
                }
            }
            assertTrue(approach.stream().anyMatch(cell -> !all.contains(cell)),
                    p.piece().id() + " has no free working cell");
        }
    }

    @Test
    void packerDerivesLayoutForNominalSquareAndRecomputesAfterEnlargementOrNewFixtures() {
        var pack = com.buildgen.config.ConfigLoader.loadBundledStylePack("plains");
        List<ShackComponent.FurniturePiece> pieces = ShackComponent.pieces(pack);
        List<ShackFurniturePacker.Placement> nominal = ShackFurniturePacker.pack(W, D, pieces);
        assertPackedAlongWalls(W, D, pieces, nominal);
        assertTrue(nominal.stream().anyMatch(p -> p.wall() == ShackFurniturePacker.Wall.LEFT)
                        && nominal.stream().anyMatch(p -> p.wall() == ShackFurniturePacker.Wall.RIGHT),
                "the four fixtures spread over the back and both side virtual wall lines");

        // Same templates, bigger rectangles: positions are recomputed, never copied from 9x9.
        for (int[] dims : new int[][]{{10, 10}, {11, 11}, {12, 10}, {13, 13}}) {
            List<ShackFurniturePacker.Placement> grown =
                    ShackFurniturePacker.pack(dims[0], dims[1], pieces);
            assertPackedAlongWalls(dims[0], dims[1], pieces, grown);
        }
        // A newly registered shack template (here a synthetic 2x2 bench) is picked up as an
        // ordinary piece of furniture; no position table or hard-coded id list is involved.
        ComponentProfile profile = pack.furnitureTemplates().get("smithing_table");
        List<ShackComponent.FurniturePiece> extended = new ArrayList<>(pieces);
        extended.add(new ShackComponent.FurniturePiece("new_bench", profile, 2, 2, 1));
        List<ShackFurniturePacker.Placement> withNew = ShackFurniturePacker.pack(11, 11, extended);
        assertPackedAlongWalls(11, 11, extended, withNew);
        assertTrue(withNew.stream().anyMatch(p -> p.piece().id().equals("new_bench")),
                "a new shack furniture template is placed automatically");
    }

    @Test
    void generatedHouseUsesFixedSquareNoWallsAndAutoPlacedFurnitureStates() {
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(0L));
        int floorY = assembly.ground().floor().floorY();
        List<Placed> placed = shackIntents(assembly.plan(), floorY);
        List<Placed> structure = owned(placed, ShackComponent.STRUCTURE_OWNER);
        List<Placed> roof = owned(placed, ShackRoofPlanner.OWNER);

        // Fixed 9x9: 81 interior cells, two replaced by post bases => 79 cobble + 10 logs.
        assertEquals(79, structure.stream().filter(p -> p.state().id().equals("minecraft:cobblestone")).count());
        assertEquals(10, structure.stream().filter(p -> p.state().id().equals("minecraft:spruce_log")).count());
        assertEquals(89, structure.size());
        assertEquals(Set.of("minecraft:cobblestone", "minecraft:spruce_log"),
                structure.stream().map(p -> p.state().id()).collect(java.util.stream.Collectors.toSet()),
                "the shed adds no physical wall blocks at all");
        assertTrue(structure.stream().filter(p -> p.state().id().equals("minecraft:cobblestone"))
                .allMatch(p -> p.y() == floorY));
        assertTrue(structure.stream().filter(p -> p.state().id().equals("minecraft:spruce_log"))
                .allMatch(p -> p.state().properties().equals(Map.of("axis", "y"))
                        && p.y() >= floorY && p.y() < floorY + 5));
        Set<String> postColumns = new HashSet<>();
        structure.stream().filter(p -> p.state().id().equals("minecraft:spruce_log"))
                .forEach(p -> postColumns.add(key(p.x(), p.z())));
        assertEquals(2, postColumns.size());

        Set<String> interior = new HashSet<>();
        int ix0 = Integer.MAX_VALUE, ix1 = Integer.MIN_VALUE;
        int iz0 = Integer.MAX_VALUE, iz1 = Integer.MIN_VALUE;
        for (Placed cell : structure) {
            if (cell.y() != floorY) {
                continue;
            }
            interior.add(key(cell.x(), cell.z()));
            ix0 = Math.min(ix0, cell.x());
            ix1 = Math.max(ix1, cell.x());
            iz0 = Math.min(iz0, cell.z());
            iz1 = Math.max(iz1, cell.z());
        }
        assertEquals(81, interior.size());
        assertEquals(9, ix1 - ix0 + 1);
        assertEquals(9, iz1 - iz0 + 1);
        for (int x = ix0; x <= ix1; x++) {
            for (int z = iz0; z <= iz1; z++) {
                assertTrue(interior.contains(key(x, z)), "missing interior floor at " + x + "," + z);
            }
        }

        // Furniture bodies are written from the same auto-packed layout, inside the floor.
        Map<String, Integer> furnitureCounts = new HashMap<>();
        Map<String, String> footPrintOccupied = new HashMap<>();
        for (Placed cell : owned(placed, ShackComponent.FURNITURE_OWNER)) {
            String id = cell.owner().substring(ShackComponent.FURNITURE_OWNER.length());
            furnitureCounts.merge(id, 1, Integer::sum);
            assertTrue(cell.y() >= floorY + 1 && cell.y() <= floorY + 4);
            assertTrue(interior.contains(key(cell.x(), cell.z())),
                    id + " token outside fixed 9x9 interior at " + cell.x() + "," + cell.z());
            assertFalse(postColumns.contains(key(cell.x(), cell.z())),
                    id + " token runs into a front post");
            String otherOwner = footPrintOccupied.putIfAbsent(key(cell.x(), cell.z()), id);
            assertTrue(otherOwner == null || otherOwner.equals(id),
                    "two furniture footprints overlap at " + cell.x() + "," + cell.z());
        }
        assertEquals(Map.of("anvil", 3, "forging_furnace", 32, "smelting_furnace", 26,
                "smithing_table", 2), furnitureCounts);

        Map<String, Integer> states = new java.util.TreeMap<>();
        for (Placed cell : owned(placed, ShackComponent.FURNITURE_OWNER)) {
            states.merge(stateText(cell.state()), 1, Integer::sum);
        }
        assertEquals(20, states.get("minecraft:cobbled_deepslate"),
                "smelting furnace 16 solid deepslate + forging furnace 4");
        assertEquals(1, states.get("minecraft:lava {level=0}"));
        assertEquals(1, countStates(states, "minecraft:blast_furnace", "lit=false"),
                "blast furnace keeps its unlit state; facing rotates with its virtual wall");
        assertEquals(4, states.get("minecraft:magma_block"));
        assertEquals(1, countStates(states, "minecraft:anvil", "facing="));
        assertEquals(1, states.get("minecraft:water_cauldron {level=3}"));
        assertEquals(1, states.get("minecraft:birch_slab {type=bottom}"));
        assertEquals(1, states.get("minecraft:smithing_table"));
        assertEquals(1, countStates(states, "minecraft:grindstone", "face=floor", "facing="));
        assertEquals(22, countStates(states, "minecraft:cobbled_deepslate_stairs"),
                "forging furnace 14 + smelting furnace 8; facings/shapes rotate with the wall");
        assertEquals(4, countStates(states, "minecraft:cobbled_deepslate_stairs", "half=top"),
                "forging furnace keeps its four top-stair blocks");
        assertEquals(8, countStates(states, "minecraft:deepslate_tile_stairs"));

        // Fixed-square mono-pitch roof: 11x9 main canopy + 11x1 lower eave lip = 110 slabs.
        assertEquals(110, roof.size());
        Map<String, Integer> roofCounts = new java.util.TreeMap<>();
        for (Placed slab : roof) {
            roofCounts.merge(stateText(slab.state()), 1, Integer::sum);
        }
        assertEquals(Map.of(
                "minecraft:dark_oak_slab {type=bottom, waterlogged=false}", 99,
                "minecraft:dark_oak_slab {type=top, waterlogged=false}", 11), roofCounts);
        int rx0 = Integer.MAX_VALUE, rx1 = Integer.MIN_VALUE;
        int rz0 = Integer.MAX_VALUE, rz1 = Integer.MIN_VALUE;
        for (Placed slab : roof) {
            if (slab.state().properties().get("type").equals("bottom")) {
                assertEquals(floorY + 5, slab.y());
            } else {
                assertEquals(floorY + 4, slab.y());
            }
            rx0 = Math.min(rx0, slab.x());
            rx1 = Math.max(rx1, slab.x());
            rz0 = Math.min(rz0, slab.z());
            rz1 = Math.max(rz1, slab.z());
        }
        // Exactly one roof axis overhangs the 9-cell interior on both sides, the other only
        // extends one row beyond the entry-side eave (and never behind the back wall line).
        int outX = rx1 - rx0 + 1;
        int outZ = rz1 - rz0 + 1;
        assertTrue(outX == 11 && outZ == 10 || outX == 10 && outZ == 11,
                "roof outline must be 11 wide x 10 deep (one extra eave row), got "
                        + outX + "x" + outZ);
        assertTrue(outX == 11 || outZ == 11);
        Set<String> unique = new HashSet<>();
        for (Placed p : placed) {
            assertTrue(unique.add(p.x() + "," + p.y() + "," + p.z()));
        }
        assertEquals(placed.size(), unique.size());
        assertEquals(262, placed.size(), "89 structure + 110 roof + 63 furniture blocks");
    }

    @Test
    void fixedSquareAndAutoLayoutHoldAcrossSeeds() {
        for (long seed : new long[]{0, 1, 2, 3, 4, 5, 6, 7, 11, 12, 29}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(seed));
            int floorY = assembly.ground().floor().floorY();
            List<Placed> placed = shackIntents(assembly.plan(), floorY);
            List<Placed> structure = owned(placed, ShackComponent.STRUCTURE_OWNER);
            List<Placed> roof = owned(placed, ShackRoofPlanner.OWNER);
            assertEquals(89, structure.size(), "seed " + seed + " fixed 9x9 floor/posts, no walls");
            assertEquals(110, roof.size(), "seed " + seed + " fixed square shed roof");
            Set<String> interior = new HashSet<>();
            int ix0 = Integer.MAX_VALUE, ix1 = Integer.MIN_VALUE;
            int iz0 = Integer.MAX_VALUE, iz1 = Integer.MIN_VALUE;
            for (Placed p : structure) {
                if (p.y() == floorY && (p.state().id().equals("minecraft:cobblestone")
                        || p.state().id().equals("minecraft:spruce_log"))) {
                    interior.add(key(p.x(), p.z()));
                    ix0 = Math.min(ix0, p.x());
                    ix1 = Math.max(ix1, p.x());
                    iz0 = Math.min(iz0, p.z());
                    iz1 = Math.max(iz1, p.z());
                }
            }
            assertEquals(81, interior.size(), "seed " + seed);
            int extentX = ix1 - ix0 + 1;
            int extentZ = iz1 - iz0 + 1;
            assertTrue(extentX == 9 && extentZ == 9, "seed " + seed + " interior must be a 9x9 square");
            RectInt inside = new RectInt(ix0, ix1 + 1, iz0, iz1 + 1);
            assertTrue(CellSet.of(inside).intersection(assembly.groundShell().structuralCells()).isEmpty(),
                    "seed " + seed + " shack floor stays outside the host structural envelope");
            Map<String, String> furnitureCells = new HashMap<>();
            for (String expected : List.of("anvil", "forging_furnace", "smelting_furnace",
                    "smithing_table")) {
                int count = 0;
                for (Placed p : placed) {
                    if (!p.owner().equals(ShackComponent.FURNITURE_OWNER + expected)) {
                        continue;
                    }
                    count++;
                    assertTrue(interior.contains(key(p.x(), p.z())),
                            "seed " + seed + " " + expected + " outside interior");
                    String otherOwner = furnitureCells.putIfAbsent(key(p.x(), p.z()), expected);
                    assertTrue(otherOwner == null || otherOwner.equals(expected),
                            "seed " + seed + " furniture footprints overlap at " + p.x() + "," + p.z());
                }
                assertTrue(count > 0, "seed " + seed + " missing " + expected);
            }
            assertTrue(placed.stream().filter(p -> p.owner().startsWith(ShackComponent.FURNITURE_OWNER))
                    .allMatch(p -> p.y() >= floorY + 1 && p.y() <= floorY + 4));
            // Roof side identification: one axis has both sides overhanging, the other only
            // the entry/eave side. Never assume which compass side the packer chose.
            int rx0 = Integer.MAX_VALUE, rx1 = Integer.MIN_VALUE;
            int rz0 = Integer.MAX_VALUE, rz1 = Integer.MIN_VALUE;
            for (Placed slab : roof) {
                rx0 = Math.min(rx0, slab.x());
                rx1 = Math.max(rx1, slab.x());
                rz0 = Math.min(rz0, slab.z());
                rz1 = Math.max(rz1, slab.z());
            }
            boolean matches = (rx0 == ix0 - 1 && rx1 == ix1 + 1 && rz0 == iz0 - 1 && rz1 == iz1)
                    || (rx0 == ix0 - 1 && rx1 == ix1 + 1 && rz0 == iz0 && rz1 == iz1 + 1)
                    || (rx0 == ix0 && rx1 == ix1 + 1 && rz0 == iz0 - 1 && rz1 == iz1 + 1)
                    || (rx0 == ix0 - 1 && rx1 == ix1 && rz0 == iz0 - 1 && rz1 == iz1 + 1);
            assertTrue(matches, "seed " + seed + " roof must overhang both sides on one axis and "
                    + "extend one eave row on the entry side of the other");
        }
    }
}
