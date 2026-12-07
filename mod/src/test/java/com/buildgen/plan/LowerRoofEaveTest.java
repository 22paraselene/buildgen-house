package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.PlainsStyleProfile;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Regression for the building-wide lower-roof eave frame (seed 623). */
class LowerRoofEaveTest {
    private static final long SEED = 6231826320176727338L;

    @Test
    void seed623HasNoBuildingWideLowerRoofRing() {
        GenerationContext context = new GenerationContext(
                "residential", "plains", SEED,
                new GridPos(-2100, 116, 441), Direction.NORTH,
                new PlainsStyleProfile());
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
        List<WorldIntent> compiled = BlockIntentCompiler.compile(assembly.plan(), context);

        Set<String> lowerColumns = new HashSet<>();
        Map<String, Integer> lowerBase = new HashMap<>();
        Set<String> slopeColumns = new HashSet<>();
        Set<String> terraceColumns = new HashSet<>();
        int wallTopY = Integer.MAX_VALUE;
        for (WorldIntent intent : compiled) {
            String owner = intent.owner();
            String key = intent.pos().x() + "," + intent.pos().z();
            if (owner.startsWith("roof.lower")) {
                lowerColumns.add(key);
                wallTopY = Math.min(wallTopY, intent.pos().y());
            } else if (owner.startsWith("roof.terrace")) {
                terraceColumns.add(key);
            }
        }
        for (WorldIntent intent : compiled) {
            if (intent.owner().startsWith("roof.lower")) {
                String key = intent.pos().x() + "," + intent.pos().z();
                if (intent.pos().y() == wallTopY) {
                    lowerBase.put(key, intent.pos().y());
                } else if (intent.pos().y() > wallTopY) {
                    slopeColumns.add(key);
                }
            }
        }

        RectInt bounds = assembly.groundShell().structuralCells().bounds().orElseThrow();
        CellSet ring = CellSet.of(new RectInt(
                        bounds.x0() - 1, bounds.x1() + 1, bounds.z0() - 1, bounds.z1() + 1))
                .difference(CellSet.of(new RectInt(
                        bounds.x0(), bounds.x1(), bounds.z0(), bounds.z1())));
        Set<String> worldRing = new HashSet<>();
        for (CellSet.Cell cell : ring) {
            GridPos world = context.orientation().toWorld(context.origin(),
                    new LocalPos(cell.x(), 0,
                            cell.z() + HouseBlockPlanner.FORWARD_OFFSET));
            worldRing.add(world.x() + "," + world.z());
        }
        assertEquals(118, worldRing.size(), "the old building-wide frame had 118 cells");
        int present = 0;
        for (String key : worldRing) {
            if (lowerBase.containsKey(key)) {
                present++;
            }
        }
        System.out.println("T798 lowerBase=" + lowerBase.size()
                + " wallTopY=" + wallTopY
                + " ring=" + worldRing.size()
                + " present=" + present);
        assertFalse(present == worldRing.size(),
                "the lower roof must not reproduce the building-wide 118-cell eave frame");
        assertTrue(present < worldRing.size(),
                "only cells next to real weather/deck edges may remain");

        for (String key : lowerBase.keySet()) {
            assertTrue(hasBaseNeighbour(key, lowerBase.keySet())
                            || hasBaseNeighbour(key, slopeColumns)
                            || hasBaseNeighbour(key, terraceColumns),
                    "lower-roof eave " + key + " must belong to a real roof edge");
        }

        Set<String> deckSlab = new HashSet<>();
        for (BlockIntent intent : assembly.plan().localIntents()) {
            if (intent.owner().equals("roof.terrace")) {
                deckSlab.add(intent.pos().right() + "," + intent.pos().forward());
            }
        }
        assertFalse(deckSlab.isEmpty(), "seed 623 must keep a deck");
        Set<String> lowerWorld = new HashSet<>();
        for (WorldIntent intent : compiled) {
            if (intent.owner().startsWith("roof.lower")) {
                lowerWorld.add(intent.pos().x() + "," + intent.pos().y() + ","
                        + intent.pos().z());
            }
        }
        Map<String, Integer> wallTop = new HashMap<>();
        for (BlockIntent intent : assembly.plan().localIntents()) {
            if (intent.owner().equals("wall")) {
                wallTop.merge(intent.pos().right() + "," + intent.pos().forward(),
                        intent.pos().y(), Math::max);
            }
        }
        for (Map.Entry<String, Integer> entry : wallTop.entrySet()) {
            String[] parts = entry.getKey().split(",");
            GridPos world = context.orientation().toWorld(context.origin(),
                    new LocalPos(Integer.parseInt(parts[0]), entry.getValue(),
                            Integer.parseInt(parts[1])));
            assertFalse(lowerWorld.contains(world.x() + "," + world.y() + ","
                            + world.z()),
                    "the lower roof must not replace the wall top at " + entry.getKey());
        }
        for (String key : deckSlab) {
            String[] parts = key.split(",");
            GridPos world = context.orientation().toWorld(context.origin(),
                    new LocalPos(Integer.parseInt(parts[0]), 0,
                            Integer.parseInt(parts[1])));
            for (int y = 0; y < 256; y++) {
                assertFalse(lowerWorld.contains(world.x() + "," + y + "," + world.z()),
                        "the deck edge must not get a lower-roof skirt at " + key);
            }
        }
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (String key : deckSlab) {
            String[] parts = key.split(",");
            int x = Integer.parseInt(parts[0]);
            int z = Integer.parseInt(parts[1]);
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minZ = Math.min(minZ, z);
            maxZ = Math.max(maxZ, z);
        }
        for (String corner : List.of(
                minX + "," + minZ, maxX + "," + minZ,
                minX + "," + maxZ, maxX + "," + maxZ)) {
            assertTrue(deckSlab.contains(corner), "deck corner " + corner + " must stay covered");
        }
    }

    @Test
    void lowerEaveRingCoversRectangleCornerCells() {
        CellSet weather = CellSet.of(new RectInt(0, 6, 0, 6));
        CellSet deck = CellSet.of(new RectInt(8, 12, 0, 4));
        BuildingDomains domains = new BuildingDomains(
                weather.union(deck), weather, CellSet.of(), weather, deck,
                CellSet.of(), weather);
        RoofPlan lower = RoofGenerator.lowerRectPlan(domains, 66, 4);

        int[][] weatherCorners = {{-1, -1}, {6, -1}, {-1, 6}, {6, 6}};
        for (int[] corner : weatherCorners) {
            RoofPlan.RoofCell cell = lower.cellAt(corner[0], corner[1]).orElseThrow(
                    () -> new AssertionError("lower eave corner " + corner[0] + "," + corner[1] + " is open"));
            assertEquals(66, cell.y(), "lower eave corner must sit at the wall top");
            assertEquals(RoofPlan.Role.EAVE, cell.role(),
                    "lower eave corner " + corner[0] + "," + corner[1] + " must be an eave");
        }

        int[][] deckCorners = {{7, -1}, {12, -1}, {7, 4}, {12, 4}};
        for (int[] corner : deckCorners) {
            assertTrue(lower.cellAt(corner[0], corner[1]).isEmpty(),
                    "the deck edge must not get a floating lower-roof skirt at "
                            + corner[0] + "," + corner[1]);
        }
    }

    private static boolean hasBaseNeighbour(String key, Set<String> others) {
        String[] parts = key.split(",");
        int x = Integer.parseInt(parts[0]);
        int z = Integer.parseInt(parts[1]);
        return others.contains((x + 1) + "," + z)
                || others.contains((x - 1) + "," + z)
                || others.contains(x + "," + (z + 1))
                || others.contains(x + "," + (z - 1))
                || others.contains((x + 1) + "," + (z + 1))
                || others.contains((x + 1) + "," + (z - 1))
                || others.contains((x - 1) + "," + (z + 1))
                || others.contains((x - 1) + "," + (z - 1));
    }
}