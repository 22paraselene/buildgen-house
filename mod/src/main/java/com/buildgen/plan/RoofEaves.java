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
                                && atRectRidgeEnd(existing.owner(), column)
                                && isRidgeEnd(cells, column, existing)) {
                            // The eave line runs into the *end* of a ridge: the
                            // end cell becomes the eave. An interior ridge cell
                            // keeps its stair, and a one-width ridge slab has no
                            // facing so it is never turned into a stair.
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
                    if (!lowerEave) {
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
    private static boolean atRectRidgeEnd(RoofPlan.Piece piece, RoofPlan.Column column) {
        RectInt rect = piece.rect();
        return piece.ridgeAxis() == RoofPlan.RidgeAxis.X
                ? column.x() == rect.x0() || column.x() == rect.x1() - 1
                : column.z() == rect.z0() || column.z() == rect.z1() - 1;
    }

    /** The ridge stair sits at the end of its ridge line, not inside it. */
    private static boolean isRidgeEnd(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells, RoofPlan.Column column,
            RoofPlan.RoofCell cell) {
        RoofPlan.Piece piece = cell.owner();
        if (piece == null) {
            return false;
        }
        boolean alongX = piece.ridgeAxis() == RoofPlan.RidgeAxis.X;
        RoofPlan.Column back = alongX
                ? new RoofPlan.Column(column.x() - 1, column.z())
                : new RoofPlan.Column(column.x(), column.z() - 1);
        RoofPlan.Column forward = alongX
                ? new RoofPlan.Column(column.x() + 1, column.z())
                : new RoofPlan.Column(column.x(), column.z() + 1);
        RoofPlan.RoofCell a = cells.get(back);
        RoofPlan.RoofCell b = cells.get(forward);
        boolean aRidge = a != null && a.owner() == piece
                && a.role() == RoofPlan.Role.RIDGE;
        boolean bRidge = b != null && b.owner() == piece
                && b.role() == RoofPlan.Role.RIDGE;
        return !(aRidge && bRidge);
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