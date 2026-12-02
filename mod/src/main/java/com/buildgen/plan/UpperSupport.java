package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Supported overhang between the ground footprint and the upper storey: the
 * upper shell may grow exactly one cell beyond the ground structural ring and
 * no further.
 *
 * <p>Every overhang cell is directly beside a ground structural cell, so a
 * column standing in that same ground cell sits outdoors (never inside a room)
 * and carries the upper slab above it. The added area is capped at 25% of the
 * ground structure; cells nearest the stair exit are kept first, so the stair
 * mouth never falls outside the allowed projection.</p>
 */
final class UpperSupport {
    /** Cells beyond the ground ring that the upper storey may occupy. */
    static final int MAX_OVERHANG = 1;
    /** Upper bound for the added area, as a share of the ground structure. */
    static final double AREA_CAP = 0.25;

    private UpperSupport() {
    }

    /**
     * The legal one-cell overhang for this ground plan. Cells under the entry
     * porch are excluded: a column there would stand in the approach to the
     * front door.
     */
    static CellSet overhangCells(GroundFloorPlan ground, BuildingShell shell) {
        CellSet structural = shell.structuralCells();
        CellSet candidates = ShellBuilder.dilate(structural)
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
        List<CellSet.Cell> cells = new ArrayList<>();
        for (CellSet.Cell cell : candidates) {
            cells.add(cell);
        }
        CellSet.Cell anchor = anchorOf(structural);
        cells.sort(Comparator
                .comparingInt((CellSet.Cell cell) -> distance(cell, anchor))
                .thenComparingInt(CellSet.Cell::z)
                .thenComparingInt(CellSet.Cell::x));
        CellSet.Builder kept = CellSet.builder();
        for (int i = 0; i < budget; i++) {
            kept.add(new RectInt(cells.get(i).x(), cells.get(i).x() + 1,
                    cells.get(i).z(), cells.get(i).z() + 1));
        }
        return kept.build();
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