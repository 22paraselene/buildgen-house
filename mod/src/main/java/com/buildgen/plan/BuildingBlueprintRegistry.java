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

/** Registers expanded building configs by id and selects the first blueprint per category. */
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

    /** Category default for compatibility callers. Commands resolve the explicit building id via BuildTarget. */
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
        return java.util.Collections.unmodifiableMap(configs);
    }

    private static Map<String, BuildingBlueprint> blueprintsById() {
        Map<String, BuildingBlueprint> blueprints = new LinkedHashMap<>();
        for (BuildingConfig config : CONFIGS) {
            blueprints.put(config.id(), config.toBlueprint());
        }
        return java.util.Collections.unmodifiableMap(blueprints);
    }

    /** The first registered building of a category is its default. */
    private static Map<String, String> categories() {
        Map<String, String> categories = new LinkedHashMap<>();
        for (BuildingConfig config : CONFIGS) {
            categories.putIfAbsent(config.category(), config.id());
        }
        return java.util.Collections.unmodifiableMap(categories);
    }
}
