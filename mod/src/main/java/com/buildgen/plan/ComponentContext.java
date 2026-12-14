package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.StylePack;
import java.util.List;
import java.util.Optional;

/**
 * Read-only view a component gets when it attaches blocks to a planned house:
 * the committed plans, their shells, the door graph, the resolved materials,
 * the lower roof (when present), the top roof and the surface heights of every
 * roof plan. A component must never recompute the room layout or move existing
 * pieces.
 */
public record ComponentContext(
        GroundFloorPlan ground,
        BuildingShell groundShell,
        DoorPlan doors,
        Optional<UpperFloorPlan> upper,
        Optional<BuildingShell> upperShell,
        Optional<StairFlight> flight,
        MaterialPalette materials,
        Orientation orientation,
        long seed,
        int floorY,
        int storey,
        int upperY,
        int roofY,
        Optional<RoofPlan> lowerRoof,
        RoofPlan topRoof,
        RoofSurfaceIndex roofSurfaces,
        BuildingConfig config,
        StylePack style,
        List<DoorSite> doorSites) {

    public ComponentContext {
        java.util.Objects.requireNonNull(ground, "ground");
        java.util.Objects.requireNonNull(groundShell, "groundShell");
        java.util.Objects.requireNonNull(doors, "doors");
        java.util.Objects.requireNonNull(upper, "upper");
        java.util.Objects.requireNonNull(upperShell, "upperShell");
        java.util.Objects.requireNonNull(flight, "flight");
        java.util.Objects.requireNonNull(materials, "materials");
        java.util.Objects.requireNonNull(orientation, "orientation");
        java.util.Objects.requireNonNull(lowerRoof, "lowerRoof");
        java.util.Objects.requireNonNull(topRoof, "topRoof");
        java.util.Objects.requireNonNull(roofSurfaces, "roofSurfaces");
        java.util.Objects.requireNonNull(config, "config");
        java.util.Objects.requireNonNull(style, "style");
        doorSites = List.copyOf(java.util.Objects.requireNonNull(doorSites, "doorSites"));
    }

    /** Readers that do not need door layer-table sites (tests, component-only passes). */
    public ComponentContext(
            GroundFloorPlan ground,
            BuildingShell groundShell,
            DoorPlan doors,
            Optional<UpperFloorPlan> upper,
            Optional<BuildingShell> upperShell,
            Optional<StairFlight> flight,
            MaterialPalette materials,
            Orientation orientation,
            long seed,
            int floorY,
            int storey,
            int upperY,
            int roofY,
            Optional<RoofPlan> lowerRoof,
            RoofPlan topRoof,
            RoofSurfaceIndex roofSurfaces,
            BuildingConfig config,
            StylePack style) {
        this(ground, groundShell, doors, upper, upperShell, flight, materials, orientation,
                seed, floorY, storey, upperY, roofY, lowerRoof, topRoof, roofSurfaces,
                config, style, List.of());
    }

    public boolean twoStorey() {
        return upper.isPresent();
    }

    /** Resolved component rule for one actual room and storey. */
    public ComponentRuleResolver.ResolvedRule rule(
            RoomPlan room, String componentId, int storey) {
        return ComponentRuleResolver.resolve(
                config, componentId, room.configRoomId(), room.copyIndex(), storey);
    }

    /** Resolved house-level rule for components without a room identity. */
    public ComponentRuleResolver.ResolvedRule rule(String componentId, int storey) {
        return ComponentRuleResolver.resolve(config, componentId, storey);
    }
}
