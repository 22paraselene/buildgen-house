package com.buildgen.style;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One content slot a generated house needs filled. The built-in slots are the
 * stable structural contract; styles may additionally declare custom slots
 * (for example STONE, BRICKS or FLOORA) directly in {@code material.json}.
 * Slot names are case-insensitive and interned by name.
 */
public final class MaterialSlot {
    private static final Map<String, MaterialSlot> BY_NAME = new LinkedHashMap<>();

    public static final MaterialSlot FOUNDATION = of("FOUNDATION");
    public static final MaterialSlot FLOOR = of("FLOOR");
    public static final MaterialSlot WALL = of("WALL");
    public static final MaterialSlot CORNER_POST = of("CORNER_POST");
    public static final MaterialSlot ROOF_SURFACE = of("ROOF_SURFACE");
    public static final MaterialSlot ROOF_STAIRS = of("ROOF_STAIRS");
    public static final MaterialSlot ROOF_SLAB = of("ROOF_SLAB");
    public static final MaterialSlot ROOF_EAVE_STAIRS = of("ROOF_EAVE_STAIRS");
    public static final MaterialSlot ROOF_RIDGE_STAIRS = of("ROOF_RIDGE_STAIRS");
    public static final MaterialSlot ROOF_RIDGE_SLAB = of("ROOF_RIDGE_SLAB");
    public static final MaterialSlot ROOF_FLAT_SLAB = of("ROOF_FLAT_SLAB");
    public static final MaterialSlot ROOF_SEAM_BLOCK = of("ROOF_SEAM_BLOCK");
    public static final MaterialSlot GLASS = of("GLASS");
    public static final MaterialSlot DOOR = of("DOOR");
    public static final MaterialSlot STAIRS = of("STAIRS");
    public static final MaterialSlot SLAB = of("SLAB");
    public static final MaterialSlot LADDER = of("LADDER");
    public static final MaterialSlot ATTIC_TRIM = of("ATTIC_TRIM");
    public static final MaterialSlot FENCE = of("FENCE");
    public static final MaterialSlot GLASS_PANE = of("GLASS_PANE");
    public static final MaterialSlot VALLEY_MARKER = of("VALLEY_MARKER");
    public static final MaterialSlot CHIMNEY_BRICK = of("CHIMNEY_BRICK");
    public static final MaterialSlot CHIMNEY_FLOOR = of("CHIMNEY_FLOOR");
    public static final MaterialSlot CAMPFIRE = of("CAMPFIRE");
    public static final MaterialSlot HAY = of("HAY");
    public static final MaterialSlot CHIMNEY_STAIRS = of("CHIMNEY_STAIRS");
    public static final MaterialSlot CHIMNEY_SLAB = of("CHIMNEY_SLAB");

    private static final List<MaterialSlot> STANDARD = List.of(
            FOUNDATION, FLOOR, WALL, CORNER_POST,
            ROOF_SURFACE, ROOF_STAIRS, ROOF_SLAB, ROOF_EAVE_STAIRS,
            ROOF_RIDGE_STAIRS, ROOF_RIDGE_SLAB, ROOF_FLAT_SLAB, ROOF_SEAM_BLOCK,
            GLASS, DOOR, STAIRS, SLAB, LADDER, ATTIC_TRIM, FENCE, GLASS_PANE,
            VALLEY_MARKER, CHIMNEY_BRICK, CHIMNEY_FLOOR, CAMPFIRE, HAY,
            CHIMNEY_STAIRS, CHIMNEY_SLAB);
    private static final List<MaterialSlot> STANDARD_VIEW = Collections.unmodifiableList(STANDARD);

    private final String name;

    private MaterialSlot(String name) {
        this.name = name;
    }

    /** Returns the interned slot for a config key; new names become custom slots. */
    public static synchronized MaterialSlot of(String rawName) {
        Objects.requireNonNull(rawName, "material slot name");
        String name = rawName.trim().toUpperCase(Locale.ROOT);
        if (!name.matches("[A-Z][A-Z0-9_]*")) {
            throw new IllegalArgumentException(
                    "invalid material slot name '" + rawName + "'");
        }
        MaterialSlot existing = BY_NAME.get(name);
        if (existing != null) {
            return existing;
        }
        MaterialSlot created = new MaterialSlot(name);
        BY_NAME.put(name, created);
        return created;
    }

    /** Compatibility helper for callers that used the old enum API. */
    public static MaterialSlot valueOf(String name) {
        return of(name);
    }

    /** The built-in slots; custom slots are not listed here. */
    public static MaterialSlot[] values() {
        return STANDARD_VIEW.toArray(new MaterialSlot[0]);
    }

    public static List<MaterialSlot> standardSlots() {
        return STANDARD_VIEW;
    }

    public boolean isStandard() {
        return STANDARD.contains(this);
    }

    public String name() {
        return name;
    }

    /**
     * The slot this slot inherits when the style does not configure it.
     * Empty for required or custom slots.
     */
    public Optional<MaterialSlot> inheritFrom() {
        if (this == ROOF_EAVE_STAIRS || this == ROOF_RIDGE_STAIRS) {
            return Optional.of(ROOF_STAIRS);
        }
        if (this == ROOF_RIDGE_SLAB || this == ROOF_FLAT_SLAB) {
            return Optional.of(ROOF_SLAB);
        }
        if (this == ROOF_SEAM_BLOCK) {
            return Optional.of(ROOF_SURFACE);
        }
        return Optional.empty();
    }

    /** True for a roof region slot that may be omitted from a material config. */
    public boolean optional() {
        return inheritFrom().isPresent();
    }

    @Override
    public boolean equals(Object other) {
        return this == other;
    }

    @Override
    public int hashCode() {
        return name.hashCode();
    }

    @Override
    public String toString() {
        return name;
    }
}
