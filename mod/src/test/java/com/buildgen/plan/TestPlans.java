package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.ArrayList;
import java.util.List;

/** Shared deterministic plans for the t623 stair-room suites. */
final class TestPlans {
    static final CellSet SITE = CellSet.of(new RectInt(-18, 26, -8, 30));
    static final CellSet BIG_SITE = CellSet.of(new RectInt(-22, 32, -10, 34));

    private TestPlans() {
    }

    static RoomProgram program(int targetFloors, HouseSize size) {
        return program(targetFloors, size, 5);
    }

    static RoomProgram program(int targetFloors, HouseSize size, int storeyHeight) {
        List<RoomRequest> required = new ArrayList<>();
        required.add(request(RoomType.LIVING, size));
        required.add(request(RoomType.KITCHEN, size));
        required.add(request(RoomType.BATHROOM, size));
        required.add(request(RoomType.BEDROOM, size));
        return new RoomProgram(targetFloors, size, storeyHeight, required, List.of());
    }

    static RoomRequest request(RoomType type, HouseSize size) {
        RoomDimensions target = GroundFloorSizing.target(type, size);
        return new RoomRequest(
                type,
                GroundFloorSizing.spec(type, size),
                target.width(),
                target.height(),
                true);
    }

    static GroundFloorPlan straight(long seed, int treads) {
        return GroundFloorPlanner.plan(
                seed, program(2, HouseSize.SMALL, treads), SITE, StairKind.STRAIGHT, treads);
    }

    static GroundFloorPlan spiral(long seed) {
        return GroundFloorPlanner.plan(
                seed, program(2, HouseSize.MEDIUM), BIG_SITE, StairKind.SPIRAL, 10);
    }

    static StairFlight flight(GroundFloorPlan ground) {
        return StairFlightPlanner.plan(ground);
    }

    static UpperFloorPlan upper(GroundFloorPlan ground) {
        return UpperFloorPlanner.plan(ground);
    }
}