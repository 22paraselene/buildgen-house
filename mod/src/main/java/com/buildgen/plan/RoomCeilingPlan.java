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
 * <p>The room rectangle is the only source of directions: the beam axis follows
 * the ring edge, and the hanging stair faces the rectangle center. Later carving
 * must not move these cells or re-derive their facing from the carved outline.</p>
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
        CellSet cap = expand(envelope);
        CellSet ring = boundary(cap);
        CellSet inset = cap.difference(ring);
        RectInt capBounds = cap.bounds().orElseThrow();
        CellSet corners = CellSet.builder().build();
        List<Beam> beams = new ArrayList<>();
        for (CellSet.Cell cell : ring) {
            boolean xEdge = cell.x() == capBounds.x0() || cell.x() == capBounds.x1() - 1;
            boolean zEdge = cell.z() == capBounds.z0() || cell.z() == capBounds.z1() - 1;
            if (xEdge && zEdge) {
                continue;
            }
            Direction axis = zEdge ? Direction.EAST : Direction.SOUTH;
            beams.add(new Beam(new Column(cell.x(), cell.z()), axis));
        }
        CellSet trim = CellSet.builder().build();
        Map<Column, Direction> facing = new HashMap<>();
        CellSet fill = CellSet.builder().build();
        if (inset.size() >= 5) {
            CellSet inner = boundary(inset);
            trim = inner;
            fill = inset.difference(inner);
            RectInt innerBounds = inset.bounds().orElseThrow();
            for (CellSet.Cell cell : inner) {
                boolean west = cell.x() == innerBounds.x0();
                boolean east = cell.x() == innerBounds.x1() - 1;
                boolean north = cell.z() == innerBounds.z0();
                boolean south = cell.z() == innerBounds.z1() - 1;
                // The stair faces the wall it touches. At an inner-ring corner
                // two walls meet; pick the x wall deterministically so the
                // corner block never flips by a center-vector tie.
                Direction local = west || east
                        ? (west ? Direction.EAST : Direction.WEST)
                        : (north ? Direction.SOUTH : Direction.NORTH);
                facing.put(new Column(cell.x(), cell.z()), local);
            }
        }
        return new RoomCeilingPlan(corners, beams, trim, facing, fill);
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

    private static CellSet expand(RectInt rect) {
        CellSet.Builder builder = CellSet.builder();
        for (int x = rect.x0() - 1; x <= rect.x1(); x++) {
            for (int z = rect.z0() - 1; z <= rect.z1(); z++) {
                builder.add(new RectInt(x, x + 1, z, z + 1));
            }
        }
        return builder.build();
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
