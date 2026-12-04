package com.buildgen.style;

import com.buildgen.plan.BlockSpec;

/** Plains medieval palette; every block is vanilla. */
public final class PlainsStyleProfile implements StyleProfile {
    public static final String ID = "plains";

    private static final MaterialPalette PALETTE = new MaterialPalette(
            BlockSpec.of("minecraft:cobblestone"),
            BlockSpec.of("minecraft:oak_planks"),
            BlockSpec.of("minecraft:oak_planks"),
            BlockSpec.of("minecraft:oak_log"),
            BlockSpec.of("minecraft:spruce_planks"),
            BlockSpec.of("minecraft:spruce_stairs"),
            BlockSpec.of("minecraft:spruce_slab"),
            BlockSpec.of("minecraft:glass"),
            BlockSpec.of("minecraft:oak_door"),
            BlockSpec.of("minecraft:oak_stairs"),
            BlockSpec.of("minecraft:oak_slab"),
            BlockSpec.of("minecraft:oak_fence"));

    @Override
    public String id() {
        return ID;
    }

    @Override
    public MaterialPalette palette() {
        return PALETTE;
    }
}