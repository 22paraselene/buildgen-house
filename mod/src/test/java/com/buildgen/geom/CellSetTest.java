package com.buildgen.geom;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CellSetTest {
    @Test
    void lShapeKeepsOnlyRealCellsAndNoBoundingRectangle() {
        CellSet l = CellSet.of(
                new RectInt(0, 3, 0, 1),
                new RectInt(0, 1, 1, 3));

        assertEquals(5, l.size());
        assertEquals(Optional.of(new RectInt(0, 3, 0, 3)), l.bounds());
        assertTrue(l.contains(0, 0));
        assertTrue(l.contains(2, 0));
        assertTrue(l.contains(0, 2));
        assertFalse(l.contains(1, 1));
        assertFalse(l.contains(2, 2));

        List<RectInt> rectangles = l.rectangles();
        assertEquals(List.of(
                new RectInt(0, 3, 0, 1),
                new RectInt(0, 1, 1, 2),
                new RectInt(0, 1, 2, 3)), rectangles);
        assertEquals(5, rectangles.stream().mapToInt(RectInt::area).sum());
        assertFalse(rectangles.contains(new RectInt(0, 3, 0, 3)),
                "rectangles() must not substitute the bounding rectangle");
    }

    @Test
    void unionDifferenceAndIntersectionUseRealCells() {
        CellSet a = CellSet.of(new RectInt(0, 4, 0, 4));
        CellSet b = CellSet.of(new RectInt(2, 6, 2, 6));

        assertEquals(28, a.union(b).size());
        assertEquals(4, a.intersection(b).size());
        assertEquals(CellSet.of(new RectInt(2, 4, 2, 4)), a.intersection(b));
        assertEquals(12, a.difference(b).size());
        assertTrue(a.difference(b).contains(0, 0));
        assertFalse(a.difference(b).contains(2, 2));
    }

    @Test
    void insertionOrderDoesNotChangeEqualityHashOrRectangles() {
        RectInt first = new RectInt(0, 3, 0, 1);
        RectInt second = new RectInt(0, 1, 1, 3);

        CellSet forward = CellSet.of(first, second);
        CellSet reverse = CellSet.of(second, first);

        assertEquals(forward, reverse);
        assertEquals(forward.hashCode(), reverse.hashCode());
        assertEquals(forward.rectangles(), reverse.rectangles());
    }

    @Test
    void builderProducesTheSameSetAsVarargs() {
        CellSet viaBuilder = CellSet.builder()
                .add(new RectInt(0, 3, 0, 1))
                .add(new RectInt(0, 1, 1, 3))
                .build();

        assertEquals(CellSet.of(new RectInt(0, 3, 0, 1), new RectInt(0, 1, 1, 3)), viaBuilder);
    }

    @Test
    void iterationOrderIsZAscendingThenXAscending() {
        CellSet l = CellSet.of(
                new RectInt(0, 3, 0, 1),
                new RectInt(0, 1, 1, 3));
        List<CellSet.Cell> visited = new ArrayList<>();
        for (CellSet.Cell cell : l) {
            visited.add(cell);
        }

        assertEquals(List.of(
                new CellSet.Cell(0, 0),
                new CellSet.Cell(1, 0),
                new CellSet.Cell(2, 0),
                new CellSet.Cell(0, 1),
                new CellSet.Cell(0, 2)), visited);
    }

    private static CellSet ringWithHole() {
        return CellSet.of(new RectInt(0, 5, 0, 5))
                .difference(CellSet.of(new RectInt(1, 4, 1, 4)));
    }

    @Test
    void ringAroundAHoleIsOneComponent() {
        CellSet ring = ringWithHole();

        assertEquals(16, ring.size());
        assertEquals(1, ring.components4().size());
        assertTrue(ring.isConnected());
    }

    @Test
    void separatedBlocksAreTwoComponentsSortedByMinimumCell() {
        CellSet two = CellSet.of(
                new RectInt(0, 2, 0, 2),
                new RectInt(3, 5, 0, 2));

        List<CellSet> components = two.components4();

        assertEquals(2, components.size());
        assertEquals(Optional.of(new RectInt(0, 2, 0, 2)), components.get(0).bounds());
        assertEquals(Optional.of(new RectInt(3, 5, 0, 2)), components.get(1).bounds());
        assertFalse(two.isConnected());
    }

    @Test
    void floodFill4StaysInsideOneComponentAndRejectsAnOutsideStart() {
        CellSet l = CellSet.of(
                new RectInt(0, 3, 0, 1),
                new RectInt(0, 1, 1, 3));

        assertEquals(l, l.floodFill4(0, 0));
        assertEquals(l.size(), l.floodFill4(2, 0).size());
        assertThrows(IllegalArgumentException.class, () -> l.floodFill4(2, 2));

        CellSet two = CellSet.of(
                new RectInt(0, 2, 0, 2),
                new RectInt(3, 5, 0, 2));
        assertEquals(4, two.floodFill4(0, 0).size());
        assertFalse(two.floodFill4(0, 0).contains(3, 0));
    }

    @Test
    void singleCellHasFourBoundaryEdgesAndThreeByThreeHasTwelve() {
        CellSet one = CellSet.of(new RectInt(0, 1, 0, 1));
        assertEquals(List.of(
                new BoundaryEdge(0, 0, Side.NORTH),
                new BoundaryEdge(0, 0, Side.EAST),
                new BoundaryEdge(0, 0, Side.SOUTH),
                new BoundaryEdge(0, 0, Side.WEST)), one.boundaryEdges());

        List<BoundaryEdge> squareEdges = CellSet.of(new RectInt(0, 3, 0, 3)).boundaryEdges();
        assertEquals(12, squareEdges.size());
        assertEquals(3, squareEdges.stream().filter(edge -> edge.side() == Side.NORTH).count());
        assertEquals(3, squareEdges.stream().filter(edge -> edge.side() == Side.EAST).count());
        assertEquals(3, squareEdges.stream().filter(edge -> edge.side() == Side.SOUTH).count());
        assertEquals(3, squareEdges.stream().filter(edge -> edge.side() == Side.WEST).count());
    }

    @Test
    void adjacentSquaresShareTwoEdgesFromEachSide() {
        CellSet left = CellSet.of(new RectInt(0, 2, 0, 2));
        CellSet right = CellSet.of(new RectInt(2, 4, 0, 2));

        assertEquals(List.of(
                new BoundaryEdge(1, 0, Side.EAST),
                new BoundaryEdge(1, 1, Side.EAST)), left.sharedEdges(right));
        assertEquals(List.of(
                new BoundaryEdge(2, 0, Side.WEST),
                new BoundaryEdge(2, 1, Side.WEST)), right.sharedEdges(left));
    }
}