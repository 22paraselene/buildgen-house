package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.style.StylePack;
import com.buildgen.style.StylePackRegistry;
import java.util.LinkedHashMap;
import java.util.List;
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
    private static final List<BuildingConfig> CONFIGS =
            ConfigLoader.loadBundledBuildings();
    private static final Map<String, BuildingConfig> CONFIG_BY_ID = configsById();
    private static final Map<String, BuildingBlueprint> BY_ID = blueprintsById();
    private static final BuildingBlueprint DEFAULT = CONFIGS.isEmpty()
            ? null : BY_ID.get(CONFIGS.stream()
                    .filter(config -> "residential".equals(config.category()))
                    .findFirst().orElse(CONFIGS.get(0)).id());
    private static final Map<String, String> CATEGORY_TO_BLUEPRINT = categories();

    static {
        // Special-room references resolve against the building's own style pack;
        // loading never silently falls back to another package.
        for (BuildingConfig config : CONFIGS) {
            StylePack pack = StylePackRegistry.find(config.styleId())
                    .orElseThrow(() -> new ConfigException("building '" + config.id()
                            + "' references unknown style pack '" + config.styleId() + "'"));
            ConfigLoader.validateSpecialRoomReferences(pack, config);
        }
    }

    private BuildingBlueprintRegistry() {
    }

    public static BuildingBlueprint defaultBlueprint() {
        if (DEFAULT == null) {
            throw new ConfigException("no bundled building config found");
        }
        return DEFAULT;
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
        BuildingConfig config = CONFIG_BY_ID.get(blueprintId);
        if (config == null) {
            throw new IllegalArgumentException("unknown building config: " + blueprintId);
        }
        return config;
    }

    private static Map<String, BuildingConfig> configsById() {
        Map<String, BuildingConfig> configs = new LinkedHashMap<>();
        for (BuildingConfig config : CONFIGS) {
            if (configs.put(config.id(), config) != null) {
                throw new IllegalStateException("duplicate building config: " + config.id());
            }
        }
        return Map.copyOf(configs);
    }

    private static Map<String, BuildingBlueprint> blueprintsById() {
        Map<String, BuildingBlueprint> blueprints = new LinkedHashMap<>();
        for (BuildingConfig config : CONFIGS) {
            blueprints.put(config.id(), config.toBlueprint());
        }
        return Map.copyOf(blueprints);
    }

    /** The first registered building of a category is its default. */
    private static Map<String, String> categories() {
        Map<String, String> categories = new LinkedHashMap<>();
        for (BuildingConfig config : CONFIGS) {
            categories.putIfAbsent(config.category(), config.id());
        }
        return Map.copyOf(categories);
    }
}
