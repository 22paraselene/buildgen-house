package com.buildgen.plan;

import com.buildgen.config.ColorTable;
import com.buildgen.config.StateMappings;
import com.buildgen.style.BlockCatalog;
import com.buildgen.style.VanillaMaterialTags;
import java.util.Objects;

/**
 * Per-run lookup services injected into planning: block availability/tags for
 * token block selectors, the block-state mapping table and the block color
 * table. Tests and plain plan callers use the static vanilla defaults;
 * production injects the world-backed catalog and the bundled configuration.
 */
public record GenerationRuntime(
        BlockCatalog blocks,
        StateMappings stateMappings,
        ColorTable colors) {
    public GenerationRuntime {
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(stateMappings, "stateMappings");
        Objects.requireNonNull(colors, "colors");
    }

    /** Default runtime without a custom color table or state mapping. */
    public GenerationRuntime(BlockCatalog blocks, StateMappings stateMappings) {
        this(blocks, stateMappings, ColorTable.builtin());
    }

    public static GenerationRuntime defaults() {
        return new GenerationRuntime(VanillaMaterialTags.DEFAULT, StateMappings.EMPTY,
                ColorTable.builtin());
    }
}
