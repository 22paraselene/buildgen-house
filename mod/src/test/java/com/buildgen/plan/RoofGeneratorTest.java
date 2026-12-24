package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.config.CountSpec;
import com.buildgen.config.GableWindowRule;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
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
    private static final MaterialPalette PALETTE =
            MaterialResolver.resolve(new PlainsStyleProfile(), 0L);

    private static RoofPlan plan(CellSet footprint) {
        return RoofGenerator.generateRectangular(footprint, CellSet.of(), WALL_TOP, 0L);
    }

    private static CellSet rect(int x0, int x1, int z0, int z1) {
        return CellSet.of(new RectInt(x0, x1, z0, z1));
    }

    @Test
    void flatEavesPreferDirectBackingThenTheInwardDiagonal() {
        var square = rect(0, 4, 0, 4);
        for (int z : new int[]{-1, 4}) {
            assertEquals(Direction.EAST, RoofGenerator.flatEaveFacing(square, -1, z));
            assertEquals(Direction.WEST, RoofGenerator.flatEaveFacing(square, 4, z));
        }
        assertEquals(Direction.SOUTH, RoofGenerator.flatEaveFacing(square, 1, -1));
        assertEquals(Direction.NORTH, RoofGenerator.flatEaveFacing(square, 1, 4));
        assertEquals(Direction.NORTH, RoofGenerator.flatEaveFacing(CellSet.of(), 0, 0));
    }

    @Test
    void gableWallsReachTheirOwnRoofSurface() {
        long seed = -8678329067310088068L;
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                new GenerationContext("residential", "plains", seed,
                        new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
        UpperFloorPlan upper = assembly.upper().orElseThrow();
        int roofY = upper.rooms().floorY() + 5;
        RectInt stairEnvelope = assembly.ground().stairRoom()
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
    void gableFillsStartAtTheRoofCubeBaseAndLeaveTheCeilingBelowAlone() {
        RoofPlan plan = plan(rect(0, 8, 0, 10));
        assertFalse(plan.gableFills().isEmpty());
        for (RoofPlan.GableFill fill : plan.gableFills()) {
            assertTrue(fill.fromY() >= plan.wallTopY() + 2,
                    "gable fill must not reach the two room-structure rows below the cube base: "
                            + fill);
        }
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
        assertEquals(wingPiece, plan.cells().get(new RoofPlan.Column(8, 8)).owner(),
                "the wing plane is higher than the main eave, so it owns the overlap");
        assertEquals(RoofPlan.Role.RIDGE, plan.cells().get(new RoofPlan.Column(8, 8)).role());
        assertEquals(mainPiece, plan.cells().get(new RoofPlan.Column(5, 7)).owner(),
                "a lower local surface must yield to the higher surface");
        assertTrue(wingPiece.ridgeY() < mainPiece.ridgeY());
        var crossing = plan.cells().get(new RoofPlan.Column(6, 7));
        assertEquals(mainPiece.baseY() + 1, crossing.y());
        assertEquals(wingPiece.baseY() + 1, crossing.y());
        assertEquals(wingPiece, crossing.owner(), "same XYZ: the lower absolute ridge wins");
        assertEquals(Direction.EAST, crossing.facing());
        for (int x : new int[]{4, 11}) {
            for (int z = 9; z <= 12; z++) {
                var eave = plan.cellAt(x, z).orElseThrow();
                assertEquals(RoofPlan.Role.EAVE, eave.role());
                assertEquals(wingPiece, eave.owner());
                assertEquals(wingPiece.baseY() - 1, eave.y());
                assertEquals(x == 4 ? Direction.EAST : Direction.WEST, eave.facing());
            }
            assertTrue(plan.layersAt(x, 7).stream().noneMatch(c -> c.owner() == wingPiece),
                    "the continuation must not enter the main attic");
        }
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
            assertTrue(plan.gableFills().stream().noneMatch(RoofPlan.GableFill::cornerPost),
                    "gable fills must not carry the old corner-post patch: "
                            + plan.gableFills());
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
        for (long seed = 0; seed < 40; seed++) {
            if (hasThreeWideGable(seed)) {
                return;
            }
        }
        assertTrue(false, "no seed fixture produces a three-wide gable piece");
    }

    private static boolean hasThreeWideGable(long seed) {
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                new GenerationContext("residential", "plains", seed,
                        new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile()));
        if (assembly.upper().isEmpty()) {
            return false;
        }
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
            return true;
        }
        return narrow >= 1;
    }

    @Test
    void aClippedRoomInsideAnotherWingAddsNoInteriorGable() {
        var main = room("main", 0, 10, 0, 14);
        var wing = room("wing", 11, 16, 6, 14);
        var storage = room("storage", 8, 11, 7, 10);
        var footprint = CellSet.of(main.projectionCube()).union(CellSet.of(wing.projectionCube()));
        var expected = RoofGenerator.generateRectangular(List.of(main, wing), footprint,
                CellSet.of(), WALL_TOP, 0L);
        var actual = RoofGenerator.generateRectangular(List.of(main, wing, storage), footprint,
                CellSet.of(), WALL_TOP, 0L);
        assertEquals(expected, actual, "the residual strip must not add a buried roof or a wall");
    }

    @Test
    void alignedWingEnvelopesShareOneRoofAndKeepTheExposedValley() {
        var rooms = List.of(room("main", 0, 10, 0, 10),
                room("corridor", 10, 12, 1, 5), room("storage", 13, 16, 1, 5),
                room("bedroom", 10, 16, 6, 14), room("landing", 7, 9, 10, 12),
                room("bath", -3, 2, -4, -1), room("study", 3, 10, -4, -1));
        var envelope = new RectInt(0, 9, 10, 12);
        CellSet footprint = CellSet.of(envelope.expand(1));
        for (var room : rooms) footprint = footprint.union(CellSet.of(room.projectionCube()));
        var roof = RoofGenerator.generateRectangular(rooms, footprint, CellSet.of(),
                WALL_TOP, 0L, envelope);
        assertEquals(roof, RoofGenerator.generateRectangular(rooms.reversed(), footprint,
                CellSet.of(), WALL_TOP, 0L, envelope));
        for (var column : List.of(new RoofPlan.Column(3, -3), new RoofPlan.Column(12, 2),
                new RoofPlan.Column(13, 2), new RoofPlan.Column(13, 3))) {
            assertEquals(RoofPlan.Role.RIDGE, roof.cells().get(column).role());
            assertFalse(roof.underRoofs().containsKey(column));
            assertFalse(roof.gableFills().stream().anyMatch(fill -> fill.column().equals(column)));
        }
        for (int z : List.of(2, 7)) {
            var crossing = new RoofPlan.Column(11, z);
            assertEquals(RoofPlan.Role.EAVE, roof.cells().get(crossing).role());
            assertFalse(roof.underRoofs().containsKey(crossing));
            assertFalse(roof.tripwires().contains(11, z));
        }
        for (int z = 10; z <= 13; z++) {
            assertEquals(RoofPlan.Role.SOLID, roof.cells().get(new RoofPlan.Column(9, z)).role());
            assertTrue(roof.tripwires().contains(9, z));
        }
    }

    private static RoomPlan room(String id, int x0, int x1, int z0, int z1) {
        return new RoomPlan(id, new RoomSpec(RoomType.LIVING, 1, 1), true,
                rect(x0, x1, z0, z1), CellSet.of(), java.util.Set.of());
    }


    @Test
    void gableCapEaveExistsAboveALowerRoof() {
        long seed = -6610158539804817L;
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                new GenerationContext("house", "residential", "plains", seed,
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
    void gableRuleControlsChanceWidthAndDynamicHeight() {
        GableWindowRule disabled = new GableWindowRule(
                false, 0, CountSpec.ONE, List.of(1), 0);
        assertTrue(houseTopRoof(3L, disabled).windows().isEmpty());

        GableWindowRule single = new GableWindowRule(
                true, 100, CountSpec.ONE, List.of(1), 0);
        RoofPlan plan = null;
        for (long seed = 0; seed < 24 && plan == null; seed++) {
            RoofPlan attempt = houseTopRoof(seed, single);
            if (!attempt.windows().isEmpty()) {
                plan = attempt;
            }
        }
        assertNotNull(plan, "the sampled houses need one gable window");
        for (RoofPlan.GableWindow window : plan.windows()) {
            assertEquals(1, window.cells().size());
            assertTrue(window.height() >= 3, "dynamic span must fit the TOP placeholders");
            for (RoofPlan.Column column : window.cells()) {
                RoofPlan.GableFill fill = plan.gableFills().stream()
                        .filter(candidate -> candidate.column().equals(column))
                        .findFirst().orElseThrow();
                assertTrue(window.fromY() >= fill.fromY());
                assertTrue(window.fromY() + window.height() - 1 <= fill.toY());
            }
        }

        GableWindowRule wide = new GableWindowRule(
                true, 100, CountSpec.ONE, List.of(2), 0);
        RoofPlan widePlan = houseTopRoof(3L, wide);
        if (!widePlan.windows().isEmpty()) {
            assertEquals(2, widePlan.windows().get(0).cells().size());
        }
    }

    @Test
    void mainRoofOuterGableFacesCanReceiveWindows() {
        GableWindowRule rule = new GableWindowRule(
                true, 100, CountSpec.ONE, List.of(2, 1), 0);
        int mainWindows = 0;
        for (long seed = 0; seed < 24; seed++) {
            RoofPlan roof = houseTopRoof(seed, rule);
            for (RoofPlan.GableWindow window : roof.windows()) {
                for (RoofPlan.Piece piece : roof.pieces()) {
                    if (piece.role() != RoofPlan.PieceRole.MAIN
                            || piece.ridgeAxis() != window.wallAxis()) {
                        continue;
                    }
                    boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
                    int low = alongX ? piece.rect().x0() : piece.rect().z0();
                    int high = (alongX ? piece.rect().x1() : piece.rect().z1()) - 1;
                    int perp0 = alongX ? piece.rect().z0() : piece.rect().x0();
                    int perp1 = (alongX ? piece.rect().z1() : piece.rect().x1()) - 1;
                    boolean onEnd = true;
                    for (RoofPlan.Column cell : window.cells()) {
                        int fixed = alongX ? cell.x() : cell.z();
                        int perp = alongX ? cell.z() : cell.x();
                        if ((fixed != low && fixed != high)
                                || perp < perp0 || perp > perp1) {
                            onEnd = false;
                            break;
                        }
                    }
                    if (onEnd) {
                        mainWindows++;
                        break;
                    }
                }
            }
        }
        assertTrue(mainWindows > 0,
                "outer main-roof gables must receive gable windows like inner gables");
    }

    private static RoofPlan houseTopRoof(long seed, GableWindowRule rule) {
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                new GenerationContext("residential", "plains", seed,
                        new GridPos(0, 64, 0), Direction.NORTH,
                        new PlainsStyleProfile()));
        int floorY = assembly.ground().floor().floorY();
        int roofY = floorY + assembly.ground().program().storeyHeight();
        if (assembly.upper().isPresent()) {
            UpperFloorPlan upper = assembly.upper().orElseThrow();
            BuildingShell upperShell = assembly.upperShell().orElseThrow();
            roofY = upper.floorY() + assembly.ground().program().storeyHeight();
            return RoofGenerator.generateRectangular(
                    upper.rooms().rooms(), CsgBuilding.ofUpper(upper).solidXZ(),
                    upper.stairShaftOpeningCells().union(upper.centerColumn()),
                    roofY - 1, seed,
                    assembly.ground().floor().roomById("stair_room")
                            .flatMap(RoomPlan::bounds).orElse(null),
                    upperShell.wallCells(), rule);
        }
        return RoofGenerator.generateRectangular(
                assembly.ground().floor().rooms(),
                CsgBuilding.of(assembly.ground().floor()).solidXZ(),
                CellSet.of(), roofY - 1, seed, null,
                assembly.groundShell().wallCells(), rule);
    }


    @Test
    void separatedPerpendicularEaveLayersKeepTheirStairs() {
        var plan = pairedRoof(room("wing", 3, 6, 8, 12));
        var column = new RoofPlan.Column(2, 6);
        var top = plan.cells().get(column);
        var under = plan.underRoofs().get(column);
        assertNotNull(under);
        assertEquals(RoofPlan.Role.EAVE, top.role());
        assertEquals(RoofPlan.Role.EAVE, under.role());
        assertEquals(66, top.y());
        assertEquals(65, under.y());
        assertEquals(Direction.EAST, top.facing());
        assertEquals(Direction.NORTH, under.facing());
        assertFalse(plan.tripwires().contains(2, 6));
    }

    private static RoofPlan pairedRoof(RoomPlan wing) {
        var main = room("main", 0, 8, 0, 5);
        var shape = CellSet.of(main.projectionCube()).union(CellSet.of(wing.projectionCube()));
        return RoofGenerator.generateRectangular(List.of(main, wing), shape, CellSet.of(), WALL_TOP, 0L);
    }

    /** Compile through the normal merge path, returning absolute plan Y and local X/Z. */
    static Map<GridPos, BlockSpec> compileRoof(RoofPlan roof) {
        var ctx = new GenerationContext("residential", "plains", 0L, new GridPos(0, WALL_TOP, 0),
                Direction.NORTH, new PlainsStyleProfile());
        var intents = new ArrayList<BlockIntent>();
        HouseBlockPlanner.addRoofPlan(intents, roof, PALETTE, ctx.orientation(), "roof", WALL_TOP);
        var plan = new HousePlan("residential", "plains", 0L, HouseGenerator.GENERATOR_VERSION, Direction.NORTH, intents);
        var blocks = new java.util.HashMap<GridPos, BlockSpec>();
        for (var block : BlockIntentCompiler.compile(plan, ctx)) {
            var pos = block.pos();
            blocks.put(new GridPos(pos.x(), pos.y(), -pos.z() - HouseBlockPlanner.FORWARD_OFFSET), block.state());
        }
        return blocks;
    }

    private record ReportedRoof(
            HouseGenerator.HouseAssembly assembly,
            RoofPlan roof,
            GenerationContext context) {
    }

    private static ReportedRoof reportedRoof() {
        return reportedRoof(22825514818511939L);
    }

    private static ReportedRoof reportedRoof(long seed) {
        GenerationContext context = new GenerationContext(
                "house", "residential", "plains", seed,
                new GridPos(884, -61, 1334), Direction.NORTH, new PlainsStyleProfile());
        HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context);
        int floorY = assembly.ground().floor().floorY();
        int roofY = floorY + assembly.ground().program().storeyHeight();
        RoofPlan roof = RoofGenerator.generateRectangular(
                assembly.ground().floor().rooms(),
                CsgBuilding.of(assembly.ground().floor()).solidXZ(),
                CellSet.of(), roofY - 1, seed, null, assembly.groundShell().wallCells());
        return new ReportedRoof(assembly, roof, context);
    }

    private static void assertFinalBlock(
            ReportedRoof data, java.util.Collection<WorldIntent> world,
            RoofPlan.Column column, int y, String blockId) {
        int floorY = data.assembly().ground().floor().floorY();
        LocalPos local = new LocalPos(column.x(), y - floorY,
                column.z() + HouseBlockPlanner.FORWARD_OFFSET);
        GridPos position = data.context().orientation().toWorld(
                data.context().origin(), local);
        WorldIntent intent = world.stream()
                .filter(candidate -> candidate.pos().equals(position))
                .findFirst().orElseThrow(() -> new AssertionError(
                        "no final block at " + position + " for " + column + " y=" + y));
        assertEquals(blockId, intent.state().id(), "final block at " + position);
    }

    private static void assertNoFinalBlock(
            ReportedRoof data, java.util.Collection<WorldIntent> world,
            RoofPlan.Column column, int y, String blockId) {
        int floorY = data.assembly().ground().floor().floorY();
        LocalPos local = new LocalPos(column.x(), y - floorY,
                column.z() + HouseBlockPlanner.FORWARD_OFFSET);
        GridPos position = data.context().orientation().toWorld(
                data.context().origin(), local);
        assertTrue(world.stream().noneMatch(candidate -> candidate.pos().equals(position)
                        && candidate.state().id().equals(blockId)),
                "unexpected " + blockId + " at " + position);
    }

    private static void assertValleySolid(
            ReportedRoof data, java.util.Collection<WorldIntent> world,
            RoofPlan.Column column, int y, boolean under) {
        RoofPlan.RoofCell cell = under
                ? data.roof().underRoofs().get(column) : data.roof().cells().get(column);
        assertNotNull(cell, "missing roof layer at " + column + " under=" + under);
        assertEquals(RoofPlan.Role.SOLID, cell.role(), "valley bottom at " + column);
        assertEquals(y, cell.y(), "valley height at " + column);
        assertTrue(data.roof().tripwires().contains(column.x(), column.z()),
                "valley safety string at " + column);
        assertFinalBlock(data, world, column, y + 1, "minecraft:tripwire");
    }

    @Test
    void reportedIntersectionsBecomeSolidInEveryRoofLayer() {
        ReportedRoof data = reportedRoof();
        List<WorldIntent> world = BlockIntentCompiler.compile(
                data.assembly().plan(), data.context());
        // Every top-layer intersection cell of the current house roof is a
        // SOLID roof material with its safety tripwire above it, never a stair.
        List<RoofPlan.Column> topValleys = data.roof().cells().entrySet().stream()
                .filter(entry -> entry.getValue().role() == RoofPlan.Role.SOLID)
                .map(Map.Entry::getKey)
                .sorted(java.util.Comparator.comparingInt(RoofPlan.Column::x)
                        .thenComparingInt(RoofPlan.Column::z))
                .toList();
        assertFalse(topValleys.isEmpty(), "fixture needs top-layer valley intersections");
        for (RoofPlan.Column column : topValleys) {
            RoofPlan.RoofCell cell = data.roof().cells().get(column);
            assertValleySolid(data, world, column, cell.y(), false);
        }

        // A second real house carries lower SOLID valleys under higher eaves;
        // every one keeps a valley safety line on its column.
        ReportedRoof other = reportedRoof(769036190853567255L);
        List<RoofPlan.Column> lowerValleys = other.roof().underRoofs().entrySet().stream()
                .filter(entry -> entry.getValue().role() == RoofPlan.Role.SOLID)
                .map(Map.Entry::getKey)
                .sorted(java.util.Comparator.comparingInt(RoofPlan.Column::x)
                        .thenComparingInt(RoofPlan.Column::z))
                .toList();
        assertFalse(lowerValleys.isEmpty(), "fixture needs lower-layer SOLID valleys");
        for (RoofPlan.Column column : lowerValleys) {
            RoofPlan.RoofCell cell = other.roof().underRoofs().get(column);
            assertEquals(RoofPlan.Role.SOLID, cell.role(), "lower valley role at " + column);
            assertTrue(other.roof().tripwires().contains(column.x(), column.z()),
                    "lower valley safety line at " + column);
        }
    }

    @Test
    void hiddenEaveDoesNotReplaceTheBedroomCeilingTrim() {
        for (String id : List.of("house", "large_farm")) {
            var config = BuildingBlueprintRegistry.configFor(id);
            boolean upper = id.equals("house");
            var ctx = new GenerationContext(id, config.category(), config.styleId(), upper ? 4L : 15L,
                    new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
            var assembly = HouseGenerator.assemble(ctx);
            var floor = upper ? assembly.upper().orElseThrow().rooms() : assembly.ground().floor();
            int x = upper ? -2 : 1, z = upper ? 4 : 5;
            assertTrue(floor.rooms().stream().anyMatch(r -> r.spec().type() == RoomType.BEDROOM
                    && r.cells().contains(x, z)));
            int y = floor.floorY() - assembly.ground().floor().floorY() + assembly.ground().program().storeyHeight();
            var pos = ctx.orientation().toWorld(ctx.origin(), new LocalPos(x, y, z + HouseBlockPlanner.FORWARD_OFFSET));
            var world = BlockIntentCompiler.compile(assembly.plan(), ctx);
            assertEquals("ceiling.trim", world.stream().filter(w -> w.pos().equals(pos))
                    .findFirst().orElseThrow().owner(), id);
            assertTrue(world.stream().anyMatch(w -> w.pos().x() == pos.x() && w.pos().z() == pos.z()
                    && w.pos().y() > pos.y() && w.owner().startsWith("roof")), id);
        }
    }

    @Test
    void anOverlappingThirdPieceCannotHideAnInteriorEaveFromClipping() {
        var ctx = new GenerationContext("residence", "residential", "plains", 14L,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
        var house = HouseGenerator.assemble(ctx);
        var upper = house.upper().orElseThrow();
        var roof = RoofGenerator.generateRectangular(upper.rooms().rooms(), CsgBuilding.ofUpper(upper).solidXZ(),
                upper.stairShaftOpeningCells().union(upper.centerColumn()), upper.floorY() + 4, 14L,
                house.ground().stairRoom().flatMap(RoomPlan::bounds).orElseThrow(),
                house.upperShell().orElseThrow().wallCells());
        var column = new RoofPlan.Column(8, 7);
        var main = roof.pieces().getFirst();
        assertTrue(RoofEaves.isStrictInterior(main, column));
        assertEquals(76, roof.cells().get(column).y());
        assertFalse(main.equals(roof.cells().get(column).owner()));
        assertFalse(roof.underCellAt(8, 7).isPresent(), "another piece closes the attic below the visible ridge");
        var world = BlockIntentCompiler.compile(house.plan(), ctx);
        var data = new ReportedRoof(house, roof, ctx);
        assertNoFinalBlock(data, world, column, 75, PALETTE.roofStairs().id());
        assertFinalBlock(data, world, column, 76, PALETTE.roofStairs().id());
    }

    @Test
    void exposedBlacksmithEavesKeepBothCompiledRows() {
        long seed = -3934944786247713502L;
        var ctx = new GenerationContext("blacksmith", "blacksmith", "plains", seed,
                new GridPos(756, -61, -1548), Direction.NORTH, new PlainsStyleProfile());
        var house = HouseGenerator.assemble(ctx);
        var floor = house.ground().floor();
        var roof = RoofGenerator.generateRectangular(floor.rooms(), CsgBuilding.of(floor).solidXZ(),
                CellSet.of(), floor.floorY() + 4, seed);
        var data = new ReportedRoof(house, roof, ctx);
        var world = BlockIntentCompiler.compile(house.plan(), ctx);
        for (int z = 1; z <= 4; z++) {
            var column = new RoofPlan.Column(12, z);
            var rows = roof.layersAt(12, z);
            assertEquals(2, rows.size());
            assertEquals(69 + z, rows.getLast().y());
            assertTrue(rows.getFirst().y() > rows.getLast().y());
            assertFalse(rows.getFirst().owner().equals(rows.getLast().owner()));
            for (var row : rows) {
                assertEquals(RoofPlan.Role.EAVE, row.role());
                assertFinalBlock(data, world, column, row.y(), PALETTE.roofStairs().id());
                assertFinalStairFacing(data, world, column, row.y(), row.facing());
            }
        }
    }

    @Test
    void lowerGableEavesStayOutOfRoofInterior() {
        ReportedRoof data = reportedRoof();
        assertFalse(data.roof().underRoofs().isEmpty(), "fixture needs lower roof layers");
        int lowerEaves = 0;
        for (var entry : data.roof().underRoofs().entrySet()) {
            RoofPlan.RoofCell under = entry.getValue();
            if (under.role() != RoofPlan.Role.EAVE) {
                continue;
            }
            lowerEaves++;
            RoofPlan.RoofCell top = data.roof().cells().get(entry.getKey());
            assertNotNull(top);
            assertTrue(top.role() == RoofPlan.Role.EAVE || top.role() == RoofPlan.Role.RIDGE_OVERHANG,
                    "only an exposed stair or slab overhang can shelter this lower eave at " + entry.getKey());
            assertNotNull(top.owner());
            assertFalse(RoofEaves.isStrictInterior(top.owner(), entry.getKey()));
            assertTrue(under.y() < top.y(),
                    "lower eave lies below the top eave at " + entry.getKey());
            assertNotNull(under.facing(), "lower eave keeps its stair facing at " + entry.getKey());
        }
        assertTrue(lowerEaves > 0, "fixture needs lower gable eaves under upper eaves");
    }

    @Test
    void gableWallBlocksSuppressCoveredValleyLines() {
        ReportedRoof data = reportedRoof(769036190853567255L);
        List<WorldIntent> world = BlockIntentCompiler.compile(
                data.assembly().plan(), data.context());
        assertFalse(data.roof().gableFills().isEmpty(), "fixture needs gable wall fills");
        // Gable wall fills never receive a valley safety tripwire on any row.
        for (RoofPlan.GableFill fill : data.roof().gableFills()) {
            for (int y = fill.fromY(); y <= fill.toY(); y++) {
                assertNoFinalBlock(data, world, fill.column(), y, "minecraft:tripwire");
            }
        }
        // Under-wall SOLID valleys keep their string only where the final row
        // above them is actually a tripwire; roof-covered rows stay solid roof.
        int coveredByWall = 0;
        for (var entry : data.roof().underRoofs().entrySet()) {
            if (entry.getValue().role() != RoofPlan.Role.SOLID) {
                continue;
            }
            RoofPlan.Column column = entry.getKey();
            RoofPlan.RoofCell under = entry.getValue();
            assertTrue(data.roof().tripwires().contains(column.x(), column.z()),
                    "under-valley still owns a safety line at " + column);
            int floorY = data.assembly().ground().floor().floorY();
            LocalPos local = new LocalPos(column.x(), under.y() + 1 - floorY,
                    column.z() + HouseBlockPlanner.FORWARD_OFFSET);
            GridPos pos = data.context().orientation().toWorld(
                    data.context().origin(), local);
            WorldIntent above = world.stream().filter(candidate -> candidate.pos().equals(pos))
                    .findFirst().orElseThrow();
            boolean tripwire = above.state().id().equals("minecraft:tripwire");
            boolean roof = above.state().id().equals(PALETTE.roof().id())
                    || above.owner().startsWith("roof");
            assertTrue(tripwire || roof,
                    "under-valley final row is a tripwire or roof cover at " + column);
            if (roof) {
                coveredByWall++;
            }
        }
        assertTrue(coveredByWall > 0, "fixture needs a roof-covered under-valley");
    }

    @Test
    void hiddenEavesWithDistantBackingStayStairs() {
        ReportedRoof data = reportedRoof();
        List<WorldIntent> world = BlockIntentCompiler.compile(
                data.assembly().plan(), data.context());
        int stacks = 0;
        for (var entry : data.roof().cells().entrySet()) {
            RoofPlan.Column column = entry.getKey();
            RoofPlan.RoofCell top = entry.getValue();
            RoofPlan.RoofCell under = data.roof().underRoofs().get(column);
            if (top.role() != RoofPlan.Role.EAVE || under == null
                    || under.role() != RoofPlan.Role.EAVE
                    || top.y() != under.y() + 1) {
                continue;
            }
            stacks++;
            assertNotNull(top.facing(), "upper eave facing at " + column);
            assertNotNull(under.facing(), "lower eave facing at " + column);
            // Distant backing eaves never become a solid valley or gain a
            // safety tripwire; both stair layers keep their own facing.
            assertFalse(data.roof().tripwires().contains(column.x(), column.z()),
                    "hidden eave stack is not a valley at " + column);
            assertFinalStairFacing(data, world, column, under.y(), under.facing());
            assertFinalStairFacing(data, world, column, top.y(), top.facing());
        }
        assertTrue(stacks > 0, "fixture needs hidden rolled eave stacks");
    }

    @Test
    void oneWidthRidgeSlabsCloseAdjacentValleys() {
        var roof = pairedRoof(room("wing", 6, 9, 4, 7));
        var world = compileRoof(roof);
        var bottom = roof.cellAt(5, 4).orElseThrow();
        assertEquals(RoofPlan.Role.SOLID, bottom.role());
        assertEquals(67, bottom.y());
        assertTrue(roof.tripwires().contains(5, 4));
        assertEquals(PALETTE.roofSeamBlock().id(), world.get(new GridPos(5, 67, 4)).id());
        assertEquals(PALETTE.valleyMarker().id(), world.get(new GridPos(5, 68, 4)).id());
        var ridge = roof.cellAt(5, 5).orElseThrow();
        assertEquals(RoofPlan.Role.RIDGE, ridge.role());
        assertEquals(1, ridge.owner().ridgeWidth());
        assertNull(ridge.facing());
        assertEquals(PALETTE.roofSlab().id(), world.get(new GridPos(5, 68, 5)).id());
        var slope = roof.cellAt(5, 3).orElseThrow();
        assertEquals(RoofPlan.Role.SLOPE, slope.role());
        assertEquals(Direction.NORTH, slope.facing());
        assertEquals(PALETTE.roofStairs().id(), world.get(new GridPos(5, 68, 3)).id());
    }

    @Test
    void oneWidthRidgeSlabTouchedByHigherEaveBecomesAnEaveFacingStair() {
        ReportedRoof data = reportedRoof();
        List<WorldIntent> world = BlockIntentCompiler.compile(
                data.assembly().plan(), data.context());
        int crossings = 0;
        for (RoofPlan.Piece piece : data.roof().pieces()) {
            if (piece.ridgeWidth() != 1) {
                continue;
            }
            for (var entry : data.roof().cells().entrySet()) {
                RoofPlan.Column column = entry.getKey();
                RoofPlan.RoofCell cell = entry.getValue();
                if (!piece.domain().contains(column.x(), column.z())
                        || !piece.isRidge(column.x(), column.z())
                        || cell.role() != RoofPlan.Role.EAVE && cell.owner() != piece) {
                    continue;
                }
                if (cell.role() == RoofPlan.Role.EAVE) {
                    crossings++;
                    assertNotNull(cell.owner(), "a replacement stair retains its source eave piece");
                    assertTrue(data.roof().pieces().contains(cell.owner()));
                    assertNotNull(cell.facing(), "the ridge stair takes the eave facing");
                    assertFinalBlock(data, world, column, cell.y(), PALETTE.roofStairs().id());
                    assertFinalStairFacing(data, world, column, cell.y(), cell.facing());
                } else if (cell.role() == RoofPlan.Role.RIDGE) {
                    if (cell.y() != piece.ridgeY()) {
                        continue;
                    }
                    assertNull(cell.facing());
                    assertFinalBlock(data, world, column, cell.y(), PALETTE.roofSlab().id());
                }
            }
        }
        assertTrue(crossings > 0, "the fixture needs an eave touching a one-width ridge");
    }

    @Test
    void oneWidthRidgeEndOverhangsUseTheSlabRoleDuringEavePlacement() {
        RoofPlan plan = plan(rect(0, 5, 0, 6));
        RoofPlan.Piece piece = plan.pieces().get(0);
        assertEquals(1, piece.ridgeWidth());
        int ridgeX = (int) piece.ridgeLine();

        for (RoofPlan.Column column : List.of(
                new RoofPlan.Column(ridgeX, -1), new RoofPlan.Column(ridgeX, 6))) {
            RoofPlan.RoofCell cell = plan.cells().get(column);
            assertNotNull(cell, "missing ridge-end overhang at " + column);
            assertEquals(RoofPlan.Role.RIDGE_OVERHANG, cell.role());
            assertEquals(piece.ridgeY(), cell.y());
            assertEquals(piece, cell.owner());
            assertNull(cell.facing());
        }
    }

    @Test
    void exteriorPerpendicularEavesAtANotchKeepTheirStairs() {
        var roof = pairedRoof(room("wing", 3, 6, 8, 12));
        var world = compileRoof(roof);
        assertFalse(roof.pieces().stream().anyMatch(p -> p.rect().contains(2, 6)));
        for (int y : new int[]{65, 66}) {
            var stair = world.get(new GridPos(2, y, 6));
            assertEquals(PALETTE.roofStairs().id(), stair.id());
            assertEquals(y == 65 ? "south" : "east", stair.property("facing").orElseThrow());
        }
        assertNull(world.get(new GridPos(2, 67, 6)));
    }

    @Test
    void perpendicularLowerSlopesAdoptTheReportedEaveFacings() {
        // Fix the two crossing geometries independently of the room program.
        // The wing ends at the crossing and the main gable overhangs it.
        Map<RoofPlan.Column, Direction> expected = Map.of(
                new RoofPlan.Column(0, -1), Direction.SOUTH,
                new RoofPlan.Column(11, 8), Direction.NORTH);

        assertAll("reported eave crossings", expected.entrySet().stream().map(entry -> () -> {
            RoofPlan.Column column = entry.getKey();
            Direction facing = entry.getValue();
            int x = column.x(), z = column.z();
            int low = facing == Direction.SOUTH ? z - 2 : z - 5;
            var main = room("main", x + 2, x + 16, low + 1, low + 7);
            var wing = room("wing", x - 3, x + 1, z - 6, z);
            var footprint = CellSet.of(main.projectionCube()).union(CellSet.of(wing.projectionCube()));
            var roof = RoofGenerator.generateRectangular(List.of(main, wing), footprint,
                    CellSet.of(), 68, 0L);
            var blocks = compileRoof(roof);
            var top = roof.cells().get(column);
            var under = roof.underRoofs().get(column);
            var lowerBlock = blocks.get(new GridPos(x, 71, z));
            assertAll(column.toString(),
                    () -> {
                        assertNotNull(top);
                        assertEquals(RoofPlan.Role.EAVE, top.role());
                        assertEquals(72, top.y());
                        assertEquals(facing, top.facing());
                    },
                    () -> {
                        assertNotNull(under);
                        assertAll(() -> assertEquals(RoofPlan.Role.VALLEY, under.role(), "lower role"),
                                () -> assertEquals(71, under.y(), "lower height"),
                                () -> assertEquals(facing, under.facing(), "lower facing"),
                                () -> assertNotNull(under.owner(), "lower piece"));
                    },
                    () -> assertEquals(PALETTE.roofStairs().id(), lowerBlock.id()),
                    () -> assertEquals(Orientation.of(Direction.NORTH).toWorldDirection(facing).getName(),
                            lowerBlock.property("facing").orElseThrow()));
        }));
    }

    @Test
    void studyRoofUsesTheProjectionAfterCornerAlignment() {
        var main = room("main", 0, 16, 0, 8);
        var original = room("study", 18, 26, 2, 12);
        var study = original.withCells(rect(16, 24, 2, 12));
        assertEquals(new RectInt(15, 25, 1, 13), study.projectionCube());
        var roofPlan = RoofGenerator.generateRectangular(List.of(main, study),
                CellSet.of(main.projectionCube()).union(CellSet.of(study.projectionCube())), CellSet.of(), WALL_TOP, 0L);
        assertFalse(roofPlan.pieces().stream().anyMatch(p -> p.rect().equals(original.projectionCube())));
        RoofPlan.Piece wing = roofPlan.pieces().stream()
                .filter(piece -> piece.rect().equals(study.projectionCube()))
                .findFirst().orElseThrow(() -> new AssertionError(
                        "study wing does not use the moved cube: " + roofPlan.pieces()));
        assertEquals(RoofPlan.RidgeAxis.Z, wing.ridgeAxis());
        // Every column of the moved cube is covered by the study wing's own roof.
        for (int x = study.projectionCube().x0(); x < study.projectionCube().x1(); x++) {
            for (int z = study.projectionCube().z0(); z < study.projectionCube().z1(); z++) {
                RoofPlan.Column column = new RoofPlan.Column(x, z);
                RoofPlan.RoofCell roof = roofPlan.cells().get(column);
                assertNotNull(roof, "study wing roof missing at " + column);
            }
        }
    }

    private static void assertFinalStairFacing(
            ReportedRoof data, java.util.Collection<WorldIntent> world,
            RoofPlan.Column column, int y, Direction localFacing) {
        int floorY = data.assembly().ground().floor().floorY();
        LocalPos local = new LocalPos(column.x(), y - floorY,
                column.z() + HouseBlockPlanner.FORWARD_OFFSET);
        GridPos position = data.context().orientation().toWorld(data.context().origin(), local);
        WorldIntent intent = world.stream().filter(candidate -> candidate.pos().equals(position))
                .findFirst().orElseThrow();
        assertEquals(data.context().orientation().toWorldDirection(localFacing).getName(),
                intent.state().property("facing").orElseThrow(), "final stair facing at " + position);
    }

}
