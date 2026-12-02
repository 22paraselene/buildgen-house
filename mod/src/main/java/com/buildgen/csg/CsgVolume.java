package com.buildgen.csg;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.Collection;
import java.util.Iterator;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.TreeSet;

/**
 * Immutable set of block cells with the two operations the room model needs:
 * {@link #union(CsgVolume)} and {@link #subtract(CsgVolume)}.
 *
 * <p>Iteration is fixed (y, then z, then x). The implementation stores cells,
 * not boxes, because a room solid is a union of wall-band boxes and a
 * subtraction hole is not a box; a box list here would grow overlapping
 * representations that cannot be compared.</p>
 */
public final class CsgVolume implements Iterable<CsgCell> {
    private final NavigableSet<CsgCell> cells;

    private CsgVolume(NavigableSet<CsgCell> cells) {
        this.cells = cells;
    }

    public static CsgVolume empty() {
        return new CsgVolume(new TreeSet<>());
    }

    public static CsgVolume of(CsgBox box) {
        Objects.requireNonNull(box, "box");
        Builder builder = builder();
        builder.add(box);
        return builder.build();
    }

    public static CsgVolume of(Collection<CsgCell> cells) {
        Objects.requireNonNull(cells, "cells");
        return new CsgVolume(new TreeSet<>(cells));
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final NavigableSet<CsgCell> cells = new TreeSet<>();

        private Builder() {
        }

        public Builder add(CsgBox box) {
            Objects.requireNonNull(box, "box");
            for (int y = box.y0(); y < box.y1(); y++) {
                for (int z = box.z0(); z < box.z1(); z++) {
                    for (int x = box.x0(); x < box.x1(); x++) {
                        cells.add(new CsgCell(x, y, z));
                    }
                }
            }
            return this;
        }

        public Builder add(CsgCell cell) {
            cells.add(Objects.requireNonNull(cell, "cell"));
            return this;
        }

        public CsgVolume build() {
            return new CsgVolume(new TreeSet<>(cells));
        }
    }

    public CsgVolume union(CsgVolume other) {
        Objects.requireNonNull(other, "other");
        TreeSet<CsgCell> next = new TreeSet<>(cells);
        next.addAll(other.cells);
        return new CsgVolume(next);
    }

    public CsgVolume subtract(CsgVolume other) {
        Objects.requireNonNull(other, "other");
        TreeSet<CsgCell> next = new TreeSet<>(cells);
        next.removeAll(other.cells);
        return new CsgVolume(next);
    }

    public CsgVolume intersection(CsgVolume other) {
        Objects.requireNonNull(other, "other");
        TreeSet<CsgCell> next = new TreeSet<>(cells);
        next.retainAll(other.cells);
        return new CsgVolume(next);
    }

    public boolean contains(int x, int y, int z) {
        return cells.contains(new CsgCell(x, y, z));
    }

    public int size() {
        return cells.size();
    }

    public boolean isEmpty() {
        return cells.isEmpty();
    }

    /** One height layer; the returned set keeps the plan's {@code (x, z)} order. */
    public CellSet sliceY(int y) {
        CellSet.Builder builder = CellSet.builder();
        for (CsgCell cell : cells) {
            if (cell.y() > y) {
                break;
            }
            if (cell.y() == y) {
                builder.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
        }
        return builder.build();
    }

    /** Shadow of the whole volume on the ground plane. */
    public CellSet xzProjection() {
        CellSet.Builder builder = CellSet.builder();
        for (CsgCell cell : cells) {
            builder.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
        }
        return builder.build();
    }

    @Override
    public Iterator<CsgCell> iterator() {
        return cells.iterator();
    }

    @Override
    public boolean equals(Object object) {
        return object instanceof CsgVolume other && cells.equals(other.cells);
    }

    @Override
    public int hashCode() {
        return cells.hashCode();
    }

    @Override
    public String toString() {
        return "CsgVolume[" + cells.size() + " cells]";
    }
}