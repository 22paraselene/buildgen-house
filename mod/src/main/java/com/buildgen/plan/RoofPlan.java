package com.buildgen.plan;

import com.buildgen.config.RoomRoofProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
 * {@code wallTopY + 1}, while the slope eave row is exactly
 * {@code wallTopY}. A flat fragment keeps its single roof layer at
 * {@code wallTopY + 1}; it never adds a second stair layer below.</p>
 */
public record RoofPlan(
        CellSet footprint,
        int wallTopY,
        List<Piece> pieces,
        Map<Column, RoofCell> cells,
        Map<Column, RoofCell> underRoofs,
        CellSet eaveCells,
        CellSet flatCovers,
        List<GableFill> gableFills,
        List<GableWindow> windows,
        CellSet tripwires,
        List<Backing> backing,
        List<Authored> authoredPieces) {

    /** Compatibility constructor for linear roofs without authored solid backing. */
    public RoofPlan(
            CellSet footprint, int wallTopY, List<Piece> pieces,
            Map<Column, RoofCell> cells, Map<Column, RoofCell> underRoofs,
            CellSet eaveCells, CellSet flatCovers, List<GableFill> gableFills,
            List<GableWindow> windows, CellSet tripwires) {
        this(footprint, wallTopY, pieces, cells, underRoofs, eaveCells, flatCovers,
                gableFills, windows, tripwires, List.of());
    }

    public RoofPlan(CellSet footprint, int wallTopY, List<Piece> pieces,
            Map<Column, RoofCell> cells, Map<Column, RoofCell> underRoofs,
            CellSet eaveCells, CellSet flatCovers, List<GableFill> gableFills,
            List<GableWindow> windows, CellSet tripwires, List<Backing> backing) {
        this(footprint, wallTopY, pieces, cells, underRoofs, eaveCells, flatCovers,
                gableFills, windows, tripwires, backing, List.of());
    }

    public RoofPlan {
        if (wallTopY < -2048) {
            throw new IllegalArgumentException("implausible wall top: " + wallTopY);
        }
        pieces = List.copyOf(pieces);
        cells = Collections.unmodifiableMap(new TreeMap<>(cells));
        underRoofs = Collections.unmodifiableMap(new TreeMap<>(underRoofs));
        gableFills = List.copyOf(gableFills);
        windows = List.copyOf(windows);
        Objects.requireNonNull(tripwires, "tripwires");
        backing = List.copyOf(Objects.requireNonNull(backing, "backing"));
        authoredPieces = List.copyOf(authoredPieces);
    }

    /** Single-authored-piece convenience retained for direct room plans. */
    public Authored authored() { return authoredPieces.isEmpty() ? null : authoredPieces.getFirst(); }

    /**
     * Roof surface layers at one column, highest first. A lower wing may stay
     * under a higher eave at a contact seam. Use authored cells for frame rows.
     */
    public List<RoofCell> layersAt(int x, int z) {
        RoofCell surface = cells.get(new Column(x, z));
        RoofCell under = underRoofs.get(new Column(x, z));
        if (surface == null) {
            return under == null ? List.of() : List.of(under);
        }
        return under == null ? List.of(surface) : List.of(surface, under);
    }

    public int baseY() {
        return wallTopY + 1;
    }

    public Optional<RoofCell> cellAt(int x, int z) {
        return Optional.ofNullable(cells.get(new Column(x, z)));
    }

    public Optional<RoofCell> underCellAt(int x, int z) {
        return Optional.ofNullable(underRoofs.get(new Column(x, z)));
    }

    /**
     * Lowest solid roof row at a column when looking upward from the interior.
     * Authored rows or legacy backing can extend below the visible surface.
     */
    public java.util.OptionalInt lowestSolidY(int x, int z) {
        Column key = new Column(x, z);
        if (!authoredPieces.isEmpty()) {
            return authoredPieces.stream().flatMap(piece -> piece.columns().getOrDefault(key, List.of()).stream())
                    .mapToInt(AuthoredCell::y).min();
        }
        RoofCell surface = cells.get(key);
        if (surface == null) {
            return java.util.OptionalInt.empty();
        }
        int lowest = surface.y();
        for (Backing solid : backing) {
            if (solid.column().equals(key)) {
                lowest = Math.min(lowest, solid.fromY());
            }
        }
        return java.util.OptionalInt.of(lowest);
    }

    /** Actual occupied rows per column; skipped rows between these cells remain empty. */
    public record Authored(String id, List<RoomPlan> rooms, RectInt frame, RectInt wallFrame, int baseY,
            RoomRoofProfile profile, List<String> sequence,
            Map<Column, List<AuthoredCell>> columns) {
        public Authored {
            rooms = List.copyOf(rooms);
            sequence = List.copyOf(sequence);
            TreeMap<Column, List<AuthoredCell>> copy = new TreeMap<>();
            columns.forEach((column, rows) -> copy.put(column, List.copyOf(rows)));
            columns = Collections.unmodifiableMap(copy);
        }

        public RoomPlan room() { return rooms.getFirst(); }
    }

    public record AuthoredCell(int y, char glyph) {}

    /** Inclusive vertical backing interval below a primary surface, relative to plan Y. */
    public record Backing(Column column, int fromY, int toY, Piece owner) {
        public Backing {
            Objects.requireNonNull(column, "column");
            Objects.requireNonNull(owner, "owner");
            if (fromY > toY) {
                throw new IllegalArgumentException("empty roof backing: " + fromY + ".." + toY);
            }
        }
    }

    public boolean covers(int x, int z) {
        RoofCell cell = cells.get(new Column(x, z));
        return cell != null && (!authoredPieces.isEmpty() || cell.y() >= baseY());
    }

    /**
     * One gable fill column, inclusive in Y. {@code cornerPost} marks the two
     * outer columns of the gable wall plane: they are structural corner posts,
     * not infill wall.
     */
    public record GableFill(Column column, int fromY, int toY, boolean cornerPost) {
        public GableFill(Column column, int fromY, int toY) {
            this(column, fromY, toY, false);
        }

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
        WING,
        LOWER
    }

    /**
     * Profile of a piece. GABLE is a plane sampled by perpendicular distance
     * from its ridge. THREE_WAY is a hipped lean-to: the central part of the
     * wall edge is the high ridge, and the roof drops one row per column
     * towards the far edge and both ends. The ridge is shortened by the same
     * slope at each end, and all three non-wall edges reach the base row.
     */
    public enum LeanShape {
        GABLE,
        THREE_WAY
    }

    public enum Role {
        SLOPE,
        RIDGE,
        VALLEY,
        EAVE,
        GABLE_OVERHANG,
        RIDGE_OVERHANG,
        FLAT_COVER,
        /** Top cell of an authored column; its actual state is in {@link Authored}. */
        AUTHORED,
        /** Two opposite eaves claim one cell at one row: a full block instead. */
        SOLID
    }

    /** Final surface block for one column. */
    public record RoofCell(int y, Role role, Piece owner, Direction facing) {
        boolean crosses(RoofCell other) {
            return other != null && y == other.y && owner != null && other.owner != null
                    && owner != other.owner && facing != null && other.facing != null
                    && facing.getAxis() != other.facing.getAxis();
        }
    }

    /**
     * One roof face. {@link #domain} is the columns this face may claim; a
     * relative wing may include the main rectangle and the higher plane wins
     * each overlap. {@link #leanShape} selects a perpendicular gable or the
     * three-way lean-to profile.
     */
    public record Piece(
            RectInt rect,
            RidgeAxis ridgeAxis,
            double ridgeLine,
            double halfSpan,
            int baseY,
            double pitch,
            PieceRole role,
            CellSet domain,
            LeanShape leanShape,
            int contactEnd) {

        /** No end of this piece is an internal contact; both gable ends close. */
        public static final int NO_CONTACT_END = Integer.MIN_VALUE;

        /** Plain gable plane; kept so existing callers stay source-compatible. */
        public Piece(
                RectInt rect,
                RidgeAxis ridgeAxis,
                double ridgeLine,
                double halfSpan,
                int baseY,
                double pitch,
                PieceRole role,
                CellSet domain) {
            this(rect, ridgeAxis, ridgeLine, halfSpan, baseY, pitch, role,
                    domain, LeanShape.GABLE, NO_CONTACT_END);
        }

        public Piece(
                RectInt rect,
                RidgeAxis ridgeAxis,
                double ridgeLine,
                double halfSpan,
                int baseY,
                double pitch,
                PieceRole role,
                CellSet domain,
                LeanShape leanShape) {
            this(rect, ridgeAxis, ridgeLine, halfSpan, baseY, pitch, role,
                    domain, leanShape, NO_CONTACT_END);
        }

        public Piece {
            if (halfSpan < 0 || pitch <= 0) {
                throw new IllegalArgumentException(
                    "invalid roof piece: rect=" + rect + " axis=" + ridgeAxis
                            + " ridgeLine=" + ridgeLine + " halfSpan=" + halfSpan
                            + " pitch=" + pitch);
            }
        }

        /** Marks the end that abuts another plane; its gable face is internal. */
        public Piece withContactEnd(int end) {
            return new Piece(rect, ridgeAxis, ridgeLine, halfSpan, baseY, pitch,
                    role, domain, leanShape, end);
        }

        public int ridgeY() {
            return baseY + (int) Math.floor(halfSpan * pitch + 1e-9);
        }

        /** Only for perpendicular stair claims at identical XYZ, never for stacked layers. */
        boolean precedesAtCrossing(Piece other) {
            if (ridgeY() != other.ridgeY()) return ridgeY() < other.ridgeY();
            // Use the same stable area/origin ordering as the input projections.
            if (rect.area() != other.rect.area()) return rect.area() > other.rect.area();
            if (rect.x0() != other.rect.x0()) return rect.x0() < other.rect.x0();
            if (rect.z0() != other.rect.z0()) return rect.z0() < other.rect.z0();
            if (rect.x1() != other.rect.x1()) return rect.x1() < other.rect.x1();
            return ridgeAxis.compareTo(other.ridgeAxis) < 0;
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

        public boolean isRidge(int x, int z) {
            if (leanShape == LeanShape.THREE_WAY) {
                return threeWayDistance(x, z) == 0;
            }
            int v = ridgeAxis == RidgeAxis.X ? z : x;
            return Math.abs(v - ridgeLine) <= 0.5 + 1e-9;
        }

        /** Perpendicular distance from the wall ridge to the far side. */
        public int wallDistance(int x, int z) {
            if (ridgeAxis == RidgeAxis.Z) {
                return ridgeLine <= rect.x0() + 1e-9
                        ? x - rect.x0() : rect.x1() - 1 - x;
            }
            return ridgeLine <= rect.z0() + 1e-9
                    ? z - rect.z0() : rect.z1() - 1 - z;
        }

        /** Distance to the nearer of the two end eaves along the ridge. */
        public int endDistance(int x, int z) {
            if (ridgeAxis == RidgeAxis.Z) {
                return Math.min(z - rect.z0(), rect.z1() - 1 - z);
            }
            return Math.min(x - rect.x0(), rect.x1() - 1 - x);
        }

        public int threeWayDistance(int x, int z) {
            int peak = (int) Math.floor(halfSpan * pitch + 1e-9);
            int outsideEnd = Math.max(0, peak - endDistance(x, z));
            return Math.max(wallDistance(x, z), outsideEnd);
        }
    }
}
