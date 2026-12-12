package com.buildgen.style;

/**
 * One content slot a generated house needs filled. Slots are the contract
 * between a style and the block planner: adding a component that needs a new
 * material means adding a slot and a style rule, not a hardcoded block id in
 * the planner.
 */
public enum MaterialSlot {
    FOUNDATION,
    FLOOR,
    WALL,
    CORNER_POST,
    ROOF_SURFACE,
    ROOF_STAIRS,
    ROOF_SLAB,
    GLASS,
    DOOR,
    STAIRS,
    SLAB,
    FENCE,
    GLASS_PANE,
    /** Thin marker block laid at eave valleys; not a structural material. */
    VALLEY_MARKER,
    /** Chimney body, hearth floor and the two decor blocks under the hearth. */
    CHIMNEY_BRICK,
    CHIMNEY_FLOOR,
    CAMPFIRE,
    HAY,
    CHIMNEY_STAIRS,
    CHIMNEY_SLAB
}