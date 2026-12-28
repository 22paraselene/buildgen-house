package com.buildgen.config;

import java.util.List;
import java.util.Objects;

/** Non-room placement rules shared by every room of a building. */
public record BuildingRules(UpperSupportConfig upperSupport, LayoutConfig layout,
        BuildingConfig.SlabMode slabMode, ShackMode shackMode, boolean workDoor,
        String shackStructure, List<String> shackFurniture, boolean shackExteriorDoor,
        ShackSize shackSize) {

    public enum ShackMode { ADAPTIVE, CORE }
    public enum ShackSize { STANDARD, COMPACT }

    public BuildingRules(UpperSupportConfig upperSupport, LayoutConfig layout, BuildingConfig.SlabMode slabMode) {
        this(upperSupport, layout, slabMode, ShackMode.ADAPTIVE, false);
    }

    public BuildingRules(UpperSupportConfig upperSupport, LayoutConfig layout,
            BuildingConfig.SlabMode slabMode, ShackMode shackMode, boolean workDoor) {
        this(upperSupport, layout, slabMode, shackMode, workDoor, "shack", List.of(), false,
                ShackSize.STANDARD);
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
        Objects.requireNonNull(shackSize, "shackSize");
        if (shackStructure == null || shackStructure.isBlank()) {
            throw new ConfigException("rules.shack.structure must not be blank");
        }
        shackFurniture = List.copyOf(Objects.requireNonNull(shackFurniture, "shackFurniture"));
        if (shackFurniture.stream().anyMatch(id -> id == null || id.isBlank())
                || shackFurniture.stream().distinct().count() != shackFurniture.size()) {
            throw new ConfigException("rules.shack.furniture must contain unique non-blank ids");
        }
    }
}
