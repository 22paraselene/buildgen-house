package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import org.junit.jupiter.api.Test;

class MultiFloorPlanTest {
    @Test
    void straightTwoFloorPlanValidatesTheStairRoomProjection() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);

        MultiFloorPlan multi = new MultiFloorPlan(ground, upper, flight);
        BuildingShell shell = ShellBuilder.build(ground);
        assertEquals(ground.floor().floorY() + 5, upper.floorY());
        CellSet overhang = UpperSupport.overhangCells(ground, shell);
        CellSet outside = multi.upper().structuralCells().difference(shell.structuralCells());
        assertTrue(outside.difference(overhang).isEmpty(),
                "upper structure keeps to the ground ring plus the supported overhang");
        assertTrue(outside.size() <= Math.ceil(shell.structuralCells().size() * 0.25),
                "the supported overhang stays within the 25% area cap");
        assertEquals(upper.rooms().structuralCells()
                        .union(ShellBuilder.dilate(ground.stair().orElseThrow().cells())),
                upper.structuralCells());
        assertEquals(upper.rooms().floorCells().union(flight.exitLanding()),
                upper.floorCells());
        assertTrue(upper.stairShaftOpeningCells().equals(flight.openingCells()));
    }

    @Test
    void spiralTwoFloorPlanValidates() {
        GroundFloorPlan ground = TestPlans.spiral(2L);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        MultiFloorPlan multi = new MultiFloorPlan(ground, upper, flight);
        assertEquals(5, multi.stair().floorRise());
    }

    @Test
    void threeEffectiveFloorsAreRejected() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        RoomProgram threeFloorProgram = TestPlans.program(3, HouseSize.SMALL);
        GroundFloorPlan three = new GroundFloorPlan(
                ground.floor(),
                threeFloorProgram,
                3,
                ground.stair(),
                ground.entryLanding(),
                ground.entranceAnchor(),
                ground.rootSeed());

        PlanValidationException failure = assertThrows(PlanValidationException.class,
                () -> new MultiFloorPlan(three, upper, flight));
        assertTrue(failure.getMessage().contains("exactly two effective floors"),
                failure.getMessage());
    }

    @Test
    void upperStructureOutsideTheGroundProjectionIsRejected() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        com.buildgen.geom.RectInt bounds = shell.structuralCells().bounds().orElseThrow();
        CellSet outside = upper.structuralCells().union(CellSet.of(
                new com.buildgen.geom.RectInt(bounds.x1() + 2, bounds.x1() + 3,
                        bounds.z0(), bounds.z0() + 1)));
        UpperFloorPlan tampered = new UpperFloorPlan(
                2,
                upper.floorY(),
                upper.rooms(),
                upper.stairCoreCells(),
                outside,
                upper.floorCells(),
                upper.stairShaftOpeningCells(),
                upper.exitLanding(),
                upper.exitApproach(),
                upper.centerColumn());

        PlanValidationException failure = assertThrows(PlanValidationException.class,
                () -> new MultiFloorPlan(ground, tampered, flight));
        assertTrue(failure.getMessage().contains("supported one-cell overhang"),
                failure.getMessage());
    }

    @Test
    void openingMismatchIsRejected() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        CellSet smaller = upper.stairShaftOpeningCells();
        CellSet.Cell first = smaller.iterator().next();
        smaller = smaller.difference(CellSet.of(
                new com.buildgen.geom.RectInt(first.x(), first.x() + 1, first.z(), first.z() + 1)));
        UpperFloorPlan tampered = new UpperFloorPlan(
                2,
                upper.floorY(),
                upper.rooms(),
                upper.stairCoreCells(),
                upper.structuralCells(),
                upper.floorCells(),
                smaller,
                upper.exitLanding(),
                upper.exitApproach(),
                upper.centerColumn());

        PlanValidationException failure = assertThrows(PlanValidationException.class,
                () -> new MultiFloorPlan(ground, tampered, flight));
        assertTrue(failure.getMessage().contains("opening"), failure.getMessage());
    }
}