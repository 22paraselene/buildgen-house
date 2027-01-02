package com.buildgen.geom;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import com.buildgen.geom.CellSet.Cell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public final class LayoutGeometryChecks {
    private static final Comparator<Cell> ORDER = Comparator.comparingInt(Cell::z).thenComparingInt(Cell::x);
    private static final RectInt SEARCH = new RectInt(-10, 9, -10, 9);

    private LayoutGeometryChecks() {
    }

    public static void verify() {
        checkSnapshots();
        checkVoids();
        checkRandomShapes();
    }

    private static void checkSnapshots() {
        CellSet.Builder builder = CellSet.builder();
        CellSet empty = builder.build();
        builder.add(new RectInt(3, 4, -1, 1)).add(new RectInt(-3, -1, -1, 0));
        CellSet first = builder.build();
        List<Cell> expected = List.of(new Cell(-3, -1), new Cell(-2, -1), new Cell(3, -1), new Cell(3, 0));
        builder.add(new RectInt(0, 3, -1, 0));
        assertTrue(empty.isEmpty());
        assertEquals(expected, ordered(first));
        assertEquals(7, builder.build().size());

        List<Cell> source = new ArrayList<>(expected.reversed());
        source.add(source.getFirst());
        CellSet copy = CellSet.fromCells(source);
        source.clear();
        assertEquals(expected, ordered(copy));
        assertEquals(first, copy);
        assertEquals(first.hashCode(), copy.hashCode());

        var iterator = first.iterator();
        iterator.next();
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertThrows(UnsupportedOperationException.class, () -> first.components4().clear());
        assertEquals(first, first.union(copy));
        assertEquals(first, first.intersection(copy));
        assertTrue(first.difference(copy).isEmpty());
        assertEquals(first, empty.union(first));
        assertEquals(first, first.union(empty));
        assertEquals(first, first.difference(empty));
        assertTrue(first.intersection(empty).isEmpty());
        assertTrue(empty.isConnected());
        assertEquals(List.of(), empty.components4());
        assertEquals(List.of(expected.subList(0, 2), expected.subList(2, 4)),
                first.components4().stream().map(LayoutGeometryChecks::ordered).toList());
        assertEquals(expected.subList(2, 4), ordered(first.floodFill4(3, 0)));
        assertThrows(IllegalArgumentException.class, () -> first.floodFill4(0, 0));
    }

    private static void checkVoids() {
        CellSet enclosed = CellSet.of(new RectInt(-5, -2, -5, -2), new RectInt(2, 5, -5, -2));
        CellSet holes = CellSet.of(new RectInt(-4, -3, -4, -3), new RectInt(3, 4, -4, -3));
        CellSet rings = enclosed.difference(holes);
        assertEquals(ordered(holes), ordered(OutlineExtractor.enclosedVoids(rings, SEARCH)));
        assertEquals(ordered(holes), ordered(OutlineExtractor.enclosedVoids(rings,
                new RectInt(Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE))));
        assertThrows(IllegalArgumentException.class,
                () -> OutlineExtractor.enclosedVoids(rings, new RectInt(-5, 9, -10, 9)));
        assertTrue(OutlineExtractor.enclosedVoids(CellSet.of(), SEARCH).isEmpty());

        CellSet opened = rings.difference(CellSet.of(new RectInt(-5, -4, -4, -3)));
        assertEquals(List.of(new Cell(3, -4)), ordered(OutlineExtractor.enclosedVoids(opened, SEARCH)));
        CellSet diagonal = rings.difference(CellSet.of(new RectInt(-5, -4, -5, -4)));
        assertEquals(ordered(holes), ordered(OutlineExtractor.enclosedVoids(diagonal, SEARCH)));

        int x = Integer.MIN_VALUE + 1;
        int z = Integer.MAX_VALUE - 4;
        CellSet cornerHole = CellSet.of(new RectInt(x + 1, x + 2, z + 1, z + 2));
        CellSet cornerRing = CellSet.of(new RectInt(x, x + 3, z, z + 3)).difference(cornerHole);
        assertEquals(cornerHole, OutlineExtractor.enclosedVoids(cornerRing, cornerRing.bounds().orElseThrow().expand(1)));
    }

    private static void checkRandomShapes() {
        Random random = new Random(17293);
        for (int sample = 0; sample < 128; sample++) {
            Set<Cell> a = randomShape(random);
            Set<Cell> b = randomShape(random);
            CellSet shape = CellSet.fromCells(a);
            CellSet other = CellSet.fromCells(b);
            assertEquals(sorted(a), ordered(shape));
            assertEquals(referenceVoids(a), ordered(OutlineExtractor.enclosedVoids(shape, SEARCH)), "sample " + sample);
            List<List<Cell>> components = referenceComponents(a);
            assertEquals(components, shape.components4().stream().map(LayoutGeometryChecks::ordered).toList());
            assertEquals(components.size() <= 1, shape.isConnected());
            for (List<Cell> component : components) {
                Cell start = component.getFirst();
                assertEquals(component, ordered(shape.floodFill4(start.x(), start.z())));
            }

            Set<Cell> expected = new HashSet<>(a);
            expected.addAll(b);
            assertEquals(sorted(expected), ordered(shape.union(other)));
            expected = new HashSet<>(a);
            expected.removeAll(b);
            assertEquals(sorted(expected), ordered(shape.difference(other)));
            expected = new HashSet<>(a);
            expected.retainAll(b);
            assertEquals(sorted(expected), ordered(shape.intersection(other)));
        }
    }

    private static Set<Cell> randomShape(Random random) {
        Set<Cell> cells = new HashSet<>();
        int threshold = random.nextInt(101);
        for (int z = -5; z < 5; z++) {
            for (int x = -6; x < 4; x++) {
                if (random.nextInt(100) < threshold) cells.add(new Cell(x, z));
            }
        }
        return cells;
    }

    private static List<Cell> referenceVoids(Set<Cell> occupied) {
        Set<Cell> free = new HashSet<>();
        for (int z = SEARCH.z0(); z < SEARCH.z1(); z++) {
            for (int x = SEARCH.x0(); x < SEARCH.x1(); x++) {
                Cell cell = new Cell(x, z);
                if (!occupied.contains(cell)) free.add(cell);
            }
        }
        for (List<Cell> region : referenceComponents(free)) {
            if (region.stream().anyMatch(cell -> cell.x() == SEARCH.x0() || cell.x() == SEARCH.x1() - 1
                    || cell.z() == SEARCH.z0() || cell.z() == SEARCH.z1() - 1)) {
                free.removeAll(region);
            }
        }
        return sorted(free);
    }

    private static List<List<Cell>> referenceComponents(Set<Cell> cells) {
        Set<Cell> remaining = new HashSet<>(cells);
        List<List<Cell>> result = new ArrayList<>();
        while (!remaining.isEmpty()) {
            Cell start = remaining.iterator().next();
            remaining.remove(start);
            ArrayDeque<Cell> stack = new ArrayDeque<>();
            List<Cell> component = new ArrayList<>();
            stack.push(start);
            while (!stack.isEmpty()) {
                Cell cell = stack.pop();
                component.add(cell);
                for (Cell next : List.of(new Cell(cell.x() - 1, cell.z()), new Cell(cell.x() + 1, cell.z()),
                        new Cell(cell.x(), cell.z() - 1), new Cell(cell.x(), cell.z() + 1))) {
                    if (remaining.remove(next)) stack.push(next);
                }
            }
            component.sort(ORDER);
            result.add(component);
        }
        result.sort(Comparator.comparing(List::getFirst, ORDER));
        return result;
    }

    private static List<Cell> sorted(Set<Cell> cells) {
        return cells.stream().sorted(ORDER).toList();
    }

    private static List<Cell> ordered(CellSet cells) {
        List<Cell> result = new ArrayList<>();
        cells.forEach(result::add);
        return result;
    }
}
