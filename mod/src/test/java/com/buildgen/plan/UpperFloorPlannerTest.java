package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class UpperFloorPlannerTest {
    @Test
    void privateRoomCommitsIncludeTheFixedShaftWhenCheckingVoids() {
        var ground = TestPlans.straight(4L, 5);
        var upper = UpperFloorPlanner.plan(ground);
        var shell = ShellBuilder.buildUpper(upper);
        assertTrue(upper.rooms().roomById("upper_bedroom").isPresent());
        assertTrue(upper.rooms().roomById("upper_bathroom").isPresent());
        assertTrue(ShellBuilder.dilate(upper.stairCoreCells()).difference(shell.structuralCells()).isEmpty());
        assertTrue(com.buildgen.geom.OutlineExtractor.enclosedVoids(shell.structuralCells(),
                shell.structuralCells().bounds().orElseThrow().expand(1)).isEmpty());
    }

    @Test
    void upperLivingCopiesTheGroundLivingRoomAndStairWell() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        StairReservation stair = ground.stair().orElseThrow();
        RoomPlan groundLiving = ground.floor().roomById("living").orElseThrow();
        RoomPlan upperLiving = upper.rooms().roomById("upper_living").orElseThrow();

        assertEquals(stair.cells(), upper.stairCoreCells(),
                "the upper stair well is the ground stair room, cell for cell");
        assertTrue(upperLiving.cells().difference(groundLiving.cells()).isEmpty(),
                "the upper living room copies the ground living room");
        RoomPlan upperStair = upper.rooms().roomById("upper_stair_room").orElseThrow();
        assertEquals(RoomType.STAIR_ROOM, upperStair.spec().type());
        assertEquals(flight.exitLanding(), upperStair.cells(),
                "the copied upper stair room keeps the exit-landing clear cells");
        assertTrue(upperStair.openRoomIds().contains("upper_living"),
                "public-space stair room is open to the copied public living room");
        assertTrue(flight.exitLanding().difference(upper.floorCells()).isEmpty(),
                "the stair exit landing is an upper floor slab");
        assertTrue(upper.floorCells().intersection(flight.treadCells()).isEmpty(),
                "treads stay open through the upper slab");
    }

    @Test
    void spiralUpperFloorStacksTheSameStairWell() {
        GroundFloorPlan ground = TestPlans.spiral(2L);
        StairFlight flight = TestPlans.flight(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        assertEquals(ground.stair().orElseThrow().cells(), upper.stairCoreCells());
        assertTrue(upper.rooms().roomById("upper_living").isPresent());
        RoomPlan upperStair = upper.rooms().roomById("upper_stair_room").orElseThrow();
        assertEquals(RoomType.SPIRAL_STAIR_ROOM, upperStair.spec().type());
        assertEquals(flight.exitLanding(), upperStair.cells());
        assertTrue(upper.rooms().roomById("upper_bedroom").isPresent());
        assertTrue(upper.rooms().roomById("upper_bathroom").isPresent());
        assertTrue(flight.exitLanding().difference(upper.floorCells()).isEmpty());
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
    void upperRoomsAreNotConstrainedToTheGroundProjection() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        BuildingShell groundShell = ShellBuilder.build(ground);
        UpperFloorPlan upper = TestPlans.upper(ground);
        CellSet outside = upper.structuralCells()
                .difference(groundShell.structuralCells());
        assertTrue(outside.size() > 0,
                "the upper rooms are planned independently of the ground projection");
    }

    @Test
    void theSuppliedGroundShellDoesNotConstrainTheUpperPlan() {
        GroundFloorPlan ground = TestPlans.straight(12L, 5);
        BuildingShell real = ShellBuilder.build(ground);
        StairReservation stair = ground.stair().orElseThrow();
        StairFlight flight = TestPlans.flight(ground);
        CellSet core = stair.cells();
        CellSet floor = flight.exitLanding();
        BuildingShell minimal = new BuildingShell(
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

        UpperFloorPlan fromReal = UpperFloorPlanner.plan(ground, real, stair, flight);
        UpperFloorPlan fromMinimal = UpperFloorPlanner.plan(ground, minimal, stair, flight);
        assertEquals(fromReal.rooms().structuralCells(), fromMinimal.rooms().structuralCells(),
                "the upper plan only copies the ground rooms, not the ground shell");
        assertEquals(fromReal.structuralCells(), fromMinimal.structuralCells());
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

            for (RoomPlan room : rooms) {
                assertEquals(4, room.cornerPostCells().size(),
                        room.id() + " must write the four corners of its rectangle");
                RectInt bounds = room.bounds().orElseThrow();
                assertTrue(bounds.width() > 1 && bounds.height() > 1,
                        room.id() + " must not be a one-cell-wide room");
                assertTrue(room.cells().difference(upper.floorCells()).isEmpty(),
                        room.id() + " clear cells are upper floor cells");
                if (room.spec().type().publicSpace()) {
                    continue;
                }
                boolean sharedWall = shell.walls().values().stream()
                        .anyMatch(info -> !info.exterior() && info.roomIds().contains(room.id())
                                && (info.roomIds().contains("upper_corridor")
                                || info.roomIds().contains("upper_living")));
                assertTrue(sharedWall,
                        room.id() + " has no wall shared with the copied living/corridor");
            }
        }
    }
}
