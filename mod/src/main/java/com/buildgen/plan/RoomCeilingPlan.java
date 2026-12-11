package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Ceiling geometry created together with the room's initial cube.
 *
 * <p>The room's current clear cells are the only source: the beam ring hugs the
 * wall band, the remainder of the room is the slab, and the inner trim faces
 * away from the wall it touches. {@link RoomPlan#withCells} rebuilds the plan
 * whenever a commit moves the room's edges.</p>
 */
public record RoomCeilingPlan(
        CellSet cornerPosts,
        List<Beam> beams,
        CellSet trim,
        Map<Column, Direction> trimFacing,
        CellSet fill) {

    public RoomCeilingPlan {
        Objects.requireNonNull(cornerPosts, "cornerPosts");
        beams = List.copyOf(Objects.requireNonNull(beams, "beams"));
        Objects.requireNonNull(trim, "trim");
        trimFacing = Map.copyOf(Objects.requireNonNull(trimFacing, "trimFacing"));
        Objects.requireNonNull(fill, "fill");
    }

    public record Column(int x, int z) {
    }

    /** The beam runs along the edge; the direction names that edge axis. */
    public record Beam(Column column, Direction axis) {
    }

    public static RoomCeilingPlan of(RectInt envelope) {
        Objects.requireNonNull(envelope, "envelope");
        return of(CellSet.of(envelope));
    }

    /**
     * Ceiling for the room's current clear cells. A room is carved and grown
     * while neighbours commit, so the cap must follow the cells that exist now:
     * deriving it once from the creation rectangle left beams and trim over
     * columns that were no longer part of the room.
     */
    public static RoomCeilingPlan of(CellSet cells) {
        Objects.requireNonNull(cells, "cells");
        CellSet.Builder beamCells = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            for (Direction side : Direction.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (!cells.contains(x, z)) {
                    beamCells.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
        }
        CellSet beamsSet = beamCells.build();
        List<Beam> beams = new ArrayList<>();
        for (CellSet.Cell cell : beamsSet) {
            // The beam lies on the wall band and runs along the edge: the side
            // that has a clear neighbour tells which edge it belongs to.
            Direction axis = cells.contains(cell.x(), cell.z() + 1)
                    || cells.contains(cell.x(), cell.z() - 1)
                    ? Direction.EAST : Direction.SOUTH;
            beams.add(new Beam(new Column(cell.x(), cell.z()), axis));
        }
        CellSet trim = CellSet.builder().build();
        Map<Column, Direction> facing = new HashMap<>();
        CellSet fill = CellSet.builder().build();
        if (cells.size() >= 5) {
            CellSet inner = boundary(cells);
            trim = inner;
            fill = cells.difference(inner);
            for (CellSet.Cell cell : inner) {
                // The stair faces away from the wall it touches. At a corner
                // two walls meet; pick the x wall deterministically so the
                // corner block never flips by a center-vector tie.
                Direction local = !cells.contains(cell.x() - 1, cell.z())
                        ? Direction.EAST
                        : !cells.contains(cell.x() + 1, cell.z())
                        ? Direction.WEST
                        : !cells.contains(cell.x(), cell.z() - 1)
                        ? Direction.SOUTH : Direction.NORTH;
                facing.put(new Column(cell.x(), cell.z()), local);
            }
        }
        return new RoomCeilingPlan(CellSet.of(), beams, trim, facing, fill);
    }

    /** Direction is declared here to keep the plan independent of Minecraft types. */
    public enum Direction {
        NORTH(0, -1), SOUTH(0, 1), WEST(-1, 0), EAST(1, 0);

        private final int dx;
        private final int dz;

        Direction(int dx, int dz) {
            this.dx = dx;
            this.dz = dz;
        }

        public int dx() {
            return dx;
        }

        public int dz() {
            return dz;
        }
    }

    private static CellSet boundary(CellSet cells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : cells) {
            boolean edge = !cells.contains(cell.x() + 1, cell.z())
                    || !cells.contains(cell.x() - 1, cell.z())
                    || !cells.contains(cell.x(), cell.z() + 1)
                    || !cells.contains(cell.x(), cell.z() - 1);
            if (edge) {
                builder.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
        }
        return builder.build();
    }
}
