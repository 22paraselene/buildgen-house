package com.buildgen.config;

import java.util.Objects;

/** Roof implementation id plus its gable-window policy. */
public record RoofConfig(String kind, GableWindowRule gableWindows) {
    public RoofConfig {
        if (kind == null || kind.isBlank()) {
            throw new ConfigException("roof kind must not be blank");
        }
        Objects.requireNonNull(gableWindows, "gableWindows");
    }

    public static RoofConfig defaults() {
        return new RoofConfig("default", GableWindowRule.disabled());
    }
}
