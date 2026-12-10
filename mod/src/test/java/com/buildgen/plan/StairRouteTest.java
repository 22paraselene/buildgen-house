package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.List;
import org.junit.jupiter.api.Test;

class StairRouteTest {
    @Test
    void straightRouteRunsFromThePublicRoomToTheUpperCorridor() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);

        StairRouteValidator.StairRoute route = StairRouteValidator.validate(ground, flight, upper);
        assertTrue(route.path().size() > 4);
        assertEquals(ground.floor().floorY(), route.start().y());
        assertEquals(upper.floorY(), route.end().y());
        assertTrue(ground.floor().floorCells().contains(route.start().x(), route.start().z()));
        assertTrue(upperLivingOrCorridor(upper).contains(route.end().x(), route.end().z()));
        assertConsecutive(route);
    }

    private static CellSet upperLivingOrCorridor(UpperFloorPlan upper) {
        CellSet cells = CellSet.of();
        for (RoomPlan room : upper.rooms().rooms()) {
            if (room.id().equals("upper_living") || room.id().equals("upper_corridor")) {
                cells = cells.union(room.cells());
            }
        }
        return cells;
    }

    @Test
    void spiralRouteRunsFromThePublicRoomToTheUpperCorridor() {
        GroundFloorPlan ground = TestPlans.spiral(2L);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);

        StairRouteValidator.StairRoute route = StairRouteValidator.validate(ground, flight, upper);
        assertEquals(upper.floorY(), route.end().y());
        assertTrue(upperLivingOrCorridor(upper).contains(route.end().x(), route.end().z()));
        assertConsecutive(route);
    }

    @Test
    void upperFloorWithoutAPublicRoomFailsWithABlockingCell() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan real = TestPlans.upper(ground);
        FloorPlan roomless = new FloorPlan(
                2,
                real.floorY(),
                real.rooms().allowedFootprint(),
                List.of(),
                real.rooms().protectedCells());
        int openX = flight.upperDoorEdge().x() + flight.upperDoorEdge().side().dx();
        int openZ = flight.upperDoorEdge().z() + flight.upperDoorEdge().side().dz();
        CellSet openBeyond = CellSet.of(new RectInt(openX, openX + 1, openZ, openZ + 1));
        CellSet floorCells = real.exitLanding().union(openBeyond);
        CellSet structural = roomless.structuralCells()
                .union(ShellBuilder.dilate(real.stairCoreCells()))
                .union(ShellBuilder.dilate(openBeyond));
        UpperFloorPlan upper = new UpperFloorPlan(
                2,
                real.floorY(),
                roomless,
                real.stairCoreCells(),
                structural,
                floorCells,
                real.stairShaftOpeningCells(),
                real.exitLanding(),
                CellSet.of(),
                real.centerColumn());

        PlanValidationException failure = assertThrows(PlanValidationException.class,
                () -> StairRouteValidator.validate(ground, flight, upper));
        assertTrue(failure.getMessage().contains("no stair route")
                || failure.getMessage().contains("no living room"),
                failure.getMessage());
        assertTrue(failure.getMessage().contains("at ("), failure.getMessage());
    }

    private static void assertConsecutive(StairRouteValidator.StairRoute route) {
        for (int i = 1; i < route.path().size(); i++) {
            GridPos previous = route.path().get(i - 1);
            GridPos current = route.path().get(i);
            int dx = Math.abs(current.x() - previous.x());
            int dz = Math.abs(current.z() - previous.z());
            int vertical = Math.abs(current.y() - previous.y());
            assertTrue(dx <= 1 && dz <= 1 && vertical <= 1
                            && dx + dz + vertical >= 1,
                    "illegal route step " + previous + " -> " + current);
        }
    }
}