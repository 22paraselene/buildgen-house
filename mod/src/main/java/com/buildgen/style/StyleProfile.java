package com.buildgen.style;

/**
 * A style supplies materials (and, later, component implementations such as
 * roof or terrace grammar). Generation code reads the profile instead of
 * branching on a style id.
 *
 * <p>{@link #prototype()} marks the sample style the project uses for testing:
 * it is pinned to concrete blocks so the sample houses stay stable, and it must
 * not take part in biome-driven style selection.</p>
 */
public interface StyleProfile {
    String id();

    /** True for the fixed sample style used by tests; biome selection ignores it. */
    default boolean prototype() {
        return false;
    }

    MaterialRules materials();

    /**
     * Allowed vanilla wood types for this style. An omitted/empty list means
     * oak only; material list slots filter wood-bearing candidates by the
     * chosen type (one type per building), and fallback templates with
     * {@code {wood}} expand to the slot role's wood. Literal material
     * fallbacks are not remapped. Independent of the color whitelist.
     */
    default java.util.List<String> woods() {
        return com.buildgen.config.WoodTypes.DEFAULT_WOODS;
    }
}
