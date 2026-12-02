package com.buildgen.plan;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.Direction;

/**
 * Stair sub-region carried by B1. The stair room is a room of its own, open to
 * the living room across a wall-free shared edge: its clear cells never overlap
 * the host's, and both openings are open edges rather than doors. Both straight
 * openings share one long side; a spiral flight leaves through its landing strip
 * on the side the entry is on, because eight half treads wind one full turn.
 *
 * <p>A straight stair room is {@code 2 x (treads+4)} or its transpose: two cells
 * of standing room at each opening plus one tread per row, with the tread count
 * equal to the storey height (5..6) so one block per tread covers the rise. A
 * spiral stair room is a 3x3 ring around the newel plus a 2x3 landing strip, with
 * eight half treads and, on a six-row storey, one full straight tread. No tread
 * blocks are placed here; C1 turns this record into the flight.</p>
 */
public record StairReservation(
        StairKind kind,
        String hostRoomId,
        CellSet cells,
        BoundaryEdge entryDoorEdge,
        BoundaryEdge upperDoorEdge,
        Optional<TurnDirection> turnDirection,
        Optional<Orientation> ascentFacing,
        int treadCount) {

    public StairReservation {
        Objects.requireNonNull(kind, "kind");
        if (hostRoomId == null || hostRoomId.isBlank()) {
            throw new IllegalArgumentException("hostRoomId must not be blank");
        }
        Objects.requireNonNull(cells, "cells");
        Objects.requireNonNull(entryDoorEdge, "entryDoorEdge");
        Objects.requireNonNull(upperDoorEdge, "upperDoorEdge");
        Objects.requireNonNull(turnDirection, "turnDirection");
        Objects.requireNonNull(ascentFacing, "ascentFacing");
        if (cells.isEmpty() || !cells.isConnected()) {
            throw new IllegalArgumentException("stair room cells must be non-empty and connected");
        }
        requireInsideCells(cells, entryDoorEdge, "entryDoorEdge");
        requireInsideCells(cells, upperDoorEdge, "upperDoorEdge");

        if (kind == StairKind.STRAIGHT) {
            validateStraight(cells, entryDoorEdge, upperDoorEdge, turnDirection, ascentFacing, treadCount);
        } else {
            validateSpiral(cells, entryDoorEdge, upperDoorEdge, turnDirection, ascentFacing, treadCount);
        }
    }

    private static void requireInsideCells(
            CellSet cells, BoundaryEdge edge, String label) {
        if (!cells.contains(edge.x(), edge.z())) {
            throw new IllegalArgumentException(label + " cell must be inside the stair room");
        }
        if (cells.contains(edge.x() + edge.side().dx(), edge.z() + edge.side().dz())) {
            throw new IllegalArgumentException(
                    label + " must point out of the stair room: " + edge);
        }
    }

    private static void validateStraight(
            CellSet cells,
            BoundaryEdge entry,
            BoundaryEdge upper,
            Optional<TurnDirection> turn,
            Optional<Orientation> ascent,
            int treadCount) {
        if (turn.isPresent()) {
            throw new IllegalArgumentException("straight stair room cannot carry a turn direction");
        }
        if (ascent.isEmpty()) {
            throw new IllegalArgumentException("straight stair room needs an ascent facing");
        }
        if (treadCount < 5 || treadCount > 6) {
            throw new IllegalArgumentException(
                    "straight stair room needs 5..6 treads: " + treadCount);
        }
        RectInt bounds = cells.bounds().orElseThrow();
        int width = bounds.width();
        int height = bounds.height();
        if (!((width == treadCount + 4 && height == 2)
                || (width == 2 && height == treadCount + 4))) {
            throw new IllegalArgumentException(
                    "straight stair room must be 2x" + (treadCount + 4)
                            + " or its transpose: " + bounds);
        }
        if (cells.size() != width * height) {
            throw new IllegalArgumentException("straight stair room must be a full rectangle");
        }
        boolean horizontal = width > height;
        Side doorSide = entry.side();
        if (horizontal && doorSide != Side.NORTH && doorSide != Side.SOUTH) {
            throw new IllegalArgumentException(
                    "horizontal straight stair doors must sit on a long side: " + entry);
        }
        if (!horizontal && doorSide != Side.EAST && doorSide != Side.WEST) {
            throw new IllegalArgumentException(
                    "vertical straight stair doors must sit on a long side: " + entry);
        }
        int entryEnd;
        int exitEnd;
        if (horizontal) {
            entryEnd = entry.x() == bounds.x0() ? bounds.x0() : bounds.x1() - 1;
            if (entry.x() != entryEnd) {
                throw new IllegalArgumentException(
                        "straight entry door must sit on a short end: " + entry);
            }
            exitEnd = entryEnd == bounds.x0() ? bounds.x1() - 1 : bounds.x0();
            if (upper.x() != exitEnd || upper.z() != entry.z()) {
                throw new IllegalArgumentException(
                        "upper door must mirror the entry door at the other end: " + upper);
            }
            if (entry.z() != (doorSide == Side.NORTH ? bounds.z0() : bounds.z1() - 1)
                    || upper.side() != doorSide) {
                throw new IllegalArgumentException(
                        "both straight doors must share one long side: " + entry + " / " + upper);
            }
            Direction expected = entryEnd == bounds.x0() ? Direction.EAST : Direction.WEST;
            if (ascent.get().facing() != expected) {
                throw new IllegalArgumentException(
                        "straight ascent must run away from the entry door, expected " + expected
                                + " got " + ascent.get().facing());
            }
        } else {
            entryEnd = entry.z() == bounds.z0() ? bounds.z0() : bounds.z1() - 1;
            if (entry.z() != entryEnd) {
                throw new IllegalArgumentException(
                        "straight entry door must sit on a short end: " + entry);
            }
            exitEnd = entryEnd == bounds.z0() ? bounds.z1() - 1 : bounds.z0();
            if (upper.z() != exitEnd || upper.x() != entry.x()) {
                throw new IllegalArgumentException(
                        "upper door must mirror the entry door at the other end: " + upper);
            }
            if (entry.x() != (doorSide == Side.WEST ? bounds.x0() : bounds.x1() - 1)
                    || upper.side() != doorSide) {
                throw new IllegalArgumentException(
                        "both straight doors must share one long side: " + entry + " / " + upper);
            }
            Direction expected = entryEnd == bounds.z0() ? Direction.SOUTH : Direction.NORTH;
            if (ascent.get().facing() != expected) {
                throw new IllegalArgumentException(
                        "straight ascent must run away from the entry door, expected " + expected
                                + " got " + ascent.get().facing());
            }
        }
    }

    private static void validateSpiral(
            CellSet cells,
            BoundaryEdge entry,
            BoundaryEdge upper,
            Optional<TurnDirection> turn,
            Optional<Orientation> ascent,
            int treadCount) {
        if (ascent.isPresent()) {
            throw new IllegalArgumentException("spiral stair room cannot carry a single ascent facing");
        }
        if (turn.isEmpty()) {
            throw new IllegalArgumentException("spiral stair room needs a turn direction");
        }
        if (treadCount != 8 && treadCount != 9) {
            throw new IllegalArgumentException(
                    "spiral stair room winds eight half treads plus one straight step: " + treadCount);
        }
        RectInt well = StairFlightPlanner.spiralWell(cells);
        if (well == null) {
            throw new IllegalArgumentException(
                    "spiral stair room must be a 3x3 well with a 2x3 landing strip: "
                            + cells.bounds());
        }
        CellSet ring = StairFlightPlanner.ringOf(well);
        CellSet strip = cells.difference(ring);
        Side stripSide = StairFlightPlanner.spiralStripSide(well, cells);
        if (stripSide == null) {
            throw new IllegalArgumentException(
                    "spiral landing strip must sit on a single side of the well: " + cells.bounds());
        }
        if (entry.side() != stripSide || upper.side() != stripSide) {
            throw new IllegalArgumentException(
                    "spiral entry and upper doors share the landing side " + stripSide
                            + ": " + entry + " / " + upper);
        }
        requireOuterLandingCell(strip, well, entry, stripSide, "spiral entry");
        requireOuterLandingCell(strip, well, upper, stripSide, "spiral exit");
    }

    /** Both spiral edges leave the room through the outer row of the landing strip. */
    private static void requireOuterLandingCell(
            CellSet strip, RectInt well, BoundaryEdge edge, Side side, String label) {
        if (!strip.contains(edge.x(), edge.z())) {
            throw new IllegalArgumentException(label + " must sit on the landing strip: " + edge);
        }
        // The landing strip is two rows deep; its outer row is the row of the
        // strip bounds that faces the host room.
        RectInt landing = strip.bounds().orElseThrow(
                () -> new IllegalArgumentException(label + " has no landing strip: " + edge));
        boolean outer = switch (side) {
            case NORTH -> edge.z() == landing.z0();
            case SOUTH -> edge.z() == landing.z1() - 1;
            case WEST -> edge.x() == landing.x0();
            case EAST -> edge.x() == landing.x1() - 1;
        };
        if (!outer) {
            throw new IllegalArgumentException(label + " must sit on the outer landing row: " + edge);
        }
    }

    private static void requireOuterSide(RectInt bounds, BoundaryEdge edge, String label) {
        if (!outerSide(bounds, edge.x(), edge.z(), edge.side())) {
            throw new IllegalArgumentException(label + " is not on the requested outer side: " + edge);
        }
    }

    private static void requireOuterSide(
            RectInt bounds, RectInt cell, Side side, String label) {
        if (!outerSide(bounds, cell.x0(), cell.z0(), side)) {
            throw new IllegalArgumentException(label + " is not on the requested outer side: " + cell);
        }
    }

    private static boolean outerSide(RectInt bounds, int x, int z, Side side) {
        return switch (side) {
            case WEST -> x == bounds.x0();
            case EAST -> x == bounds.x1() - 1;
            case NORTH -> z == bounds.z0();
            case SOUTH -> z == bounds.z1() - 1;
        };
    }
}