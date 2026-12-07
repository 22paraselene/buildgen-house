package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Supported overhang between the ground footprint and the upper storey: the
 * upper shell may grow beyond the ground structural ring by up to
 * {@link #MAX_OVERHANG} cells, capped at {@link #AREA_CAP} of the ground
 * structure.
 *
 * <p>Every overhang cell is directly beside a ground structural cell, so a
 * column standing in that same ground cell sits outdoors (never inside a room)
 * and carries the upper slab above it. The added area is capped at 25% of the
 * ground structure; cells nearest the stair exit are kept first, so the stair
 * mouth never falls outside the allowed projection.</p>
 */
final class UpperSupport {
    /**
     * Reach of the 125% envelope: three clear cells plus the one-cell wall band
     * beyond the ground structure. Kept as a ring count, not a room depth.
     */
    static final int MAX_OVERHANG = 4;
    /** Upper bound for the added area, as a share of the ground structure. */
    static final double AREA_CAP = 0.25;
    /** Deepest strip the planner tries to keep for a projecting room. */
    static final int BAY_DEPTH = 4;

    private UpperSupport() {
    }

    /**
     * The legal one-cell overhang for this ground plan. Cells under the entry
     * porch are excluded: a column there would stand in the approach to the
     * front door.
     */
    static CellSet overhangCells(GroundFloorPlan ground, BuildingShell shell) {
        CellSet structural = shell.structuralCells();
        CellSet reachable = structural;
        for (int i = 0; i < MAX_OVERHANG; i++) {
            reachable = reachable.union(ShellBuilder.dilate(reachable));
        }
        CellSet candidates = reachable
                .difference(structural)
                .intersection(shell.site())
                .difference(ground.entryLanding());
        if (candidates.isEmpty()) {
            return candidates;
        }
        int budget = (int) Math.ceil(structural.size() * AREA_CAP);
        if (candidates.size() <= budget) {
            return candidates;
        }
        // A room that projects three cells needs a three-deep bay, not just a
        // uniform one-cell ring. Reserve the bay first and spend the rest of the
        // 25% budget on the cells nearest the stair exit.
        CellSet bay = bayCells(ground.rootSeed(), structural, candidates, budget);
        CellSet.Builder kept = CellSet.builder();
        for (CellSet.Cell cell : bay) {
            kept.add(new RectInt(cell.x(), cell.x() + 1, cell.z(), cell.z() + 1));
        }
        int remaining = budget - bay.size();
        if (remaining <= 0) {
            return kept.build();
        }
        CellSet remainingCandidates = candidates.difference(bay);
        List<CellSet.Cell> cells = new ArrayList<>();
        for (CellSet.Cell cell : remainingCandidates) {
            cells.add(cell);
        }
        CellSet.Cell anchor = anchorOf(structural);
        cells.sort(Comparator
                .comparingInt((CellSet.Cell cell) -> distance(cell, anchor))
                .thenComparingInt(CellSet.Cell::z)
                .thenComparingInt(CellSet.Cell::x));
        for (int i = 0; i < Math.min(remaining, cells.size()); i++) {
            kept.add(new RectInt(cells.get(i).x(), cells.get(i).x() + 1,
                    cells.get(i).z(), cells.get(i).z() + 1));
        }
        return kept.build();
    }

    /**
     * A deterministic three-deep bay on one side of the footprint. The bay is
     * carved from the same 25% area budget: length is limited so the strip does
     * not consume the whole extension, and a side without a three-cell run is
     * skipped.
     */
    private static CellSet bayCells(long rootSeed, CellSet structural,
            CellSet candidates, int budget) {
        RectInt bounds = structural.bounds().orElseThrow();
        int maxLength = Math.min(8, budget / BAY_DEPTH);
        if (maxLength < 2) {
            return CellSet.builder().build();
        }
        long choice = SeedResolver.derive(rootSeed, "upper.projection.bay");
        int rotation = (int) Long.remainderUnsigned(choice, 4L);
        CellSet best = CellSet.builder().build();
        for (int side = 0; side < 4; side++) {
            int dir = (side + rotation) & 3;
            CellSet strip = sideStrip(structural, bounds, candidates, dir, maxLength);
            if (strip.size() > best.size()) {
                best = strip;
            }
        }
        return best;
    }

    private static CellSet sideStrip(CellSet structural, RectInt bounds,
            CellSet candidates, int dir, int maxLength) {
        int x0 = bounds.x0();
        int x1 = bounds.x1();
        int z0 = bounds.z0();
        int z1 = bounds.z1();
        int alongStart;
        int alongEnd;
        int fixed;
        boolean alongX;
        int dx = 0;
        int dz = 0;
        switch (dir) {
            case 0 -> { // north
                alongStart = x0; alongEnd = x1; fixed = z0; alongX = true; dz = -1;
            }
            case 1 -> { // east
                alongStart = z0; alongEnd = z1; fixed = x1; alongX = false; dx = 1;
            }
            case 2 -> { // south
                alongStart = x0; alongEnd = x1; fixed = z1; alongX = true; dz = 1;
            }
            default -> { // west
                alongStart = z0; alongEnd = z1; fixed = x0; alongX = false; dx = -1;
            }
        }
        CellSet best = CellSet.builder().build();
        for (int start = alongStart; start < alongEnd; start++) {
            CellSet.Builder strip = CellSet.builder();
            int length = 0;
            for (int i = 0; i < maxLength && start + i < alongEnd; i++) {
                boolean complete = true;
                for (int depth = 1; depth <= BAY_DEPTH; depth++) {
                    int x = alongX ? start + i : fixed + dx * depth;
                    int z = alongX ? fixed + dz * depth : start + i;
                    if (!candidates.contains(x, z)) {
                        complete = false;
                        break;
                    }
                    strip.add(new RectInt(x, x + 1, z, z + 1));
                }
                if (!complete) {
                    break;
                }
                length++;
            }
            CellSet built = strip.build();
            if (length >= 2 && built.size() > best.size()) {
                best = built;
            }
        }
        return best;
    }

    private static CellSet.Cell anchorOf(CellSet structural) {
        RectInt bounds = structural.bounds().orElseThrow();
        return new CellSet.Cell(
                (bounds.x0() + bounds.x1()) / 2, (bounds.z0() + bounds.z1()) / 2);
    }

    private static int distance(CellSet.Cell cell, CellSet.Cell anchor) {
        return Math.abs(cell.x() - anchor.x()) + Math.abs(cell.z() - anchor.z());
    }
}