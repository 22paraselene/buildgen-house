package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.PlainsStyleProfile;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Final-compiler evidence for the top roof surface. The roof plan is the
 * source of geometry; the compiled intents are checked because that is what a
 * player actually receives. A missing column here is a real hole, not a
 * preview framing effect.
 */
class TopRoofCoverageTest {
    private static GenerationContext context(long seed) {
        return new GenerationContext("residential", "plains", seed, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile());
    }

    private static long key(int x, int z) {
        return (((long) x) << 32) ^ (z & 0xFFFFFFFFL);
    }

    private static CellSet expanded(CellSet cells) {
        // Expected exterior set: each occupied row run expanded once on its own
        // bounds (x0-1, x1+1, z0-1, z1+1); four corners follow from the rectangle.
        CellSet.Builder builder = CellSet.builder();
        RectInt bounds = cells.bounds().orElseThrow();
        for (int z = bounds.z0(); z < bounds.z1(); z++) {
            int runStart = Integer.MIN_VALUE;
            for (int x = bounds.x0(); x <= bounds.x1(); x++) {
                boolean in = x < bounds.x1() && cells.contains(x, z);
                if (in && runStart == Integer.MIN_VALUE) {
                    runStart = x;
                } else if (!in && runStart != Integer.MIN_VALUE) {
                    builder.add(new RectInt(runStart - 1, x + 1, z - 1, z + 2));
                    runStart = Integer.MIN_VALUE;
                }
            }
        }
        return builder.build();
    }

    @Test
    void everyExpandedRoofColumnHasACompiledRoofCell() {
        for (long seed : new long[] {0L, 3L, 12L, 6231826320176727338L}) {
            GenerationContext context = context(seed);
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
            if (seed == 6231826320176727338L) {
                assertTrue(assembly.upper().isPresent(),
                        "seed 623 must exercise the 2F top roof");
            }
            if (seed == 3L || seed == 12L) {
                assertTrue(assembly.upper().isPresent(),
                        "seed " + seed + " must exercise the 2F top roof");
            }
            int floorY = assembly.ground().floor().floorY();
            int roofY;
            CellSet outline;
            CellSet holes;
            String owner;
            if (assembly.upper().isPresent()) {
                UpperFloorPlan upper = assembly.upper().get();
                roofY = assembly.flight().orElseThrow().upperY()
                        + assembly.ground().program().storeyHeight();
                outline = CsgBuilding.ofUpper(upper).solidXZ();
                holes = upper.stairShaftOpeningCells().union(upper.centerColumn());
                owner = "roof.upper";
            } else {
                roofY = floorY + assembly.ground().program().storeyHeight();
                outline = CsgBuilding.of(assembly.ground().floor()).solidXZ();
                holes = CellSet.of();
                owner = "roof";
            }

            RoofPlan roof = HouseBlockPlanner.topRoofPlanRectangular(
                    outline, roofY, holes, seed);
            assertEquals(roof, HouseBlockPlanner.topRoofPlanRectangular(
                            outline, roofY, holes, seed),
                    "seed " + seed + " must repeat the same top roof");
            // The eave ring is hung after the surfaces exist, and flat leftover
            // columns keep their own cover (no eave ring around them), so the
            // footprint is no longer the row-run expansion. What must hold: the
            // outline is covered, and nothing sticks out beyond one ring.
            CellSet expanded = expanded(outline);
            assertTrue(outline.difference(roof.footprint()).isEmpty(),
                    "seed " + seed + " must cover the outline itself");
            assertTrue(roof.footprint().difference(expanded).isEmpty(),
                    "seed " + seed + " roof footprint must stay within one ring");
            for (CellSet.Cell cell : roof.footprint()) {
                assertTrue(roof.cellAt(cell.x(), cell.z()).isPresent(),
                        "seed " + seed + " must keep one primary roof owner at " + cell);
                assertTrue(roof.layersAt(cell.x(), cell.z()).size() <= 2,
                        "seed " + seed + " may stack one lower contact layer at " + cell);
            }
            for (CellSet.Cell eave : roof.eaveCells()) {
                assertTrue(roof.footprint().contains(eave.x(), eave.z()),
                        "seed " + seed + " must keep every eave on the roof footprint");
            }
            Set<Long> roofed = new HashSet<>();
            for (RoofPlan.Column column : roof.cells().keySet()) {
                roofed.add(key(column.x(), column.z()));
            }
            List<WorldIntent> compiled = BlockIntentCompiler.compile(assembly.plan(), context);
            Set<GridPos> compiledRoof = new HashSet<>();
            for (WorldIntent intent : compiled) {
                if (intent.owner().equals(owner) || intent.owner().equals("component.dormer")) {
                    compiledRoof.add(intent.pos());
                }
            }

            for (CellSet.Cell cell : roof.footprint()) {
                assertTrue(roofed.contains(key(cell.x(), cell.z())),
                        "seed " + seed + " expanded cell " + cell.x() + "," + cell.z()
                                + " has no roof column");
                // The production roof is generated from the room projection, so
                // it may choose a different surface height than this fixture
                // adapter. What must hold is that every outline column has a
                // compiled roof block; an exact height match would test the
                // fixture, not the final column coverage.
                GridPos world = context.orientation().toWorld(context.origin(),
                        new LocalPos(cell.x(), 0,
                                cell.z() + HouseBlockPlanner.FORWARD_OFFSET));
                boolean covered = compiledRoof.stream().anyMatch(pos ->
                        pos.x() == world.x() && pos.z() == world.z());
                assertTrue(covered,
                        "seed " + seed + " expanded cell " + cell.x() + "," + cell.z()
                                + " lost its roof column in final compilation at " + world);
            }
        }
    }

    @Test
    void topViewWhitesAreAllOutsideTheRoofOutline() {
        for (long seed : new long[] {3L, 12L}) {
            GenerationContext context = context(seed);
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
            CellSet outline;
            if (assembly.upper().isPresent()) {
                outline = CsgBuilding.ofUpper(assembly.upper().get()).solidXZ();
            } else {
                outline = CsgBuilding.of(assembly.ground().floor()).solidXZ();
            }

            Set<Long> anyBlock = new HashSet<>();
            int minX = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (BlockIntent intent : assembly.plan().localIntents()) {
                int x = intent.pos().right();
                int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                anyBlock.add(key(x, z));
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minZ = Math.min(minZ, z);
                maxZ = Math.max(maxZ, z);
            }
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (!anyBlock.contains(key(x, z))) {
                        assertTrue(!outline.contains(x, z),
                                "seed " + seed + " preview white " + x + "," + z
                                        + " is inside the roof outline");
                    }
                }
            }
        }
    }

    @Test
    void productionRoomProjectionKeepsEveryTopColumnCompiled() {
        for (long seed : new long[] {3L, 12L}) {
            GenerationContext context = context(seed);
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
            UpperFloorPlan upper = assembly.upper().orElseThrow();
            int roofY = assembly.flight().orElseThrow().upperY()
                    + assembly.ground().program().storeyHeight();
            CellSet solid = CsgBuilding.ofUpper(upper).solidXZ();
            CellSet holes = upper.stairShaftOpeningCells().union(upper.centerColumn());
            RoofPlan plan = RoofGenerator.generateRectangular(
                    upper.rooms().rooms(), solid, holes, roofY - 1, seed);
            assertFalse(plan.footprint().isEmpty(),
                    "seed " + seed + " must project at least one room");
            for (CellSet.Cell cell : plan.footprint()) {
                assertTrue(plan.cellAt(cell.x(), cell.z()).isPresent(),
                        "seed " + seed + " must keep one primary top owner at " + cell);
                assertTrue(plan.layersAt(cell.x(), cell.z()).size() <= 2,
                        "seed " + seed + " may stack one lower contact layer at " + cell);
            }
            Set<Long> compiled = new HashSet<>();
            for (WorldIntent intent : BlockIntentCompiler.compile(assembly.plan(), context)) {
                if (intent.owner().equals("roof.upper")
                        || intent.owner().equals("component.dormer")) {
                    compiled.add(key(intent.pos().x(), intent.pos().z()));
                }
            }
            for (CellSet.Cell cell : plan.footprint()) {
                GridPos world = context.orientation().toWorld(context.origin(),
                        new LocalPos(cell.x(), 0,
                                cell.z() + HouseBlockPlanner.FORWARD_OFFSET));
                assertTrue(compiled.contains(key(world.x(), world.z())),
                        "seed " + seed + " production top cell " + cell
                                + " lost its compiled column at " + world);
            }
        }
    }
}
