package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Geometry tests for the continuous roof height field.
 *
 * <p>Both the top roof and the 1F roof are one surface over a footprint. The
 * tests therefore assert coverage, continuity and the eave/deck boundary
 * instead of the old independent-piece seams.</p>
 */
class RoofGeneratorTest {
    private static final int WALL_TOP = 64;

    private static RoofPlan plan(CellSet footprint) {
        return RoofGenerator.generate(footprint, WALL_TOP);
    }

    private static CellSet rect(int x0, int x1, int z0, int z1) {
        return CellSet.of(new RectInt(x0, x1, z0, z1));
    }

    private static int height(RoofPlan plan, int x, int z) {
        return plan.cellAt(x, z).orElseThrow().y();
    }

    /** Every orthogonally adjacent pair of footprint columns differs by at most one row. */
    private static void assertContinuous(RoofPlan plan) {
        for (CellSet.Cell cell : plan.footprint()) {
            int here = height(plan, cell.x(), cell.z());
            for (Direction side : new Direction[] {
                Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
            }) {
                int x = cell.x() + side.getStepX();
                int z = cell.z() + side.getStepZ();
                if (!plan.footprint().contains(x, z)) {
                    continue;
                }
                int there = height(plan, x, z);
                assertTrue(Math.abs(here - there) <= 1,
                        "cliff between (" + cell.x() + "," + cell.z() + ")=" + here
                                + " and (" + x + "," + z + ")=" + there);
            }
        }
    }

    /** Every eave cell touches the footprint or another eave cell orthogonally. */
    private static void assertNoIsolatedEave(RoofPlan plan) {
        for (CellSet.Cell eave : plan.eaveCells()) {
            boolean touches = plan.footprint().contains(eave.x() + 1, eave.z())
                    || plan.footprint().contains(eave.x() - 1, eave.z())
                    || plan.footprint().contains(eave.x(), eave.z() + 1)
                    || plan.footprint().contains(eave.x(), eave.z() - 1)
                    || plan.eaveCells().contains(eave.x() + 1, eave.z())
                    || plan.eaveCells().contains(eave.x() - 1, eave.z())
                    || plan.eaveCells().contains(eave.x(), eave.z() + 1)
                    || plan.eaveCells().contains(eave.x(), eave.z() - 1);
            assertTrue(touches, "orphan eave cell at " + eave.x() + "," + eave.z());
        }
    }

    @Test
    void singleRectangleIsOneContinuousGableSurface() {
        RoofPlan plan = plan(rect(0, 12, 0, 7));

        assertEquals(65, plan.baseY());
        assertTrue(plan.coverageHoles().isEmpty());
        assertEquals(RoofPlan.Role.RIDGE, plan.cellAt(0, 3).orElseThrow().role());
        assertEquals(68, height(plan, 0, 3));
        assertEquals(65, height(plan, 0, 0));
        assertEquals(66, height(plan, 0, 1));
        assertEquals(67, height(plan, 0, 2));
        assertEquals(12, plan.cells().entrySet().stream()
                .filter(entry -> entry.getValue().role() == RoofPlan.Role.RIDGE).count(),
                "the ridge runs the whole length of the rectangle");
        assertContinuous(plan);
        assertNoIsolatedEave(plan);
        for (CellSet.Cell eave : plan.eaveCells()) {
            assertEquals(WALL_TOP, height(plan, eave.x(), eave.z()));
        }
    }

    @Test
    void evenWidthRectangleKeepsTwoRidgeColumns() {
        RoofPlan plan = plan(rect(0, 8, 0, 8));

        assertEquals(RoofPlan.Role.RIDGE, plan.cellAt(0, 3).orElseThrow().role());
        assertEquals(RoofPlan.Role.RIDGE, plan.cellAt(0, 4).orElseThrow().role());
        assertEquals(height(plan, 0, 3), height(plan, 0, 4));
        assertEquals(68, height(plan, 0, 3));
        assertContinuous(plan);
    }

    @Test
    void cappedRidgeKeepsTheGableSectionAtAGentlerPitch() {
        RoofPlan plan = RoofGenerator.generate(
                rect(0, 12, 0, 30), WALL_TOP, 2, rect(0, 12, 0, 30), CellSet.of(), 0L);

        assertEquals(65, height(plan, 0, 0));
        assertEquals(67, height(plan, 5, 0));
        assertEquals(67, height(plan, 6, 0));
        assertEquals(RoofPlan.Role.RIDGE, plan.cellAt(5, 0).orElseThrow().role());
        assertContinuous(plan);
        assertNoIsolatedEave(plan);
        for (CellSet.Cell cell : plan.footprint()) {
            assertTrue(height(plan, cell.x(), cell.z()) <= plan.baseY() + 2,
                    "the capped roof never exceeds its allowed rise");
        }
    }

    @Test
    void lShapeLeavesTheNotchOpenAndDoesNotProduceASeamOrACliff() {
        CellSet l = rect(0, 12, 0, 6).union(rect(0, 5, 6, 14));
        RoofPlan plan = plan(l);

        assertFalse(plan.cells().containsKey(new RoofPlan.Column(7, 8)));
        assertFalse(plan.cells().containsKey(new RoofPlan.Column(9, 10)));
        assertTrue(plan.coverageHoles().isEmpty());
        assertContinuous(plan);
        assertNoIsolatedEave(plan);
    }

    @Test
    void crossShapeStaysOneContinuousFieldWithoutIndependentPieces() {
        CellSet cross = rect(0, 4, 0, 14).union(rect(-5, 9, 5, 9));
        RoofPlan plan = plan(cross);

        assertTrue(plan.coverageHoles().isEmpty());
        assertContinuous(plan);
        assertNoIsolatedEave(plan);
    }

    @Test
    void everyGableEndIsClosedFromWallTopUpToItsOwnSurface() {
        RoofPlan plan = plan(rect(0, 14, 0, 7));

        for (CellSet.Cell cell : plan.footprint()) {
            boolean boundary = false;
            for (int dx = -1; dx <= 1 && !boundary; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if ((dx != 0 || dz != 0)
                            && !plan.footprint().contains(cell.x() + dx, cell.z() + dz)) {
                        boundary = true;
                        break;
                    }
                }
            }
            if (!boundary) {
                continue;
            }
            int surface = height(plan, cell.x(), cell.z());
            if (surface <= WALL_TOP) {
                continue;
            }
            RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
            RoofPlan.GableFill fill = plan.gableFills().stream()
                    .filter(candidate -> candidate.column().equals(column))
                    .findFirst().orElse(null);
            assertNotNull(fill, "boundary column without a gable fill: " + column);
            assertEquals(WALL_TOP, fill.fromY());
            assertEquals(surface - 1, fill.toY());
        }
    }

    @Test
    void gableOverhangIsATMostOneCellAndNeverAFin() {
        RoofPlan plan = plan(rect(0, 12, 0, 7));

        for (RoofPlan.Column column : plan.cells().keySet()) {
            if (!plan.footprint().contains(column.x(), column.z())
                    && plan.cellAt(column.x(), column.z()).orElseThrow().role()
                            != RoofPlan.Role.EAVE) {
                boolean orthogonallyTouches
                        = plan.footprint().contains(column.x() + 1, column.z())
                        || plan.footprint().contains(column.x() - 1, column.z())
                        || plan.footprint().contains(column.x(), column.z() + 1)
                        || plan.footprint().contains(column.x(), column.z() - 1);
                assertTrue(orthogonallyTouches,
                        "overhang cell without an orthogonal owner: " + column);
            }
        }
    }

    @Test
    void atticFloorIsContinuousAndKeepsStairHolesOpen() {
        CellSet footprint = rect(0, 10, 0, 8);
        CellSet holes = rect(4, 6, 3, 5);
        RoofPlan plan = RoofGenerator.generate(footprint, WALL_TOP, footprint, holes);

        assertTrue(plan.atticFloor().contains(9, 7));
        assertFalse(plan.atticFloor().contains(4, 3));
        assertFalse(plan.atticFloor().contains(5, 4));
    }

    @Test
    void gableWindowsAreCentredAndRepeatableForTheSameSeed() {
        CellSet footprint = rect(0, 18, 0, 14);
        RoofPlan chosen = null;
        for (long seed = 1; seed <= 200 && chosen == null; seed++) {
            RoofPlan candidate = RoofGenerator.generate(
                    footprint, WALL_TOP, footprint, CellSet.of(), seed);
            if (!candidate.windows().isEmpty()) {
                chosen = candidate;
                assertEquals(candidate, RoofGenerator.generate(
                        footprint, WALL_TOP, footprint, CellSet.of(), seed));
            }
        }
        assertNotNull(chosen, "no seed produced a gable window");
        for (RoofPlan.GableWindow window : chosen.windows()) {
            assertTrue(window.cells().size() == 1 || window.cells().size() == 2);
            assertEquals(1, window.cells().stream()
                    .map(RoofPlan.Column::x).distinct().count());
            assertEquals(2, window.height());
            assertTrue(window.fromY() >= chosen.baseY() + 2);
        }
    }

    @Test
    void lowerRoofWrapsTheDeckWithAHiddenInnerEaveAndNeverCoversIt() {
        CellSet blocked = rect(4, 10, 3, 7);
        CellSet deck = rect(10, 14, 1, 4);
        CellSet footprint = rect(0, 14, 0, 10).difference(blocked).difference(deck);
        RoofPlan plan = RoofGenerator.lowerRoof(footprint, blocked, deck, WALL_TOP, 69);

        assertTrue(plan.coverageHoles().isEmpty());
        for (RoofPlan.Column column : plan.cells().keySet()) {
            assertFalse(blocked.contains(column.x(), column.z()),
                    "roof entered a blocked wall at " + column);
            if (deck.contains(column.x(), column.z())) {
                RoofPlan.RoofCell cell = plan.cells().get(column);
                assertEquals(RoofPlan.Role.EAVE, cell.role());
                assertTrue(cell.y() < plan.baseY(),
                        "the deck only hides the inner eave, never a slope");
            }
        }
        assertFalse(plan.eaveCells().intersection(deck).isEmpty(),
                "the deck must get a hidden inner eave row");
        assertTrue(plan.eaveCells().intersection(plan.footprint()).isEmpty());
        assertContinuous(plan);
    }

    @Test
    void lowerRoofDoesNotDropWhenThe2FWallIsTheNeighbour() {
        CellSet footprint = rect(0, 8, 2, 8);
        CellSet blocked = rect(0, 8, 0, 2);
        RoofPlan plan = RoofGenerator.lowerRoof(
                footprint, blocked, CellSet.of(), WALL_TOP, 72);

        assertTrue(height(plan, 4, 2) > plan.baseY(),
                "a wall-adjacent column must not become a low-boundary column");
        assertContinuous(plan);
    }

    @Test
    void lowerRoofStaysBelowThe2FFloorAndKeepsEveryColumnCovered() {
        CellSet footprint = rect(0, 16, 0, 12);
        RoofPlan plan = RoofGenerator.lowerRoof(
                footprint, CellSet.of(), CellSet.of(), WALL_TOP, WALL_TOP + 2);

        assertTrue(plan.coverageHoles().isEmpty());
        assertTrue(plan.cells().values().stream().allMatch(cell -> cell.y() <= WALL_TOP + 2));
        assertTrue(plan.cells().values().stream().anyMatch(cell -> cell.y() == WALL_TOP + 2),
                "a long slope must reach the clamped height");
        assertContinuous(plan);
    }

    @Test
    void emptyFootprintProducesAnEmptyPlan() {
        RoofPlan plan = RoofGenerator.generate(CellSet.of(), WALL_TOP);

        assertTrue(plan.cells().isEmpty());
        assertTrue(plan.eaveCells().isEmpty());
        assertTrue(plan.gableFills().isEmpty());
    }

    @Test
    void gableWindowSillStaysAboveTheEave() {
        assertEquals(WALL_TOP + 4, RoofGenerator.gableWindowFromY(WALL_TOP + 1, 8));
        assertEquals(WALL_TOP + 4, RoofGenerator.gableWindowFromY(WALL_TOP + 1, 12));
        assertEquals(WALL_TOP + 4, RoofGenerator.gableWindowFromY(WALL_TOP + 2, 7));
    }
}