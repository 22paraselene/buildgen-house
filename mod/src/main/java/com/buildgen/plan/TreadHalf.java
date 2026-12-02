package com.buildgen.plan;

/**
 * Half-block surface a tread will be built from. Straight treads use a facing
 * stair block (BOTTOM half); spiral corner treads use a top slab (TOP). The
 * block/material stage maps this to a real block state.
 */
public enum TreadHalf {
    FULL,
    TOP,
    BOTTOM
}