package com.buildgen.style;

import java.util.Optional;

/**
 * One content slot a generated house needs filled. Slots are the contract
 * between a style and the block planner: adding a component that needs a new
 * material means adding a slot and a style rule, not a hardcoded block id in
 * the planner.
 *
 * <p>Roof slots are split into one required "body" group per block shape
 * ({@link #ROOF_SURFACE}, {@link #ROOF_STAIRS}, {@link #ROOF_SLAB}) and optional
 * region overrides. A region slot that a style does not configure inherits the
 * block of its {@link #inheritFrom()} parent, so a style can set one roof
 * material and only override the ridge, eave, flat cover or seam where it wants
 * a different look.</p>
 */
public enum MaterialSlot {
    FOUNDATION,
    FLOOR,
    WALL,
    CORNER_POST,
    /** Full roof block (valley/seam cells where a stair is not a valid shape). */
    ROOF_SURFACE,
    /** Roof stair shape: slopes, valleys, eaves and two-wide ridges. */
    ROOF_STAIRS,
    /** Roof bottom-slab shape: flat covers, one-wide ridge bodies and ends. */
    ROOF_SLAB,
    /** Optional: stairs on eave cells, including the deck eave ring. */
    ROOF_EAVE_STAIRS,
    /** Optional: stairs on a two-wide ridge body and its end overhangs. */
    ROOF_RIDGE_STAIRS,
    /** Optional: bottom slabs on a one-wide ridge and its end overhangs. */
    ROOF_RIDGE_SLAB,
    /** Optional: bottom slab of a flat roof fragment. */
    ROOF_FLAT_SLAB,
    /** Optional: full block where opposite eaves claim one cell (seam). */
    ROOF_SEAM_BLOCK,
    GLASS,
    DOOR,
    STAIRS,
    SLAB,
    /** Attic ladder block (a climbable ladder, never a stair). */
    LADDER,
    /** Attic ladder component trim; default style resolves it to stripped oak logs. */
    ATTIC_TRIM,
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
    CHIMNEY_SLAB;

    /**
     * The slot this slot inherits when the style does not configure it.
     * Empty for required slots.
     */
    public Optional<MaterialSlot> inheritFrom() {
        return switch (this) {
            case ROOF_EAVE_STAIRS, ROOF_RIDGE_STAIRS -> Optional.of(ROOF_STAIRS);
            case ROOF_RIDGE_SLAB, ROOF_FLAT_SLAB -> Optional.of(ROOF_SLAB);
            case ROOF_SEAM_BLOCK -> Optional.of(ROOF_SURFACE);
            default -> Optional.empty();
        };
    }

    /** True for a roof region slot that may be omitted from a material config. */
    public boolean optional() {
        return inheritFrom().isPresent();
    }
}
