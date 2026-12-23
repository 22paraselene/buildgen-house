package com.buildgen.plan;

import com.buildgen.config.ConfigLoader;
import com.buildgen.config.RoofFoliageProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RoofFoliagePlannerTest {
    @Test
    void densityIsDeterministicAndClustersRespectMinimumSize() {
        RoofPlan roof = gableRoof();
        RoofFoliageProfile profile = profile(35, 3, false, 0, 2.5);
        RoofFoliagePlan first = RoofFoliagePlanner.plan(
                roof, null, RoofSurfaceIndex.of(roof), profile, 42L, Set.of());
        RoofFoliagePlan second = RoofFoliagePlanner.plan(
                roof, null, RoofSurfaceIndex.of(roof), profile, 42L, Set.of());

        assertEquals(first, second, "same roof and seed must produce the same leaf plan");
        assertEquals(63, first.eligibleColumns());
        assertTrue(first.canopyColumns() > 0 && first.canopyColumns() <= 22);
        Map<Integer, Integer> sizes = new HashMap<>();
        for (RoofFoliagePlan.Leaf leaf : first.leaves()) {
            assertEquals(RoofFoliagePlan.Kind.CANOPY, leaf.kind());
            int roofY = roof.cellAt(leaf.x(), leaf.z()).orElseThrow().y();
            assertEquals(roofY + 1, leaf.y(), "canopy must follow the real roof height");
            sizes.merge(leaf.cluster(), 1, Integer::sum);
        }
        assertTrue(sizes.values().stream().allMatch(size -> size >= 3));

        RoofFoliagePlan empty = RoofFoliagePlanner.plan(roof, null, RoofSurfaceIndex.of(roof),
                profile(0, 3, false, 0, 2.5), 42L, Set.of());
        assertTrue(empty.leaves().isEmpty());
    }

    @Test
    void drapesStayConnectedAndStopAtLowerRoof() {
        RoofPlan roof = gableRoof();
        RoofFoliageProfile profile = profile(100, 1, true, 0, 2.5);
        RoofFoliagePlan plan = RoofFoliagePlanner.plan(
                roof, null, RoofSurfaceIndex.of(roof), profile, 7L, Set.of());
        assertTrue(plan.leaves().stream().anyMatch(leaf -> leaf.kind() == RoofFoliagePlan.Kind.DRAPE));
        assertConnectedInOrder(plan.leaves());
        assertTrue(plan.leaves().stream().anyMatch(RoofFoliagePlan.Leaf::step),
                "the first outside leaf starts a one-block down-step");
        for (RoofFoliagePlan.Leaf leaf : plan.leaves()) {
            if (!leaf.step()) {
                continue;
            }
            assertTrue(plan.leaves().stream().anyMatch(parent ->
                    parent.kind() == RoofFoliagePlan.Kind.CANOPY
                            && parent.y() == leaf.y() + 1
                            && Math.max(Math.abs(parent.x() - leaf.x()),
                            Math.abs(parent.z() - leaf.z())) == 1),
                    "step leaf must sit one row below a horizontally adjacent canopy parent");
        }

        Map<RoofPlan.Column, RoofPlan.RoofCell> lowerCell = Map.of(
                new RoofPlan.Column(0, -1),
                new RoofPlan.RoofCell(72, RoofPlan.Role.SLOPE, null, Direction.NORTH));
        RoofPlan lower = new RoofPlan(CellSet.of(new RectInt(0, 1, -1, 0)), 71, List.of(),
                lowerCell, Map.of(), CellSet.of(), CellSet.of(), List.of(), List.of(), CellSet.of());
        RoofFoliagePlan stopped = RoofFoliagePlanner.plan(roof, lower,
                RoofSurfaceIndex.of(roof, lower), profile, 7L, Set.of());
        assertTrue(stopped.leaves().stream().noneMatch(leaf ->
                leaf.kind() == RoofFoliagePlan.Kind.DRAPE && leaf.x() == 0 && leaf.z() == -1),
                "a hanging chain must stop above another real roof surface");
        assertTrue(stopped.leaves().stream().anyMatch(leaf ->
                leaf.kind() == RoofFoliagePlan.Kind.CANOPY
                        && leaf.x() == 0 && leaf.z() == -1 && leaf.y() == 73),
                "visible lower roofs participate in canopy generation");
    }

    @Test
    void accentsAreContiguousPatchesRatherThanIndependentPixels() {
        RoofPlan roof = gableRoof();
        RoofFoliagePlan plan = RoofFoliagePlanner.plan(roof, null, RoofSurfaceIndex.of(roof),
                profile(100, 1, false, 100, 2.0), 11L, Set.of());
        Set<String> accents = new HashSet<>();
        for (RoofFoliagePlan.Leaf leaf : plan.leaves()) {
            if (leaf.accent()) {
                accents.add(leaf.x() + "," + leaf.z());
            }
        }
        assertTrue(accents.size() > 1 && accents.size() < plan.canopyColumns());
        for (String accent : accents) {
            String[] parts = accent.split(",");
            int x = Integer.parseInt(parts[0]);
            int z = Integer.parseInt(parts[1]);
            assertTrue(accents.contains((x + 1) + "," + z)
                            || accents.contains((x - 1) + "," + z)
                            || accents.contains(x + "," + (z + 1))
                            || accents.contains(x + "," + (z - 1)),
                    "accent leaves should form connected patches");
        }
    }

    @Test
    void gableEndEavesDrapeOutsideTheGableRatherThanDownTheSlope() {
        RoofPlan base = gableRoof();
        Map<RoofPlan.Column, RoofPlan.RoofCell> cells = new HashMap<>(base.cells());
        cells.put(new RoofPlan.Column(-1, 3),
                new RoofPlan.RoofCell(73, RoofPlan.Role.EAVE, null, Direction.SOUTH));
        RoofPlan roof = new RoofPlan(base.footprint(), base.wallTopY(), base.pieces(), cells,
                Map.of(), base.eaveCells(), CellSet.of(), List.of(), List.of(), CellSet.of());

        RoofFoliagePlan plan = RoofFoliagePlanner.plan(roof, null, RoofSurfaceIndex.of(roof),
                profile(100, 1, true, 0, 2.5), 19L, Set.of());

        assertTrue(plan.leaves().stream().anyMatch(leaf ->
                leaf.kind() == RoofFoliagePlan.Kind.DRAPE
                        && leaf.x() == -2 && leaf.z() == 3),
                "gable-end foliage must continue past the gable's outside edge");
        assertTrue(plan.leaves().stream().noneMatch(leaf ->
                leaf.kind() == RoofFoliagePlan.Kind.DRAPE
                        && leaf.x() == -1 && leaf.z() == 2),
                "the inherited slope facing must not send gable foliage down the pitch");
    }

    @Test
    void slopeEavesStillDrapeDownslopeAndJunctionBiasChangesSelection() {
        RoofPlan roof = gableRoof();
        RoofFoliagePlan slope = RoofFoliagePlanner.plan(roof, null, RoofSurfaceIndex.of(roof),
                profile(100, 1, true, 0, 2.5), 7L, Set.of());
        assertTrue(slope.leaves().stream().anyMatch(leaf ->
                leaf.kind() == RoofFoliagePlan.Kind.DRAPE
                        && leaf.z() == -1 && leaf.x() >= 2 && leaf.x() <= 6),
                "ordinary slope eaves must keep their downslope hanging leaves");

        Set<Long> boosted = new HashSet<>();
        for (int x = 2; x <= 6; x++) {
            boosted.add(CellSet.columnKey(x, 0));
        }
        RoofFoliagePlan withoutBias = RoofFoliagePlanner.plan(roof, null,
                RoofSurfaceIndex.of(roof), profile(20, 1, false, 0, 2.5, 0.0),
                23L, Set.of(), boosted);
        RoofFoliagePlan withBias = RoofFoliagePlanner.plan(roof, null,
                RoofSurfaceIndex.of(roof), profile(20, 1, false, 0, 2.5, 4.0),
                23L, Set.of(), boosted);
        assertTrue(withoutBias.leaves().stream().noneMatch(leaf ->
                boosted.contains(CellSet.columnKey(leaf.x(), leaf.z()))));
        assertTrue(withBias.leaves().stream().anyMatch(leaf ->
                boosted.contains(CellSet.columnKey(leaf.x(), leaf.z()))),
                "roof/chimney/dormer junction rings must have a higher selection probability");
    }

    private static void assertConnectedInOrder(List<RoofFoliagePlan.Leaf> leaves) {
        Set<String> placed = new HashSet<>();
        for (RoofFoliagePlan.Leaf leaf : leaves) {
            String key = leaf.x() + "," + leaf.y() + "," + leaf.z();
            if (leaf.kind() == RoofFoliagePlan.Kind.DRAPE && !leaf.step()) {
                List<String> neighbours = new ArrayList<>();
                neighbours.add((leaf.x() + 1) + "," + leaf.y() + "," + leaf.z());
                neighbours.add((leaf.x() - 1) + "," + leaf.y() + "," + leaf.z());
                neighbours.add(leaf.x() + "," + (leaf.y() + 1) + "," + leaf.z());
                neighbours.add(leaf.x() + "," + (leaf.y() - 1) + "," + leaf.z());
                neighbours.add(leaf.x() + "," + leaf.y() + "," + (leaf.z() + 1));
                neighbours.add(leaf.x() + "," + leaf.y() + "," + (leaf.z() - 1));
                assertTrue(neighbours.stream().anyMatch(placed::contains),
                        "drape leaf must attach to an earlier canopy or drape leaf");
            } else if (leaf.step()) {
                int y = leaf.y() + 1;
                assertTrue(placed.contains((leaf.x() + 1) + "," + y + "," + leaf.z())
                                || placed.contains((leaf.x() - 1) + "," + y + "," + leaf.z())
                                || placed.contains(leaf.x() + "," + y + "," + (leaf.z() + 1))
                                || placed.contains(leaf.x() + "," + y + "," + (leaf.z() - 1)),
                        "step leaf must connect diagonally to its canopy parent");
            }
            placed.add(key);
        }
    }

    private static RoofFoliageProfile profile(
            int density, int minCluster, boolean drape, int accentChance, double patchScale) {
        return profile(density, minCluster, drape, accentChance, patchScale, 1.4);
    }

    private static RoofFoliageProfile profile(
            int density, int minCluster, boolean drape, int accentChance, double patchScale,
            double junctionWeight) {
        String json = """
                {
                  "id":"roof_foliage",
                  "woodLeaves":{"oak":{"id":"minecraft:oak_leaves"}},
                  "coverage":{"density":%d,"clusterScale":4.0,"regularity":0.35,
                    "minClusterSize":%d,"ridgeWeight":0.65,"eaveWeight":1.15,
                    "junctionWeight":%s},
                  "drape":{"enabled":%s,"chance":100,"maxLength":4,"minGap":0},
                  "accents":{"chance":%d,"patchScale":%s,
                    "blocks":{"id":"minecraft:azalea_leaves"}},
                  "surfaces":{"lowerRoof":true}
                }
                """.formatted(density, minCluster, junctionWeight, drape, accentChance, patchScale);
        return ConfigLoader.parseRoofFoliageProfile(json);
    }

    private static RoofPlan gableRoof() {
        RectInt rect = new RectInt(0, 9, 0, 7);
        CellSet footprint = CellSet.of(rect);
        RoofPlan.Piece piece = new RoofPlan.Piece(rect, RoofPlan.RidgeAxis.X,
                3.0, 3.0, 70, 1.0, RoofPlan.PieceRole.MAIN, footprint);
        Map<RoofPlan.Column, RoofPlan.RoofCell> cells = new HashMap<>();
        CellSet eaves = CellSet.of();
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 7; z++) {
                int distance = Math.abs(z - 3);
                RoofPlan.Role role = distance == 3 ? RoofPlan.Role.EAVE
                        : distance == 0 ? RoofPlan.Role.RIDGE : RoofPlan.Role.SLOPE;
                Direction facing = z <= 3 ? Direction.SOUTH : Direction.NORTH;
                cells.put(new RoofPlan.Column(x, z),
                        new RoofPlan.RoofCell(70 + (3 - distance), role, piece, facing));
                if (role == RoofPlan.Role.EAVE) {
                    eaves = eaves.union(CellSet.of(new RectInt(x, x + 1, z, z + 1)));
                }
            }
        }
        return new RoofPlan(footprint, 69, List.of(piece), cells, Map.of(), eaves,
                CellSet.of(), List.of(), List.of(), CellSet.of());
    }
}
