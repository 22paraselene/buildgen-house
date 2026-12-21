package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Exterior slit regression: a room placed with a three-clear-cell gap to a
 * neighbour leaves the rendered cube walls two cells apart with one empty
 * column between them. That column is open to the outside like a vertical
 * notch in the facade. The planner now rejects such a candidate while scanning
 * and keeps later align/carve/weld passes from creating a new narrow gap.
 */
class ExteriorGapRegressionTest {
    private static final long REPORTED_SEED = 1952683198545610042L;

    private static GenerationContext context(long seed) {
        return new GenerationContext("residential", "plains", seed, new GridPos(1120, -61, -666),
                Direction.NORTH, new PlainsStyleProfile());
    }

    @Test
    void reportedSeedHasNoExteriorSlitInFinalGroundPlanOrCompiledHouse() {
        GroundFloorPlan plan = GroundFloorPlanner.plan(
                REPORTED_SEED, RoomProgramPolicy.choose(REPORTED_SEED), HouseGenerator.SITE);
        assertEquals(List.of(), GroundFloorPlanner.narrowGapCells(plan.floor()),
                "the reported seed must have no narrow exterior gap after room placement");
        assertEquals(6, plan.floor().rooms().size(),
                "the fix must not drop rooms from the six-room reported layout");

        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(REPORTED_SEED));
        assertEquals(1, assembly.ground().effectiveFloors());
        assertEquals(List.of(), GroundFloorPlanner.narrowGapCells(assembly.ground().floor()),
                "the assembled house keeps the gap-free ground plan");
        List<WorldIntent> compiled = BlockIntentCompiler.compile(assembly.plan(),
                context(REPORTED_SEED));
        assertFalse(compiled.isEmpty(), "the fixed house still compiles to block intents");
        // The reported defect was a vertical empty column at plan x=4, z=13..21:
        // bedroom_2's east wall at x=3 and kitchen/bathroom west wall at x=5.
        // The valid placement puts that column inside the bedroom cube instead.
        assertTrue(assembly.ground().floor().floorCells().contains(4, 14),
                "the old slit column x=4,z=13..21 is now occupied by bedroom floor/interior");
        assertTrue(assembly.ground().floor().floorCells().contains(4, 20),
                "the old slit column stays inside the bedroom down to its south wall");
    }

    @Test
    void sharedSampleSeedsStayFreeOfNarrowExteriorGaps() {
        for (long seed : new long[]{0L, 3L, 4L, 6L, 11L, 12L, 29L, 104L, 109L}) {
            GroundFloorPlan plan = GroundFloorPlanner.plan(
                    seed, RoomProgramPolicy.choose(seed), HouseGenerator.SITE);
            assertEquals(List.of(), GroundFloorPlanner.narrowGapCells(plan.floor()),
                    "seed " + seed + " has no narrow exterior slit/recess after placement and alignment");
        }
    }

    @Test
    void detectorFindsSingleCellSlitBetweenTwoRenderedRoomCubes() {
        RoomPlan west = new RoomPlan("west", new RoomSpec(RoomType.BEDROOM, 3, 3), false,
                CellSet.of(new RectInt(0, 3, 0, 3)), CellSet.of(), java.util.Set.of());
        RoomPlan east = new RoomPlan("east", new RoomSpec(RoomType.BEDROOM, 3, 3), false,
                CellSet.of(new RectInt(6, 9, 0, 3)), CellSet.of(), java.util.Set.of());
        FloorPlan floor = new FloorPlan(0, 64,
                CellSet.of(new RectInt(-3, 13, -3, 6)), List.of(west, east), CellSet.of());
        List<String> gaps = GroundFloorPlanner.narrowGapCells(floor);
        assertTrue(gaps.contains("4,0"), "single empty column between cubes is reported: " + gaps);
        assertTrue(gaps.contains("4,1"), "slit spans the full shared room depth: " + gaps);
        assertTrue(gaps.contains("4,2"), "slit spans the full shared room depth: " + gaps);
    }
}
