package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.List;
import org.junit.jupiter.api.Test;

class StairGeometryTest {
    @Test
    void straightFlightsRiseOneBlockPerTreadFromFiveToSix() {
        for (int treads = 5; treads <= 6; treads++) {
            GroundFloorPlan ground = TestPlans.straight(12L, treads);
            StairFlight flight = TestPlans.flight(ground);
            int lowerY = ground.floor().floorY();

            assertEquals(treads, flight.floorRise());
            assertEquals(lowerY + treads, flight.upperY());
            assertEquals(treads - 1, flight.clearHeight());
            assertEquals(treads, flight.treads().size());
            assertEquals(2 * treads, flight.openingCells().size());
            assertTrue(flight.exitApproach().isEmpty());
            assertTrue(flight.upperDoorEdge().side() ==
                    ground.stair().orElseThrow().entryDoorEdge().side());

            for (int i = 0; i < treads; i++) {
                StairTread tread = flight.tread(i);
                assertEquals(lowerY + 1 + i, tread.blockY());
                assertEquals(2, tread.footprint().area());
                assertTrue(tread.half() == TreadHalf.BOTTOM || tread.half() == TreadHalf.FULL,
                        "a straight tread carries its lower half");
                assertTrue(flight.openingCells().contains(
                        tread.footprint().x0(), tread.footprint().z0()));
            }
        }
    }

    @Test
    void straightFlightOpeningIsExactlyTheTreadCells() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        StairFlight flight = TestPlans.flight(ground);
        CellSet treads = flight.treadCells();
        assertEquals(treads, flight.openingCells());
        assertTrue(flight.centerColumn().isEmpty());
    }

    @Test
    void spiralFlightUsesTwoTreadsPerStoreyAndAThreeByThreeRing() {
        GroundFloorPlan ground = TestPlans.spiral(2L);
        StairFlight flight = TestPlans.flight(ground);
        StairReservation stair = ground.stair().orElseThrow();

        assertEquals(StairKind.SPIRAL, flight.kind());
        // Eight half treads wind four blocks around the newel; the last block
        // up onto the landing strip is the slab, so the storey rise is five.
        assertEquals(8, stair.treadCount());
        assertEquals(8, flight.treads().size());
        assertEquals(5, flight.floorRise());
        assertEquals(1, flight.centerColumn().size());
        assertEquals(8, flight.openingCells().size());
        assertEquals(6, flight.entryLanding().size());
        assertEquals(6, flight.exitLanding().size());
        assertEquals(14, stair.cells().size());
        assertEquals(ground.floor().floorY() + 5, flight.upperY());
        RectInt bounds = stair.cells().bounds().orElseThrow();
        assertEquals(3, Math.min(bounds.width(), bounds.height()));
        assertEquals(5, Math.max(bounds.width(), bounds.height()));
        for (int i = 0; i < flight.treads().size(); i++) {
            StairTread tread = flight.tread(i);
            assertEquals(ground.floor().floorY() + 1 + i / 2, tread.blockY(),
                    "a spiral starts one row above the lower floor so its walkable"
                            + " surfaces climb half a block per tread");
            assertEquals(i % 2 == 0 ? TreadHalf.BOTTOM : TreadHalf.TOP, tread.half(),
                    "a half-slab spiral alternates bottom and top slabs");
        }
    }

    @Test
    void everyTreadSitsInsideTheStairRoom() {
        for (int treads = 5; treads <= 6; treads++) {
            GroundFloorPlan ground = TestPlans.straight(12L, treads);
            StairFlight flight = TestPlans.flight(ground);
            CellSet room = ground.stair().orElseThrow().cells();
            for (StairTread tread : flight.treads()) {
                assertTrue(room.contains(tread.footprint().x0(), tread.footprint().z0()));
                assertTrue(room.contains(tread.footprint().x1() - 1, tread.footprint().z1() - 1));
                assertFalse(flight.exitLanding().contains(
                        tread.footprint().x0(), tread.footprint().z0()));
            }
            assertTrue(flight.entryLanding().difference(room).isEmpty());
            assertTrue(flight.exitLanding().difference(room).isEmpty());
        }
    }

    @Test
    void sameSeedGivesTheSameFlight() {
        StairFlight first = TestPlans.flight(TestPlans.straight(12L, 5));
        StairFlight again = TestPlans.flight(TestPlans.straight(12L, 5));
        assertEquals(first, again);
        List<StairTread> treads = first.treads();
        assertEquals(treads, again.treads());
    }
}