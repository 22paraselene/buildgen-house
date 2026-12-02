package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.Side;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class UpperFloorPlannerTest {
    @Test
    void straightUpperFloorStacksTheStairRoomAndStartsTheCorridorAtItsDoor() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        StairReservation stair = ground.stair().orElseThrow();

        assertTrue(upper.rooms().roomById("stair_room").isEmpty(),
                "the upper floor has no stair room");
        assertTrue(upper.rooms().roomById(stair.hostRoomId()).isEmpty(),
                "the living room does not exist on the upper floor");
        assertTrue(flight.exitLanding().difference(upper.floorCells()).isEmpty(),
                "the stair exit landing is an upper floor slab");

        RoomPlan corridor = upper.rooms().roomById("upper_corridor").orElseThrow();
        RoomPlan bedroom = upper.rooms().roomById("upper_bedroom").orElseThrow();
        RoomPlan bathroom = upper.rooms().roomById("upper_bathroom").orElseThrow();
        assertEquals(RoomType.CORRIDOR, corridor.spec().type());
        assertTrue(corridor.cells().size() >= 4, "corridor is a real 2x2+ room");

        int wallX = stair.upperDoorEdge().x() + stair.upperDoorEdge().side().dx();
        int wallZ = stair.upperDoorEdge().z() + stair.upperDoorEdge().side().dz();
        int behindX = wallX + stair.upperDoorEdge().side().dx();
        int behindZ = wallZ + stair.upperDoorEdge().side().dz();
        assertFalse(upper.rooms().wallCells().contains(wallX, wallZ),
                "the stair exit is an open floor edge: no wall between the landing and the corridor");
        assertTrue(upper.floorCells().contains(wallX, wallZ),
                "the first cell beyond the exit landing is upper floor slab");
        assertTrue(corridor.cells().contains(wallX, wallZ),
                "the corridor starts on the first cell beyond the stair exit");
        assertTrue(corridor.cells().contains(behindX, behindZ)
                        || bedroom.cells().contains(behindX, behindZ)
                        || bathroom.cells().contains(behindX, behindZ),
                "the upper door opens into an upper room");
        assertTrue(upper.rooms().roomById("upper_corridor").isPresent());

        BuildingShell shell = ShellBuilder.build(ground);
        CellSet overhang = UpperSupport.overhangCells(ground, shell);
        CellSet outside = upper.structuralCells().difference(shell.structuralCells());
        assertTrue(outside.difference(overhang).isEmpty(),
                "upper structure stays inside the ground ring plus its supported one-cell overhang");
        for (CellSet.Cell cell : outside) {
            boolean touchesGround = false;
            for (Side side : Side.values()) {
                if (shell.structuralCells().contains(
                        cell.x() + side.dx(), cell.z() + side.dz())) {
                    touchesGround = true;
                    break;
                }
            }
            assertTrue(touchesGround,
                    "overhang cell " + cell + " must sit directly beside a ground structural cell");
        }
        assertTrue(outside.size() <= Math.ceil(shell.structuralCells().size() * 0.25),
                "the overhang stays within the 25% area cap");
        assertTrue(upper.floorCells().contains(flight.exitLanding().bounds()
                .orElseThrow().x0(), flight.exitLanding().bounds().orElseThrow().z0()));
        assertTrue(upper.floorCells().intersection(flight.treadCells()).isEmpty(),
                "treads stay open through the upper slab");
    }

    @Test
    void spiralUpperFloorAlsoStacksTheStairRoom() {
        GroundFloorPlan ground = TestPlans.spiral(2L);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        assertTrue(upper.rooms().roomById("stair_room").isEmpty());
        assertTrue(flight.exitLanding().difference(upper.floorCells()).isEmpty());
        assertTrue(upper.rooms().roomById("upper_corridor").isPresent());
        assertTrue(upper.rooms().roomById("upper_bedroom").isPresent());
        assertTrue(upper.rooms().roomById("upper_bathroom").isPresent());
    }

    @Test
    void sameSeedGivesTheSameUpperFloor() {
        UpperFloorPlan first = TestPlans.upper(TestPlans.straight(12L, 5));
        UpperFloorPlan again = TestPlans.upper(TestPlans.straight(12L, 5));
        assertEquals(first.rooms().structuralCells(), again.rooms().structuralCells());
        assertEquals(first.floorCells(), again.floorCells());
        assertEquals(first.structuralCells(), again.structuralCells());
    }

    @Test
    void stairEnvelopeOnlyShellCannotHostACorridor() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        BuildingShell real = ShellBuilder.build(ground);
        StairReservation stair = ground.stair().orElseThrow();
        StairFlight flight = TestPlans.flight(ground);
        CellSet core = stair.cells();
        CellSet floor = flight.exitLanding();
        BuildingShell tiny = new BuildingShell(
                core,
                core,
                floor,
                CellSet.of(),
                core.difference(floor),
                CellSet.of(),
                CellSet.of(),
                core.difference(floor),
                core.difference(floor),
                CellSet.of(),
                Map.of(),
                BuildingShell.NO_ENTRY_WALL);

        PlanValidationException failure = assertThrows(PlanValidationException.class,
                () -> UpperFloorPlanner.plan(ground, tiny, stair, flight));
        assertTrue(failure.getMessage().contains("ground projection")
                || failure.getMessage().contains("no corridor"),
                failure.getMessage());
    }
}