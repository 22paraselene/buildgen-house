package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class PassageTest {
    @Test
    void stairSubRegionLeavesNoPassageAtItsOpenEdge() {
        GroundFloorPlan ground = TestPlans.straight(24L, 5);
        StairReservation stair = ground.stair().orElseThrow();
        DoorPlan plan = DoorPlanner.plan(ground);
        String hostRoomId = stair.hostRoomId();
        assertEquals("living", hostRoomId);
        assertEquals(plan.roomTypes().size(), plan.reachableRoomIds().size());
        assertEquals(ground.floor().rooms().size(),
                plan.doors().size() + plan.passages().size() + plan.openRooms().size(),
                "the open stair edge is the only extra room edge");
        assertTrue(plan.passageAt(new GridPos(
                stair.entryDoorEdge().x() + stair.entryDoorEdge().side().dx(),
                ground.floor().floorY(),
                stair.entryDoorEdge().z() + stair.entryDoorEdge().side().dz())).isEmpty(),
                "the open stair edge is not a passage");
        assertTrue(plan.doorWallCells().isEmpty()
                        || plan.doors().stream().allMatch(door -> door.kind() == DoorKind.ROOM
                                || door.kind() == DoorKind.ENTRY));
    }

    @Test
    void entryDoorStaysADoorAndIsNotAPassage() {
        GroundFloorPlan ground = TestPlans.straight(24L, 5);
        DoorPlan plan = DoorPlanner.plan(ground);
        Door entry = plan.doors().stream()
                .filter(door -> door.kind() == DoorKind.ENTRY)
                .findFirst()
                .orElseThrow();
        assertEquals(plan.entryWallCell(), entry.wallCell());
        assertTrue(plan.passageAt(entry.wallCell()).isEmpty());
        assertTrue(plan.doors().stream().anyMatch(door -> door.kind() == DoorKind.ENTRY));
    }

    @Test
    void corridorConnectionIsAPassageAndHasNoDoor() {
        Fixture fixture = corridorFixture();
        DoorPlan plan = DoorPlanner.plan(
                fixture.floor(), fixture.shell(), Optional.empty(),
                fixture.landing(), new BoundaryEdge(0, 0, Side.NORTH));

        Passage corridorPassage = plan.passages().stream()
                .filter(passage -> plan.roomTypes().get(passage.roomA()) == RoomType.CORRIDOR
                        || plan.roomTypes().get(passage.roomB()) == RoomType.CORRIDOR)
                .findFirst()
                .orElseThrow();
        assertEquals(1, plan.passages().size());
        assertEquals(2, fixture.shell().wallAt(corridorPassage.wallCell())
                .orElseThrow().roomIds().size());
        assertTrue(plan.roomTypes().get(corridorPassage.roomA()) == RoomType.CORRIDOR
                || plan.roomTypes().get(corridorPassage.roomB()) == RoomType.CORRIDOR);
        assertFalse(plan.doorWallCells().contains(corridorPassage.wallCell().x(), corridorPassage.wallCell().z()));
        assertTrue(plan.doors().stream().noneMatch(door ->
                "corridor".equals(door.roomA()) || "corridor".equals(door.roomB())));
        assertEquals(3, plan.doors().size() + plan.passages().size());
        assertEquals(3, plan.reachableRoomIds().size());
        assertEquals(1, plan.passageAt(corridorPassage.wallCell()).stream().count());
    }

    @Test
    void exteriorWallCannotBeAPassage() {
        Fixture fixture = corridorFixture();
        Passage passage = new Passage(
                new GridPos(5, 64, 0), Side.EAST, "corridor", "kitchen");
        WallInfo exterior = new WallInfo(
                passage.wallCell(), Set.of("corridor", "kitchen"),
                true, false, false);
        Map<GridPos, WallInfo> walls = new LinkedHashMap<>(fixture.shell().walls());
        walls.put(exterior.pos(), exterior);
        BuildingShell shell = new BuildingShell(
                fixture.shell().site(), fixture.shell().structuralCells(),
                fixture.shell().floorCells(), fixture.shell().shaftCells(),
                fixture.shell().wallCells(), fixture.shell().openOutdoorCells(),
                fixture.shell().exteriorWallCells(), fixture.shell().interiorWallCells(),
                fixture.shell().sharedWallCells(), fixture.shell().shaftWallCells(),
                walls, fixture.shell().entryWallCell());
        assertThrows(IllegalArgumentException.class,
                () -> DoorPlan.validatePassages(
                        shell,
                        Map.of(
                                "living", RoomType.LIVING,
                                "kitchen", RoomType.KITCHEN,
                                "corridor", RoomType.CORRIDOR),
                        List.of(passage), fixture.shell().entryWallCell()));
    }

    @Test
    void sameSeedKeepsPassagesAndDifferentSeedHasPassages() {
        DoorPlan first = DoorPlanner.plan(TestPlans.straight(24L, 5));
        DoorPlan again = DoorPlanner.plan(TestPlans.straight(24L, 5));
        assertEquals(first, again);
        DoorPlan other = DoorPlanner.plan(TestPlans.straight(26L, 5));
        assertNotEquals(first, other);
        assertEquals(first.roomTypes().size(),
                first.doors().size() + first.passages().size() + first.openRooms().size(),
                "the open stair edge is the only extra edge in the door tree");
    }

    private static Fixture corridorFixture() {
        int floorY = 64;
        CellSet site = CellSet.of(new RectInt(-1, 9, -2, 3));
        CellSet livingCells = CellSet.of(new RectInt(0, 2, 0, 2));
        CellSet kitchenCells = CellSet.of(new RectInt(3, 5, 0, 2));
        CellSet corridorCells = CellSet.of(new RectInt(6, 8, 0, 2));
        // The entrance opens straight into the living room; the middle room is a
        // public kitchen so the entry door and one room door keep the tree shape.
        RoomPlan living = new RoomPlan(
                "living", new RoomSpec(RoomType.LIVING, 1, 1),
                true, livingCells, CellSet.of(), Set.of());
        RoomPlan kitchen = new RoomPlan(
                "kitchen", new RoomSpec(RoomType.KITCHEN, 1, 1),
                true, kitchenCells, CellSet.of(), Set.of());
        RoomPlan corridor = new RoomPlan(
                "corridor", new RoomSpec(RoomType.CORRIDOR, 1, 1),
                true, corridorCells, CellSet.of(), Set.of());
        FloorPlan floor = new FloorPlan(
                0, floorY, site, List.of(living, kitchen, corridor), CellSet.of());
        CellSet structural = floor.structuralCells();
        CellSet floorCells = floor.floorCells();
        CellSet wallCells = floor.wallCells();
        GridPos entryWall = new GridPos(0, floorY, -1);
        CellSet exteriorCells = CellSet.of(new RectInt(0, 1, -1, 0));

        Map<GridPos, WallInfo> walls = new LinkedHashMap<>();
        for (CellSet.Cell cell : wallCells) {
            Set<String> roomIds = new TreeSet<>();
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                for (RoomPlan room : floor.rooms()) {
                    if (room.cells().contains(x, z)) {
                        roomIds.add(room.id());
                    }
                }
            }
            GridPos pos = new GridPos(cell.x(), floorY, cell.z());
            boolean entryDoorWall = pos.equals(entryWall);
            walls.put(pos, new WallInfo(
                    pos, roomIds, entryDoorWall, false, entryDoorWall));
        }
        CellSet shared = CellSet.builder().build();
        CellSet interior = CellSet.builder().build();
        for (Map.Entry<GridPos, WallInfo> wallEntry : walls.entrySet()) {
            if (wallEntry.getValue().roomIds().size() == 2) {
                shared = shared.union(CellSet.of(new RectInt(
                        wallEntry.getKey().x(), wallEntry.getKey().x() + 1,
                        wallEntry.getKey().z(), wallEntry.getKey().z() + 1)));
            }
            if (!wallEntry.getValue().exterior()) {
                interior = interior.union(CellSet.of(new RectInt(
                        wallEntry.getKey().x(), wallEntry.getKey().x() + 1,
                        wallEntry.getKey().z(), wallEntry.getKey().z() + 1)));
            }
        }
        BuildingShell shell = new BuildingShell(
                site, structural, floorCells, CellSet.of(), wallCells,
                site.difference(structural), exteriorCells, interior, shared,
                CellSet.of(), walls, entryWall);
        CellSet landing = CellSet.of(new RectInt(0, 2, -2, -1));
        return new Fixture(floor, shell, landing);
    }

    private record Fixture(FloorPlan floor, BuildingShell shell, CellSet landing) {
    }
}