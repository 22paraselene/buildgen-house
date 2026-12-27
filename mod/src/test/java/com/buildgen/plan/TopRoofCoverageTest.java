package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.PlainsStyleProfile;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Final-compiler evidence for the top roof surface. The roof plan is the
 * source of geometry; the compiled intents are checked because that is what a
 * player actually receives. A missing column here is a real hole, not a
 * preview framing effect.
 *
 * <p>Final coverage is checked at roof height. Explicit chimney flues and
 * dormers can legally replace a surface; a wall below it cannot.</p>
 */
class TopRoofCoverageTest {
    private static GenerationContext context(long seed) {
        return new GenerationContext("residential", "plains", seed, new GridPos(0, 64, 0),
                Direction.NORTH, new PlainsStyleProfile());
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
            CellSet outline = assembly.upper().map(upper -> CsgBuilding.ofUpper(upper).solidXZ())
                    .orElseGet(() -> CsgBuilding.of(assembly.ground().floor()).solidXZ());

            RoofPlan roof = residentialTopRoof(assembly);
            assertEquals(roof, residentialTopRoof(assembly),
                    "seed " + seed + " must repeat the same top roof");
            assertTrue(outline.difference(roof.footprint()).isEmpty(),
                     "seed " + seed + " must cover the outline itself");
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
            assertCompiledRoofSurface(assembly, context, roof);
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
                anyBlock.add(CellSet.columnKey(x, z));
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minZ = Math.min(minZ, z);
                maxZ = Math.max(maxZ, z);
            }
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (!anyBlock.contains(CellSet.columnKey(x, z))) {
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
            assertTrue(assembly.upper().isPresent());
            RoofPlan plan = residentialTopRoof(assembly);
            assertFalse(plan.footprint().isEmpty(),
                    "seed " + seed + " must project at least one room");
            for (CellSet.Cell cell : plan.footprint()) {
                assertTrue(plan.cellAt(cell.x(), cell.z()).isPresent(),
                        "seed " + seed + " must keep one primary top owner at " + cell);
                assertTrue(plan.layersAt(cell.x(), cell.z()).size() <= 2,
                        "seed " + seed + " may stack one lower contact layer at " + cell);
            }
            assertCompiledRoofSurface(assembly, context, plan);
        }
    }

    private static void assertCompiledRoofSurface(HouseGenerator.HouseAssembly assembly,
            GenerationContext context, RoofPlan roof) {
        var compiled = BlockIntentCompiler.compile(assembly.plan(), context);
        var byPosition = new java.util.HashMap<GridPos, WorldIntent>();
        var dormerTops = new java.util.HashMap<Long, Integer>();
        for (WorldIntent intent : compiled) {
            byPosition.put(intent.pos(), intent);
            if (intent.owner().equals("component.dormer") && !intent.state().equals(BlockSpec.AIR)) {
                dormerTops.merge(CellSet.columnKey(intent.pos().x(), intent.pos().z()), intent.pos().y(), Math::max);
            }
        }
        int floorY = assembly.ground().floor().floorY();
        for (var entry : roof.cells().entrySet()) {
            var column = entry.getKey();
            GridPos world = context.orientation().toWorld(context.origin(),
                    new LocalPos(column.x(), entry.getValue().y() - floorY,
                            column.z() + HouseBlockPlanner.FORWARD_OFFSET));
            WorldIntent block = byPosition.get(world);
            boolean covered = block != null && (!block.state().equals(BlockSpec.AIR)
                    || block.owner().equals("component.chimney"));
            boolean raisedDormer = dormerTops.getOrDefault(CellSet.columnKey(world.x(), world.z()), Integer.MIN_VALUE) >= world.y();
            assertTrue(covered || raisedDormer, "seed " + context.resolvedSeed()
                    + " lost the compiled roof surface at " + world + ": " + block);
        }
    }

    /**
     * Residential top roof uses its real re-fragment planning entry: room
     * projections are merged/decomposed with the ground/upper stair envelope,
     * actual gable wall set and configured gable-window rule. This is distinct
     * from the direct rectangular fixture used by synthetic single-roof tests.
     */
    private static RoofPlan residentialTopRoof(
            HouseGenerator.HouseAssembly assembly) {
        BuildingConfig config = ConfigLoader.loadBundledBuilding("house");
        GroundFloorPlan ground = assembly.ground();
        int roofY;
        RoofCatalog.RoofRequest request;
        if (assembly.upper().isPresent()) {
            UpperFloorPlan upper = assembly.upper().orElseThrow();
            roofY = upper.floorY() + ground.program().storeyHeight();
            CellSet solid = CsgBuilding.ofUpper(upper).solidXZ();
            CellSet holes = upper.stairShaftOpeningCells().union(upper.centerColumn());
            RectInt stairEnvelope = ground.stairRoom()
                    .flatMap(RoomPlan::bounds).orElse(null);
            request = new RoofCatalog.RoofRequest(upper.rooms().rooms(), solid, holes,
                    roofY - 1, ground.rootSeed(), stairEnvelope,
                    assembly.upperShell().orElseThrow().wallCells(),
                    config.roof().gableWindows());
        } else {
            roofY = ground.floor().floorY() + ground.program().storeyHeight();
            CellSet solid = CsgBuilding.of(ground.floor()).solidXZ();
            request = new RoofCatalog.RoofRequest(ground.floor().rooms(), solid, CellSet.of(),
                    roofY - 1, ground.rootSeed(), null,
                    assembly.groundShell().wallCells(), config.roof().gableWindows());
        }
        return RoofCatalog.generate(config.roof(), request);
    }
}
