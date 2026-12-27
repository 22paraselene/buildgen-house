package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class RoofEavesTest {
    private static final RoofPlan.Column COLUMN = new RoofPlan.Column(1, 0);
    private static final RoofPlan.Piece OWNER = new RoofPlan.Piece(
            new RectInt(0, 2, 0, 1), RoofPlan.RidgeAxis.X, 0, 0, 64, 1,
            RoofPlan.PieceRole.MAIN, CellSet.of(new RectInt(0, 2, 0, 1)));
    private static final RoofPlan.Piece EVEN_OWNER = new RoofPlan.Piece(
            new RectInt(0, 2, 0, 2), RoofPlan.RidgeAxis.X, 0, 0.5, 64, 1,
            RoofPlan.PieceRole.MAIN, CellSet.of(new RectInt(0, 2, 0, 2)));

    @Test
    void orthogonalEavesChooseAbsoluteRidgeHeightRegardlessOfSourceOrder() {
        var a = new RectInt(0, 1, -4, 1);
        var b = new RectInt(1, 6, -1, 0);
        for (int height : List.of(68, 70, 72)) {
            var west = new RoofPlan.Piece(a, RoofPlan.RidgeAxis.X, -2, 2, height - 2, 1,
                    RoofPlan.PieceRole.MAIN, CellSet.of(a));
            var north = new RoofPlan.Piece(b, RoofPlan.RidgeAxis.Z, 3, 1, 69, 1,
                    RoofPlan.PieceRole.WING, CellSet.of(b));
            var cells = new TreeMap<RoofPlan.Column, RoofPlan.RoofCell>();
            cells.put(new RoofPlan.Column(0, 0), new RoofPlan.RoofCell(67, RoofPlan.Role.SLOPE, west, Direction.NORTH));
            cells.put(new RoofPlan.Column(1, -1), new RoofPlan.RoofCell(67, RoofPlan.Role.SLOPE, north, Direction.EAST));
            RoofEaves.addOutside(CellSet.of(new RectInt(0, 1, 0, 1)).union(CellSet.of(new RectInt(1, 2, -1, 0))),
                    CellSet.of(), CellSet.of(), 67, cells, new java.util.HashMap<>(),
                    new java.util.HashSet<>(), java.util.Set.of(), new java.util.HashSet<>());
            var winner = cells.get(COLUMN);
            assertSame(height <= 70 ? west : north, winner.owner());
            assertEquals(height <= 70 ? Direction.NORTH : Direction.EAST, winner.facing());
            assertEquals(67, winner.y());
            assertEquals(height <= 70, RoofGenerator.prefers(west, north, 1, 0, 67));
            assertEquals(height > 70, RoofGenerator.prefers(north, west, 1, 0, 67));
        }
    }

    @Test
    void outerEaveIsPrunedWhenItsInwardNeighbourWasNotGenerated() {
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        java.util.Set<RoofPlan.Column> eaves = new java.util.HashSet<>();
        // Supported eave: the cell one step inward along its facing is a generated slope.
        RoofPlan.Column supported = new RoofPlan.Column(10, 0);
        RoofPlan.Column inner = new RoofPlan.Column(9, 0);
        cells.put(supported, new RoofPlan.RoofCell(66, RoofPlan.Role.EAVE, OWNER, Direction.WEST));
        eaves.add(supported);
        cells.put(inner, new RoofPlan.RoofCell(65, RoofPlan.Role.SLOPE, OWNER, Direction.WEST));
        // Orphan chain: each eave points inward at another orphan eave, then at nothing.
        RoofPlan.Column outer = new RoofPlan.Column(1, 0);
        RoofPlan.Column middle = new RoofPlan.Column(2, 0);
        cells.put(outer, new RoofPlan.RoofCell(66, RoofPlan.Role.EAVE, OWNER, Direction.EAST));
        cells.put(middle, new RoofPlan.RoofCell(65, RoofPlan.Role.EAVE, OWNER, Direction.EAST));
        eaves.add(outer);
        eaves.add(middle);
        // Wrong piece inward: the cell inside exists but belongs to another roof, so
        // this outer eave is not backed by its own inner ring.
        RoofPlan.Column foreign = new RoofPlan.Column(30, 0);
        cells.put(foreign, new RoofPlan.RoofCell(66, RoofPlan.Role.EAVE, OWNER, Direction.WEST));
        eaves.add(foreign);
        cells.put(new RoofPlan.Column(29, 0),
                new RoofPlan.RoofCell(65, RoofPlan.Role.SLOPE, EVEN_OWNER, Direction.WEST));
        // A faceless ridge overhang is a slab cap, not a directional eave.
        RoofPlan.Column cap = new RoofPlan.Column(20, 0);
        cells.put(cap, new RoofPlan.RoofCell(66, RoofPlan.Role.RIDGE_OVERHANG, OWNER, null));
        eaves.add(cap);

        java.util.Set<RoofPlan.Column> removed = RoofEaves.pruneOrphanEaves(cells, eaves);

        assertEquals(java.util.Set.of(outer, middle, foreign), removed,
                "only outer eaves without an own-piece inner ring are truncated");
        assertEquals(null, cells.get(outer));
        assertEquals(null, cells.get(middle));
        assertEquals(RoofPlan.Role.RIDGE_OVERHANG, cells.get(cap).role(),
                "faceless ridge-overhang caps are not directional eaves and stay untouched");
        assertSame(Direction.WEST, cells.get(supported).facing());
        assertEquals(java.util.Set.of(supported, cap), eaves);
    }

    @Test
    void opposingEavesStillSealAndDifferentElevationsDoNotCompete() {
        var cells = new TreeMap<RoofPlan.Column, RoofPlan.RoofCell>();
        cells.put(new RoofPlan.Column(0, 0), new RoofPlan.RoofCell(67, RoofPlan.Role.SLOPE, OWNER, Direction.WEST));
        cells.put(new RoofPlan.Column(2, 0), new RoofPlan.RoofCell(67, RoofPlan.Role.SLOPE, EVEN_OWNER, Direction.EAST));
        var markers = new java.util.HashSet<RoofPlan.Column>();
        RoofEaves.addOutside(CellSet.of(new RectInt(0, 1, 0, 1)).union(CellSet.of(new RectInt(2, 3, 0, 1))),
                CellSet.of(), CellSet.of(), 67, cells, new java.util.HashMap<>(),
                new java.util.HashSet<>(), java.util.Set.of(), markers);
        assertEquals(RoofPlan.Role.SOLID, cells.get(COLUMN).role());
        assertEquals(java.util.Set.of(COLUMN), markers);
        var lower = new RoofPlan.RoofCell(65, RoofPlan.Role.EAVE, OWNER, Direction.NORTH);
        var upper = new RoofPlan.RoofCell(66, RoofPlan.Role.SLOPE, EVEN_OWNER, Direction.EAST);
        org.junit.jupiter.api.Assertions.assertFalse(lower.crosses(upper));
    }

    @Test
    void oneWidthRidgeEndEavesAreSlabOverhangs() {
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        cells.put(COLUMN, new RoofPlan.RoofCell(
                65, RoofPlan.Role.RIDGE, OWNER, null));

        RoofEaves.addOutside(CellSet.of(new RectInt(1, 2, 0, 1)),
                CellSet.of(), CellSet.of(), 65, cells, new java.util.HashMap<>(),
                new java.util.HashSet<>(), new java.util.HashSet<>(), new java.util.HashSet<>());

        for (RoofPlan.Column end : List.of(
                new RoofPlan.Column(0, 0), new RoofPlan.Column(2, 0))) {
            RoofPlan.RoofCell cell = cells.get(end);
            assertEquals(RoofPlan.Role.RIDGE_OVERHANG, cell.role());
            assertEquals(65, cell.y());
            assertSame(OWNER, cell.owner());
            assertNull(cell.facing());
        }
    }

    @Test
    void twoWidthRidgeEndEavesKeepTheirStairRole() {
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        cells.put(COLUMN, new RoofPlan.RoofCell(
                65, RoofPlan.Role.RIDGE, EVEN_OWNER, Direction.SOUTH));

        RoofEaves.addOutside(CellSet.of(new RectInt(1, 2, 0, 1)),
                CellSet.of(), CellSet.of(), 65, cells, new java.util.HashMap<>(),
                new java.util.HashSet<>(), new java.util.HashSet<>(), new java.util.HashSet<>());

        RoofPlan.RoofCell end = cells.get(new RoofPlan.Column(0, 0));
        assertEquals(RoofPlan.Role.EAVE, end.role());
        assertEquals(Direction.SOUTH, end.facing());
    }

    @Test
    void generatedRidgeOverhangIsNotReusedAsAnEaveSource() {
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells = new TreeMap<>();
        cells.put(new RoofPlan.Column(0, 0), new RoofPlan.RoofCell(
                65, RoofPlan.Role.RIDGE, OWNER, null));
        cells.put(COLUMN, new RoofPlan.RoofCell(
                64, RoofPlan.Role.SLOPE, EVEN_OWNER, Direction.SOUTH));

        RoofEaves.addOutside(CellSet.of(new RectInt(0, 2, 0, 1)),
                CellSet.of(), CellSet.of(), 65, cells, new java.util.HashMap<>(),
                new java.util.HashSet<>(), new java.util.HashSet<>(), new java.util.HashSet<>());

        assertEquals(RoofPlan.Role.RIDGE_OVERHANG, cells.get(COLUMN).role());
        assertNull(cells.get(new RoofPlan.Column(2, 0)),
                "a generated ridge-end slab must not grow another eave row");
    }

    @Test
    void hiddenOneWidthRidgeEndAlsoUsesSlabOverhang() {
        RoofPlan.Column target = new RoofPlan.Column(2, 0);
        Map<RoofPlan.Column, RoofPlan.RoofCell> cells = Map.of(target,
                new RoofPlan.RoofCell(66, RoofPlan.Role.EAVE, null, Direction.NORTH));
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> under = new TreeMap<>();
        under.put(COLUMN, new RoofPlan.RoofCell(
                65, RoofPlan.Role.RIDGE, OWNER, null));

        RoofEaves.addLowerGableEnds(cells, under);

        RoofPlan.RoofCell end = under.get(target);
        assertEquals(RoofPlan.Role.RIDGE_OVERHANG, end.role());
        assertSame(OWNER, end.owner());
        assertNull(end.facing());
    }

    @Test
    void perpendicularLowerSlopeAdoptsTheEaveFacing() {
        for (Direction underFacing : List.of(Direction.EAST, Direction.WEST)) {
            RoofPlan.RoofCell under = run(underFacing, 65, RoofPlan.Role.EAVE);

            assertEquals(RoofPlan.Role.VALLEY, under.role());
            assertSame(OWNER, under.owner());
            assertEquals(Direction.NORTH, under.facing(), underFacing.toString());
            assertEquals(64, under.y());
        }
    }

    @Test
    void oppositeLowerSlopeKeepsItsOwnFacing() {
        RoofPlan.RoofCell under = run(Direction.SOUTH, 65, RoofPlan.Role.EAVE);

        assertEquals(Direction.SOUTH, under.facing());
        assertEquals(RoofPlan.Role.VALLEY, under.role());
    }

    @Test
    void perpendicularSlopeOnASeparatedRowKeepsItsOwnFacing() {
        RoofPlan.RoofCell under = run(Direction.EAST, 66, RoofPlan.Role.EAVE);

        assertEquals(Direction.EAST, under.facing());
        assertEquals(64, under.y());
    }

    @Test
    void perpendicularSlopeBelowANonEaveKeepsItsOwnFacing() {
        RoofPlan.RoofCell under = run(Direction.EAST, 65, RoofPlan.Role.SLOPE);

        assertEquals(Direction.EAST, under.facing());
    }

    private static RoofPlan.RoofCell run(
            Direction underFacing, int topY, RoofPlan.Role topRole) {
        Map<RoofPlan.Column, RoofPlan.RoofCell> cells = Map.of(COLUMN,
                new RoofPlan.RoofCell(topY, topRole, null, Direction.NORTH));
        TreeMap<RoofPlan.Column, RoofPlan.RoofCell> under = new TreeMap<>();
        under.put(COLUMN, new RoofPlan.RoofCell(
                64, RoofPlan.Role.VALLEY, OWNER, underFacing));
        RoofEaves.alignPerpendicularSlopeLayers(cells, under);
        return under.get(COLUMN);
    }
}
