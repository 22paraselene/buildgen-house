package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.List;

/** Fixed inputs isolate geometry tests from random room dimensions. */
public final class TestPlans {
    static final CellSet SITE = CellSet.of(new RectInt(-18, 26, -8, 30));
    static final CellSet BIG_SITE = CellSet.of(new RectInt(-22, 32, -10, 34));

    private TestPlans() {
    }

    public static RoomProgram program(int floors) {
        return program(floors, RoomProgram.DEFAULT_STOREY_HEIGHT);
    }

    static RoomProgram program(int floors, int height) {
        return new RoomProgram(floors, height, required(10, 10, 6, 6), List.of());
    }

    static RoomProgram roomyProgram(int floors) {
        return new RoomProgram(floors, required(14, 12, 7, 8), List.of());
    }

    private static List<RoomRequest> required(int w, int d, int bedroomW, int bedroomD) {
        return List.of(request(RoomType.LIVING, w, d), request(RoomType.KITCHEN, 8, 6),
                request(RoomType.BATHROOM, 5, 4), request(RoomType.BEDROOM, bedroomW, bedroomD));
    }

    static RoomRequest request(RoomType type, int w, int d) {
        return new RoomRequest(type, new RoomSpec(type, 2, 2), w, d, true);
    }

    static GroundFloorPlan straight(long seed, int treads) {
        return GroundFloorPlanner.plan(
                seed, program(2, treads), SITE, StairKind.STRAIGHT, treads);
    }

    static GroundFloorPlan spiral(long seed) {
        return GroundFloorPlanner.plan(
                seed, roomyProgram(2), BIG_SITE, StairKind.SPIRAL, 10);
    }

    static StairFlight flight(GroundFloorPlan ground) {
        return StairFlightPlanner.plan(ground);
    }

    static UpperFloorPlan upper(GroundFloorPlan ground) {
        return UpperFloorPlanner.plan(ground);
    }
}
