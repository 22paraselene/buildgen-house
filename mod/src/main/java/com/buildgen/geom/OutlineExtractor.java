package com.buildgen.geom;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Extracts cells that are outside a shape but cannot be reached from the
 * search bounds by a 4-neighbour flood. Such cells are enclosed voids (holes
 * in the shape); a shape with an opening lets the outside flood in.
 */
public final class OutlineExtractor {
    private static final Comparator<CellSet.Cell> CELL_ORDER =
            Comparator.comparingInt(CellSet.Cell::z).thenComparingInt(CellSet.Cell::x);
    private static final int MAX_DENSE_AREA = 1 << 18;
    private static final byte OCCUPIED = 1;
    private static final byte EXTERIOR = 2;

    private OutlineExtractor() {
    }

    /**
     * Returns the cells inside {@code searchBounds}, outside {@code shape},
     * that the exterior flood cannot reach.
     *
     * <p>{@code searchBounds} must strictly contain the shape's bounding box
     * with at least one cell of margin on every side. An empty shape has no
     * bounding box and yields an empty result.</p>
     *
     * @throws IllegalArgumentException if the search bounds do not keep the
     *         required one-cell margin around a non-empty shape
     */
    public static CellSet enclosedVoids(CellSet shape, RectInt searchBounds) {
        Objects.requireNonNull(shape, "shape");
        Objects.requireNonNull(searchBounds, "searchBounds");
        Optional<RectInt> bounds = shape.bounds();
        if (bounds.isEmpty()) {
            return CellSet.builder().build();
        }
        RectInt shapeBounds = bounds.get();
        if (searchBounds.x0() >= shapeBounds.x0()
                || searchBounds.x1() <= shapeBounds.x1()
                || searchBounds.z0() >= shapeBounds.z0()
                || searchBounds.z1() <= shapeBounds.z1()) {
            throw new IllegalArgumentException(
                    "searchBounds must strictly contain the shape bounds with at least one cell of margin: shape="
                             + shapeBounds + ", searchBounds=" + searchBounds);
        }

        // The one-cell border is empty and connected, regardless of how far the caller's bounds extend.
        RectInt local = shapeBounds.expand(1);
        long width = (long) local.x1() - local.x0();
        long height = (long) local.z1() - local.z0();
        if (width <= MAX_DENSE_AREA && height <= MAX_DENSE_AREA && width * height <= MAX_DENSE_AREA) {
            return denseVoids(shape, local, (int) width, (int) (width * height));
        }
        return sparseVoids(shape, local);
    }

    private static CellSet denseVoids(CellSet shape, RectInt bounds, int width, int area) {
        byte[] state = new byte[area];
        for (CellSet.Cell cell : shape) {
            state[(cell.z() - bounds.z0()) * width + (cell.x() - bounds.x0())] = OCCUPIED;
        }

        int[] queue = new int[area];
        state[0] = EXTERIOR;
        int tail = 1;
        for (int head = 0; head < tail; head++) {
            int i = queue[head];
            int x = i % width;
            if (x > 0) tail = visit(i - 1, state, queue, tail);
            if (x < width - 1) tail = visit(i + 1, state, queue, tail);
            if (i >= width) tail = visit(i - width, state, queue, tail);
            if (i < area - width) tail = visit(i + width, state, queue, tail);
        }

        CellSet.Builder voids = CellSet.builder();
        for (int i = 0; i < area; i++) {
            if (state[i] == 0) {
                voids.addCell(bounds.x0() + i % width, bounds.z0() + i / width);
            }
        }
        return voids.build();
    }

    private static int visit(int cell, byte[] state, int[] queue, int tail) {
        if (state[cell] != 0) return tail;
        state[cell] = EXTERIOR;
        queue[tail] = cell;
        return tail + 1;
    }

    private static CellSet sparseVoids(CellSet shape, RectInt searchBounds) {
        Set<CellSet.Cell> outside = new TreeSet<>(CELL_ORDER);
        Deque<CellSet.Cell> queue = new ArrayDeque<>();
        for (int x = searchBounds.x0(); x < searchBounds.x1(); x++) {
            seed(x, searchBounds.z0(), shape, outside, queue);
            seed(x, searchBounds.z1() - 1, shape, outside, queue);
        }
        for (int z = searchBounds.z0() + 1; z < searchBounds.z1() - 1; z++) {
            seed(searchBounds.x0(), z, shape, outside, queue);
            seed(searchBounds.x1() - 1, z, shape, outside, queue);
        }
        while (!queue.isEmpty()) {
            CellSet.Cell current = queue.removeFirst();
            for (Side side : Side.values()) {
                int x = current.x() + side.dx();
                int z = current.z() + side.dz();
                if (searchBounds.contains(x, z) && !shape.contains(x, z)) {
                    seed(x, z, shape, outside, queue);
                }
            }
        }

        Set<CellSet.Cell> voids = new TreeSet<>(CELL_ORDER);
        for (int z = searchBounds.z0(); z < searchBounds.z1(); z++) {
            for (int x = searchBounds.x0(); x < searchBounds.x1(); x++) {
                if (!shape.contains(x, z) && !outside.contains(new CellSet.Cell(x, z))) {
                    voids.add(new CellSet.Cell(x, z));
                }
            }
        }
        return CellSet.fromCells(voids);
    }

    private static void seed(
            int x,
            int z,
            CellSet shape,
            Set<CellSet.Cell> outside,
            Deque<CellSet.Cell> queue) {
        if (shape.contains(x, z)) {
            return;
        }
        CellSet.Cell cell = new CellSet.Cell(x, z);
        if (outside.add(cell)) {
            queue.addLast(cell);
        }
    }
}
