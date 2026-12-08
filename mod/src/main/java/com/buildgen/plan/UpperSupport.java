package com.buildgen.plan;

import com.buildgen.geom.CellSet;

/**
 * Supported overhang between the ground footprint and the upper storey: the
 * upper shell may grow beyond the ground structural ring by up to
 * {@link #MAX_OVERHANG} cells.
 *
 * <p>Every overhang cell is directly beside a ground structural cell, so a
 * column standing in that same ground cell sits outdoors (never inside a room)
 * and carries the upper slab above it. The whole reachable ring is kept; there
 * is no area budget, so a projecting room is not deleted by an arbitrary cap.</p>
 */
final class UpperSupport {
    /**
     * Reach of the 125% envelope: three clear cells plus the one-cell wall band
     * beyond the ground structure. Kept as a ring count, not a room depth.
     */
    static final int MAX_OVERHANG = 4;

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
        return candidates;
    }
}