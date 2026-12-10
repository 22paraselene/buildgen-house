package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.Side;
import org.junit.jupiter.api.Test;

class UpperShellTest {
    @Test
    void upperShellPartitionsFloorWallAndShaft() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        BuildingShell shell = ShellBuilder.buildUpper(upper);
        StairReservation stair = ground.stair().orElseThrow();

        assertEquals(upper.structuralCells(), shell.structuralCells());
        assertEquals(upper.floorCells(), shell.floorCells());
        assertEquals(stair.cells().difference(upper.exitLanding()), shell.shaftCells());
        assertEquals(shell.structuralCells(),
                shell.floorCells().union(shell.wallCells()).union(shell.shaftCells()));
        assertTrue(shell.floorCells().intersection(shell.wallCells()).isEmpty());
        assertTrue(shell.floorCells().intersection(shell.shaftCells()).isEmpty());
        assertTrue(shell.wallCells().intersection(shell.shaftCells()).isEmpty());
        assertFalse(shell.hasEntryWall());
        assertEquals(flight.openingCells(),
                upper.stairShaftOpeningCells());
        assertEquals(stair.cells(), flight.openingCells()
                .union(upper.exitLanding())
                .union(flight.entryLanding()));
        assertEquals(upper.exitLanding(),
                upper.floorCells().intersection(stair.cells()));
    }

    @Test
    void upperFloorSlabIsNeverExposedToOpenOutdoorSpace() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        UpperFloorPlan upper = TestPlans.upper(ground);
        BuildingShell shell = ShellBuilder.buildUpper(upper);

        for (CellSet.Cell cell : shell.floorCells()) {
            for (Side side : Side.values()) {
                assertTrue(shell.structuralCells().contains(
                                cell.x() + side.dx(), cell.z() + side.dz()),
                        "upper floor cell " + cell + " is exposed");
            }
        }
        assertTrue(upper.floorCells().contains(
                upper.exitLanding().bounds().orElseThrow().x0(),
                upper.exitLanding().bounds().orElseThrow().z0()));
        assertTrue(upper.floorCells().intersection(upper.stairShaftOpeningCells()).isEmpty());
    }

    @Test
    void upperWallMapCarriesTheUpperRoomIds() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        UpperFloorPlan upper = TestPlans.upper(ground);
        BuildingShell shell = ShellBuilder.buildUpper(upper);

        assertEquals(shell.wallCells().size(), shell.walls().size());
        boolean foundPublicWall = false;
        for (WallInfo info : shell.walls().values()) {
            assertEquals(info, shell.wallAt(info.pos()).orElseThrow());
            assertEquals(info.roomIds(), shell.roomIdsAt(info.pos()));
            if (info.roomIds().contains("upper_corridor")
                    || info.roomIds().contains("upper_living")) {
                foundPublicWall = true;
            }
        }
        assertTrue(foundPublicWall, "the public upper room must have a real wall band");
    }
}