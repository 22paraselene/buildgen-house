package com.buildgen.world;

/** Outcome of the world-write stage. */
public record PlacementResult(
        boolean success,
        int placed,
        int entitiesPlaced,
        int rolledBack,
        int rollbackFailures,
        String message) {
    /** Compatibility constructor for callers without entity counts. */
    public PlacementResult(
            boolean success,
            int placed,
            int rolledBack,
            int rollbackFailures,
            String message) {
        this(success, placed, 0, rolledBack, rollbackFailures, message);
    }

    public static PlacementResult ok(int placed) {
        return ok(placed, 0);
    }

    public static PlacementResult ok(int placed, int entitiesPlaced) {
        String text = entitiesPlaced > 0
                ? "已放置 " + placed + " 个方块，生成 " + entitiesPlaced + " 个生物"
                : "已放置 " + placed + " 个方块";
        return new PlacementResult(true, placed, entitiesPlaced, 0, 0, text);
    }

    public static PlacementResult failed(int placed, int rolledBack, int rollbackFailures, String message) {
        return new PlacementResult(false, placed, 0, rolledBack, rollbackFailures, message);
    }
}