package com.buildgen.plan;

import com.buildgen.geom.Side;
import java.util.Objects;

/**
 * One planned door occupying a wall cell.
 *
 * <p>This stage is planar: {@code wallCell.y()} is the floor height and
 * {@link #headCell()} is the cell above it, so the planned opening is 1x2.
 * No wall block is carved and no door block is created yet.</p>
 *
 * <p>{@code roomA} is the parent side: {@code wallCell - axis}.
 * {@code roomB} is the child side: {@code wallCell + axis}. For an entry door
 * {@code roomB} is {@link #OUTSIDE}. Stair and corridor connections are
 * {@link Passage} openings, not doors.</p>
 */
public record Door(
        DoorKind kind,
        GridPos wallCell,
        String roomA,
        String roomB,
        Side axis,
        boolean exterior) {

    public static final String OUTSIDE = "$outside$";

    public Door {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(wallCell, "wallCell");
        Objects.requireNonNull(roomA, "roomA");
        Objects.requireNonNull(roomB, "roomB");
        Objects.requireNonNull(axis, "axis");
        if (roomA.isBlank() || roomB.isBlank()) {
            throw new IllegalArgumentException("door room ids must not be blank");
        }
        switch (kind) {
            case ENTRY -> {
                if (!exterior) {
                    throw new IllegalArgumentException("ENTRY door must be exterior");
                }
                if (!OUTSIDE.equals(roomB)) {
                    throw new IllegalArgumentException(
                            "ENTRY door roomB must be " + OUTSIDE + ": " + roomB);
                }
            }
            case ROOM -> {
                if (exterior) {
                    throw new IllegalArgumentException("ROOM door must not be exterior");
                }
                if (OUTSIDE.equals(roomA) || OUTSIDE.equals(roomB)) {
                    throw new IllegalArgumentException(
                            "ROOM door must connect two ordinary rooms: " + roomA + " -> " + roomB);
                }
            }
        }
    }

    /** Cell directly above the wall cell; the planned opening is one cell wide and two high. */
    public GridPos headCell() {
        return new GridPos(wallCell.x(), wallCell.y() + 1, wallCell.z());
    }

    /** Cell on the {@code roomB} side of the wall. */
    public GridPos childCell() {
        return wallCell.offset(axis.dx(), 0, axis.dz());
    }

    /** Cell on the {@code roomA} side of the wall. */
    public GridPos parentCell() {
        return wallCell.offset(-axis.dx(), 0, -axis.dz());
    }
}