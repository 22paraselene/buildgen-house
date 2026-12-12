package com.buildgen.command;

import com.buildgen.config.BuildingConfig;
import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.style.StyleProfile;
import com.buildgen.style.StyleRegistry;
import java.util.Objects;

/**
 * What a generate command resolved to: one registered building config plus the
 * material style to use. The building id is the configuration identity; the
 * category is only the grouping label recorded on the plan. A style argument
 * overrides the building's default material package (an explicit choice, so a
 * prototype package may be named on purpose).
 */
public record BuildTarget(BuildingConfig config, StyleProfile style) {

    public BuildTarget {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(style, "style");
    }

    /**
     * Resolves a building id and an optional style id. Unknown ids fail with the
     * available lists so the player can correct the command without guessing.
     */
    public static BuildTarget resolve(String buildingId, String requestedStyleId) {
        Objects.requireNonNull(buildingId, "buildingId");
        if (buildingId.isBlank()) {
            throw new IllegalArgumentException("建筑 id 不能为空");
        }
        BuildingConfig config;
        try {
            config = BuildingBlueprintRegistry.configFor(buildingId);
        } catch (IllegalArgumentException unknownBuilding) {
            throw new IllegalArgumentException("未知建筑 '" + buildingId
                    + "'。可用建筑: " + String.join(", ", BuildingBlueprintRegistry.blueprintIds()));
        }
        String styleId = requestedStyleId == null || requestedStyleId.isBlank()
                ? config.styleId()
                : requestedStyleId;
        StyleProfile style = StyleRegistry.find(styleId).orElseThrow(
                () -> new IllegalArgumentException("未知风格 '" + styleId
                        + "'。可用风格: " + String.join(", ", StyleRegistry.ids())));
        return new BuildTarget(config, style);
    }

    public static BuildTarget resolve(String buildingId) {
        return resolve(buildingId, null);
    }

    public String blueprintId() {
        return config.id();
    }

    public String categoryId() {
        return config.category();
    }

    public String styleId() {
        return style.id();
    }
}