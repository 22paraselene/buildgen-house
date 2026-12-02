package com.buildgen.world;

/** Outcome of the world-write stage. */
public record PlacementResult(
        boolean success,
        int placed,
        int rolledBack,
        int rollbackFailures,
        String message) {
    public static PlacementResult ok(int placed) {
        return new PlacementResult(true, placed, 0, 0, "已放置 " + placed + " 个方块");
    }

    public static PlacementResult failed(int placed, int rolledBack, int rollbackFailures, String message) {
        return new PlacementResult(false, placed, rolledBack, rollbackFailures, message);
    }
}