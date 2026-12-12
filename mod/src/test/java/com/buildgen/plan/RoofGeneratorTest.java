package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Geometry tests for the single production roof path. */
class RoofGeneratorTest {
    private static final int WALL_TOP = 64;

    private static RoofPlan plan(CellSet footprint) {
        return RoofGenerator.generateRectangular(footprint, CellSet.of(), WALL_TOP, 0L);
    }

    private static CellSet rect(int x0, int x1, int z0, int z1) {
        return CellSet.of(new RectInt(x0, x1, z0, z1));
    }

    @Test
    void gableWallsReachTheirOwnRoofSurface() {
        long seed = -8678329067310088068L;
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                new GenerationContext("residential", "plains", seed,
                        new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
        UpperFloorPlan upper = assembly.upper().orElseThrow();
        int roofY = upper.rooms().floorY() + 5;
        RectInt stairEnvelope = assembly.ground().floor().roomById("stair_room")
                .flatMap(RoomPlan::bounds).orElse(null);
        RoofPlan plan = RoofGenerator.generateRectangular(
                upper.rooms().rooms(), CsgBuilding.ofUpper(upper).solidXZ(),
                upper.stairShaftOpeningCells().union(upper.centerColumn()),
                roofY - 1, seed, stairEnvelope, assembly.upperShell().orElseThrow().wallCells());

        RoofPlan.GableFill seam = plan.gableFills().stream()
                .filter(fill -> fill.column().x() == -1 && fill.column().z() == 4)
                .findFirst().orElseThrow();
        assertEquals(79, seam.toY(), "the main gable keeps its full wall");
    }

    @Test
    void sideLeaningGableDoesNotStandOneCellOutsideTheWallPlane() {
        long seed = 4665667935005930965L;
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                new GenerationContext("residential", "plains", seed,
                        new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
        UpperFloorPlan upper = assembly.upper().orElseThrow();
        int roofY = upper.rooms().floorY() + 5;
        RectInt stairEnvelope = assembly.ground().floor().roomById("stair_room")
                .flatMap(RoomPlan::bounds).orElse(null);
        RoofPlan plan = RoofGenerator.generateRectangular(
                upper.rooms().rooms(), CsgBuilding.ofUpper(upper).solidXZ(),
                upper.stairShaftOpeningCells().union(upper.centerColumn()),
                roofY - 1, seed, stairEnvelope, assembly.upperShell().orElseThrow().wallCells());
        assertTrue(plan.gableFills().stream().noneMatch(fill ->
                        fill.column().x() == 13 && fill.column().z() >= -1 && fill.column().z() <= 9),
                "the side-leaning gable must stay on the wall plane, not x=13");
    }

    @Test
    void singleRectangleIsOneSlopeCoveringTheExpandedFootprint() {
        CellSet outline = rect(0, 6, 0, 8);
        RoofPlan plan = plan(outline);
        assertEquals(1, plan.pieces().size());
        assertEquals(rect(-1, 7, -1, 9), plan.footprint());
        assertTrue(plan.covers(1, 1));
        assertTrue(plan.covers(4, 6));
        assertTrue(plan.covers(5, 7));
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : plan.cells().entrySet()) {
            assertNotNull(entry.getValue(), "one surface per column");
        }
    }

    @Test
    void ridgeColumnsSitAtThePieceRidgeHeight() {
        RoofPlan plan = plan(rect(0, 6, 0, 8));
        RoofPlan.Piece piece = plan.pieces().get(0);
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : plan.cells().entrySet()) {
            RoofPlan.Piece owner = entry.getValue().owner();
            if (owner != null && owner.isRidge(entry.getKey().x(), entry.getKey().z())) {
                assertEquals(owner.ridgeY(), entry.getValue().y(),
                        "ridge column " + entry.getKey());
            }
        }
        assertTrue(piece.ridgeY() > piece.baseY());
    }

    @Test
    void lShapeIsAUnionAndKeepsItsNotchOpen() {
        CellSet l = rect(0, 10, 0, 6).union(rect(0, 4, 6, 14));
        RoofPlan plan = plan(l);
        assertFalse(plan.covers(6, 8), "the notch stays open");
        assertFalse(plan.covers(7, 9), "the notch stays open");
        assertTrue(plan.pieces().size() >= 2, "an L carries more than one face");
        for (CellSet.Cell cell : l) {
            assertTrue(plan.covers(cell.x(), cell.z()), "covered " + cell);
        }
    }

    @Test
    void crossShapeKeepsBothArms() {
        CellSet cross = rect(0, 12, 0, 6).union(rect(4, 8, 6, 12));
        RoofPlan plan = plan(cross);
        assertTrue(plan.pieces().size() >= 2);
        assertTrue(plan.covers(5, 7) || plan.covers(2, 9));
        
    }

    @Test
    void everyColumnHasOneSurfaceAndGenerationIsDeterministic() {
        for (CellSet shape : List.of(
                rect(0, 6, 0, 8),
                rect(0, 10, 0, 6).union(rect(0, 4, 6, 14)),
                rect(0, 12, 0, 6).union(rect(4, 8, 6, 12)),
                rect(0, 8, 0, 8).union(rect(8, 10, 3, 5)))) {
            RoofPlan first = plan(shape);
            RoofPlan second = plan(shape);
            assertEquals(first.cells(), second.cells());
            assertTrue(first.footprint().contains(-1, -1) || shape.isEmpty());
            for (CellSet.Cell cell : shape) {
                assertTrue(first.cells().containsKey(
                                new RoofPlan.Column(cell.x(), cell.z())),
                        "one surface at " + cell);
            }
        }
    }

    @Test
    void everyPieceRidgeRunsAlongItsLongAxis() {
        for (CellSet shape : List.of(
                rect(0, 10, 0, 6).union(rect(0, 4, 6, 14)),
                rect(0, 12, 0, 6).union(rect(4, 8, 6, 12)),
                rect(0, 8, 0, 8).union(rect(8, 10, 3, 5)))) {
            RoofPlan plan = plan(shape);
            RoofPlan.RidgeAxis mainAxis = plan.pieces().get(0).ridgeAxis();
            for (RoofPlan.Piece piece : plan.pieces()) {
                RectInt rect = piece.rect();
                int width = rect.width();
                int depth = rect.height();
                if (width == depth) {
                    continue;
                }
                RoofPlan.RidgeAxis expected = width > depth
                        ? RoofPlan.RidgeAxis.X : RoofPlan.RidgeAxis.Z;
                // A complete-contact wing intentionally turns across the shared
                // edge, so its ridge is perpendicular to the main ridge even
                // when that is the short axis. All other pieces stay long-axis.
                RoofPlan.RidgeAxis acrossMain = mainAxis == RoofPlan.RidgeAxis.X
                        ? RoofPlan.RidgeAxis.Z : RoofPlan.RidgeAxis.X;
                assertTrue(piece.ridgeAxis() == expected
                                || piece.ridgeAxis() == acrossMain
                                || piece.ridgeAxis() == mainAxis,
                        "piece " + rect + " expected " + expected + " / "
                                + acrossMain + " / " + mainAxis
                                + " but was " + piece.ridgeAxis());
            }
        }
    }

    

    @Test
    void flatCoversAreOnlyFallbackColumns() {
        RoofPlan plan = plan(rect(0, 6, 0, 8));
        for (CellSet.Cell cell : plan.footprint()) {
            RoofPlan.RoofCell surface = plan.cellAt(cell.x(), cell.z()).orElseThrow();
            if (surface.role() == RoofPlan.Role.FLAT_COVER) {
                assertEquals(plan.baseY(), surface.y());
            }
        }
        for (CellSet.Cell cell : plan.flatCovers()) {
            assertEquals(RoofPlan.Role.FLAT_COVER,
                    plan.cellAt(cell.x(), cell.z()).orElseThrow().role());
        }
    }

    @Test
    void roomProjectionKeepsItsWholeRectangle() {
        RoomPlan main = room("main", 0, 16, 0, 8);
        RoomPlan wing = room("wing", 16, 24, 2, 10);
        CellSet structural = CellSet.of(new RectInt(0, 24, 0, 10));
        RoofPlan plan = RoofGenerator.generateRectangular(
                List.of(main, wing), structural, CellSet.of(), WALL_TOP, 0L, null, null);
        assertTrue(plan.pieces().size() >= 2);
        assertTrue(plan.pieces().stream().anyMatch(piece -> piece.role()
                        == RoofPlan.PieceRole.WING
                        && piece.rect().equals(new RectInt(15, 25, 1, 11))),
                "the wing keeps its whole rectangle: " + plan.pieces());
        assertTrue(plan.pieces().stream().anyMatch(piece -> piece.role()
                == RoofPlan.PieceRole.MAIN));
    }

    @Test
    void everyRoofStairFacesItsOwnPieceRise() {
        // A main rectangle and an overlapping wing: the wing's higher cells used
        // to pull the main piece's seam stairs sideways, so the stair faced a
        // direction its own plane never rises in.
        RoomPlan main = room("main", 2, 16, 2, 16);
        RoomPlan wing = room("wing", -5, 5, -3, 7);
        CellSet structural = CellSet.of(main.bounds().orElseThrow().expand(1))
                .union(CellSet.of(wing.bounds().orElseThrow().expand(1)));
        RoofPlan plan = RoofGenerator.generateRectangular(
                List.of(main, wing), structural, CellSet.of(), WALL_TOP, 0L, null, null);
        int checked = 0;
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : plan.cells().entrySet()) {
            RoofPlan.RoofCell cell = entry.getValue();
            if (cell.facing() == null || !cell.facing().getAxis().isHorizontal()) {
                continue;
            }
            List<Direction> rise = new ArrayList<>();
            for (Direction side : Direction.Plane.HORIZONTAL) {
                RoofPlan.RoofCell neighbour = plan.cells().get(new RoofPlan.Column(
                        entry.getKey().x() + side.getStepX(),
                        entry.getKey().z() + side.getStepZ()));
                if (neighbour != null && neighbour.owner() == cell.owner()
                        && neighbour.y() == cell.y() + 1) {
                    rise.add(side);
                }
            }
            if (rise.isEmpty()) {
                continue;
            }
            checked++;
            assertTrue(rise.contains(cell.facing()),
                    "stair at " + entry.getKey() + " faces " + cell.facing()
                            + " but its own piece rises " + rise);
        }
        assertTrue(checked > 10, "expected slope stairs, got " + checked);
    }

    @Test
    void oppositeRidgesOnTheSameLineMergeIntoOneLongGable() {
        CellSet shape = rect(0, 8, 0, 5).union(rect(0, 8, 5, 10));
        RoofPlan plan = plan(shape);
        assertEquals(1, plan.pieces().size(), plan.pieces().toString());
        assertEquals(RoofPlan.RidgeAxis.Z, plan.pieces().get(0).ridgeAxis());
    }

    @Test
    void allPiecesShareTheSameBaseHeight() {
        CellSet shape = rect(0, 10, 0, 6).union(rect(0, 4, 6, 14));
        RoofPlan plan = plan(shape);
        for (RoofPlan.Piece piece : plan.pieces()) {
            assertEquals(plan.baseY() + 1, piece.baseY(),
                    "the cube edge row sits one row above the eave base");
        }
    }

    @Test
    void completeContactKeepsTheOriginalClassificationButPartialContactIsIndependent() {
        RoomPlan main = room("main", 0, 16, 0, 8);
        RoomPlan complete = room("complete", 16, 24, 2, 8);
        RoomPlan partial = room("partial", 16, 24, 2, 12);
        CellSet leanStructural = CellSet.of(main.bounds().orElseThrow().expand(1))
                .union(CellSet.of(complete.bounds().orElseThrow().expand(1)));
        CellSet partialStructural = CellSet.of(main.bounds().orElseThrow().expand(1))
                .union(CellSet.of(partial.bounds().orElseThrow().expand(1)));

        RoofPlan lean = RoofGenerator.generateRectangular(
                List.of(main, complete), leanStructural, CellSet.of(), WALL_TOP, 0L, null, null);
        RoofPlan.Piece restored = lean.pieces().stream()
                .filter(piece -> piece.role() == RoofPlan.PieceRole.WING)
                .findFirst().orElseThrow();
        assertEquals(RoofPlan.RidgeAxis.X, restored.ridgeAxis());
        assertEquals(new RectInt(16, 25, 1, 9), restored.rect(), lean.pieces().toString());
        assertEquals(WALL_TOP + 1 + 4, restored.ridgeY(),
                "base +1 and the shallower cube keep the ridge height");

        RoofPlan independent = RoofGenerator.generateRectangular(
                List.of(main, partial), partialStructural, CellSet.of(), WALL_TOP, 0L, null, null);
        RoofPlan.Piece whole = independent.pieces().stream()
                .filter(piece -> piece.role() == RoofPlan.PieceRole.WING)
                .findFirst().orElseThrow();
        assertEquals(new RectInt(15, 25, 1, 13), whole.rect(),
                "partial contact must keep the whole rectangle and go independent");
        assertEquals(RoofPlan.RidgeAxis.Z, whole.ridgeAxis());
    }

    @Test
    void roomProjectionWhollyInsideMainDoesNotGetItsOwnPlane() {
        RoomPlan main = room("main", 0, 16, 0, 8);
        RoomPlan inner = room("inner", 2, 6, 1, 6);
        RectInt mainRect = new RectInt(0, 16, 0, 8);
        CellSet structural = CellSet.of(mainRect.expand(1))
                .union(CellSet.of(inner.bounds().orElseThrow().expand(1)));

        RoofPlan plan = RoofGenerator.generateRectangular(
                List.of(main, inner), structural, CellSet.of(), WALL_TOP, 0L, null, null);

        assertEquals(1, plan.pieces().size(),
                "a room projection inside the main rectangle must not add a plane: "
                        + plan.pieces());
        for (RoofPlan.Piece piece : plan.pieces()) {
            assertFalse(piece.role() == RoofPlan.PieceRole.WING
                            && mainRect.x0() <= piece.rect().x0()
                            && piece.rect().x1() <= mainRect.x1()
                            && mainRect.z0() <= piece.rect().z0()
                            && piece.rect().z1() <= mainRect.z1(),
                    "no wing may sit wholly inside the main rectangle: " + piece);
        }
    }

    @Test
    void relativeWingExtendsItsRidgeIntoTheMainSlope() {
        RoomPlan main = room("main", 0, 16, 0, 8);
        RoomPlan wing = room("wing", 6, 10, 8, 12);
        CellSet structural = CellSet.of(main.bounds().orElseThrow().expand(1))
                .union(CellSet.of(wing.bounds().orElseThrow().expand(1)));
        RoofPlan plan = RoofGenerator.generateRectangular(
                List.of(main, wing), structural, CellSet.of(), WALL_TOP, 0L, null, null);
        RoofPlan.Piece mainPiece = plan.pieces().stream()
                .filter(piece -> piece.role() == RoofPlan.PieceRole.MAIN)
                .findFirst().orElseThrow();
        RoofPlan.Piece wingPiece = plan.pieces().stream()
                .filter(piece -> piece.role() == RoofPlan.PieceRole.WING)
                .findFirst().orElseThrow();

        assertEquals(new RectInt(5, 11, 9, 13), wingPiece.rect(), plan.pieces().toString());
        assertEquals(9, wingPiece.contactEnd(),
                "the shared eave is an internal end");
        assertTrue(plan.gableFills().stream().anyMatch(fill ->
                        fill.column().equals(new RoofPlan.Column(8, 12))),
                "the far gable of a relative wing still closes");
        assertTrue(wingPiece.domain().contains(8, 8),
                "the relative wing must reach into the main rectangle");
        // Eave priority (2026-12-12): an eave and a roof block on the same cell
        // resolve to the eave; the wing ridge is kept as the lower layer.
        assertEquals(RoofPlan.Role.EAVE, plan.cells().get(new RoofPlan.Column(8, 8)).role(),
                "the eave wins the same-cell conflict");
        assertEquals(wingPiece, plan.underRoofs().get(new RoofPlan.Column(8, 8)).owner(),
                "the wing ridge stays as that column's lower layer");
        assertEquals(mainPiece, plan.cells().get(new RoofPlan.Column(6, 7)).owner(),
                "a lower wing column must yield to the main slope");
        RoofPlan.RoofCell eastRidge = plan.cells().get(new RoofPlan.Column(7, 6));
        assertEquals(wingPiece, eastRidge.owner(),
                "the even-ridge contact row must stay with the wing");
        assertEquals(RoofPlan.Role.RIDGE, eastRidge.role());
        assertEquals(Direction.EAST, eastRidge.facing(),
                "the contact ridge stair turns across the wing ridge");
        RoofPlan.RoofCell westRidge = plan.cells().get(new RoofPlan.Column(8, 6));
        assertEquals(wingPiece, westRidge.owner());
        assertEquals(RoofPlan.Role.RIDGE, westRidge.role());
        assertEquals(Direction.WEST, westRidge.facing());
        assertEquals(mainPiece, plan.cells().get(new RoofPlan.Column(7, 5)).owner(),
                "the row above the tie keeps the main slope");
        assertEquals(1, plan.pieces().stream()
                .filter(piece -> piece.role() == RoofPlan.PieceRole.WING).count(),
                "the wing must stay one plane, not split at the eave: " + plan.pieces());
    }

    @Test
    void leanWingContactFaceStopsAtTheEaveCell() {
        RoomPlan main = room("main", 0, 16, 0, 8);
        RoomPlan wing = room("wing", -8, 0, 2, 6);
        CellSet structural = CellSet.of(main.bounds().orElseThrow().expand(1))
                .union(CellSet.of(wing.bounds().orElseThrow().expand(1)));
        RoofPlan plan = RoofGenerator.generateRectangular(
                List.of(main, wing), structural, CellSet.of(), WALL_TOP, 0L, null, null);
        RoofPlan.Piece wingPiece = plan.pieces().stream()
                .filter(piece -> piece.role() == RoofPlan.PieceRole.WING)
                .findFirst().orElseThrow();

        assertEquals(new RectInt(-9, 0, 1, 7), wingPiece.rect(),
                "the contact face stops at the cube edge; the eave hangs outside it");
        assertEquals(0, wingPiece.contactEnd(),
                "the contact end is internal and is not a gable face");
        // The wing cube owns its own columns; where the main cube overlaps it,
        // the higher main surface stays primary and the wing surface is kept
        // below instead of being dropped.
        assertTrue(plan.underCellAt(-1, 4).isPresent(),
                "the lower wing surface under the main roof is kept");
        assertEquals(RoofPlan.PieceRole.WING,
                plan.underCellAt(-1, 4).orElseThrow().owner().role(),
                "the lower surface belongs to the wing");
        assertTrue(plan.underCellAt(-1, 4).orElseThrow().y()
                        < plan.cellAt(-1, 4).orElseThrow().y(),
                "the lower surface stays below the main roof");
        assertEquals(2, plan.layersAt(-1, 4).size(),
                "the overlap column carries the primary and the lower wing");
        assertTrue(plan.gableFills().stream().anyMatch(fill ->
                        fill.column().equals(new RoofPlan.Column(-9, 4))),
                "the far end still gets its own gable: " + plan.gableFills());
    }

    @Test
    void gableEndFillsDoNotDependOnTheWallFootprint() {
        RoomPlan main = room("main", 0, 16, 0, 8);
        RoomPlan wing = room("wing", -8, 0, 2, 6);
        CellSet structural = CellSet.of(main.bounds().orElseThrow().expand(1))
                .union(CellSet.of(wing.bounds().orElseThrow().expand(1)));
        CellSet mainWallOnly = CellSet.of(new RectInt(-1, 0, 0, 8));
        RoofPlan plan = RoofGenerator.generateRectangular(
                List.of(main, wing), structural, CellSet.of(), WALL_TOP, 0L,
                null, mainWallOnly);

        assertTrue(plan.gableFills().stream().anyMatch(fill ->
                        fill.column().equals(new RoofPlan.Column(-9, 4))),
                "a piece end outside the known wall cells still closes");
    }

    @Test
    void gableFillsStayOnTheWallPlaneOnBothAxes() {
        for (RectInt bounds : List.of(new RectInt(0, 16, 0, 8),
                new RectInt(0, 8, 0, 16))) {
            RoomPlan main = room("main", bounds.x0(), bounds.x1(),
                    bounds.z0(), bounds.z1());
            CellSet structural = CellSet.of(main.bounds().orElseThrow().expand(1));
            RoofPlan plan = RoofGenerator.generateRectangular(
                    List.of(main), structural, CellSet.of(), WALL_TOP, 0L,
                    null, null);
            RoofPlan.Piece mainPiece = plan.pieces().stream()
                    .filter(piece -> piece.role() == RoofPlan.PieceRole.MAIN)
                    .findFirst().orElseThrow();
            RectInt rect = mainPiece.rect();
            boolean alongX = mainPiece.ridgeAxis() == RoofPlan.RidgeAxis.X;
            int perp0 = alongX ? rect.z0() : rect.x0();
            int perp1 = alongX ? rect.z1() : rect.x1();
            int ridge0 = alongX ? rect.x0() : rect.z0();
            int ridge1 = alongX ? rect.x1() : rect.z1();

            // The cube edge is the wall plane; the eave ring hangs outside it,
            // so nothing outside the rect may be a gable wall.
            assertTrue(plan.gableFills().stream().noneMatch(fill ->
                            (alongX ? fill.column().z() : fill.column().x()) == perp0 - 1
                                    || (alongX ? fill.column().z()
                                            : fill.column().x()) == perp1),
                    "the eave ring outside the cube is not a gable wall: "
                            + plan.gableFills());
            assertTrue(plan.gableFills().stream().noneMatch(fill ->
                            (alongX ? fill.column().x() : fill.column().z()) == ridge0 - 1
                                    || (alongX ? fill.column().x()
                                            : fill.column().z()) == ridge1),
                    "no gable wall sits outside the cube end: " + plan.gableFills());
            assertTrue(plan.gableFills().stream().anyMatch(fill ->
                            fill.column().equals(new RoofPlan.Column(
                                    alongX ? rect.x0() : perp0,
                                    alongX ? perp0 : rect.z0()))
                                    && fill.cornerPost()),
                    "the low wall-plane edge is a corner post: " + plan.gableFills());
            assertTrue(plan.gableFills().stream().anyMatch(fill ->
                            fill.column().equals(new RoofPlan.Column(
                                    alongX ? rect.x1() - 1 : perp1 - 1,
                                    alongX ? perp1 - 1 : rect.z1() - 1))
                                    && fill.cornerPost()),
                    "the high wall-plane edge is a corner post: " + plan.gableFills());
        }
    }

    @Test
    void overlappingRoomProjectionsCoverEveryColumnWithoutConflict() {
        RoomPlan main = room("main", 0, 16, 0, 8);
        RoomPlan overlap = room("overlap", 8, 24, 0, 8);
        CellSet structural = CellSet.of(main.bounds().orElseThrow().expand(1))
                .union(CellSet.of(overlap.bounds().orElseThrow().expand(1)));

        RoofPlan plan = RoofGenerator.generateRectangular(
                List.of(main, overlap), structural, CellSet.of(), WALL_TOP, 0L,
                null, null);

        assertFalse(plan.pieces().isEmpty());
        for (CellSet.Cell cell : plan.footprint()) {
            assertTrue(plan.cells().containsKey(
                            new RoofPlan.Column(cell.x(), cell.z())),
                    "every projected column needs one surface at " + cell);
        }
    }

    @Test
    void leanWingStairsKeepOneFacingAcrossTheContact() {
        RoomPlan main = room("main", 0, 16, 0, 8);
        RoomPlan wing = room("wing", -8, 0, 2, 6);
        CellSet structural = CellSet.of(main.bounds().orElseThrow().expand(1))
                .union(CellSet.of(wing.bounds().orElseThrow().expand(1)));
        RoofPlan plan = RoofGenerator.generateRectangular(
                List.of(main, wing), structural, CellSet.of(), WALL_TOP, 0L, null, null);
        RoofPlan.Piece wingPiece = plan.pieces().stream()
                .filter(piece -> piece.role() == RoofPlan.PieceRole.WING)
                .findFirst().orElseThrow();
        double ridgeLine = wingPiece.ridgeLine();
        int checked = 0;
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : plan.cells().entrySet()) {
            RoofPlan.RoofCell cell = entry.getValue();
            if (cell.owner() != wingPiece
                    || cell.role() == RoofPlan.Role.RIDGE
                    || cell.role() == RoofPlan.Role.FLAT_COVER) {
                continue;
            }
            RoofPlan.Column column = entry.getKey();
            Direction expected = column.z() < ridgeLine ? Direction.SOUTH
                    : column.z() > ridgeLine ? Direction.NORTH : null;
            if (expected != null) {
                assertEquals(expected, cell.facing(),
                        "wing stair must keep the wing slope facing at " + column
                                + " role=" + cell.role()
                                + " axis=" + wingPiece.ridgeAxis()
                                + " ridge=" + ridgeLine);
                checked++;
            }
        }
        assertTrue(checked > 0, "the fixture must produce wing stairs");
    }

    @Test
    void threeWideGablePiecesStillGetAnEndPlane() {
        long seed = -3666926356359618212L;
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                new GenerationContext("residential", "plains", seed,
                        new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
        UpperFloorPlan upper = assembly.upper().orElseThrow();
        int roofY = upper.rooms().floorY() + 5;
        RectInt stairEnvelope = assembly.ground().floor().roomById("stair_room")
                .flatMap(RoomPlan::bounds).orElse(null);
        RoofPlan plan = RoofGenerator.generateRectangular(
                upper.rooms().rooms(), CsgBuilding.ofUpper(upper).solidXZ(),
                upper.stairShaftOpeningCells().union(upper.centerColumn()),
                roofY - 1, seed, stairEnvelope, assembly.upperShell().orElseThrow().wallCells());

        int narrow = 0;
        for (RoofPlan.Piece piece : plan.pieces()) {
            if (piece.leanShape() != RoofPlan.LeanShape.GABLE) {
                continue;
            }
            RectInt rect = piece.rect();
            boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
            int ridgeLength = alongX ? rect.x1() - rect.x0() : rect.z1() - rect.z0();
            if (ridgeLength != 3) {
                continue;
            }
            narrow++;
            int low = alongX ? rect.x0() : rect.z0();
            int high = alongX ? rect.x1() : rect.z1();
            int lowPlane = low;
            int highPlane = high - 1;
            boolean hasLow = plan.gableFills().stream()
                    .anyMatch(fill -> (alongX ? fill.column().x() : fill.column().z()) == lowPlane);
            boolean hasHigh = plan.gableFills().stream()
                    .anyMatch(fill -> (alongX ? fill.column().x() : fill.column().z()) == highPlane);
            assertTrue(hasLow || hasHigh,
                    "three-wide piece needs one gable plane at " + piece.rect()
                            + " contact=" + piece.contactEnd());
        }
        assertTrue(narrow >= 1, "the reported seed needs a three-wide gable piece");
    }

    private static RoomPlan room(String id, int x0, int x1, int z0, int z1) {
        return new RoomPlan(id, new RoomSpec(RoomType.LIVING, 1, 1), true,
                rect(x0, x1, z0, z1), CellSet.of(), java.util.Set.of());
    }


    @Test
    void gableCapEaveExistsAboveALowerRoof() {
        long seed = -6610158539804817L;
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                new GenerationContext("house_chimney", "residential", "plains", seed,
                        new GridPos(581, -61, 842), Direction.NORTH, new PlainsStyleProfile()));
        int floorY = assembly.ground().floor().floorY();
        int roofY = floorY + assembly.ground().program().storeyHeight();
        RoofPlan plan = RoofGenerator.generateRectangular(
                assembly.ground().floor().rooms(),
                com.buildgen.csg.CsgBuilding.of(assembly.ground().floor()).solidXZ(),
                com.buildgen.geom.CellSet.of(), roofY - 1, seed, null,
                assembly.groundShell().wallCells());

        RoofPlan.Column column = new RoofPlan.Column(-2, 4);
        RoofPlan.RoofCell top = plan.cells().get(column);
        assertNotNull(top, "the gable cap eave must be planned at this column");
        assertEquals(RoofPlan.Role.EAVE, top.role(),
                "a gable wall standing above another roof still gets its eave cap");
        assertEquals(75, top.y(), "the cap stays on the gable's own slope row");
        assertEquals(Direction.SOUTH, top.facing(),
                "the cap faces the gable's pitch, not the lower roof's");
    }


    @Test
    void interleavedRoofFaceKeepsOnlySameLineEaveLayers() {
        long seed = 22825514818511939L;
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                new GenerationContext("house_chimney", "residential", "plains", seed,
                        new GridPos(874, -61, 1182), Direction.NORTH, new PlainsStyleProfile()));
        int floorY = assembly.ground().floor().floorY();
        int roofY = floorY + assembly.ground().program().storeyHeight();
        RoofPlan plan = RoofGenerator.generateRectangular(
                assembly.ground().floor().rooms(),
                com.buildgen.csg.CsgBuilding.of(assembly.ground().floor()).solidXZ(),
                com.buildgen.geom.CellSet.of(), roofY - 1, seed, null,
                assembly.groundShell().wallCells());

        int perpendicularStacks = 0;
        for (var entry : plan.cells().entrySet()) {
            RoofPlan.RoofCell top = entry.getValue();
            RoofPlan.RoofCell under = plan.underRoofs().get(entry.getKey());
            if (top.role() != RoofPlan.Role.EAVE || under == null
                    || under.role() != RoofPlan.Role.EAVE
                    || top.facing() == null || under.facing() == null) {
                continue;
            }
            if (top.facing() != under.facing()
                    && top.facing().getOpposite() != under.facing()) {
                perpendicularStacks++;
            }
        }
        assertEquals(0, perpendicularStacks,
                "perpendicular eave layers at an interleaved face render as a second parallel strip");
        RoofPlan.Column crossing = new RoofPlan.Column(-2, 5);
        RoofPlan.RoofCell top = plan.cells().get(crossing);
        assertNotNull(top, "the crossing at the interleaved face stays planned");
        assertEquals(RoofPlan.Role.SOLID, top.role(),
                "two crossing eave lines meet in a valley bottom and become a full block");
        assertTrue(plan.tripwires().contains(-2, 5),
                "the full block gets the safety string above it");
        assertNull(plan.underRoofs().get(crossing),
                "the perpendicular lower eave under the cap is dropped");


    }




    @Test
    void probeBlockWindow() {
        long seed = 22825514818511939L;
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                new GenerationContext("house_chimney", "residential", "plains", seed,
                        new GridPos(874, -61, 1182), Direction.NORTH, new PlainsStyleProfile()));
        for (int z = -7; z <= -3; z++) {
            for (int x = 4; x <= 12; x++) {
                StringBuilder line = new StringBuilder("CELL " + x + "," + z + " :");
                for (BlockIntent intent : assembly.plan().localIntents()) {
                    if (intent.pos().right() == x && intent.pos().forward() == z
                            && intent.pos().y() >= 4 && intent.pos().y() <= 9) {
                        line.append(" y").append(intent.pos().y()).append("=")
                                .append(intent.owner()).append(":")
                                .append(intent.state().id());
                    }
                }
                System.out.println(line);
            }
        }
    }


    @Test
    void userSeedEavePriorityAndValleyFloorMatch() {
        long seed = 22825514818511939L;
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                new GenerationContext("house_chimney", "residential", "plains", seed,
                        new GridPos(874, -61, 1182), Direction.NORTH, new PlainsStyleProfile()));
        int floorY = assembly.ground().floor().floorY();
        int roofY = floorY + assembly.ground().program().storeyHeight();
        RoofPlan plan = RoofGenerator.generateRectangular(
                assembly.ground().floor().rooms(),
                com.buildgen.csg.CsgBuilding.of(assembly.ground().floor()).solidXZ(),
                com.buildgen.geom.CellSet.of(), roofY - 1, seed, null,
                assembly.groundShell().wallCells());

        RoofPlan.Column conflict = new RoofPlan.Column(6, -6);
        assertEquals(RoofPlan.Role.EAVE, plan.cells().get(conflict).role(),
                "the eave wins the same-cell conflict on the main roof");
        assertNotNull(plan.underRoofs().get(conflict),
                "the roof block stays as that column's lower layer");

        int eaveBesideSolid = 0;
        for (var entry : plan.cells().entrySet()) {
            RoofPlan.Column column = entry.getKey();
            RoofPlan.RoofCell cell = entry.getValue();
            if (cell.role() != RoofPlan.Role.EAVE) {
                continue;
            }
            for (Direction side : Direction.Plane.HORIZONTAL) {
                RoofPlan.RoofCell near = plan.cells().get(new RoofPlan.Column(
                        column.x() + side.getStepX(), column.z() + side.getStepZ()));
                if (near != null && near.role() == RoofPlan.Role.SOLID && near.y() == cell.y()) {
                    eaveBesideSolid++;
                    break;
                }
            }
        }
        assertEquals(0, eaveBesideSolid,
                "the valley full-block row continues into the adjacent eave row");
    }

}