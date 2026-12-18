package com.buildgen.plan;

/** Resolves the actual block-light emission of one planned block state. */
@FunctionalInterface
public interface LightEmissionResolver {
    /** No light sources (planning-only tests and callers that do not need light fields). */
    LightEmissionResolver NONE = spec -> 0;

    int emission(BlockSpec spec);
}
