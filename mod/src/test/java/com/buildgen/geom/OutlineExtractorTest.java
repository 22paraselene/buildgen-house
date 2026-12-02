package com.buildgen.geom;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutlineExtractorTest {
    private static final RectInt SEARCH = new RectInt(-1, 6, -1, 6);

    private static CellSet closedRing() {
        return CellSet.of(new RectInt(0, 5, 0, 5))
                .difference(CellSet.of(new RectInt(1, 4, 1, 4)));
    }

    @Test
    void closedFiveByFiveRingReturnsTheThreeByThreeVoid() {
        CellSet voids = OutlineExtractor.enclosedVoids(closedRing(), SEARCH);

        assertEquals(9, voids.size());
        assertEquals(Optional.of(new RectInt(1, 4, 1, 4)), voids.bounds());
        assertEquals(CellSet.of(new RectInt(1, 4, 1, 4)), voids);
    }

    @Test
    void openingInTheRingLetsTheExteriorFloodIn() {
        CellSet opened = closedRing().difference(CellSet.of(new RectInt(0, 1, 2, 3)));

        assertTrue(OutlineExtractor.enclosedVoids(opened, SEARCH).isEmpty());
    }

    @Test
    void lShapeHasNoEnclosedVoid() {
        CellSet l = CellSet.of(
                new RectInt(0, 3, 0, 1),
                new RectInt(0, 1, 1, 3));

        assertTrue(OutlineExtractor.enclosedVoids(l, new RectInt(-1, 4, -1, 4)).isEmpty());
    }

    @Test
    void searchBoundsMustKeepOneCellOfMargin() {
        CellSet shape = CellSet.of(new RectInt(0, 3, 0, 3));

        assertThrows(IllegalArgumentException.class,
                () -> OutlineExtractor.enclosedVoids(shape, new RectInt(0, 3, 0, 3)));
        assertThrows(IllegalArgumentException.class,
                () -> OutlineExtractor.enclosedVoids(shape, new RectInt(0, 3, -1, 4)));
        assertThrows(IllegalArgumentException.class,
                () -> OutlineExtractor.enclosedVoids(shape, new RectInt(-1, 4, 0, 3)));

        assertDoesNotThrow(() -> OutlineExtractor.enclosedVoids(shape, new RectInt(-1, 4, -1, 4)));
        assertTrue(OutlineExtractor.enclosedVoids(shape, new RectInt(-1, 4, -1, 4)).isEmpty());
    }

    @Test
    void multipleEnclosedVoidsAreReturnedAsSeparateComponents() {
        CellSet shape = CellSet.of(new RectInt(0, 7, 0, 7))
                .difference(CellSet.of(new RectInt(1, 2, 1, 2)))
                .difference(CellSet.of(new RectInt(5, 6, 5, 6)));

        CellSet voids = OutlineExtractor.enclosedVoids(shape, new RectInt(-1, 8, -1, 8));

        assertEquals(2, voids.size());
        assertEquals(2, voids.components4().size());
        assertEquals(Optional.of(new RectInt(1, 6, 1, 6)), voids.bounds());
    }
}