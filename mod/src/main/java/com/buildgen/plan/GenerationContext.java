package com.buildgen.plan;

import com.buildgen.style.StyleProfile;
import java.util.Objects;
import net.minecraft.core.Direction;

/** Inputs shared by the category planner and the local-to-world compiler. */
public record GenerationContext(
        String categoryId,
        String styleId,
        long resolvedSeed,
        GridPos origin,
        Direction facing,
        StyleProfile style) {
    public GenerationContext {
        Objects.requireNonNull(categoryId, "categoryId");
        Objects.requireNonNull(styleId, "styleId");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(style, "style");
        if (!facing.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("facing must be horizontal: " + facing);
        }
    }

    public Orientation orientation() {
        return Orientation.of(facing);
    }
}