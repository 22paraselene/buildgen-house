package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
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
    void upperFloorGrowsOptionalRoomsWithTheirOwnCorners() {
        for (long seed : new long[] {4L, 12L, 29L}) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext("residential", "plains", seed,
                            new GridPos(0, 64, 0), Direction.NORTH,
                            new PlainsStyleProfile()));
            UpperFloorPlan upper = assembly.upper().orElseThrow();
            BuildingShell shell = assembly.upperShell().orElseThrow();
            List<RoomPlan> rooms = upper.rooms().rooms();
            Set<String> ids = rooms.stream().map(RoomPlan::id).collect(Collectors.toSet());
            assertTrue(rooms.size() >= 4,
                    "seed " + seed + " only planned " + rooms.size() + " upper rooms");
            assertTrue(ids.stream().anyMatch(id -> id.equals("upper_study")
                            || id.equals("upper_storage") || id.equals("upper_bedroom_2")),
                    "seed " + seed + " planned no optional upper room: " + ids);

            RoomPlan corridor = upper.rooms().roomById("upper_corridor").orElseThrow();
            for (RoomPlan room : rooms) {
                assertEquals(4, room.cornerPostCells().size(),
                        room.id() + " must write the four corners of its rectangle");
                RectInt bounds = room.bounds().orElseThrow();
                assertTrue(bounds.width() > 1 && bounds.height() > 1,
                        room.id() + " must not be a one-cell-wide room");
                assertTrue(room.cells().difference(upper.floorCells()).isEmpty(),
                        room.id() + " clear cells are upper floor cells");
                if (room.id().equals("upper_corridor")) {
                    continue;
                }
                // The optional rooms attach through a real one-cell wall band, so
                // the hall keeps its own cells and a door can be cut in the wall.
                assertTrue(ShellBuilder.dilate(room.cells()).intersection(corridor.cells())
                                .isEmpty(),
                        room.id() + " touches the corridor instead of keeping a wall band");
                boolean sharedWall = shell.walls().values().stream()
                        .anyMatch(info -> !info.exterior() && info.roomIds().contains(room.id())
                                && info.roomIds().contains("upper_corridor"));
                assertTrue(sharedWall, room.id() + " has no door-capable wall to the corridor");
            }
        }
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