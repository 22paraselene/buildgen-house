package com.buildgen.config;

import java.util.Objects;

/** Non-room placement rules shared by every room of a building. */
public record BuildingRules(UpperSupportConfig upperSupport, LayoutConfig layout) {
    public static final BuildingRules DEFAULT =
            new BuildingRules(UpperSupportConfig.DEFAULT, LayoutConfig.DEFAULT);

    public BuildingRules {
        upperSupport = upperSupport == null ? UpperSupportConfig.DEFAULT : upperSupport;
        layout = layout == null ? LayoutConfig.DEFAULT : layout;
        Objects.requireNonNull(upperSupport, "upperSupport");
        Objects.requireNonNull(layout, "layout");
    }
}
