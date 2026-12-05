package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
        RoofPlan.RoofCell wingOverhang = plan.cellAt(1, 14).orElseThrow();
        assertEquals(66, wingOverhang.y(), "the wing slope keeps its height over the gable");
        assertEquals(RoofPlan.Role.RIDGE_OVERHANG, wingOverhang.role(),
                "the ridge end gets its own overhang role");
        assertEquals(wingTop.y(), wingOverhang.y(),
                "the overhang is continuous with the last slope cell");
        assertEquals(wingTop.facing(), wingOverhang.facing(),
                "the wing overhang keeps the wing slope facing");
        for (int x = 0; x < 4; x++) {
            RoofPlan.RoofCell inside = plan.cellAt(x, 13).orElseThrow();
            RoofPlan.RoofCell outside = plan.cellAt(x, 14).orElseThrow();
            assertTrue(outside.role() == RoofPlan.Role.GABLE_OVERHANG
                            || outside.role() == RoofPlan.Role.RIDGE_OVERHANG,
                    "the whole gable end at x=" + x + " must overhang, not one stair ring");
            assertEquals(inside.y(), outside.y(),
                    "the gable overhang at x=" + x + " must continue the slope height");
            assertEquals(inside.facing(), outside.facing());
        }
        assertNotEquals(RoofPlan.Role.GABLE_OVERHANG,
                plan.cellAt(1, 5).orElseThrow().role(),
                "the wing end inside the main roof must not extend into the main slope");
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
    void oneCellNotchIsClosedAndOneCellProtrusionFollowsTheExpandedSlope() {
        CellSet notch = rect(0, 9, 0, 9).difference(rect(8, 9, 4, 5));
        RoofPlan notchPlan = plan(notch);
        assertTrue(notchPlan.covers(8, 4));
        assertFalse(notchPlan.cellAt(8, 4).orElseThrow().role()
                == RoofPlan.Role.FLAT_COVER);
        for (int[] coordinate : new int[][] {{7, 4}, {8, 3}, {8, 5}, {0, 0}}) {
            RoofPlan.Column column = new RoofPlan.Column(coordinate[0], coordinate[1]);
            RoofPlan.GableFill notchFill = notchPlan.gableFills().stream()
                    .filter(fill -> fill.column().equals(column))
                    .findFirst().orElseThrow();
            RoofPlan.RoofCell notchSurface = notchPlan.cellAt(
                    coordinate[0], coordinate[1]).orElseThrow();
            assertEquals(WALL_TOP, notchFill.fromY(),
                    "notch face " + column + " must start at the eave row");
            assertEquals(notchSurface.y() - 1, notchFill.toY(),
                    "notch face " + column + " must close to its own slope");
        }

        CellSet protrusion = rect(0, 8, 0, 8).union(rect(8, 9, 4, 5));
        RoofPlan protrusionPlan = plan(protrusion);
        RoofPlan.RoofCell protrusionCell = protrusionPlan.cellAt(8, 4).orElseThrow();
        assertFalse(protrusionCell.role() == RoofPlan.Role.FLAT_COVER,
                "the expanded slope covers a one-cell protrusion instead of a flat patch");
        assertTrue(protrusionCell.y() >= protrusionPlan.baseY(),
                "the protrusion follows the adjacent roof height");
        assertTrue(protrusionPlan.coverageHoles().isEmpty());
    }

    @Test
    void narrowPorchUsesASmallPieceInsteadOfOneLargeFlat() {
        CellSet porch = rect(0, 8, 0, 8).union(rect(8, 10, 3, 5));
        RoofPlan plan = plan(porch);
        assertTrue(plan.coverageHoles().isEmpty());
        assertFalse(plan.flatCovers().contains(8, 3),
                "a two-wide porch can carry a small gable piece");
        assertFalse(plan.flatCovers().contains(9, 4));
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
    void gableSlopeOverhangsOneCellAndNoDecorativeCapRemains() {
        RoofPlan plan = plan(rect(0, 5, 0, 7));
        RoofPlan.RoofCell top = plan.cellAt(2, 6).orElseThrow();
        assertEquals(67, top.y());
        assertEquals(RoofPlan.Role.RIDGE, top.role());

        RoofPlan.RoofCell overhang = plan.cellAt(2, 7).orElseThrow();
        assertEquals(67, overhang.y(), "the gable overhang keeps the inside slope height");
        assertEquals(RoofPlan.Role.RIDGE_OVERHANG, overhang.role(),
                "the ridge end is closed by its own slope overhang");
        assertEquals(top.y(), overhang.y(),
                "the overhang continues the last inside slope cell");
        assertEquals(top.facing(), overhang.facing(),
                "the overhang keeps the inside slope facing");

        RoofPlan.GableFill fill = plan.gableFills().stream()
                .filter(gable -> gable.column().equals(new RoofPlan.Column(2, 0)))
                .findFirst().orElseThrow();
        assertEquals(WALL_TOP, fill.fromY());
        assertEquals(66, fill.toY());

        for (int x : new int[] {-1, 5}) {
            assertTrue(plan.cellAt(x, -1).isEmpty(),
                    "the gable end must not gain a floating diagonal eave at x=" + x);
            for (int z = 0; z < 7; z++) {
                RoofPlan.RoofCell side = plan.cellAt(x, z).orElseThrow();
                assertEquals(RoofPlan.Role.EAVE, side.role(),
                        "the slope side row is an eave at " + x + "," + z);
                assertEquals(64, side.y(),
                        "the side eave stays on the wall top at " + x + "," + z);
            }
        }
    }

    @Test
    void gableFillAtAnInteriorEndStopsBelowTheNeighbouringRoof() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        StairFlight flight = StairFlightPlanner.plan(ground);
        UpperFloorPlan upper = UpperFloorPlanner.plan(
                ground, shell, ground.stair().orElseThrow(), flight);
        BuildingShell upperShell = ShellBuilder.buildUpper(upper);
        CellSet footprint = upperShell.structuralCells();
        int wallTop = upper.rooms().floorY() + 4;
        CellSet holes = upper.stairShaftOpeningCells().union(upper.centerColumn());
        RoofPlan plan = RoofGenerator.generate(footprint, wallTop, footprint, holes);

        Map<RoofPlan.Column, RoofPlan.GableFill> fills = new HashMap<>();
        for (RoofPlan.GableFill fill : plan.gableFills()) {
            fills.put(fill.column(), fill);
        }
        for (CellSet.Cell cell : footprint) {
            boolean edge = false;
            for (int dx = -1; dx <= 1 && !edge; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if ((dx != 0 || dz != 0)
                            && !footprint.contains(cell.x() + dx, cell.z() + dz)) {
                        edge = true;
                        break;
                    }
                }
            }
            if (!edge) {
                continue;
            }
            RoofPlan.RoofCell surface = plan.cellAt(cell.x(), cell.z()).orElseThrow();
            if (surface.y() <= wallTop) {
                continue;
            }
            RoofPlan.GableFill fill = fills.get(new RoofPlan.Column(cell.x(), cell.z()));
            assertNotNull(fill, "real seed-12 gable face " + cell.x() + "," + cell.z()
                    + " must be filled");
            assertEquals(wallTop, fill.fromY(),
                    "real seed-12 gable starts at the eave row");
            assertEquals(surface.y() - 1, fill.toY(),
                    "real seed-12 gable reaches its own slope");
        }

        boolean heightChange = false;
        for (RoofPlan.GableFill fill : plan.gableFills()) {
            RoofPlan.RoofCell own = plan.cellAt(
                    fill.column().x(), fill.column().z()).orElseThrow();
            assertEquals(own.y() - 1, fill.toY(),
                    "gable " + fill.column() + " must close up to its own surface");
            for (Direction side : new Direction[] {
                    Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
                int x = fill.column().x() + side.getStepX();
                int z = fill.column().z() + side.getStepZ();
                RoofPlan.RoofCell neighbour = plan.cellAt(x, z).orElse(null);
                if (footprint.contains(x, z) && neighbour != null) {
                    heightChange |= neighbour.y() != fill.toY();
                }
            }
        }
        assertFalse(plan.gableFills().isEmpty(),
                "the real seed-12 roof must close its high gable ends");
        assertTrue(heightChange,
                "a gable fill must meet a roof column at a different height");
    }

    @Test
    void atticFloorIsContinuousAndKeepsStairHolesOpen() {
        CellSet footprint = rect(0, 5, 0, 7);
        CellSet holes = rect(2, 3, 3, 4);
        RoofPlan plan = RoofGenerator.generate(footprint, WALL_TOP, footprint, holes);
        assertEquals(footprint.difference(holes), plan.atticFloor());
        assertEquals(34, plan.atticFloor().size());
        assertFalse(plan.atticFloor().contains(2, 3));
        assertEquals(65, plan.baseY(), "attic floor level is immediately above the wall top");
    }

    @Test
    void everyExteriorGableEndFillsToItsOwnSurface() {
        List<CellSet> shapes = List.of(
                rect(0, 5, 0, 7),
                rect(0, 10, 0, 6).union(rect(0, 4, 6, 14)),
                rect(0, 12, 0, 6).union(rect(4, 8, 6, 12)),
                rect(0, 9, 0, 9).difference(rect(8, 9, 4, 5)));
        for (CellSet shape : shapes) {
            RoofPlan plan = plan(shape);
            Map<RoofPlan.Column, RoofPlan.GableFill> fills = new HashMap<>();
            for (RoofPlan.GableFill fill : plan.gableFills()) {
                fills.put(fill.column(), fill);
            }
            for (CellSet.Cell cell : plan.footprint()) {
                boolean edge = false;
                for (int dx = -1; dx <= 1 && !edge; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if ((dx != 0 || dz != 0)
                                && !plan.footprint().contains(cell.x() + dx, cell.z() + dz)) {
                            edge = true;
                            break;
                        }
                    }
                }
                if (!edge) {
                    continue;
                }
                RoofPlan.RoofCell surface = plan.cellAt(cell.x(), cell.z()).orElseThrow();
                if (surface.y() <= WALL_TOP) {
                    continue;
                }
                RoofPlan.GableFill fill = fills.get(new RoofPlan.Column(cell.x(), cell.z()));
                assertNotNull(fill, "gable face " + cell.x() + "," + cell.z()
                        + " must be filled, including concave notch and diagonal corners");
                assertEquals(WALL_TOP, fill.fromY(),
                        "gable " + cell.x() + "," + cell.z() + " must start at the eave row");
                assertEquals(surface.y() - 1, fill.toY(),
                        "gable " + cell.x() + "," + cell.z()
                                + " must stop under its final surface");
            }
        }
    }

    @Test
    void valleyColumnsKeepARealSlopeFacing() {
        CellSet l = rect(0, 10, 0, 6).union(rect(0, 4, 6, 14));
        RoofPlan plan = plan(l);
        List<RoofPlan.RoofCell> valleys = plan.cells().values().stream()
                .filter(cell -> cell.role() == RoofPlan.Role.VALLEY)
                .toList();
        assertFalse(valleys.isEmpty(), "the L junction must produce a valley");
        for (RoofPlan.RoofCell valley : valleys) {
            assertNotNull(valley.facing(), "a valley stair needs one explicit slope facing");
        }
        for (RoofPlan.RoofCell valley : valleys) {
            RoofPlan.Column column = plan.cells().entrySet().stream()
                    .filter(entry -> entry.getValue() == valley)
                    .map(Map.Entry::getKey)
                    .findFirst().orElseThrow();
            RoofPlan.RoofCell neighbour = plan.cellAt(
                    column.x() + valley.facing().getStepX(),
                    column.z() + valley.facing().getStepZ()).orElse(null);
            assertTrue(neighbour != null && neighbour.y() > valley.y(),
                    "a valley stair must rise toward its higher neighbour");
        }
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
                boolean inside = shape.contains(column.x(), column.z());
                boolean eave = false;
                for (int dx = -1; dx <= 1 && !eave; dx++) {
                    for (int dz = -1; dz <= 1 && !eave; dz++) {
                        eave = shape.contains(column.x() + dx, column.z() + dz);
                    }
                }
                assertTrue(inside || eave,
                        "roof escapes the one-cell eave at " + column.x() + "," + column.z());
            }
            assertTrue(first.pieces().size() <= 5,
                    "main plus two wings plus at most two small pieces");
        }
    }

    @Test
    void ridgeParityControlsPlacedShapesAtTheGableEnd() {
        RoofPlan oddPlan = plan(rect(0, 5, 0, 7));
        List<BlockIntent> odd = placedRoof(rect(0, 5, 0, 7));
        for (RoofPlan.Column column : oddPlan.cells().keySet()) {
            RoofPlan.RoofCell cell = oddPlan.cells().get(column);
            if (cell.role() == RoofPlan.Role.RIDGE
                    || cell.role() == RoofPlan.Role.RIDGE_OVERHANG) {
                BlockIntent intent = at(odd, column.x(), cell.y() - 64, column.z());
                assertEquals("bottom", intent.state().property("type").orElse(""),
                        "odd width " + column.x() + "," + column.z()
                                + " must use a bottom slab");
                assertFalse(intent.state().property("facing").isPresent(),
                        "odd width must not place a stair on the end");
            }
        }

        RoofPlan evenPlan = plan(rect(0, 6, 0, 8));
        List<BlockIntent> even = placedRoof(rect(0, 6, 0, 8));
        for (RoofPlan.Column column : evenPlan.cells().keySet()) {
            RoofPlan.RoofCell cell = evenPlan.cells().get(column);
            if (cell.role() == RoofPlan.Role.RIDGE
                    || cell.role() == RoofPlan.Role.RIDGE_OVERHANG) {
                BlockIntent intent = at(even, column.x(), cell.y() - 64, column.z());
                assertTrue(intent.state().property("facing").isPresent(),
                        "even width ridge/end must be a stair at "
                                + column.x() + "," + column.z());
                assertEquals(Direction.byName(
                                intent.state().property("facing").orElse("")),
                        cell.facing(),
                        "the even ridge stair faces its own slope");
            }
        }
    }

    private static List<BlockIntent> placedRoof(CellSet footprint) {
        return placedRoof(footprint, 0L);
    }

    private static List<BlockIntent> placedRoof(CellSet footprint, long seed) {
        List<BlockIntent> out = new ArrayList<>();
        HouseBlockPlanner.addTopRoof(out, footprint, CellSet.of(), WALL_TOP + 1,
                WALL_TOP, new PlainsStyleProfile().palette(),
                Orientation.of(Direction.NORTH), "roof", CellSet.of(), seed);
        return out;
    }

    @Test
    void oddWidthGableOverhangIsStillASlopeStair() {
        CellSet shape = rect(0, 5, 0, 7);
        RoofPlan plan = plan(shape);
        List<BlockIntent> placed = placedRoof(shape);
        for (RoofPlan.Column column : plan.cells().keySet()) {
            RoofPlan.RoofCell cell = plan.cells().get(column);
            if (cell.role() != RoofPlan.Role.GABLE_OVERHANG) {
                continue;
            }
            BlockIntent intent = at(placed, column.x(), cell.y() - WALL_TOP, column.z());
            assertTrue(intent.state().property("facing").isPresent(),
                    "gable overhang at " + column + " must stay a stair");
            assertNotEquals("bottom", intent.state().property("type").orElse(""),
                    "gable overhang must not inherit the odd ridge slab");
        }
    }

    @Test
    void overlappingPiecesKeepAContinuousOuterEave() {
        CellSet shape = rect(0, 10, 0, 6).union(rect(6, 14, 2, 10));
        RoofPlan plan = plan(shape);
        Map<RoofPlan.Column, RoofPlan.RoofCell> outer = new HashMap<>();
        for (CellSet.Cell cell : shape) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                int x = cell.x() + side.getStepX();
                int z = cell.z() + side.getStepZ();
                if (!shape.contains(x, z)) {
                    RoofPlan.Column column = new RoofPlan.Column(x, z);
                    RoofPlan.RoofCell surface = plan.cellAt(x, z).orElseThrow(
                            () -> new AssertionError("outer eave missing at " + column));
                    outer.put(column, surface);
                }
            }
            for (Direction side : Direction.Plane.HORIZONTAL) {
                for (Direction other : Direction.Plane.HORIZONTAL) {
                    if (side.getAxis() == other.getAxis()) {
                        continue;
                    }
                    int x = cell.x() + side.getStepX() + other.getStepX();
                    int z = cell.z() + side.getStepZ() + other.getStepZ();
                    if (!shape.contains(x, z)) {
                        boolean touches = shape.contains(x + 1, z)
                                || shape.contains(x - 1, z)
                                || shape.contains(x, z + 1)
                                || shape.contains(x, z - 1);
                        if (touches) {
                            continue;
                        }
                        assertTrue(plan.cellAt(x, z).isEmpty(),
                                "a diagonal corner must not gain a floating eave at "
                                        + x + "," + z);
                    }
                }
            }
        }
        assertFalse(outer.isEmpty());
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : outer.entrySet()) {
            RoofPlan.RoofCell cell = entry.getValue();
            assertTrue(cell.role() == RoofPlan.Role.EAVE
                            || cell.role() == RoofPlan.Role.GABLE_OVERHANG
                            || cell.role() == RoofPlan.Role.RIDGE_OVERHANG,
                    "outer contour " + entry.getKey() + " has role " + cell.role());
            if (cell.role() == RoofPlan.Role.EAVE) {
                assertEquals(WALL_TOP, cell.y(),
                        "outer eave " + entry.getKey() + " must stay on the wall top");
            }
        }
    }

    @Test
    void outerEaveHasNoIsolatedSingleCellStair() {
        for (CellSet shape : List.of(
                rect(0, 10, 0, 6).union(rect(0, 4, 6, 14)),
                rect(0, 9, 0, 9).difference(rect(8, 9, 4, 5)),
                rect(0, 12, 0, 6).union(rect(4, 8, 6, 12)))) {
            RoofPlan plan = plan(shape);
            for (RoofPlan.Column column : plan.cells().keySet()) {
                if (shape.contains(column.x(), column.z())) {
                    continue;
                }
                RoofPlan.RoofCell cell = plan.cells().get(column);
                assertTrue(cell.role() == RoofPlan.Role.EAVE
                                || cell.role() == RoofPlan.Role.GABLE_OVERHANG
                                || cell.role() == RoofPlan.Role.RIDGE_OVERHANG,
                        "outer contour " + column + " has role " + cell.role());
                boolean supported = false;
                for (Direction side : Direction.Plane.HORIZONTAL) {
                    RoofPlan.Column neighbour = new RoofPlan.Column(
                            column.x() + side.getStepX(),
                            column.z() + side.getStepZ());
                    RoofPlan.RoofCell adjacent = plan.cells().get(neighbour);
                    if (adjacent != null && adjacent.y() >= cell.y() - 1) {
                        supported = true;
                        break;
                    }
                }
                assertTrue(supported,
                        "outer eave " + column + " is an isolated single-cell stair");
            }
        }
    }

    @Test
    void gableFillUsesWallMaterialAndTheSurfaceKeepsRoofMaterial() {
        CellSet shape = rect(0, 5, 0, 7);
        RoofPlan plan = plan(shape);
        List<BlockIntent> placed = placedRoof(shape);
        MaterialPalette palette = new PlainsStyleProfile().palette();
        for (RoofPlan.GableFill fill : plan.gableFills()) {
            for (int y = fill.fromY(); y <= fill.toY(); y++) {
                BlockIntent intent = at(placed, fill.column().x(), y - WALL_TOP,
                        fill.column().z());
                assertEquals(palette.wall().id(), intent.state().id(),
                        "gable fill " + fill.column() + " y=" + y + " must use wall material");
            }
        }
        RoofPlan.RoofCell top = plan.cellAt(2, 6).orElseThrow();
        assertEquals(palette.roofSlab().id(), at(placed, 2, top.y() - WALL_TOP, 6)
                .state().id(), "ridge material stays roof slab");
    }

    @Test
    void gableWindowsAreCentredAndRepeatableForTheSameSeed() {
        CellSet oddShape = rect(0, 20, 0, 13);
        long seed = 3L;
        RoofPlan odd = RoofGenerator.generate(
                oddShape, WALL_TOP, oddShape, CellSet.of(), seed);
        assertEquals(2, odd.windows().size());
        RoofPlan.GableWindow oddWindow = odd.windows().get(0);
        assertEquals(1, oddWindow.cells().size(),
                "an odd-width gable gets one centred window");
        assertEquals(new RoofPlan.Column(0, 6), oddWindow.cells().get(0));
        assertEquals(odd.baseY() + 3, oddWindow.fromY(),
                "a wide gable keeps three clear rows below the pane");
        assertEquals(2, oddWindow.height());

        CellSet evenShape = rect(0, 20, 0, 14);
        RoofPlan even = RoofGenerator.generate(
                evenShape, WALL_TOP, evenShape, CellSet.of(), seed);
        assertEquals(2, even.windows().get(0).cells().size(),
                "an even-width gable gets two centred window cells");
        assertEquals(List.of(new RoofPlan.Column(0, 6), new RoofPlan.Column(0, 7)),
                even.windows().get(0).cells());

        RoofPlan repeat = RoofGenerator.generate(
                oddShape, WALL_TOP, oddShape, CellSet.of(), seed);
        assertEquals(odd.windows(), repeat.windows(), "same seed must repeat the window");

        List<BlockIntent> placed = placedRoof(oddShape, seed);
        MaterialPalette palette = new PlainsStyleProfile().palette();
        for (RoofPlan.Column column : oddWindow.cells()) {
            for (int y = oddWindow.fromY(); y < oddWindow.fromY() + oddWindow.height(); y++) {
                BlockIntent pane = at(placed, column.x(), y - WALL_TOP, column.z());
                assertEquals("minecraft:glass_pane", pane.state().id(),
                        "window cell must use a glass pane");
                Map<String, String> props = pane.state().properties();
                if (oddWindow.wallAxis() == RoofPlan.RidgeAxis.X) {
                    assertEquals("true", props.get("north"));
                    assertEquals("true", props.get("south"));
                    assertEquals("false", props.get("east"));
                } else {
                    assertEquals("true", props.get("east"));
                    assertEquals("true", props.get("west"));
                    assertEquals("false", props.get("north"));
                }
            }
        }
    }

    private static BlockIntent at(
            List<BlockIntent> intents, int x, int localY, int z) {
        for (BlockIntent intent : intents) {
            if (intent.pos().right() == x
                    && intent.pos().y() == localY
                    && intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET == z) {
                return intent;
            }
        }
        StringBuilder nearby = new StringBuilder();
        for (BlockIntent candidate : intents) {
            if (Math.abs(candidate.pos().right() - x) <= 1
                    && Math.abs(candidate.pos().forward()
                    - HouseBlockPlanner.FORWARD_OFFSET - z) <= 1) {
                nearby.append(" [").append(candidate.pos().right()).append(',')
                        .append(candidate.pos().y()).append(',')
                        .append(candidate.pos().forward()
                                - HouseBlockPlanner.FORWARD_OFFSET).append(']');
            }
        }
        throw new AssertionError("no intent at " + x + "," + localY + "," + z
                + "; nearby:" + nearby);
    }

    @Test
    void generatedPlanPlacesNoRoofIntoTheNotch() {
        CellSet l = rect(0, 10, 0, 6).union(rect(0, 4, 6, 14));
        RoofPlan plan = plan(l);
        for (RoofPlan.Column column : plan.cells().keySet()) {
            assertNotNull(plan.cellAt(column.x(), column.z()));
            if (!l.contains(column.x(), column.z())) {
                boolean eave = false;
                for (int dx = -1; dx <= 1 && !eave; dx++) {
                    for (int dz = -1; dz <= 1 && !eave; dz++) {
                        eave = l.contains(column.x() + dx, column.z() + dz);
                    }
                }
                assertTrue(eave, "only one-cell eaves may leave the projection, found "
                        + column.x() + "," + column.z());
                RoofPlan.Role role = plan.cellAt(column.x(), column.z()).orElseThrow().role();
                assertTrue(role == RoofPlan.Role.EAVE
                                || role == RoofPlan.Role.GABLE_OVERHANG
                                || role == RoofPlan.Role.RIDGE_OVERHANG,
                        "outside cells are eave or gable overhang, found " + role);
            }
        }
    }

    @Test
    void wingAndOverlapGeometryKeepPiecesAndTopCellsStable() {
        CellSet overlapping = rect(0, 10, 0, 6).union(rect(6, 14, 2, 10));
        RoofPlan overlapPlan = plan(overlapping);
        assertEquals("9ebf481a91a75f5a480eb82a0b1af14040ccd80afb29fdc0ba1f24eba6a51761",
                sha(canonicalPieces(overlapPlan)),
                "extra eave layers must not alter the wing pieces or domains");
        assertEquals("47644263649146e81b20d41ad8f622b197c769fe639b15e1081ec4249a85e0d7",
                sha(canonicalTopCells(overlapPlan)),
                "the slope and eave pass stays stable over the wing seam");
        for (RoofPlan.Column column : overlapPlan.cells().keySet()) {
            assertTrue(overlapPlan.layersAt(column.x(), column.z()).contains(
                            overlapPlan.cells().get(column)),
                    "the top face must stay the first layer");
        }

        CellSet crossing = rect(0, 12, 0, 5).union(rect(4, 8, 5, 11));
        RoofPlan crossingPlan = plan(crossing);
        assertEquals("243e92a68fdc146aa9096adbd96318c72c2efead46dafb6688c0723f5cf7d0a7",
                sha(canonicalPieces(crossingPlan)),
                "cross pieces must keep their exact domains");
        assertEquals("69a16ba84cb2d6a970e7326a5157d095d3f2a4d0fb64edf5689da120f99818c4",
                sha(canonicalTopCells(crossingPlan)),
                "the slope and eave pass stays stable across the crossing");
    }

    @Test
    void stackedEaveLayersCollapseToOneContinuousSurface() {
        RoofPlan plan = plan(rect(0, 10, 0, 6).union(rect(6, 14, 2, 10)));
        assertEquals(List.of(65), plan.layersAt(-1, 0).stream()
                        .map(RoofPlan.RoofCell::y).toList(),
                "a gable end must not gain a wall-top eave ring under its overhang");
        assertEquals(List.of(67), plan.layersAt(-1, 2).stream()
                        .map(RoofPlan.RoofCell::y).toList(),
                "a ridge end keeps only its own overhang layer");
        assertEquals(List.of(67), plan.layersAt(5, 4).stream()
                        .map(RoofPlan.RoofCell::y).toList(),
                "the expanded upper slope replaces the stacked lower eave");
    }

    @Test
    void smallFlatFootprintGetsASlopedRoofWithInwardEaves() {
        CellSet flat = rect(0, 2, 0, 2);
        RoofPlan plan = plan(flat);
        assertEquals(0, plan.flatCovers().size(),
                "the roof has no flat cover; every cell is a slope or an eave");
        assertEquals(4, plan.eaveCells().size(),
                "the four side rows are eaves; gable ends are overhangs");
        assertEquals(Direction.SOUTH, plan.cellAt(0, -1).orElseThrow().facing());
        assertEquals(Direction.NORTH, plan.cellAt(1, 2).orElseThrow().facing());
        RoofPlan.Role westEnd = plan.cellAt(-1, 0).orElseThrow().role();
        RoofPlan.Role eastEnd = plan.cellAt(2, 1).orElseThrow().role();
        assertTrue(westEnd == RoofPlan.Role.GABLE_OVERHANG
                        || westEnd == RoofPlan.Role.RIDGE_OVERHANG,
                "the west gable end keeps an overhang");
        assertTrue(eastEnd == RoofPlan.Role.GABLE_OVERHANG
                        || eastEnd == RoofPlan.Role.RIDGE_OVERHANG,
                "the east gable end keeps an overhang");
        assertNotNull(plan.cellAt(-1, 0).orElseThrow().facing());
        assertTrue(plan.cellAt(-1, -1).isEmpty(),
                "a diagonal corner must not gain a floating eave");
        for (CellSet.Cell cell : plan.eaveCells()) {
            assertEquals(RoofPlan.Role.EAVE,
                    plan.cellAt(cell.x(), cell.z()).orElseThrow().role());
        }
    }

    @Test
    void wingSeamIsCoveredByTheRoofInsteadOfAFlatLid() {
        RoofPlan plan = plan(rect(0, 10, 0, 6).union(rect(6, 14, 2, 10)));
        RoofPlan.RoofCell slope = plan.cellAt(7, 1).orElseThrow();
        assertTrue(slope.role() == RoofPlan.Role.SLOPE
                        || slope.role() == RoofPlan.Role.VALLEY,
                "the main slope reaches the wing seam as a slope, not an eave cap");
        assertEquals(65, slope.y(),
                "the seam keeps the slope foot height");
        assertFalse(plan.eaveCells().contains(7, 1),
                "an interior seam is not an exterior eave");
        assertFalse(plan.cellAt(7, 1).orElseThrow().role()
                        == RoofPlan.Role.FLAT_COVER,
                "the seam is filled with roof, never a flat cover");
        assertTrue(plan.cellAt(7, 2).orElseThrow().role() == RoofPlan.Role.SLOPE
                        || plan.cellAt(7, 2).orElseThrow().role() == RoofPlan.Role.VALLEY,
                "the next slope column keeps the raised surface");
        assertNotNull(slope.facing(),
                "the seam slope keeps a stair facing at the junction");
        assertFalse(plan.cellAt(7, 0).orElseThrow().role()
                        == RoofPlan.Role.FLAT_COVER,
                "the column under the wing seam is roofed, not capped flat");
        assertEquals(0, plan.flatCovers().size(),
                "no flat cover survives anywhere in the plan");
        assertEquals(65, plan.cellAt(7, 0).orElseThrow().y(),
                "the seam column sits on the eave row");
        assertNotNull(plan.cellAt(7, -1).orElseThrow(),
                "the outer ring stays closed one cell out");
    }

    @Test
    void convexAndConcaveCornerEavesFaceTheHighestAdjacentRoof() {
        List<CellSet> shapes = List.of(
                rect(0, 10, 0, 6).union(rect(6, 14, 2, 10)),
                rect(0, 10, 0, 6).union(rect(0, 4, 6, 14)),
                rect(0, 12, 0, 5).union(rect(4, 8, 5, 11)));
        for (CellSet shape : shapes) {
            RoofPlan plan = plan(shape);
            List<BlockIntent> out = placedRoof(shape);
            int corners = 0;
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry
                    : plan.cells().entrySet()) {
                RoofPlan.Column column = entry.getKey();
                RoofPlan.RoofCell eave = entry.getValue();
                if (eave.role() != RoofPlan.Role.EAVE
                        || plan.flatEaveCells().contains(column.x(), column.z())) {
                    continue;
                }
                Direction highest = null;
                int highestY = eave.y();
                int sides = 0;
                for (Direction side : Direction.Plane.HORIZONTAL) {
                    RoofPlan.RoofCell neighbour = plan.cellAt(
                            column.x() + side.getStepX(),
                            column.z() + side.getStepZ()).orElse(null);
                    if (neighbour == null || neighbour.role() == RoofPlan.Role.EAVE) {
                        continue;
                    }
                    sides++;
                    if (neighbour.y() > highestY) {
                        highestY = neighbour.y();
                        highest = side;
                    }
                }
                if (sides < 2 || highest == null) {
                    continue;
                }
                corners++;
                assertEquals(highest, eave.facing(),
                        "eave " + column + " must face the highest corner slope");
                BlockIntent intent = at(out, column.x(), eave.y() - WALL_TOP,
                        column.z());
                assertEquals("bottom", intent.state().property("half").orElse(""),
                        "corner eave " + column + " must stay a bottom stair");
            }
            assertTrue(corners > 0,
                    "fixture must exercise a multi-slope eave corner");
        }
    }

    @Test
    void wideGablesDropThePaneTwoRowsAndNarrowGablesOnlyOne() {
        assertEquals(68, RoofGenerator.gableWindowFromY(65, 8));
        assertEquals(67, RoofGenerator.gableWindowFromY(65, 6));
        assertEquals(67, RoofGenerator.gableWindowFromY(65, 5));
        assertEquals(67, RoofGenerator.gableWindowFromY(65, 3));
    }

    private static String canonicalPieces(RoofPlan plan) {
        StringBuilder text = new StringBuilder();
        for (RoofPlan.Piece piece : plan.pieces()) {
            text.append(piece.rect()).append('|').append(piece.ridgeAxis()).append('|')
                    .append(piece.ridgeLine()).append('|').append(piece.halfSpan())
                    .append('|').append(piece.baseY()).append('|').append(piece.role())
                    .append('|').append(sha(canonicalDomain(piece.domain()))).append('\n');
        }
        return text.toString();
    }

    private static String canonicalTopCells(RoofPlan plan) {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : plan.cells().entrySet()) {
            RoofPlan.Column column = entry.getKey();
            RoofPlan.RoofCell cell = entry.getValue();
            text.append(column.x()).append(',').append(column.z()).append(',')
                    .append(cell.y()).append(',').append(cell.role()).append(',')
                    .append(cell.owner() == null ? "-" : cell.owner().rect())
                    .append(',').append(cell.owner() == null ? "-" : cell.owner().role())
                    .append('\n');
        }
        return text.toString();
    }

    private static String canonicalDomain(CellSet cells) {
        StringBuilder text = new StringBuilder();
        for (CellSet.Cell cell : cells) {
            text.append(cell.x()).append(',').append(cell.z()).append('\n');
        }
        return text.toString();
    }

    private static String sha(String text) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte value : digest) {
                hex.append(String.format("%02x", value));
            }
            return hex.toString();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static CellSet cross() {
        return rect(3, 7, 0, 9).union(rect(0, 10, 3, 6));
    }

    private static CellSet octagon() {
        return rect(2, 10, 0, 10)
                .difference(rect(2, 4, 0, 2))
                .difference(rect(8, 10, 0, 2))
                .difference(rect(2, 4, 8, 10))
                .difference(rect(8, 10, 8, 10));
    }

    /**
     * A cross and an octagon both merge into three wide rectangles. One-cell
     * spurs are dropped, so the merged outline can never contain a one-cell
     * wide stair edge.
     */
    @Test
    void mergeFootprintTurnsAraggedOutlineIntoAFewWideRectangles() {
        CellSet cross = cross();
        CellSet octagon = octagon();
        assertEquals(54, cross.size(), "cross fixture area");
        assertEquals(64, octagon.size(), "octagon fixture area");

        List<RectInt> crossRectangles = RoofGenerator.mergedRectangles(cross);
        List<RectInt> octagonRectangles = RoofGenerator.mergedRectangles(octagon);
        assertEquals(3, crossRectangles.size(), "cross merges into three rectangles");
        assertEquals(3, octagonRectangles.size(), "octagon merges into three rectangles");
        for (RectInt rectangle : crossRectangles) {
            assertTrue(Math.min(rectangle.width(), rectangle.height()) >= 2,
                    "one-cell wide cross rectangle: " + rectangle);
        }
        for (RectInt rectangle : octagonRectangles) {
            assertTrue(Math.min(rectangle.width(), rectangle.height()) >= 2,
                    "one-cell wide octagon rectangle: " + rectangle);
        }
        assertEquals(cross, RoofGenerator.mergeFootprint(cross),
                "the merged cross still covers every exposed column");
        assertEquals(octagon, RoofGenerator.mergeFootprint(octagon),
                "the merged octagon still covers every exposed column");
    }

    /**
     * The apron climbs only on the merged rectangles: a cross becomes wide
     * planes with one shared uphill facing, not a per-cell ring. Every sloped
     * row is at least two cells wide, which the equal-height lateral neighbour
     * assertion proves directly.
     */
    @Test
    void apronSlopesMergedRectanglesWithOneFacingPerComponent() {
        CellSet cross = cross();
        CellSet uphill = rect(0, 12, -2, 0);
        int wallTopY = 63;

        RoofPlan plan = RoofGenerator.apron(cross, uphill, CellSet.of(), wallTopY, 4);

        assertTrue(plan.pieces().isEmpty(), "the apron is not decomposed into pieces");
        assertTrue(plan.gableFills().isEmpty(), "the apron fills no gables");
        assertTrue(plan.windows().isEmpty(), "the apron opens no gable windows");
        assertTrue(plan.extraCells().isEmpty(), "the apron writes nothing but its surface");
        assertTrue(plan.atticFloor().isEmpty(), "the apron has no attic floor");
        assertTrue(plan.coverageHoles().isEmpty(), "the apron leaves a hole in the footprint");
        for (CellSet.Cell cell : cross) {
            assertTrue(plan.cells().containsKey(
                    new RoofPlan.Column(cell.x(), cell.z())),
                    "the apron misses column " + cell);
        }
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : plan.cells().entrySet()) {
            RoofPlan.Column column = entry.getKey();
            RoofPlan.RoofCell cell = entry.getValue();
            assertEquals(Direction.NORTH, cell.facing(),
                    "the apron flips facing at " + column);
            assertTrue(cell.role() == RoofPlan.Role.EAVE || cell.role() == RoofPlan.Role.SLOPE,
                    "a merged column stays a flat cover at " + column);
        }
        for (int z = 0; z < 9; z++) {
            int expected = wallTopY + Math.min(1 + (8 - z), 4);
            for (CellSet.Cell cell : cross) {
                if (cell.z() != z || !plan.cells().containsKey(
                        new RoofPlan.Column(cell.x(), cell.z()))) {
                    continue;
                }
                assertEquals(expected, plan.cells().get(
                        new RoofPlan.Column(cell.x(), cell.z())).y(),
                        "apron height at " + cell);
            }
        }
        // No stair row is one cell wide: every sloped cell keeps a lateral
        // neighbour on the same row.
        for (int z = 0; z < 9; z++) {
            for (CellSet.Cell cell : cross) {
                if (cell.z() != z) {
                    continue;
                }
                RoofPlan.RoofCell row = plan.cells().get(
                        new RoofPlan.Column(cell.x(), cell.z()));
                if (row == null) {
                    continue;
                }
                RoofPlan.RoofCell east = plan.cells().get(
                        new RoofPlan.Column(cell.x() + 1, z));
                RoofPlan.RoofCell west = plan.cells().get(
                        new RoofPlan.Column(cell.x() - 1, z));
                assertTrue((east != null && east.y() == row.y())
                                || (west != null && west.y() == row.y()),
                        "one-cell wide stair step at " + cell);
            }
        }
        assertTrue(plan.eaveCells().contains(3, 8),
                "the low edge is an eave");
        RoofPlan.RoofCell lip = plan.cells().get(new RoofPlan.Column(4, 9));
        assertNotNull(lip, "the low edge carries one eave lip");
        assertEquals(wallTopY + 1, lip.y(), "the eave lip stays on the wall top row");
        assertEquals(RoofPlan.Role.EAVE, lip.role(), "the eave lip is an eave");
        assertTrue(plan.cells().size() > cross.size(), "the lip adds cells outside the footprint");
    }

    @Test
    void apronNeverWritesOnABlockedColumn() {
        CellSet cross = cross();
        CellSet uphill = rect(0, 12, -2, 0);
        CellSet blocked = rect(0, 10, 4, 5);

        RoofPlan plan = RoofGenerator.apron(cross, uphill, blocked, 63, 3);

        for (CellSet.Cell cell : blocked) {
            assertFalse(plan.cells().containsKey(
                    new RoofPlan.Column(cell.x(), cell.z())),
                    "the apron writes on blocked column " + cell);
        }
        assertEquals(cross.difference(blocked), plan.footprint(),
                "blocked columns are cut out of the apron footprint");
    }
}
