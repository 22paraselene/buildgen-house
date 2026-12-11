package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.Direction;

/**
 * The one eave pass every roof uses. It runs after the roof surfaces exist: an
 * eave is the next step of the surface it hangs from, so it needs the finished
 * heights, the free edges and, for the crossing rules, the other roof layers.
 *
 * <p>Main roof and 1F lower roof must both come through here; a rule that only
 * exists in one of them (a missing corner, a barge that sits one row high) is
 * the same bug twice.</p>
 */
final class RoofEaves {

    private RoofEaves() {
    }

    /**
     * Adds one eave row around every free side of {@code sources}. A low edge
     * drops one row; a rake edge stays on the surface row so the roof protrudes
     * along the slope instead of hanging below it. A wrapped L passes its cells
     * in {@code dropAllSides}: every free side of it drops.
     */
    static void addOutside(
            CellSet sources, CellSet walls, CellSet blocked, int eaveY,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, RoofPlan.RoofCell> underRoofs,
            Set<RoofPlan.Column> eaveCols, Set<RoofPlan.Column> dropAllSides,
            Set<RoofPlan.Column> tripwires) {
        for (CellSet.Cell cell : sources) {
            RoofPlan.RoofCell surface = cells.get(
                    new RoofPlan.Column(cell.x(), cell.z()));
            for (Direction side : Direction.Plane.HORIZONTAL) {
                int nx = cell.x() + side.getStepX();
                int nz = cell.z() + side.getStepZ();
                if (walls.contains(nx, nz) || blocked.contains(nx, nz)) {
                    continue;
                }
                RoofPlan.Column column = new RoofPlan.Column(nx, nz);
                boolean downslope = surface != null && surface.facing() != null
                        && side == surface.facing().getOpposite();
                if (dropAllSides.contains(new RoofPlan.Column(cell.x(), cell.z()))) {
                    downslope = true;
                }
                int y = surface == null ? eaveY
                        : surface.y() - (downslope ? 1 : 0);
                Direction facing = downslope || surface == null || surface.facing() == null
                        ? side.getOpposite()
                        : surface.facing();
                RoofPlan.RoofCell eaveCell = new RoofPlan.RoofCell(
                        y, RoofPlan.Role.EAVE, null, facing);
                if (cells.containsKey(column)) {
                    RoofPlan.RoofCell existing = cells.get(column);
                    boolean samePiece = existing.owner() != null && surface != null
                            && existing.owner() == surface.owner();
                    if (samePiece) {
                        continue;
                    }
                    if (existing.y() == y) {
                        if (existing.role() == RoofPlan.Role.RIDGE
                                && existing.facing() != null
                                && existing.owner() != null && surface != null
                                && surface.owner() != null
                                && existing.owner() != surface.owner()
                                && atRidgeAxisEnd(existing.owner(), column)
                                && isRidgeLineEnd(cells, column, existing)) {
                            // The eave line runs into the end of another piece's
                            // ridge stair: that end cell becomes the eave. An
                            // interior ridge cell and a facing-less ridge slab
                            // keep their shape.
                            cells.put(column, eaveCell);
                            eaveCols.add(column);
                            continue;
                        }
                        if (existing.role() == RoofPlan.Role.EAVE
                                && existing.facing() != null && facing != null
                                && existing.facing().getOpposite() == facing) {
                            // Rule 2: same cell, same row, opposite eaves. The
                            // cell becomes one full block and the row above a
                            // string, so the crossing never spawns mobs.
                            cells.put(column, new RoofPlan.RoofCell(
                                    y, RoofPlan.Role.SOLID, null, null));
                            tripwires.add(column);
                        }
                        continue;
                    }
                    if (existing.y() > y) {
                        // The other surface is above: the eave stays below it.
                        underRoofs.putIfAbsent(column, eaveCell);
                        continue;
                    }
                    boolean lowerEave = existing.role() == RoofPlan.Role.EAVE;
                    // A main-roof piece may hang a gable-end rake past a lower
                    // roof body. Its eave and any other lower body do not
                    // overwrite a slope or ridge stair: that would turn a roof
                    // cell into a second stair with a foreign facing.
                    boolean mainPiece = surface != null && surface.owner() != null;
                    boolean gableEnd = mainPiece
                            && isGableEndSide(surface.owner(), cell.x(), cell.z(), side);
                    if (!(lowerEave || gableEnd)) {
                        continue;
                    }
                    underRoofs.putIfAbsent(column, existing);
                    cells.put(column, eaveCell);
                    eaveCols.add(column);
                    continue;
                }
                eaveCols.add(column);
                cells.put(column, new RoofPlan.RoofCell(
                        y, RoofPlan.Role.EAVE, null, facing));
            }
        }
    }

    /**
     * Two eave rows meeting at a free corner leave the diagonal cell empty; a
     * gable or a merged roof reads as cut off there, so the corner takes the
     * lower of the two rows and that row's facing.
     */
    /** The column sits on the piece rect's end row along its ridge axis. */
    private static boolean atRidgeAxisEnd(RoofPlan.Piece piece, RoofPlan.Column column) {
        RectInt rect = piece.rect();
        return piece.ridgeAxis() == RoofPlan.RidgeAxis.X
                ? column.x() == rect.x0() || column.x() == rect.x1() - 1
                : column.z() == rect.z0() || column.z() == rect.z1() - 1;
    }

    /** The ridge stair sits at the end of its ridge line, not inside it. */
    private static boolean isRidgeLineEnd(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, RoofPlan.Column column,
            RoofPlan.RoofCell cell) {
        RoofPlan.Piece piece = cell.owner();
        boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
        RoofPlan.RoofCell back = cells.get(alongX
                ? new RoofPlan.Column(column.x() - 1, column.z())
                : new RoofPlan.Column(column.x(), column.z() - 1));
        RoofPlan.RoofCell forward = cells.get(alongX
                ? new RoofPlan.Column(column.x() + 1, column.z())
                : new RoofPlan.Column(column.x(), column.z() + 1));
        boolean a = back != null && back.owner() == piece
                && back.role() == RoofPlan.Role.RIDGE;
        boolean b = forward != null && forward.owner() == piece
                && forward.role() == RoofPlan.Role.RIDGE;
        return !(a && b);
    }

    /** The column lies on its piece's gable-end row for this outward side. */
    private static boolean isGableEndSide(
            RoofPlan.Piece piece, int x, int z, Direction side) {
        RectInt rect = piece.rect();
        boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
        if (alongX) {
            if (side.getAxis() != Direction.Axis.X) {
                return false;
            }
            return x == rect.x0() || x == rect.x1() - 1;
        }
        if (side.getAxis() != Direction.Axis.Z) {
            return false;
        }
        return z == rect.z0() || z == rect.z1() - 1;
    }

    static void addCorners(
            CellSet sources, CellSet walls, CellSet blocked,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Set<RoofPlan.Column> eaveCols) {
        Map<RoofPlan.Column, RoofPlan.RoofCell> eaves = new HashMap<>();
        for (RoofPlan.Column column : eaveCols) {
            eaves.put(column, cells.get(column));
        }
        List<Direction> sides = List.of(Direction.NORTH, Direction.EAST,
                Direction.SOUTH, Direction.WEST);
        for (CellSet.Cell cell : sources) {
            for (int i = 0; i < sides.size(); i++) {
                Direction a = sides.get(i);
                Direction b = sides.get((i + 1) % sides.size());
                RoofPlan.RoofCell first = eaves.get(new RoofPlan.Column(
                        cell.x() + a.getStepX(), cell.z() + a.getStepZ()));
                RoofPlan.RoofCell second = eaves.get(new RoofPlan.Column(
                        cell.x() + b.getStepX(), cell.z() + b.getStepZ()));
                if (first == null || second == null) {
                    continue;
                }
                int x = cell.x() + a.getStepX() + b.getStepX();
                int z = cell.z() + a.getStepZ() + b.getStepZ();
                if (sources.contains(x, z) || walls.contains(x, z)
                        || blocked.contains(x, z)) {
                    continue;
                }
                RoofPlan.Column corner = new RoofPlan.Column(x, z);
                if (cells.containsKey(corner)) {
                    continue;
                }
                RoofPlan.RoofCell lower = first.y() <= second.y() ? first : second;
                if (lower.facing() == null) {
                    // A solid seam has no facing: the corner takes the other
                    // eave's direction instead of hanging a faceless stair.
                    lower = first.facing() != null ? first : second;
                }
                if (lower.facing() == null) {
                    continue;
                }
                cells.put(corner, new RoofPlan.RoofCell(
                        lower.y(), RoofPlan.Role.EAVE, null, lower.facing()));
                eaveCols.add(corner);
            }
        }
    }
}