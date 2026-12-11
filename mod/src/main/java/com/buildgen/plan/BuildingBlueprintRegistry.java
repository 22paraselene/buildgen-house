package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Registered building blueprints and the category-to-blueprint mapping. Adding
 * a building function is one blueprint entry here plus, at most, new room
 * catalog rows; the category planner and generator stay unchanged.
 *
 * <p>The current residential category maps to the {@code house} blueprint. The
 * house numbers are the tuning that B1 shipped with: floors 50/40/10, size
 * 55/45 SMALL/MEDIUM, four required rooms, storage always attempted, dining and
 * study on every size, the second bedroom only on medium.</p>
 */
public final class BuildingBlueprintRegistry {
    public static final String HOUSE_ID = "house";
    private static final BuildingConfig HOUSE_CONFIG =
            ConfigLoader.loadBundledBuilding(HOUSE_ID);
    private static final BuildingBlueprint HOUSE = HOUSE_CONFIG.toBlueprint();
    private static final Map<String, BuildingBlueprint> BY_ID = Map.of(HOUSE_ID, HOUSE);
    private static final Map<String, String> CATEGORY_TO_BLUEPRINT = categories();

    private BuildingBlueprintRegistry() {
    }

    public static BuildingBlueprint defaultBlueprint() {
        return HOUSE;
    }

    public static BuildingBlueprint byId(String id) {
        Objects.requireNonNull(id, "id");
        BuildingBlueprint blueprint = BY_ID.get(id);
        if (blueprint == null) {
            throw new IllegalArgumentException("unknown building blueprint: " + id);
        }
        return blueprint;
    }

    /** The blueprint a command category generates; unknown categories fail loudly. */
    public static BuildingBlueprint forCategory(String categoryId) {
        Objects.requireNonNull(categoryId, "categoryId");
        String id = CATEGORY_TO_BLUEPRINT.get(categoryId);
        if (id == null) {
            throw new IllegalArgumentException("no building blueprint for category: " + categoryId);
        }
        return byId(id);
    }

    public static Set<String> blueprintIds() {
        return BY_ID.keySet();
    }

    /** The loaded structure config behind a registered blueprint. */
    public static BuildingConfig configFor(String blueprintId) {
        if (!HOUSE_ID.equals(blueprintId)) {
            throw new IllegalArgumentException("unknown building config: " + blueprintId);
        }
        return HOUSE_CONFIG;
    }

    private static Map<String, String> categories() {
        Map<String, String> categories = new LinkedHashMap<>();
        categories.put(HOUSE_CONFIG.category(), HOUSE_ID);
        return Map.copyOf(categories);
    }
}