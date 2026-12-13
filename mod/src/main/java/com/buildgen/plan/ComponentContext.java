package com.buildgen.plan;

import com.buildgen.style.MaterialPalette;
import java.util.List;
import java.util.Optional;

/**
 * Read-only view a component gets when it attaches blocks to a planned house:
 * the committed plans, their shells, the door graph, the resolved materials and
 * the windows the window pass actually placed. A component may add blocks; it
 * must never recompute the plan or move existing pieces.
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
        List<PlacedWindowRun> groundWindowRuns,
        List<PlacedWindowRun> upperWindowRuns,
        Optional<AtticLadderPlanner.LadderPlan> atticLadders) {

    public ComponentContext {
        java.util.Objects.requireNonNull(ground, "ground");
        java.util.Objects.requireNonNull(groundShell, "groundShell");
        java.util.Objects.requireNonNull(doors, "doors");
        java.util.Objects.requireNonNull(upper, "upper");
        java.util.Objects.requireNonNull(upperShell, "upperShell");
        java.util.Objects.requireNonNull(flight, "flight");
        java.util.Objects.requireNonNull(materials, "materials");
        java.util.Objects.requireNonNull(orientation, "orientation");
        groundWindowRuns = List.copyOf(groundWindowRuns);
        upperWindowRuns = List.copyOf(upperWindowRuns);
        java.util.Objects.requireNonNull(atticLadders, "atticLadders");
    }

    public boolean twoStorey() {
        return upper.isPresent();
    }
}
