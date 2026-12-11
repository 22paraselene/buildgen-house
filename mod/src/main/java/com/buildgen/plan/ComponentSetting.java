package com.buildgen.plan;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One component instance chosen by the building config: a registered component
 * id plus its string parameters. The block planner looks the implementation up
 * in {@link HouseComponents}; configuration can never describe new assembly
 * code, only pick from the registered set.
 */
public record ComponentSetting(String id, Map<String, String> parameters) {
    public ComponentSetting {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(parameters, "parameters");
        if (id.isBlank()) {
            throw new IllegalArgumentException("component id must not be blank");
        }
        parameters = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
    }

    public ComponentSetting(String id) {
        this(id, Map.of());
    }
}