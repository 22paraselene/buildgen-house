package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import net.minecraft.core.Direction;

/**
 * Geometry of one roof: the footprint it covers, the per-column height field
 * and the gable/eave details.
 *
 * <p>This type contains no block states. {@link RoofGenerator} owns the
 * geometry, and {@link HouseBlockPlanner} owns placement, so changing the roof
 * material or the house orientation never changes the geometry.</p>
 *
 * <p>{@code wallTopY} is the last wall row. The slope foot therefore sits at
 * {@code wallTopY + 1}, while the outermost eave row is exactly
 * {@code wallTopY}; the eave is never one block above the wall top.</p>
 *
 * <p>The same height-field plan type is used for the 1F roof around the 2F body
 * and for the top roof. There are no independent gable pieces: a column has
 * exactly one top surface, so two surfaces can never meet in a seam.</p>
 */
public record RoofPlan(
        CellSet footprint,
        int wallTopY,
        Map<Column, RoofCell> cells,
        Map<Column, List<RoofCell>> extraCells,
        CellSet eaveCells,
        CellSet atticFloor,
        List<GableFill> gableFills,
        List<GableWindow> windows) {

    public RoofPlan {
        if (wallTopY < -2048) {
            throw new IllegalArgumentException("implausible wall top: " + wallTopY);
        }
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
        List<RoofCell> layers = new ArrayList<>();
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

    public enum Role {
        SLOPE,
        RIDGE,
        EAVE,
        GABLE_OVERHANG,
        RIDGE_OVERHANG
    }

    /** Final surface block for one column. */
    public record RoofCell(int y, Role role, Direction facing) {
    }
}