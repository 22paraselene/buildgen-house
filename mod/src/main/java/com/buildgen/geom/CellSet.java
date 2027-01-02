package com.buildgen.geom;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Immutable set of occupied unit cells on the integer {@code (x, z)} grid.
 *
 * <p>Iteration order is fixed: {@code z} ascending, then {@code x} ascending.
 * The internal representation is a sorted set, so neither iteration nor any
 * derived list depends on hash-table order.</p>
 *
 * <p>{@link #rectangles()} is a deterministic row scan (contiguous {@code x}
 * runs merged inside each {@code z} row). It never replaces the real shape
 * with a bounding rectangle.</p>
 */
public final class CellSet implements Iterable<CellSet.Cell> {
    /** One occupied grid cell. */
    public record Cell(int x, int z) {
    }

    private static final Comparator<Cell> CELL_ORDER =
            Comparator.comparingInt(Cell::z).thenComparingInt(Cell::x);
    private static final CellSet EMPTY = new CellSet(new TreeSet<>(CELL_ORDER));

    private static final Comparator<BoundaryEdge> EDGE_ORDER =
            Comparator.comparingInt(BoundaryEdge::z)
                    .thenComparingInt(BoundaryEdge::x)
                    .thenComparing(BoundaryEdge::side);

    private final NavigableSet<Cell> cells;

    // The mutable tree is owned exclusively by this instance after construction.
    private CellSet(TreeSet<Cell> cells) {
        this.cells = Collections.unmodifiableNavigableSet(cells);
    }

    /** Builds a set from zero or more rectangles; overlaps are deduplicated. */
    public static CellSet of(RectInt... rects) {
        Objects.requireNonNull(rects, "rects");
        Builder builder = builder();
        for (RectInt rect : rects) {
            builder.add(rect);
        }
        return builder.cells.isEmpty() ? EMPTY : new CellSet(builder.cells);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Package-private bridge for algorithms that produce cells directly. */
    static CellSet fromCells(Collection<Cell> cells) {
        Objects.requireNonNull(cells, "cells");
        TreeSet<Cell> sorted = new TreeSet<>(CELL_ORDER);
        for (Cell cell : cells) {
            sorted.add(Objects.requireNonNull(cell, "cell"));
        }
        return sorted.isEmpty() ? EMPTY : new CellSet(sorted);
    }

    /** Mutable builder; {@link #build()} snapshots the current cells. */
    public static final class Builder {
        private final TreeSet<Cell> cells = new TreeSet<>(CELL_ORDER);

        private Builder() {
        }

        public Builder add(RectInt rect) {
            Objects.requireNonNull(rect, "rect");
            for (int z = rect.z0(); z < rect.z1(); z++) {
                for (int x = rect.x0(); x < rect.x1(); x++) {
                    cells.add(new Cell(x, z));
                }
            }
            return this;
        }

        public Builder addCell(int x, int z) {
            cells.add(new Cell(x, z));
            return this;
        }

        public Builder addAll(CellSet other) {
            Objects.requireNonNull(other, "other");
            cells.addAll(other.cells);
            return this;
        }

        public CellSet build() {
            return cells.isEmpty() ? EMPTY : new CellSet(new TreeSet<>(cells));
        }
    }

    @Override
    public Iterator<Cell> iterator() {
        return cells.iterator();
    }

    public boolean contains(int x, int z) {
        return cells.contains(new Cell(x, z));
    }

    public int size() {
        return cells.size();
    }

    public boolean isEmpty() {
        return cells.isEmpty();
    }

    public Optional<RectInt> bounds() {
        if (cells.isEmpty()) {
            return Optional.empty();
        }
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (Cell cell : cells) {
            minX = Math.min(minX, cell.x());
            maxX = Math.max(maxX, cell.x());
            minZ = Math.min(minZ, cell.z());
            maxZ = Math.max(maxZ, cell.z());
        }
        return Optional.of(new RectInt(minX, maxX + 1, minZ, maxZ + 1));
    }

    public CellSet union(CellSet other) {
        Objects.requireNonNull(other, "other");
        if (this == other || other.isEmpty()) return this;
        if (isEmpty()) return other;
        CellSet larger = size() >= other.size() ? this : other;
        CellSet smaller = larger == this ? other : this;
        TreeSet<Cell> merged = new TreeSet<>(larger.cells);
        return merged.addAll(smaller.cells) ? new CellSet(merged) : larger;
    }

    public CellSet difference(CellSet other) {
        Objects.requireNonNull(other, "other");
        if (isEmpty() || other.isEmpty()) return this;
        if (this == other) return EMPTY;
        TreeSet<Cell> remaining = new TreeSet<>(cells);
        if (!remaining.removeAll(other.cells)) return this;
        return remaining.isEmpty() ? EMPTY : new CellSet(remaining);
    }

    public CellSet intersection(CellSet other) {
        Objects.requireNonNull(other, "other");
        if (this == other) return this;
        if (isEmpty() || other.isEmpty()) return EMPTY;
        CellSet smaller = size() <= other.size() ? this : other;
        CellSet larger = smaller == this ? other : this;
        TreeSet<Cell> common = new TreeSet<>(smaller.cells);
        if (!common.retainAll(larger.cells)) return smaller;
        return common.isEmpty() ? EMPTY : new CellSet(common);
    }

    /** Returns this set plus all 4-neighbour cells around it. */
    public CellSet dilate4() {
        if (cells.isEmpty()) {
            return this;
        }
        TreeSet<Cell> expanded = new TreeSet<>(CELL_ORDER);
        for (Cell cell : cells) {
            expanded.add(cell);
            for (Side side : Side.values()) {
                expanded.add(neighbour(cell, side));
            }
        }
        return new CellSet(expanded);
    }

    /** Returns the 4-neighbour ring outside this set (excludes the set itself). */
    public CellSet ring4() {
        if (cells.isEmpty()) {
            return this;
        }
        TreeSet<Cell> ring = new TreeSet<>(CELL_ORDER);
        for (Cell cell : cells) {
            for (Side side : Side.values()) {
                Cell adj = neighbour(cell, side);
                if (!cells.contains(adj)) {
                    ring.add(adj);
                }
            }
        }
        return new CellSet(ring);
    }

    /** Returns this set plus all 8-neighbour (Chebyshev distance 1) cells. */
    public CellSet dilate8() {
        if (cells.isEmpty()) {
            return this;
        }
        TreeSet<Cell> expanded = new TreeSet<>(CELL_ORDER);
        for (Cell cell : cells) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    expanded.add(new Cell(cell.x() + dx, cell.z() + dz));
                }
            }
        }
        return new CellSet(expanded);
    }

    /** Packs an integer {@code (x, z)} column into one collision-free 64-bit key. */
    public static long columnKey(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    /**
     * Returns one rectangle per contiguous horizontal run per {@code z} row,
     * sorted by {@code z0} then {@code x0}. The rectangles are disjoint and
     * their union is exactly this set.
     */
    public List<RectInt> rectangles() {
        List<RectInt> result = new ArrayList<>();
        boolean inRun = false;
        int runX0 = 0;
        int runX1 = 0;
        int runZ = 0;
        for (Cell cell : cells) {
            if (inRun && cell.z() == runZ && cell.x() == runX1) {
                runX1 = cell.x() + 1;
            } else {
                if (inRun) {
                    result.add(new RectInt(runX0, runX1, runZ, runZ + 1));
                }
                runX0 = cell.x();
                runX1 = cell.x() + 1;
                runZ = cell.z();
                inRun = true;
            }
        }
        if (inRun) {
            result.add(new RectInt(runX0, runX1, runZ, runZ + 1));
        }
        result.sort(Comparator.comparingInt(RectInt::z0).thenComparingInt(RectInt::x0));
        return List.copyOf(result);
    }

    /**
     * Returns the 4-neighbour connected component containing the start cell.
     *
     * @throws IllegalArgumentException if the start cell is not in this set
     */
    public CellSet floodFill4(int x, int z) {
        Cell start = new Cell(x, z);
        if (!cells.contains(start)) {
            throw new IllegalArgumentException("start cell (" + x + ", " + z + ") is not in the set");
        }
        TreeSet<Cell> visited = new TreeSet<>(CELL_ORDER);
        Deque<Cell> queue = new ArrayDeque<>();
        Side[] sides = Side.values();
        visited.add(start);
        queue.addLast(start);
        while (!queue.isEmpty()) {
            Cell current = queue.removeFirst();
            for (Side side : sides) {
                Cell next = neighbour(current, side);
                if (cells.contains(next) && visited.add(next)) {
                    queue.addLast(next);
                }
            }
        }
        return visited.size() == size() ? this : new CellSet(visited);
    }

    /**
     * Returns the 4-neighbour components, each ordered by its minimum cell
     * ({@code z} then {@code x}). Components are sorted by that minimum cell.
     */
    public List<CellSet> components4() {
        if (cells.isEmpty()) {
            return List.of();
        }
        if (size() == 1) return List.of(this);
        Set<Cell> remaining = new HashSet<>(cells);
        List<CellSet> components = new ArrayList<>();
        Side[] sides = Side.values();
        // Only membership comes from the hash set; sorted cells choose each component's first cell.
        for (Cell start : cells) {
            if (!remaining.remove(start)) continue;
            List<Cell> component = new ArrayList<>();
            component.add(start);
            for (int i = 0; i < component.size(); i++) {
                Cell current = component.get(i);
                for (Side side : sides) {
                    Cell next = neighbour(current, side);
                    if (remaining.remove(next)) component.add(next);
                }
            }
            if (component.size() == size()) return List.of(this);
            components.add(fromCells(component));
            if (remaining.isEmpty()) break;
        }
        return List.copyOf(components);
    }

    /** True for a non-empty 4-neighbour connected set; the empty set is true. */
    public boolean isConnected() {
        if (cells.isEmpty()) {
            return true;
        }
        Cell first = cells.first();
        return floodFill4(first.x(), first.z()).size() == cells.size();
    }

    /**
     * Returns every cell edge that faces outside this set, sorted by
     * {@code z}, {@code x}, then {@link Side}.
     */
    public List<BoundaryEdge> boundaryEdges() {
        List<BoundaryEdge> result = new ArrayList<>();
        for (Cell cell : cells) {
            for (Side side : Side.values()) {
                if (!cells.contains(neighbour(cell, side))) {
                    result.add(new BoundaryEdge(cell.x(), cell.z(), side));
                }
            }
        }
        result.sort(EDGE_ORDER);
        return List.copyOf(result);
    }

    /**
     * Returns this set's edges whose neighbour lies in {@code other}, sorted by
     * {@code z}, {@code x}, then {@link Side}.
     */
    public List<BoundaryEdge> sharedEdges(CellSet other) {
        Objects.requireNonNull(other, "other");
        List<BoundaryEdge> result = new ArrayList<>();
        for (Cell cell : cells) {
            for (Side side : Side.values()) {
                if (other.cells.contains(neighbour(cell, side))) {
                    result.add(new BoundaryEdge(cell.x(), cell.z(), side));
                }
            }
        }
        result.sort(EDGE_ORDER);
        return List.copyOf(result);
    }

    private static Cell neighbour(Cell cell, Side side) {
        return new Cell(cell.x() + side.dx(), cell.z() + side.dz());
    }

    @Override
    public boolean equals(Object object) {
        return this == object || (object instanceof CellSet other && cells.equals(other.cells));
    }

    @Override
    public int hashCode() {
        return cells.hashCode();
    }

    @Override
    public String toString() {
        return "CellSet{size=" + cells.size() + "}";
    }
}
