package com.buildgen.plan;

import com.buildgen.style.MaterialPalette;
import java.util.List;
import java.util.Optional;

/**
 * Read-only view a component gets when it attaches blocks to a planned house:
 * the committed plans, their shells, the door graph, the resolved materials and
 * the windows the window pass actually placed, the top roof and the surface
 * heights of every roof plan. A component must never recompute the room layout
 * or move existing pieces.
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
        List<WindowSite> windowSites,
        RoofPlan topRoof,
        RoofSurfaceIndex roofSurfaces) {

    public ComponentContext {
        java.util.Objects.requireNonNull(ground, "ground");
        java.util.Objects.requireNonNull(groundShell, "groundShell");
        java.util.Objects.requireNonNull(doors, "doors");
        java.util.Objects.requireNonNull(upper, "upper");
        java.util.Objects.requireNonNull(upperShell, "upperShell");
        java.util.Objects.requireNonNull(flight, "flight");
        java.util.Objects.requireNonNull(materials, "materials");
        java.util.Objects.requireNonNull(orientation, "orientation");
        windowSites = List.copyOf(windowSites);
        java.util.Objects.requireNonNull(topRoof, "topRoof");
        java.util.Objects.requireNonNull(roofSurfaces, "roofSurfaces");
    }

    public boolean twoStorey() {
        return upper.isPresent();
    }
}
