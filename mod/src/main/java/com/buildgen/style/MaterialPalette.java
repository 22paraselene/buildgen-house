package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import java.util.Objects;

/** Materials a style supplies for a generated house; every block is vanilla. */
public record MaterialPalette(
        BlockSpec foundation,
        BlockSpec floor,
        BlockSpec wall,
        BlockSpec cornerPost,
        BlockSpec roof,
        BlockSpec roofStairs,
        BlockSpec roofSlab,
        BlockSpec glass,
        BlockSpec door,
        BlockSpec stairs,
        BlockSpec slab,
        BlockSpec fence) {
    public MaterialPalette {
        Objects.requireNonNull(foundation, "foundation");
        Objects.requireNonNull(floor, "floor");
        Objects.requireNonNull(wall, "wall");
        Objects.requireNonNull(cornerPost, "cornerPost");
        Objects.requireNonNull(roof, "roof");
        Objects.requireNonNull(roofStairs, "roofStairs");
        Objects.requireNonNull(roofSlab, "roofSlab");
        Objects.requireNonNull(glass, "glass");
        Objects.requireNonNull(door, "door");
        Objects.requireNonNull(stairs, "stairs");
        Objects.requireNonNull(slab, "slab");
        Objects.requireNonNull(fence, "fence");
    }
}