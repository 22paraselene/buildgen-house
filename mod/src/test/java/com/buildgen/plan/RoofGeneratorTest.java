package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Geometry tests for the top roof. They assert absolute column coordinates and
 * block heights, so the eave and gable protrusion regressions cannot pass by
 * accident.
 */
class RoofGeneratorTest {
    private static final int WALL_TOP = 64;

    private static RoofPlan plan(CellSet footprint) {
        return RoofGenerator.generate(footprint, WALL_TOP);
    }

    private static CellSet rect(int x0, int x1, int z0, int z1) {
        return CellSet.of(new RectInt(x0, x1, z0, z1));
    }

    @Test
    void oddAndEvenSingleRectanglesKeepTheirEaveOnTheWallTop() {
        RoofPlan odd = plan(rect(0, 5, 0, 7));
        assertEquals(64 + 1, odd.baseY());
        assertEquals(1, odd.pieces().size());
        assertEquals(RoofPlan.RidgeAxis.Z, odd.pieces().get(0).ridgeAxis());
        assertEquals(67, odd.cellAt(2, 3).orElseThrow().y());
        for (CellSet.Cell cell : odd.footprint()) {
            assertTrue(odd.covers(cell.x(), cell.z()));
        }
        for (CellSet.Cell eave : odd.eaveCells()) {
            assertEquals(WALL_TOP, odd.cellAt(eave.x(), eave.z()).orElseThrow().y(),
                    "eave " + eave.x() + "," + eave.z() + " must sit on the wall top");
        }

        RoofPlan even = plan(rect(0, 6, 0, 8));
        assertEquals(67, even.cellAt(2, 3).orElseThrow().y());
        assertEquals(67, even.cellAt(3, 3).orElseThrow().y());
        assertEquals(RoofPlan.Role.RIDGE, even.cellAt(2, 3).orElseThrow().role());
        assertEquals(RoofPlan.Role.RIDGE, even.cellAt(3, 3).orElseThrow().role());
        for (CellSet.Cell eave : even.eaveCells()) {
            assertEquals(WALL_TOP, even.cellAt(eave.x(), eave.z()).orElseThrow().y());
        }
    }

    @Test
    void lShapeIsAUnionAndDoesNotFillItsNotch() {
        CellSet l = rect(0, 10, 0, 6).union(rect(0, 4, 6, 14));
        RoofPlan plan = plan(l);

        assertFalse(plan.cells().containsKey(new RoofPlan.Column(6, 8)),
                "the notch must stay open");
        assertFalse(plan.cells().containsKey(new RoofPlan.Column(7, 9)),
                "the notch must stay open");
        assertEquals(2, plan.pieces().size(), "main plus one accepted wing");
        assertTrue(plan.pieces().stream().anyMatch(piece -> piece.role() == RoofPlan.PieceRole.WING));
        RoofPlan.RoofCell wingTop = plan.cellAt(1, 13).orElseThrow();
        assertEquals(66, wingTop.y());
        RoofPlan.RoofCell wingProtrusion = plan.protrusionAt(1, 14).orElseThrow();
        assertEquals(66, wingProtrusion.y(), "the wing top tile keeps the wing ridge height");
        assertEquals(Direction.SOUTH, wingProtrusion.facing(),
                "the wing top tile points out of its own gable");
        assertEquals(wingTop.y(), wingProtrusion.y(),
                "the wing protrusion is supported by the wing ridge tile");
        assertTrue(plan.protrusionAt(1, 5).isEmpty(),
                "the wing end inside the main roof must not receive a gable protrusion");
        assertTrue(plan.coverageHoles().isEmpty());
        for (CellSet.Cell cell : l) {
            assertTrue(plan.covers(cell.x(), cell.z()));
        }
    }

    @Test
    void crossShapeKeepsBothArmsAndTheirOwnRidges() {
        CellSet cross = rect(0, 12, 0, 6)
                .union(rect(4, 8, 6, 12));
        RoofPlan plan = plan(cross);
        assertEquals(2, plan.pieces().size());
        assertTrue(plan.pieces().stream().anyMatch(piece ->
                piece.role() == RoofPlan.PieceRole.WING
                        && piece.ridgeAxis() == RoofPlan.RidgeAxis.Z));
        assertTrue(plan.covers(5, 9), "the cross arm needs a roof");
        assertTrue(plan.coverageHoles().isEmpty());
    }

    @Test
    void oneCellNotchIsClosedAndOneCellProtrusionBecomesFlatCover() {
        CellSet notch = rect(0, 9, 0, 9).difference(rect(8, 9, 4, 5));
        RoofPlan notchPlan = plan(notch);
        assertTrue(notchPlan.covers(8, 4));
        assertFalse(notchPlan.cellAt(8, 4).orElseThrow().role()
                == RoofPlan.Role.FLAT_COVER);

        CellSet protrusion = rect(0, 8, 0, 8).union(rect(8, 9, 4, 5));
        RoofPlan protrusionPlan = plan(protrusion);
        assertEquals(RoofPlan.Role.FLAT_COVER,
                protrusionPlan.cellAt(8, 4).orElseThrow().role());
        assertEquals(protrusionPlan.baseY(), protrusionPlan.cellAt(8, 4).orElseThrow().y());
        assertTrue(protrusionPlan.coverageHoles().isEmpty());
    }

    @Test
    void narrowPorchFallsBackToFlatHalfSlabs() {
        CellSet porch = rect(0, 8, 0, 8).union(rect(8, 10, 3, 5));
        RoofPlan plan = plan(porch);
        assertTrue(plan.coverageHoles().isEmpty());
        assertTrue(plan.flatCovers().contains(8, 3));
        assertTrue(plan.flatCovers().contains(9, 4));
        for (CellSet.Cell cell : plan.flatCovers()) {
            assertEquals(plan.baseY(), plan.cellAt(cell.x(), cell.z()).orElseThrow().y());
            assertEquals(RoofPlan.Role.FLAT_COVER,
                    plan.cellAt(cell.x(), cell.z()).orElseThrow().role());
        }
    }

    @Test
    void overHighWingIsDroppedInsteadOfCrossingTheMainRidge() {
        CellSet highWing = rect(0, 20, 0, 10).union(rect(0, 10, 10, 20));
        RoofPlan plan = plan(highWing);
        assertEquals(1, plan.pieces().size(), plan.pieces().toString());
        assertEquals(RoofPlan.PieceRole.MAIN, plan.pieces().get(0).role());
        assertTrue(plan.pieces().get(0).ridgeY() < plan.baseY() + 5);
        assertTrue(plan.coverageHoles().isEmpty(),
                "dropping the wing still has to cover every original column");
    }

    @Test
    void gableTopProtrudesOneCellAtTheRidgeHeight() {
        RoofPlan plan = plan(rect(0, 5, 0, 7));
        RoofPlan.RoofCell top = plan.cellAt(2, 6).orElseThrow();
        assertEquals(67, top.y());
        assertEquals(RoofPlan.Role.RIDGE, top.role());

        RoofPlan.RoofCell protrusion = plan.protrusionAt(2, 7).orElseThrow();
        assertEquals(67, protrusion.y(), "the top tile keeps the ridge height");
        assertEquals(RoofPlan.Role.GABLE_PROTRUSION, protrusion.role());
        assertEquals(top.y(), protrusion.y(), "the protrusion is supported by the top gable tile");
        assertEquals(Direction.SOUTH, protrusion.facing(),
                "the top tile points out of the gable");
        assertTrue(plan.cellAt(2, 7).orElseThrow().y() == WALL_TOP,
                "the eave below the protrusion still sits on the wall top");

        RoofPlan.GableFill fill = plan.gableFills().stream()
                .filter(gable -> gable.column().equals(new RoofPlan.Column(2, 0)))
                .findFirst().orElseThrow();
        assertEquals(65, fill.fromY());
        assertEquals(66, fill.toY());
    }

    @Test
    void everyCellHasOneSurfaceAndGenerationIsDeterministic() {
        List<CellSet> shapes = List.of(
                rect(0, 6, 0, 8),
                rect(0, 10, 0, 6).union(rect(0, 4, 6, 14)),
                rect(0, 12, 0, 6).union(rect(4, 8, 6, 12)),
                rect(0, 9, 0, 9).difference(rect(4, 5, 4, 5)),
                rect(0, 8, 0, 8).union(rect(8, 9, 4, 5)),
                rect(0, 8, 0, 8).union(rect(8, 10, 3, 5)));
        for (CellSet shape : shapes) {
            RoofPlan first = plan(shape);
            RoofPlan second = plan(shape);
            assertEquals(first, second, "same footprint must produce the same roof");
            assertEquals(shape, first.footprint());
            assertTrue(first.coverageHoles().isEmpty());
            Set<RoofPlan.Column> columns = first.cells().keySet();
            for (CellSet.Cell cell : shape) {
                RoofPlan.Column column = new RoofPlan.Column(cell.x(), cell.z());
                assertTrue(columns.contains(column), "uncovered " + cell.x() + "," + cell.z());
                assertTrue(first.cellAt(cell.x(), cell.z()).orElseThrow().y() >= first.baseY());
            }
            for (RoofPlan.Column column : columns) {
                assertTrue(shape.contains(column.x(), column.z())
                                || shape.contains(column.x() - 1, column.z())
                                || shape.contains(column.x() + 1, column.z())
                                || shape.contains(column.x(), column.z() - 1)
                                || shape.contains(column.x(), column.z() + 1),
                        "roof escapes the one-cell eave at " + column.x() + "," + column.z());
            }
            assertTrue(first.pieces().size() <= 3);
        }
    }

    @Test
    void generatedPlanPlacesNoRoofIntoTheNotch() {
        CellSet l = rect(0, 10, 0, 6).union(rect(0, 4, 6, 14));
        RoofPlan plan = plan(l);
        for (RoofPlan.Column column : plan.cells().keySet()) {
            assertNotNull(plan.cellAt(column.x(), column.z()));
            if (!l.contains(column.x(), column.z())) {
                assertTrue(l.contains(column.x() - 1, column.z())
                                || l.contains(column.x() + 1, column.z())
                                || l.contains(column.x(), column.z() - 1)
                                || l.contains(column.x(), column.z() + 1),
                        "only eaves may leave the projection, found " + column.x() + "," + column.z());
            }
        }
    }
}