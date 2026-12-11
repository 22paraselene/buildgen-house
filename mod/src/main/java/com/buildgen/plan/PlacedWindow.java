package com.buildgen.plan;

/**
 * A window the window planner actually placed: the wall column and the row of
 * its bottom pane. Components such as a sill read this instead of re-deriving
 * window positions from wall geometry.
 */
public record PlacedWindow(int x, int z, int bottomY) {
}