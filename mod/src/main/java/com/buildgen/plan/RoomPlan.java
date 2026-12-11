package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * One room's clear interior cells. The one-cell wall band is derived from the
 * room's envelope, so {@link #cells()} never contains wall cells.
 *
 * <p>{@link #envelopeCells()} dilates the clear cells by one 4-neighbour step:
 * every clear cell plus its north/east/south/west neighbours. Diagonals are
 * intentionally excluded; the wall band is a 4-connected complement, not a
 * filled bounding box.</p>
 *
 * <p>{@code reservedCells} are cells the room must keep free for later
 * fixtures or circulation; this stage only requires them to be a subset of
 * the room's clear cells. {@code doorIds} is an immutable snapshot.</p>
 *
 * <p>{@code cornerPostCells} are the four corner cells of the room's current
 * rectangle. {@link #withCells(CellSet)} rewrites them together with the
 * envelope and the ceiling: a neighbour's commit moves the room's wall lines,
 * and a post left at the creation corner would stand one cell outside the wall
 * it is supposed to fetch.</p>
 */
public record RoomPlan(
        String id,
        RoomSpec spec,
        boolean required,
        CellSet cells,
        CellSet reservedCells,
        Set<String> doorIds,
        CellSet cornerPostCells,
        Set<String> openRoomIds,
        RectInt envelope,
        RoomCeilingPlan ceilingPlan) {

    public RoomPlan {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("id must not be blank");
        }
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(cells, "cells");
        if (cells.isEmpty()) {
            throw new IllegalArgumentException("cells must not be empty");
        }
        Objects.requireNonNull(reservedCells, "reservedCells");
        if (!reservedCells.difference(cells).isEmpty()) {
            throw new IllegalArgumentException("reservedCells must be a subset of cells");
        }
        doorIds = Collections.unmodifiableSet(new LinkedHashSet<>(Objects.requireNonNull(doorIds, "doorIds")));
        Objects.requireNonNull(cornerPostCells, "cornerPostCells");
        openRoomIds = Collections.unmodifiableSet(
                new LinkedHashSet<>(Objects.requireNonNull(openRoomIds, "openRoomIds")));
        Objects.requireNonNull(envelope, "envelope");
        Objects.requireNonNull(ceilingPlan, "ceilingPlan");
        RectInt clearBounds = cells.bounds()
                .orElseThrow(() -> new IllegalArgumentException("cells must not be empty"));
        if (envelope.x0() > clearBounds.x0()
                || envelope.z0() > clearBounds.z0()
                || envelope.x1() < clearBounds.x1()
                || envelope.z1() < clearBounds.z1()) {
            throw new IllegalArgumentException("envelope must contain the clear cells");
        }
        if (openRoomIds.contains(id)) {
            throw new IllegalArgumentException("a room cannot be open to itself: " + id);
        }
    }

    /**
     * Creates a room whose envelope is the current clear-cell rectangle. This
     * is the constructor planners use; {@link #withCells} rewrites the
     * envelope when the room is carved or grown.
     */
    public RoomPlan(
            String id,
            RoomSpec spec,
            boolean required,
            CellSet cells,
            CellSet reservedCells,
            Set<String> doorIds,
            CellSet cornerPostCells,
            Set<String> openRoomIds) {
        this(id, spec, required, cells, reservedCells, doorIds, cornerPostCells,
                openRoomIds, cells.bounds().orElseThrow(),
                RoomCeilingPlan.of(cells));
    }

    public RoomPlan(
            String id,
            RoomSpec spec,
            boolean required,
            CellSet cells,
            CellSet reservedCells,
            Set<String> doorIds,
            CellSet cornerPostCells,
            Set<String> openRoomIds,
            RectInt envelope) {
        this(id, spec, required, cells, reservedCells, doorIds, cornerPostCells,
                openRoomIds, envelope, RoomCeilingPlan.of(cells));
    }

    /**
     * Creates a room and writes its four rectangle corner posts right away.
     * This is the constructor room planners use; the corner cells come from the
     * candidate rectangle as it exists at creation time.
     */
    public RoomPlan(
            String id,
            RoomSpec spec,
            boolean required,
            CellSet cells,
            CellSet reservedCells,
            Set<String> doorIds) {
        this(id, spec, required, cells, reservedCells, doorIds, cornerCellsOf(cells), Set.of());
    }

    /**
     * Creates a room whose wall band is omitted on the shared edge with
     * {@code openRoomIds}: the two rooms stay separate {@link RoomPlan}s but
     * touch cell-for-cell, so no wall cell exists between them. The open edge
     * carries no door; the door tree counts only the host room.
     */
    public RoomPlan(
            String id,
            RoomSpec spec,
            boolean required,
            CellSet cells,
            CellSet reservedCells,
            Set<String> doorIds,
            CellSet cornerPostCells) {
        this(id, spec, required, cells, reservedCells, doorIds, cornerPostCells, Set.of());
    }

    public int area() {
        return cells.size();
    }

    public Optional<RectInt> bounds() {
        return cells.bounds();
    }

    /**
     * The room's clear rectangle recorded at creation. Projections add the wall
     * band as one rectangle (the cube, design §2.4) and never carve it into an
     * L: a growth extends this rectangle, a carve does not shrink it.
     */
    public Optional<RectInt> envelopeBounds() {
        return Optional.of(envelope);
    }

    /**
     * Returns the clear cells plus every 4-neighbour cell. This is the room's
     * one-cell wall envelope; it is recomputed from {@link #cells()} and never
     * cached, so a plan remains immutable.
     */
    public CellSet envelopeCells() {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            builder.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                builder.add(new RectInt(x, x + 1, z, z + 1));
            }
        }
        return builder.build();
    }

    /**
     * Returns the four outer corner cells of the rectangle that bounds {@code cells}.
     *
     * <p>They are the diagonal cells just outside the rectangle:
     * {@code (x0-1,z0-1)}, {@code (x1,z0-1)}, {@code (x0-1,z1)}, {@code (x1,z1)}.
     * A corner post belongs on the outside edge where the two wall bands meet;
     * the clear-corner cells are the indoor floor and must stay walkable. Two
     * rooms sharing a wall can therefore share a post cell; the set deduplicates.
     */
    public static CellSet cornerCellsOf(CellSet cells) {
        Objects.requireNonNull(cells, "cells");
        RectInt bounds = cells.bounds()
                .orElseThrow(() -> new IllegalArgumentException("cells must not be empty"));
        int x0 = bounds.x0() - 1;
        int x1 = bounds.x1();
        int z0 = bounds.z0() - 1;
        int z1 = bounds.z1();
        CellSet.Builder builder = CellSet.builder();
        builder.add(new RectInt(x0, x0 + 1, z0, z0 + 1));
        builder.add(new RectInt(x1, x1 + 1, z0, z0 + 1));
        builder.add(new RectInt(x0, x0 + 1, z1, z1 + 1));
        builder.add(new RectInt(x1, x1 + 1, z1, z1 + 1));
        return builder.build();
    }

    /**
     * Returns a copy with a different clear-cell set. The projection cube may
     * grow with an extension but never shrinks to a carved L; the corner posts
     * and the ceiling follow the cells that exist now, so they stay on the walls
     * a carve left behind.
     */
    public RoomPlan withCells(CellSet newCells) {
        RectInt clear = newCells.bounds()
                .orElseThrow(() -> new IllegalArgumentException("cells must not be empty"));
        RectInt nextCube = new RectInt(
                Math.min(envelope.x0(), clear.x0()),
                Math.max(envelope.x1(), clear.x1()),
                Math.min(envelope.z0(), clear.z0()),
                Math.max(envelope.z1(), clear.z1()));
        return new RoomPlan(id, spec, required, newCells, reservedCells, doorIds,
                cornerCellsOf(newCells), openRoomIds, nextCube,
                RoomCeilingPlan.of(newCells));
    }

    /**
     * Returns a copy that is open to {@code otherId}: the shared edge carries no
     * wall and no door. The other room must declare this room in turn; a
     * {@link FloorPlan} rejects a one-sided open edge.
     */
    public RoomPlan withOpenRoom(String otherId) {
        Objects.requireNonNull(otherId, "otherId");
        if (openRoomIds.contains(otherId)) {
            return this;
        }
        Set<String> next = new java.util.LinkedHashSet<>(openRoomIds);
        next.add(otherId);
        return new RoomPlan(id, spec, required, cells, reservedCells, doorIds,
                cornerPostCells, next, envelope, ceilingPlan);
    }

    /** Returns a copy whose corner posts are written from this rectangle. */
    public RoomPlan withCornerPostsWritten() {
        CellSet corners = cornerCellsOf(cells);
        if (corners.equals(cornerPostCells)) {
            return this;
        }
        return new RoomPlan(id, spec, required, cells, reservedCells, doorIds,
                corners, openRoomIds, envelope, ceilingPlan);
    }
}