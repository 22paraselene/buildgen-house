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
 * exists in one of them (a missing corner, an eave that sits one row high) is
 * the same bug twice.</p>
 */
final class RoofEaves {

    private RoofEaves() {
    }

    /**
     * Adds one eave row around every free side of {@code sources}. A low edge
     * drops one row; a slope edge (the eave a roof grows along its own pitch)
     * stays on the surface row so the roof protrudes along that pitch instead of
     * hanging below it. A wrapped L passes its cells
     * in {@code dropAllSides}: every free side of it drops. Only an eave row
     * that already exists when this pass starts may be an eave source; a generated
     * eave, ridge-end overhang or solid seam is output, not another roof face.
     */
    static void addOutside(
            CellSet sources, CellSet walls, CellSet blocked, int eaveY,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, RoofPlan.RoofCell> underRoofs,
            Set<RoofPlan.Column> eaveCols, Set<RoofPlan.Column> dropAllSides,
            Set<RoofPlan.Column> tripwires) {
        addOutside(sources, walls, blocked, eaveY, cells, underRoofs,
                new java.util.HashMap<>(), eaveCols, dropAllSides, tripwires);
    }

    static void addOutside(
            CellSet sources, CellSet walls, CellSet blocked, int eaveY,
            TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, RoofPlan.RoofCell> underRoofs,
            Map<RoofPlan.Column, RoofPlan.RoofCell> pendingLowerEaves,
            Set<RoofPlan.Column> eaveCols, Set<RoofPlan.Column> dropAllSides,
            Set<RoofPlan.Column> tripwires) {
        Map<RoofPlan.Column, RoofPlan.RoofCell> originalCells = new TreeMap<>(cells);
        for (CellSet.Cell cell : sources) {
            RoofPlan.Column sourceColumn = new RoofPlan.Column(cell.x(), cell.z());
            RoofPlan.RoofCell surface = cells.get(sourceColumn);
            RoofPlan.RoofCell original = originalCells.get(sourceColumn);
            if (surface != null && (surface.role() == RoofPlan.Role.EAVE
                    || surface.role() == RoofPlan.Role.SOLID
                    || surface.role() == RoofPlan.Role.RIDGE_OVERHANG)
                    && (original == null || original.role() != RoofPlan.Role.EAVE)) {
                continue;
            }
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
                boolean gableEnd = surface != null && surface.owner() != null
                        && isGableEndSide(surface.owner(), cell.x(), cell.z(), side);
                if (sources.contains(nx, nz)) {
                    // Over an occupied column only two cases keep the eave:
                    // two eaves overlapping (upper hangs above lower eave), and
                    // a slope-derived eave running onto a lower roof. A slope
                    // contact along the eave side gets nothing, otherwise every
                    // seam would grow an extra stair.
                    RoofPlan.RoofCell below = cells.get(column);
                    if (below == null || below.y() >= y) {
                        // Provisional lower layer under a higher surface.
                        // The caller keeps it only when the finished top layer
                        // is itself an eave; stacking beneath ordinary slopes
                        // or ridges would create fake eaves at every seam.
                        if (below != null && below.y() > y
                                && below.role() == RoofPlan.Role.EAVE) {
                            pendingLowerEaves.putIfAbsent(column,
                                    outsideCell(surface, y, facing, gableEnd));
                        }
                        continue;
                    }
                    boolean lowerEave = below.role() == RoofPlan.Role.EAVE;
                    // A slope-derived eave may run onto a lower roof surface;
                    // the design allows it, so it is never dropped. The eave of
                    // one roof running onto another roof's pitch is still an eave,
                    // not a separate decorative board.
                    if (!lowerEave && !gableEnd) {
                        continue;
                    }
                    if (gableEnd) {
                        // The eave over a lower roof is still the cap of the gable
                        // wall top: it stays on this piece's slope row and faces
                        // this piece's pitch. Placing it one row under the lower
                        // surface (the earlier "follow the covered slope" variant)
                        // buried it inside the wing roof, so it looked missing.
                        // The wall face below the cap is gable fill, not air.
                        y = surface.y();
                        facing = surface.facing() != null
                                ? surface.facing()
                                : side.getOpposite();
                    }
                }
                RoofPlan.RoofCell outside = outsideCell(surface, y, facing, gableEnd);
                if (cells.containsKey(column)) {
                    RoofPlan.RoofCell existing = cells.get(column);
                    if (existing.y() == y) {
                        if (outside.role() == RoofPlan.Role.RIDGE_OVERHANG
                                || existing.role() != RoofPlan.Role.EAVE) {
                            // Eave priority: when a roof block and an eave want
                            // the same cell, the eave's block wins.
                            cells.put(column, outside);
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
                    eaveCols.add(column);
                    if (existing.y() > y) {
                        underRoofs.putIfAbsent(column, outside);
                    } else {
                        underRoofs.putIfAbsent(column, existing);
                        cells.put(column, outside);
                    }
                    continue;
                }
                eaveCols.add(column);
                cells.put(column, outside);
            }
        }
    }

    /** The end of a one-width ridge continues as a slab, not an eave stair. */
    private static RoofPlan.RoofCell outsideCell(
            RoofPlan.RoofCell surface, int y, Direction facing, boolean gableEnd) {
        if (gableEnd && surface.role() == RoofPlan.Role.RIDGE
                && surface.owner().ridgeWidth() == 1) {
            return new RoofPlan.RoofCell(
                    y, RoofPlan.Role.RIDGE_OVERHANG, surface.owner(), null);
        }
        return new RoofPlan.RoofCell(y, RoofPlan.Role.EAVE, null, facing);
    }

    /**
     * A slope-following gable-end rake is a row of eaves whose heights step
     * along the pitch. Its outermost parallel run can be missing because the
     * primary pass stops generated eaves from acting as sources. Extend such a
     * row by one tangential cell with the same row height and facing; ordinary
     * perimeter eaves have no same-facing pitched neighbour and are untouched.
     */
    static void addOuterRakeEaves(TreeMap<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Set<RoofPlan.Column> eaveCols) {
        Map<RoofPlan.Column, RoofPlan.RoofCell> additions = new TreeMap<>();
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : List.copyOf(cells.entrySet())) {
            RoofPlan.Column column = entry.getKey();
            RoofPlan.RoofCell cell = entry.getValue();
            if (cell.role() != RoofPlan.Role.EAVE || cell.owner() != null || cell.facing() == null) {
                continue;
            }
            Direction.Axis pitch = cell.facing().getAxis();
            RoofPlan.RoofCell behind = cells.get(new RoofPlan.Column(
                    column.x() - cell.facing().getStepX(),
                    column.z() - cell.facing().getStepZ()));
            RoofPlan.RoofCell ahead = cells.get(new RoofPlan.Column(
                    column.x() + cell.facing().getStepX(),
                    column.z() + cell.facing().getStepZ()));
            boolean pitchedRow = behind != null && ahead != null
                    && behind.role() == RoofPlan.Role.EAVE && ahead.role() == RoofPlan.Role.EAVE
                    && behind.owner() == null && ahead.owner() == null
                    && behind.facing() == cell.facing() && ahead.facing() == cell.facing()
                    && behind.y() == cell.y() - 1 && ahead.y() == cell.y() + 1;
            RoofPlan.RoofCell ahead2 = cells.get(new RoofPlan.Column(
                    column.x() + 2 * cell.facing().getStepX(),
                    column.z() + 2 * cell.facing().getStepZ()));
            RoofPlan.RoofCell behind2 = cells.get(new RoofPlan.Column(
                    column.x() - 2 * cell.facing().getStepX(),
                    column.z() - 2 * cell.facing().getStepZ()));
            boolean longRun = ahead2 != null && ahead2.role() == RoofPlan.Role.EAVE
                    && ahead2.owner() == null && ahead2.facing() == cell.facing()
                    && ahead2.y() == cell.y() + 2
                    || behind2 != null && behind2.role() == RoofPlan.Role.EAVE
                    && behind2.owner() == null && behind2.facing() == cell.facing()
                    && behind2.y() == cell.y() - 2;
            pitchedRow = pitchedRow && longRun;
            if (!pitchedRow) continue;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                if (side.getAxis() == pitch) continue;
                RoofPlan.RoofCell along = cell;
                for (int step : new int[] {0, 1, -1, 2, -2}) {
                    int dx = cell.facing().getStepX() * step;
                    int dz = cell.facing().getStepZ() * step;
                    along = cells.get(new RoofPlan.Column(column.x() + dx, column.z() + dz));
                    if (along == null || along.role() != RoofPlan.Role.EAVE
                            || along.owner() != null || along.facing() != cell.facing()
                            || along.y() != cell.y() + step) {
                        continue;
                    }
                    RoofPlan.Column target = new RoofPlan.Column(
                            column.x() + dx + side.getStepX(),
                            column.z() + dz + side.getStepZ());
                    if (!cells.containsKey(target)) {
                        additions.putIfAbsent(target,
                                new RoofPlan.RoofCell(along.y(), along.role(), null, along.facing()));
                    }
                }
            }
        }
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> add : additions.entrySet()) {
            cells.putIfAbsent(add.getKey(), add.getValue());
            eaveCols.add(add.getKey());
        }
    }

    /**
     * A lower face can be hidden at its own source column, so the primary-surface
     * pass cannot derive that face's gable-end eave. Add only the missing lower
     * layer beneath a higher roof; the visible roof and same-row blocks stay as
     * they are. No existing lower layer is displaced and no other piece's attic
     * is occupied.
     */
    static void addLowerGableEnds(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, RoofPlan.RoofCell> underRoofs) {
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry
                : List.copyOf(underRoofs.entrySet())) {
            RoofPlan.Column source = entry.getKey();
            RoofPlan.RoofCell surface = entry.getValue();
            RoofPlan.Piece owner = surface.owner();
            if (owner == null || owner.leanShape() != RoofPlan.LeanShape.GABLE
                    || surface.role() == RoofPlan.Role.RIDGE_OVERHANG) {
                continue;
            }
            RectInt rect = owner.rect();
            for (Direction side : Direction.Plane.HORIZONTAL) {
                boolean outward = owner.ridgeAxis() == RoofPlan.RidgeAxis.X
                        ? source.x() == rect.x0() && side == Direction.WEST
                        || source.x() == rect.x1() - 1 && side == Direction.EAST
                        : source.z() == rect.z0() && side == Direction.NORTH
                        || source.z() == rect.z1() - 1 && side == Direction.SOUTH;
                if (!outward) {
                    continue;
                }
                RoofPlan.Column target = new RoofPlan.Column(
                        source.x() + side.getStepX(), source.z() + side.getStepZ());
                if (owner.domain().contains(target.x(), target.z())) {
                    continue;
                }
                RoofPlan.RoofCell top = cells.get(target);
                if (top == null || top.y() <= surface.y()
                        || top.owner() == owner || underRoofs.containsKey(target)) {
                    continue;
                }
                if (top.owner() != null && isStrictInterior(top.owner(), target)) {
                    // The other piece's gable has already closed this column's
                    // exterior; a lower eave here would sit inside its attic.
                    continue;
                }
                Direction facing = surface.facing() != null
                        ? surface.facing() : side.getOpposite();
                underRoofs.put(target, outsideCell(surface, surface.y(), facing, true));
            }
        }
    }

    private static boolean isStrictInterior(
            RoofPlan.Piece piece, RoofPlan.Column column) {
        RectInt rect = piece.rect();
        return column.x() > rect.x0() && column.x() < rect.x1() - 1
                && column.z() > rect.z0() && column.z() < rect.z1() - 1;
    }

    /**
     * Two eave rows meeting at a free corner leave the diagonal cell empty; a
     * gable or a merged roof reads as cut off there, so the corner takes the
     * lower of the two rows and that row's facing.
     */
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

    /**
     * At one XZ column, an eave one row above a slope may cross its pitch.
     * Only a 90/270-degree conflict rotates the lower stair to the eave facing;
     * its height, role and piece stay unchanged. Same/opposite facings, other
     * roles and separated rows keep their original geometry.
     */
    static void alignPerpendicularSlopeLayers(
            Map<RoofPlan.Column, RoofPlan.RoofCell> cells,
            Map<RoofPlan.Column, RoofPlan.RoofCell> underRoofs) {
        for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : underRoofs.entrySet()) {
            RoofPlan.RoofCell top = cells.get(entry.getKey());
            RoofPlan.RoofCell under = entry.getValue();
            if (top == null || top.role() != RoofPlan.Role.EAVE
                    || top.facing() == null || under.facing() == null
                    || top.y() != under.y() + 1
                    || (under.role() != RoofPlan.Role.SLOPE
                            && under.role() != RoofPlan.Role.VALLEY)
                    || top.facing().getAxis() == under.facing().getAxis()) {
                continue;
            }
            entry.setValue(new RoofPlan.RoofCell(
                    under.y(), under.role(), under.owner(), top.facing()));
        }
    }
}
