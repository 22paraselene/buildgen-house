package com.buildgen.plan;

/**
 * Vertical levels used by the house assembly.
 */
public record StoreyLevels(int floorY, int upperFloorY, int wallTopY, int ceilingY, int roofBaseY) {

    public static StoreyLevels singleStorey(int floorY, int storeyHeight) {
        int roofBaseY = floorY + storeyHeight;
        return new StoreyLevels(floorY, floorY, roofBaseY - 1, roofBaseY, roofBaseY);
    }

    public static StoreyLevels twoStorey(int floorY, int upperFloorY, int storeyHeight) {
        int roofBaseY = upperFloorY + storeyHeight;
        return new StoreyLevels(floorY, upperFloorY, roofBaseY - 1, upperFloorY, roofBaseY);
    }
}