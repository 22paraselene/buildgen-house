package com.buildgen.config;

import java.util.Objects;

/** Non-room placement rules shared by every room of a building. */
public record BuildingRules(UpperSupportConfig upperSupport, LayoutConfig layout,
        BuildingConfig.SlabMode slabMode, ShackMode shackMode, boolean workDoor) {

    public enum ShackMode { ADAPTIVE, CORE }

    public BuildingRules(UpperSupportConfig upperSupport, LayoutConfig layout, BuildingConfig.SlabMode slabMode) {
        this(upperSupport, layout, slabMode, ShackMode.ADAPTIVE, false);
    }

    public BuildingRules(UpperSupportConfig upperSupport, LayoutConfig layout) {
        this(upperSupport, layout, BuildingConfig.SlabMode.CEILING);
    }

    public static final BuildingRules DEFAULT =
            new BuildingRules(UpperSupportConfig.DEFAULT, LayoutConfig.DEFAULT,
                    BuildingConfig.SlabMode.CEILING);

    public BuildingRules {
        upperSupport = upperSupport == null ? UpperSupportConfig.DEFAULT : upperSupport;
        layout = layout == null ? LayoutConfig.DEFAULT : layout;
        slabMode = slabMode == null ? BuildingConfig.SlabMode.CEILING : slabMode;
        Objects.requireNonNull(upperSupport, "upperSupport");
        Objects.requireNonNull(layout, "layout");
        Objects.requireNonNull(slabMode, "slabMode");
        Objects.requireNonNull(shackMode, "shackMode");
    }
}
