package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;
import net.minecraft.core.Direction;

/**
 * Geometry of the top roof: the cleaned footprint, the few gable pieces, the
 * per-column height field and the gable/eave details.
 *
 * <p>This type contains no block states. {@link RoofGenerator} owns the
 * geometry, and {@link HouseBlockPlanner} owns placement, so changing the roof
 * material or the house orientation never changes the geometry.</p>
 *
 * <p>{@code wallTopY} is the last wall row. The slope foot therefore sits at
 * {@code wallTopY + 1}, while the outermost eave row is exactly
 * {@code wallTopY}; the eave is never one block above the wall top.</p>
 */
public record RoofPlan(
        CellSet footprint,
        int wallTopY,
        List<Piece> pieces,
        Map<Column, RoofCell> cells,
        Map<Column, List<RoofCell>> extraCells,
        CellSet eaveCells,
        CellSet flatEaveCells,
        CellSet flatCovers,
        CellSet atticFloor,
        List<GableFill> gableFills,
        List<GableWindow> windows) {

    public RoofPlan {
        if (wallTopY < -2048) {
            throw new IllegalArgumentException("implausible wall top: " + wallTopY);
        }
        pieces = List.copyOf(pieces);
        cells = Collections.unmodifiableMap(new TreeMap<>(cells));
        TreeMap<Column, List<RoofCell>> copied = new TreeMap<>();
        for (Map.Entry<Column, List<RoofCell>> entry : extraCells.entrySet()) {
            copied.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        extraCells = Collections.unmodifiableMap(copied);
        gableFills = List.copyOf(gableFills);
        windows = List.copyOf(windows);
    }

    /**
     * All roof layers at one column: the highest surface first, then visible
     * lower eaves. {@link #cells} stays the authoritative top surface.
     */
    public List<RoofCell> layersAt(int x, int z) {
        Column column = new Column(x, z);
        List<RoofCell> layers = new java.util.ArrayList<>();
        RoofCell surface = cells.get(column);
        if (surface != null) {
            layers.add(surface);
        }
        List<RoofCell> extra = extraCells.get(column);
        if (extra != null) {
            layers.addAll(extra);
        }
        return List.copyOf(layers);
    }

    public int baseY() {
        return wallTopY + 1;
    }

    public Optional<RoofCell> cellAt(int x, int z) {
        return Optional.ofNullable(cells.get(new Column(x, z)));
    }

    public boolean covers(int x, int z) {
        RoofCell cell = cells.get(new Column(x, z));
        return cell != null && cell.y() >= baseY();
    }

    /** Whether a gable-fill cell at this column and row is replaced by a window. */
    public boolean isWindow(Column column, int y) {
        return windowAt(column, y).isPresent();
    }

    /** The gable window replacing this fill cell, if any. */
    public Optional<GableWindow> windowAt(Column column, int y) {
        for (GableWindow window : windows) {
            if (window.fromY() <= y && y < window.fromY() + window.height()
                    && window.cells().contains(column)) {
                return Optional.of(window);
            }
        }
        return Optional.empty();
    }

    /** Original projection columns that have no legal roof at or above the base. */
    public CellSet coverageHoles() {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : footprint) {
            if (!covers(cell.x(), cell.z())) {
                builder.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
            }
        }
        return builder.build();
    }

    /** One gable fill column, inclusive in Y. */
    public record GableFill(Column column, int fromY, int toY) {
        public GableFill {
            if (fromY > toY) {
                throw new IllegalArgumentException("empty gable fill: " + fromY + ".." + toY);
            }
        }
    }

    /** A centred, deterministic window cut into one exterior gable end. */
    public record GableWindow(
            List<Column> cells, int fromY, int height, RidgeAxis wallAxis) {
        public GableWindow {
            cells = List.copyOf(cells);
            if (cells.isEmpty()) {
                throw new IllegalArgumentException("empty gable window");
            }
            if (wallAxis == null) {
                throw new IllegalArgumentException("gable window needs a wall axis");
            }
            if (fromY < -2048 || height < 1) {
                throw new IllegalArgumentException("invalid gable window: " + fromY + "+" + height);
            }
        }
    }

    /** Horizontal column key, ordered by x then z. */
    public record Column(int x, int z) implements Comparable<Column> {
        @Override
        public int compareTo(Column other) {
            int byX = Integer.compare(x, other.x());
            return byX != 0 ? byX : Integer.compare(z, other.z());
        }
    }

    public enum RidgeAxis {
        X,
        Z
    }

    public enum PieceRole {
        MAIN,
        WING
    }

    public enum Role {
        SLOPE,
        RIDGE,
        VALLEY,
        EAVE,
        GABLE_OVERHANG,
        RIDGE_OVERHANG,
        FLAT_COVER
    }

    /** Final surface block for one column. */
    public record RoofCell(int y, Role role, Piece owner, Direction facing) {
    }

    /**
     * One gable roof. The height function is defined only on {@link #domain};
     * the domain is the rectangle plus slope-side eaves and, for a wing, the
     * extension into the main roof up to (not past) the main ridge.
     */
    public record Piece(
            RectInt rect,
            RidgeAxis ridgeAxis,
            double ridgeLine,
            double halfSpan,
            int baseY,
            double pitch,
            PieceRole role,
            CellSet domain) {

        public Piece {
            if (halfSpan < 0 || pitch <= 0) {
                throw new IllegalArgumentException(
                    "invalid roof piece: rect=" + rect + " axis=" + ridgeAxis
                            + " ridgeLine=" + ridgeLine + " halfSpan=" + halfSpan
                            + " pitch=" + pitch);
            }
        }

        public int ridgeY() {
            return baseY + (int) Math.floor(halfSpan * pitch + 1e-9);
        }

        /**
         * Number of ridge columns: two for an even perpendicular width, one for
         * an odd width. This parity drives the ridge block shape in placement.
         */
        public int ridgeWidth() {
            int perpendicular = ridgeAxis == RidgeAxis.X
                    ? rect.z1() - rect.z0() : rect.x1() - rect.x0();
            return perpendicular % 2 == 0 ? 2 : 1;
        }

        public OptionalInt heightAt(int x, int z) {
            if (!domain.contains(x, z)) {
                return OptionalInt.empty();
            }
            int v = ridgeAxis == RidgeAxis.X ? z : x;
            double distance = Math.abs(v - ridgeLine);
            if (distance > halfSpan + 1.0 + 1e-9) {
                return OptionalInt.empty();
            }
            return OptionalInt.of(baseY + (int) Math.floor((halfSpan - distance) * pitch + 1e-9));
        }

        public boolean isRidge(int x, int z) {
            int v = ridgeAxis == RidgeAxis.X ? z : x;
            return Math.abs(v - ridgeLine) <= 0.5 + 1e-9;
        }

        /** Stairs ascend toward the ridge, so their low side meets the eave. */
        public Direction slopeFacing(int x, int z) {
            if (ridgeAxis == RidgeAxis.X) {
                return z < ridgeLine ? Direction.SOUTH : Direction.NORTH;
            }
            return x < ridgeLine ? Direction.EAST : Direction.WEST;
        }
    }
}