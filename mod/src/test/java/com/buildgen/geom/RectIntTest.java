package com.buildgen.geom;

import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RectIntTest {
    @Test
    void halfOpenBoundsExcludeTheUpperEdges() {
        RectInt rect = new RectInt(0, 2, 0, 2);

        assertTrue(rect.contains(0, 0));
        assertTrue(rect.contains(1, 1));
        assertFalse(rect.contains(2, 0));
        assertFalse(rect.contains(0, 2));
        assertFalse(rect.contains(-1, 0));
        assertEquals(2, rect.width());
        assertEquals(2, rect.height());
        assertEquals(4, rect.area());
    }

    @Test
    void rejectsEmptyOrInvertedBounds() {
        assertThrows(IllegalArgumentException.class, () -> new RectInt(1, 1, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> new RectInt(0, 2, 2, 2));
        assertThrows(IllegalArgumentException.class, () -> new RectInt(2, 1, 0, 2));
    }

    @Test
    void intersectionIsEmptyForEdgeContactAndPresentForOverlap() {
        RectInt a = new RectInt(0, 3, 0, 3);

        assertEquals(Optional.of(new RectInt(1, 2, 1, 2)), a.intersection(new RectInt(1, 2, 1, 2)));
        assertTrue(a.intersection(new RectInt(3, 5, 0, 3)).isEmpty());
        assertFalse(a.intersects(new RectInt(3, 5, 0, 3)));
        assertTrue(a.intersects(new RectInt(2, 4, 2, 4)));
    }

    @Test
    void expandAndTranslateKeepHalfOpenCoordinates() {
        RectInt rect = new RectInt(0, 2, 0, 2);

        assertEquals(new RectInt(-1, 3, -1, 3), rect.expand(1));
        assertEquals(new RectInt(2, 4, 3, 5), rect.translate(2, 3));
    }

    @Test
    void subtractWithoutOverlapReturnsTheOriginalRect() {
        RectInt a = new RectInt(0, 4, 0, 4);
        RectInt b = new RectInt(4, 6, 0, 4);

        assertEquals(List.of(a), a.subtract(b));
    }

    @Test
    void subtractFullyCoveredRectIsEmpty() {
        RectInt a = new RectInt(0, 3, 0, 3);
        RectInt b = new RectInt(-1, 4, -1, 4);

        assertTrue(a.subtract(b).isEmpty());
    }

    @Test
    void subtractCornerOverlapIsAnExactDisjointPartition() {
        RectInt a = new RectInt(0, 3, 0, 3);
        RectInt b = new RectInt(2, 4, 2, 4);

        List<RectInt> parts = a.subtract(b);

        assertEquals(List.of(
                new RectInt(0, 3, 0, 2),
                new RectInt(0, 2, 2, 3)), parts);
        assertValidPartition(a, b, parts);
    }

    @Test
    void subtractMiddleVerticalStripIsAnExactDisjointPartition() {
        RectInt a = new RectInt(0, 5, 0, 4);
        RectInt b = new RectInt(2, 3, 0, 4);

        List<RectInt> parts = a.subtract(b);

        assertEquals(List.of(
                new RectInt(0, 2, 0, 4),
                new RectInt(3, 5, 0, 4)), parts);
        assertValidPartition(a, b, parts);
    }

    private static void assertValidPartition(RectInt a, RectInt b, List<RectInt> parts) {
        int expectedArea = a.area() - a.intersection(b).map(RectInt::area).orElse(0);
        int sum = 0;
        for (int i = 0; i < parts.size(); i++) {
            RectInt part = parts.get(i);
            assertTrue(part.area() > 0, "zero-area part: " + part);
            assertTrue(part.x0() >= a.x0() && part.x1() <= a.x1(), "part leaves A in x: " + part);
            assertTrue(part.z0() >= a.z0() && part.z1() <= a.z1(), "part leaves A in z: " + part);
            assertFalse(part.intersects(b), "part still overlaps B: " + part);
            sum += part.area();
            for (int j = i + 1; j < parts.size(); j++) {
                assertFalse(part.intersects(parts.get(j)), "parts overlap: " + part + " / " + parts.get(j));
            }
        }
        assertEquals(expectedArea, sum, "partition area must equal A minus the intersection");

        List<RectInt> sorted = parts.stream()
                .sorted(Comparator.comparingInt(RectInt::z0).thenComparingInt(RectInt::x0))
                .toList();
        assertEquals(sorted, parts, "parts must be sorted by z0 then x0");
    }
}