package com.buildgen.plan;

import com.buildgen.style.StyleProfile;
import java.util.Objects;
import net.minecraft.core.Direction;

/**
 * Inputs shared by the category planner and the local-to-world compiler. The
 * building config id selects the structure blueprint; {@code categoryId} stays
 * the grouping label the plan records, and {@code style} supplies the resolved
 * material rules (an explicit command choice or the building's default).
 */
public record GenerationContext(
        String blueprintId,
        String categoryId,
        String styleId,
        long resolvedSeed,
        GridPos origin,
        Direction facing,
        StyleProfile style) {

    public GenerationContext {
        Objects.requireNonNull(blueprintId, "blueprintId");
        Objects.requireNonNull(categoryId, "categoryId");
        Objects.requireNonNull(styleId, "styleId");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(style, "style");
        if (blueprintId.isBlank() || categoryId.isBlank() || styleId.isBlank()) {
            throw new IllegalArgumentException("context ids must not be blank");
        }
        if (!facing.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("facing must be horizontal: " + facing);
        }
    }

    /**
     * Compatibility constructor for callers that only know a category: the
     * category's default blueprint is selected. New code should pass the
     * blueprint id explicitly.
     */
    public GenerationContext(
            String categoryId,
            String styleId,
            long resolvedSeed,
            GridPos origin,
            Direction facing,
            StyleProfile style) {
        this(BuildingBlueprintRegistry.forCategory(categoryId).id(), categoryId, styleId,
                resolvedSeed, origin, facing, style);
    }

    public Orientation orientation() {
        return Orientation.of(facing);
    }
}