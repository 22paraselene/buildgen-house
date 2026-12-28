package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.config.RoomStructureRef;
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
 * projection and ceiling so all three use the same current wall lines.</p>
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
        RoomCeilingPlan ceilingPlan,
        String configRoomId,
        int copyIndex,
        RoomStructureRef roomStructure,
        CellSet openAirCells,
        boolean wholeShapeCorners) {

    /** Compatibility constructor for rooms without a template-authored floor opening. */
    public RoomPlan(
            String id, RoomSpec spec, boolean required, CellSet cells,
            CellSet reservedCells, Set<String> doorIds, CellSet cornerPostCells,
            Set<String> openRoomIds, RoomCeilingPlan ceilingPlan,
            String configRoomId, int copyIndex, RoomStructureRef roomStructure) {
        this(id, spec, required, cells, reservedCells, doorIds, cornerPostCells,
                openRoomIds, ceilingPlan, configRoomId, copyIndex, roomStructure, CellSet.of(), false);
    }

    public RoomPlan(
            String id, RoomSpec spec, boolean required, CellSet cells,
            CellSet reservedCells, Set<String> doorIds, CellSet cornerPostCells,
            Set<String> openRoomIds, RoomCeilingPlan ceilingPlan,
            String configRoomId, int copyIndex, RoomStructureRef roomStructure,
            CellSet openAirCells) {
        this(id, spec, required, cells, reservedCells, doorIds, cornerPostCells,
                openRoomIds, ceilingPlan, configRoomId, copyIndex, roomStructure, openAirCells, false);
    }

    public RoomPlan(
            String id, RoomSpec spec, boolean required, CellSet cells,
            CellSet reservedCells, Set<String> doorIds, CellSet cornerPostCells,
            Set<String> openRoomIds, RoomCeilingPlan ceilingPlan,
            String configRoomId, int copyIndex) {
        this(id, spec, required, cells, reservedCells, doorIds, cornerPostCells,
                openRoomIds, ceilingPlan, configRoomId, copyIndex, null);
    }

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
        Objects.requireNonNull(ceilingPlan, "ceilingPlan");
        if (configRoomId == null || configRoomId.isBlank()) {
            throw new IllegalArgumentException("configRoomId must not be blank");
        }
        if (copyIndex < 0) {
            throw new IllegalArgumentException("copyIndex must be >= 0");
        }
        if (openRoomIds.contains(id)) {
            throw new IllegalArgumentException("a room cannot be open to itself: " + id);
        }
        openAirCells = openAirCells == null ? CellSet.of() : openAirCells;
        RectInt projection = cells.bounds().orElseThrow().expand(1);
        if (!openAirCells.difference(CellSet.of(projection)).isEmpty()) {
            throw new IllegalArgumentException("openAirCells must stay inside the room projection: " + id);
        }
    }

    /**
     * Creates a room whose projection follows its current clear-cell rectangle.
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
                openRoomIds, RoomCeilingPlan.of(cells), id, 0);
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
        this(id, spec, required, cells, reservedCells, doorIds, cornerCellsOf(cells),
                Set.of(), RoomCeilingPlan.of(cells), id, 0);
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
        this(id, spec, required, cells, reservedCells, doorIds, cornerPostCells,
                Set.of(), RoomCeilingPlan.of(cells), id, 0);
    }

    /** Creates a room that carries its building-config identity. */
    public RoomPlan(
            String id,
            RoomSpec spec,
            boolean required,
            CellSet cells,
            CellSet reservedCells,
            Set<String> doorIds,
            String configRoomId,
            int copyIndex) {
        this(id, spec, required, cells, reservedCells, doorIds, cornerCellsOf(cells),
                Set.of(), RoomCeilingPlan.of(cells), configRoomId, copyIndex);
    }

    public int area() {
        return cells.size();
    }

    public Optional<RectInt> bounds() {
        return cells.bounds();
    }

    /**
     * The current room cube: its corner-aligned clear rectangle plus one wall
     * cell on every side. L/T clear cells still use their full bounding
     * rectangle, never the four-neighbour wall envelope.
     */
    public RectInt projectionCube() {
        return cells.bounds().orElseThrow().expand(1);
    }

    /**
     * Returns the clear cells plus every 4-neighbour cell. This is the room's
     * one-cell wall envelope; it is recomputed from {@link #cells()} and never
     * cached, so a plan remains immutable.
     */
    public CellSet envelopeCells() {
        return cells.dilate4();
    }

    /**
     * Returns the four outer corner cells of the rectangle that bounds {@code cells}.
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

    /** Every convex outer corner of the whole polyomino outline. */
    public static CellSet convexCornerCellsOf(CellSet cells) {
        Objects.requireNonNull(cells, "cells");
        if (cells.isEmpty()) {
            throw new IllegalArgumentException("cells must not be empty");
        }
        CellSet owned = cells.dilate4();
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            for (int dx : new int[]{-1, 1}) {
                for (int dz : new int[]{-1, 1}) {
                    int x = cell.x() + dx;
                    int z = cell.z() + dz;
                    if (owned.contains(x, z)) {
                        continue;
                    }
                    if (!cells.contains(cell.x() + dx, cell.z())
                            && !cells.contains(cell.x(), cell.z() + dz)) {
                        builder.add(new RectInt(x, x + 1, z, z + 1));
                    }
                }
            }
        }
        return builder.build();
    }

    /**
     * Returns a copy whose projection, corner posts and ceiling all follow the
     * new clear-cell rectangle.
     */
    public RoomPlan withCells(CellSet newCells) {
        return new RoomPlan(id, spec, required, newCells, reservedCells, doorIds,
                wholeShapeCorners ? convexCornerCellsOf(newCells) : cornerCellsOf(newCells),
                openRoomIds, RoomCeilingPlan.of(newCells),
                configRoomId, copyIndex, roomStructure, CellSet.of(), wholeShapeCorners);
    }

    /** Marks the merged-corridor living room as owning all convex corners of its whole shape. */
    public RoomPlan withWholeShapeCorners() {
        return new RoomPlan(id, spec, required, cells, reservedCells, doorIds,
                convexCornerCellsOf(cells), openRoomIds, RoomCeilingPlan.of(cells),
                configRoomId, copyIndex, roomStructure, openAirCells, true);
    }

    /** Keeps additional owned cells (for example spliced corridor cells) from later bites. */
    public RoomPlan withReservedCells(CellSet nextReservedCells) {
        return new RoomPlan(id, spec, required, cells, nextReservedCells, doorIds,
                cornerPostCells, openRoomIds, RoomCeilingPlan.of(cells),
                configRoomId, copyIndex, roomStructure, openAirCells, wholeShapeCorners);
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
                cornerPostCells, next, ceilingPlan, configRoomId, copyIndex, roomStructure,
                openAirCells, wholeShapeCorners);
    }

    /** Returns a copy whose corner posts are written from this rectangle. */
    public RoomPlan withCornerPostsWritten() {
        CellSet corners = wholeShapeCorners ? convexCornerCellsOf(cells) : cornerCellsOf(cells);
        if (corners.equals(cornerPostCells)) {
            return this;
        }
        return new RoomPlan(id, spec, required, cells, reservedCells, doorIds,
                corners, openRoomIds, ceilingPlan, configRoomId, copyIndex, roomStructure,
                openAirCells, wholeShapeCorners);
    }

    /** Returns a copy with template-authored AIR cells kept as the upper floor opening. */
    public RoomPlan withOpenAirCells(CellSet nextOpenAirCells) {
        Objects.requireNonNull(nextOpenAirCells, "nextOpenAirCells");
        return new RoomPlan(id, spec, required, cells, reservedCells, doorIds,
                cornerPostCells, openRoomIds, ceilingPlan, configRoomId, copyIndex,
                roomStructure, nextOpenAirCells, wholeShapeCorners);
    }
}
