package com.buildgen.plan;

import com.buildgen.geom.Side;
import java.util.Objects;

/**
 * A planned no-door wall opening between a room and a corridor or stair room.
 *
 * <p>This is plan data only: the opening is one cell wide and two cells high,
 * starting at {@code wallCell.y()} (the floor level). No wall block is removed
 * and no door block exists yet; the block planner consumes the passage later.
 * The two room ids are kept sorted and immutable so equality and iteration are
 * stable. {@code axis} is the wall's crossing direction, not room order.</p>
 */
public record Passage(GridPos wallCell, Side axis, String roomA, String roomB) {
    /** Planned opening width in cells. */
    public static final int WIDTH = 1;
    /** Planned opening clear height in cells. */
    public static final int HEIGHT = 2;

    public Passage {
        Objects.requireNonNull(wallCell, "wallCell");
        Objects.requireNonNull(axis, "axis");
        Objects.requireNonNull(roomA, "roomA");
        Objects.requireNonNull(roomB, "roomB");
        if (roomA.isBlank() || roomB.isBlank()) {
            throw new IllegalArgumentException("passage room ids must not be blank");
        }
        if (roomA.equals(roomB)) {
            throw new IllegalArgumentException("a passage needs two different rooms: " + roomA);
        }
        if (Door.OUTSIDE.equals(roomA) || Door.OUTSIDE.equals(roomB)) {
            throw new IllegalArgumentException("a passage cannot open to the outside");
        }
        if (roomA.compareTo(roomB) > 0) {
            String swap = roomA;
            roomA = roomB;
            roomB = swap;
        }
    }

    /** Second cell of the two-cell-high opening. */
    public GridPos headCell() {
        return new GridPos(wallCell.x(), wallCell.y() + 1, wallCell.z());
    }

    /** Cell on the plus side of the wall. */
    public GridPos plusCell() {
        return wallCell.offset(axis.dx(), 0, axis.dz());
    }

    /** Cell on the minus side of the wall. */
    public GridPos minusCell() {
        return wallCell.offset(-axis.dx(), 0, -axis.dz());
    }

    /** True when {@code roomId} is one of the two connected rooms. */
    public boolean connects(String roomId) {
        return roomA.equals(roomId) || roomB.equals(roomId);
    }
}