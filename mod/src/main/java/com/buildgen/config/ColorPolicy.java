package com.buildgen.config;

import java.util.List;

/**
 * Runtime color choice used while resolving token block selectors. One policy
 * lives per generation run: it holds the whole-house color budget and the
 * per-component/furniture group colors.
 */
public interface ColorPolicy {
    /** Color of one block id, or null when the block is not color-classified. */
    ColorTable.Color colorOf(String blockId);

    /**
     * Chooses (or reuses) one color for a family inside the current component or
     * furniture group. {@code optionColors} are the family's colors present
     * among the token's available options; {@code seed} is deterministic for the
     * token. Returns null when no allowed color can be used, so the token
     * degrades to uncolored options or its fallback.
     */
    String useFamily(String family, List<String> optionColors, long seed);

    /**
     * Preferred wood type for block-selector wood fallbacks: the first allowed
     * wood in the style whitelist (oak by default). Kept separate from the
     * color whitelist and never counted toward {@code maxColors}.
     */
    default String preferredWood() {
        return "oak";
    }

    /** True when the style wood whitelist allows this wood type. */
    default boolean allowsWood(String wood) {
        return "oak".equals(wood);
    }
}
