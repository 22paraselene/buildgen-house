package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DoorPlanTest {
    private static final CellSet SITE = CellSet.of(new RectInt(-10, 20, -4, 26));

    @Test
    void doorPlanIsEqualReadOnlyAndDerivesItsCellsFromTheDoors() {
        GroundFloorPlan plan = plan(42L, 1, List.of());
        DoorPlan doors = DoorPlanner.plan(plan);
        DoorPlan again = DoorPlanner.plan(plan);
        assertEquals(doors, again);

        CellSet walls = CellSet.of(doors.doors().stream()
                .map(Door::wallCell)
                .map(pos -> new RectInt(pos.x(), pos.x() + 1, pos.z(), pos.z() + 1))
                .toArray(RectInt[]::new));
        CellSet heads = CellSet.of(doors.doors().stream()
                .map(Door::headCell)
                .map(pos -> new RectInt(pos.x(), pos.x() + 1, pos.z(), pos.z() + 1))
                .toArray(RectInt[]::new));
        assertEquals(walls, doors.doorWallCells());
        assertEquals(heads, doors.doorHeadCells());
        assertEquals(doors.doors().size(), doors.doorWallCells().size());
        assertEquals(doors.doors().size(), doors.doorHeadCells().size());

        assertThrows(UnsupportedOperationException.class,
                () -> doors.doors().add(doors.doors().get(0)));
        assertThrows(UnsupportedOperationException.class,
                () -> doors.passages().add(new Passage(
                        new GridPos(0, plan.floor().floorY(), 0),
                        Side.NORTH, "a", "b")));
        assertThrows(UnsupportedOperationException.class,
                () -> doors.roomTypes().put("living", RoomType.STUDY));
        assertThrows(UnsupportedOperationException.class,
                () -> doors.reachableRoomIds().add("bedroom_2"));
        assertThrows(UnsupportedOperationException.class,
                () -> doors.publicRoomIds().add("bedroom_2"));
        assertThrows(UnsupportedOperationException.class,
                () -> doors.privateRoomIds().add("living"));
        assertThrows(UnsupportedOperationException.class,
                () -> doors.roomDegrees().put("living", 99));

        Map<String, Set<String>> adjacency = doors.roomAdjacency();
        String firstRoom = adjacency.keySet().iterator().next();
        assertThrows(UnsupportedOperationException.class,
                () -> adjacency.get(firstRoom).add("bedroom_2"));

        assertTrue(doors.entryWallCell().y() == plan.floor().floorY(), "ENTRY sits at floor height");
    }

    @Test
    void inconsistentDoorPlanIsRejected() {
        GridPos entryWall = new GridPos(1, 64, -1);
        BuildingShell shell = ShellBuilder.build(plan(42L, 1, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new DoorPlan(
                        List.of(),
                        List.of(),
                        Map.of(),
                        Set.of("entry_hall"),
                        Map.of("entry_hall", 0),
                        Map.of("entry_hall", RoomType.ENTRY_HALL),
                        Set.of("entry_hall"),
                        Set.of(),
                        CellSet.of(),
                        CellSet.of(),
                        entryWall,
                        shell));

        Door entry = new Door(
                DoorKind.ENTRY, entryWall, "entry_hall", Door.OUTSIDE, Side.NORTH, true);
        assertThrows(IllegalArgumentException.class,
                () -> new DoorPlan(
                        List.of(entry),
                        List.of(),
                        Map.of(),
                        Set.of("entry_hall"),
                        Map.of("entry_hall", 0),
                        Map.of("entry_hall", RoomType.ENTRY_HALL),
                        Set.of("entry_hall"),
                        Set.of(),
                        CellSet.of(),
                        CellSet.of(),
                        entryWall,
                        shell));
    }

    private static GroundFloorPlan plan(
            long seed, int targetFloors, List<RoomRequest> optional) {
        return GroundFloorPlanner.plan(
                seed, program(targetFloors, HouseSize.SMALL, optional), SITE);
    }

    private static RoomProgram program(
            int targetFloors, HouseSize size, List<RoomRequest> optional) {
        return new RoomProgram(targetFloors, size, requiredRequests(size), optional);
    }

    private static List<RoomRequest> requiredRequests(HouseSize size) {
        return List.of(
                request(RoomType.LIVING, size),
                request(RoomType.KITCHEN, size),
                request(RoomType.BATHROOM, size),
                request(RoomType.BEDROOM, size));
    }

    private static RoomRequest request(RoomType type, HouseSize size) {
        RoomDimensions target = GroundFloorSizing.target(type, size);
        return new RoomRequest(
                type,
                GroundFloorSizing.spec(type, size),
                target.width(),
                target.height(),
                true);
    }
}