package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.Side;
import com.buildgen.style.PlainsStyleProfile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class DoorPlannerTest {
    @Test
    void singleFloorDoorGraphIsATreeFromTheEntrance() {
        GroundFloorPlan ground = GroundFloorPlanner.plan(
                42L, TestPlans.program(1, HouseSize.SMALL), TestPlans.SITE);
        BuildingShell shell = ShellBuilder.build(ground);
        DoorPlan doors = DoorPlanner.plan(ground);

        assertEquals(1, doors.doors().stream()
                .filter(door -> door.kind() == DoorKind.ENTRY).count());
        assertTrue(doors.passages().isEmpty());
        assertEquals(ground.floor().rooms().size(),
                doors.doors().size() + doors.passages().size(),
                "entry door plus one room edge per non-entry room");
        assertEquals(shell.entryWallCell(), doors.entryWallCell());
        assertEquals(ground.floor().rooms().size(), doors.reachableRoomIds().size());

        for (Door door : doors.doors()) {
            if (door.kind() == DoorKind.ROOM) {
                assertFalse(door.exterior());
                assertFalse(door.roomA().equals(door.roomB()));
                WallInfo wall = shell.wallAt(door.wallCell()).orElseThrow();
                assertTrue(wall.roomIds().contains(door.roomA()), wall.roomIds().toString());
                assertTrue(wall.roomIds().contains(door.roomB()), wall.roomIds().toString());
                assertTrue(wall.roomIds().size() == 2,
                        "a room door needs exactly two owners: " + wall.roomIds());
            }
        }
    }

    @Test
    void openKitchenAndLivingShareOnePublicHostWithoutAnEdgeDoor() {
        RoomProgram program = new RoomProgram(1, HouseSize.SMALL, List.of(
                new RoomRequest(RoomType.LIVING,
                        new RoomSpec(RoomType.LIVING, 6, 6, true), 6, 6, true),
                new RoomRequest(RoomType.KITCHEN,
                        new RoomSpec(RoomType.KITCHEN, 4, 4, true), 4, 4, true)), List.of());
        GroundFloorPlan ground = GroundFloorPlanner.plan(42L, program, TestPlans.SITE);

        DoorPlan doors = DoorPlanner.plan(ground);

        assertEquals("living", doors.openRooms().get("kitchen"));
        assertTrue(doors.publicRoomIds().contains("living"));
        assertFalse(doors.publicRoomIds().contains("kitchen"),
                "the open kitchen merges into the living circulation node");
        assertTrue(doors.reachableRoomIds().contains("kitchen"));
        assertTrue(doors.doors().stream().noneMatch(door ->
                door.roomA().equals("kitchen") && door.roomB().equals("living")
                        || door.roomA().equals("living") && door.roomB().equals("kitchen")),
                "an open edge never needs a door");
    }

    @Test
    void twoFloorPlanHasNoStairDoorOrPassage() {
        GroundFloorPlan ground = TestPlans.straight(24L, 5);
        BuildingShell shell = ShellBuilder.build(ground);
        StairReservation stair = ground.stair().orElseThrow();
        DoorPlan doors = DoorPlanner.plan(ground);

        assertEquals(ground.floor().rooms().size(),
                doors.doors().size() + doors.passages().size() + doors.openRooms().size(),
                "door, passage and open-room edges form the tree without a stair edge");
        assertEquals(1, doors.doors().stream()
                .filter(door -> door.kind() == DoorKind.ENTRY).count());
        assertTrue(doors.roomTypes().containsKey(stair.hostRoomId()));
        assertTrue(doors.reachableRoomIds().contains(stair.hostRoomId()));
        assertTrue(doors.roomDegrees().get(stair.hostRoomId()) >= 1,
                "the host is an ordinary room in the tree");
        GridPos openEdge = new GridPos(
                stair.entryDoorEdge().x() + stair.entryDoorEdge().side().dx(),
                ground.floor().floorY(),
                stair.entryDoorEdge().z() + stair.entryDoorEdge().side().dz());
        assertFalse(shell.wallCells().contains(openEdge.x(), openEdge.z()),
                "the old stair door wall is ordinary floor now");
        assertTrue(doors.passageAt(openEdge).isEmpty());
    }

    @Test
    void sameSeedGivesTheSameDoorPlan() {
        GroundFloorPlan ground = TestPlans.straight(24L, 5);
        assertEquals(DoorPlanner.plan(ground), DoorPlanner.plan(ground));
    }

    @Test
    void doorWallCellsAndHeadsAreDerivedFromTheDoorList() {
        GroundFloorPlan ground = TestPlans.straight(24L, 5);
        DoorPlan doors = DoorPlanner.plan(ground);
        CellSet walls = CellSet.builder().build();
        for (Door door : doors.doors()) {
            walls = walls.union(CellSet.of(new com.buildgen.geom.RectInt(
                    door.wallCell().x(), door.wallCell().x() + 1,
                    door.wallCell().z(), door.wallCell().z() + 1)));
            assertEquals(door.wallCell().y() + 1, door.headCell().y());
            assertEquals(door.wallCell().x(), door.headCell().x());
            assertEquals(door.wallCell().z(), door.headCell().z());
        }
        assertEquals(walls, doors.doorWallCells());
        for (Passage passage : doors.passages()) {
            assertEquals(passage.wallCell().y() + 1, passage.headCell().y());
            assertEquals(passage.wallCell().x(), passage.headCell().x());
            assertEquals(passage.wallCell().z(), passage.headCell().z());
            assertFalse(doors.doorWallCells().contains(passage.wallCell().x(), passage.wallCell().z()));
        }
    }

    @Test
    void roomDoorsPreferTheLongestSharedWallAndAvoidItsEnds() {
        for (long seed = 0; seed < 20; seed++) {
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    new GenerationContext(
                            "residential",
                            "plains",
                            seed,
                            new GridPos(0, 64, 0),
                            Direction.NORTH,
                            new PlainsStyleProfile()));
            FloorPlan floor = assembly.ground().floor();
            BuildingShell shell = assembly.groundShell();
            Map<CellSet.Cell, String> owners = owners(floor);
            int roomDoors = 0;
            for (Door door : assembly.doors().doors()) {
                if (door.kind() != DoorKind.ROOM) {
                    continue;
                }
                roomDoors++;
                List<List<GridPos>> segments = segments(floor, shell, owners, door);
                List<GridPos> chosen = segments.stream()
                        .filter(segment -> segment.contains(door.wallCell()))
                        .findFirst()
                        .orElse(null);
                assertNotNull(chosen, "seed " + seed + ": door " + door
                        + " is not on a shared-wall segment");
                int longest = segments.stream().mapToInt(List::size).max().orElse(0);
                assertEquals(longest, chosen.size(),
                        "seed " + seed + ": door " + door + " must use the longest segment");
                int index = chosen.indexOf(door.wallCell());
                if (chosen.size() >= 3) {
                    assertTrue(index > 0 && index < chosen.size() - 1,
                            "seed " + seed + ": door " + door
                                    + " sits on a segment end of length " + chosen.size());
                }
                GridPos wall = door.wallCell();
                GridPos minus = new GridPos(
                        wall.x() - door.axis().dx(), wall.y(), wall.z() - door.axis().dz());
                GridPos plus = new GridPos(
                        wall.x() + door.axis().dx(), wall.y(), wall.z() + door.axis().dz());
                assertTrue(floor.floorCells().contains(minus.x(), minus.z()),
                        "seed " + seed + ": no floor on the parent side of " + door);
                assertTrue(floor.floorCells().contains(plus.x(), plus.z()),
                        "seed " + seed + ": no floor on the child side of " + door);
            }
            assertEquals(floor.rooms().size(),
                    1 + roomDoors + assembly.doors().passages().size()
                            + assembly.doors().openRooms().size(),
                    "seed " + seed + ": entry plus door/passage/open edges must span every room");
        }
    }

    private static Map<CellSet.Cell, String> owners(FloorPlan floor) {
        Map<CellSet.Cell, String> owners = new HashMap<>();
        for (RoomPlan room : floor.rooms()) {
            for (CellSet.Cell cell : room.cells()) {
                owners.put(cell, room.id());
            }
        }
        return owners;
    }

    private static List<List<GridPos>> segments(
            FloorPlan floor,
            BuildingShell shell,
            Map<CellSet.Cell, String> owners,
            Door door) {
        String parent = door.roomA();
        String child = door.roomB();
        Map<String, List<GridPos>> lines = new TreeMap<>();
        Map<String, Side> axes = new HashMap<>();
        for (WallInfo info : shell.walls().values()) {
            if (!info.roomIds().equals(Set.of(parent, child))
                    || info.exterior()
                    || info.shaftAdjacent()
                    || info.entryDoorWall()) {
                continue;
            }
            GridPos wall = info.pos();
            if (floor.protectedCells().contains(wall.x(), wall.z())
                    || shell.floorCells().contains(wall.x(), wall.z())
                    || shell.shaftCells().contains(wall.x(), wall.z())) {
                continue;
            }
            Side axis = axis(owners, wall, parent, child);
            if (axis == null) {
                continue;
            }
            String key = axis + "/" + (axis.dx() == 0 ? wall.z() : wall.x());
            lines.computeIfAbsent(key, ignored -> new ArrayList<>()).add(wall);
            axes.putIfAbsent(key, axis);
        }
        List<List<GridPos>> segments = new ArrayList<>();
        for (Map.Entry<String, List<GridPos>> entry : lines.entrySet()) {
            Side axis = axes.get(entry.getKey());
            List<GridPos> cells = entry.getValue();
            cells.sort(Comparator.comparingInt(wall -> tangent(axis, wall)));
            List<GridPos> run = new ArrayList<>();
            int previous = Integer.MIN_VALUE;
            for (GridPos wall : cells) {
                int coordinate = tangent(axis, wall);
                if (!run.isEmpty() && coordinate != previous + 1) {
                    segments.add(run);
                    run = new ArrayList<>();
                }
                run.add(wall);
                previous = coordinate;
            }
            if (!run.isEmpty()) {
                segments.add(run);
            }
        }
        return segments;
    }

    private static int tangent(Side axis, GridPos wall) {
        return axis.dx() == 0 ? wall.x() : wall.z();
    }

    private static Side axis(
            Map<CellSet.Cell, String> owners, GridPos wall, String parent, String child) {
        for (Side side : Side.values()) {
            String minus = owners.get(new CellSet.Cell(
                    wall.x() - side.dx(), wall.z() - side.dz()));
            String plus = owners.get(new CellSet.Cell(
                    wall.x() + side.dx(), wall.z() + side.dz()));
            if (parent.equals(minus) && child.equals(plus)) {
                return side;
            }
        }
        return null;
    }

}
