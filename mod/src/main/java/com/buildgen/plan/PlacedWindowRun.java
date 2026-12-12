package com.buildgen.plan;

import com.buildgen.geom.Side;

/**
 * One window run the window planner actually placed: the starting wall column,
 * the run axis, the pane width and the row of its bottom pane. A component such
 * as a sill reads the run so its own width and end pieces can follow the window
 * instead of guessing.
 */
public record PlacedWindowRun(
        int startX,
        int startZ,
        boolean alongX,
        int width,
        int bottomY,
        Side outside) {

    public PlacedWindowRun {
        if (width < 1) {
            throw new IllegalArgumentException("window width must be >= 1: " + width);
        }
        if (outside == null) {
            throw new IllegalArgumentException("window run needs an outside side");
        }
    }

    /** Column {@code index} of the run, in plan coordinates. */
    public int columnX(int index) {
        if (index < 0 || index >= width) {
            throw new IllegalArgumentException("index outside run: " + index);
        }
        return alongX ? startX + index : startX;
    }

    public int columnZ(int index) {
        if (index < 0 || index >= width) {
            throw new IllegalArgumentException("index outside run: " + index);
        }
        return alongX ? startZ : startZ + index;
    }
}