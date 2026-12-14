package com.buildgen.config;

import java.util.Objects;

/** Non-room placement rules shared by every room of a building. */
public record BuildingRules(UpperSupportConfig upperSupport) {
    public static final BuildingRules DEFAULT = new BuildingRules(UpperSupportConfig.DEFAULT);

    public BuildingRules {
        upperSupport = upperSupport == null ? UpperSupportConfig.DEFAULT : upperSupport;
        Objects.requireNonNull(upperSupport, "upperSupport");
    }
}
