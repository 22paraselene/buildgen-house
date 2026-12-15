package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FloorPlanTest {
    private static final CellSet EMPTY = CellSet.builder().build();
    private static final CellSet FOOTPRINT = CellSet.of(new RectInt(0, 10, 0, 10));

    @Test
    void cornerPostsSitOutsideTheWallEnvelope() {
        RoomPlan living = room("living", RoomType.LIVING, 5, 4, new RectInt(2, 7, 2, 6));
        FloorPlan plan = new FloorPlan(0, 64, FOOTPRINT, List.of(living), EMPTY);

        Set<String> posts = coords(living.cornerPostCells());
        assertEquals(Set.of("1,1", "7,1", "1,6", "7,6"), posts,
                "posts are the diagonal cells just outside the room rectangle");
        assertTrue(java.util.Collections.disjoint(posts, coords(plan.floorCells())),
                "a post never sits on indoor floor");
        assertTrue(java.util.Collections.disjoint(posts, coords(plan.structuralCells())),
                "the wall envelope is the orthogonal band, not the diagonal corner");
    }

    private static Set<String> coords(CellSet cells) {
        Set<String> keys = new java.util.HashSet<>();
        for (CellSet.Cell cell : cells) {
            keys.add(cell.x() + "," + cell.z());
        }
        return keys;
    }

    @Test
    void addRoomReturnsNewPlanAndKeepsOriginal() {
        FloorPlan base = new FloorPlan(0, 64, FOOTPRINT, List.of(), EMPTY);
        RoomPlan entry = room("entry", RoomType.ENTRY_HALL, 3, 3, new RectInt(1, 4, 1, 4));

        FloorPlan added = base.addRoom(entry);

        assertNotSame(base, added);
        assertEquals(0, base.rooms().size());
        assertEquals(1, added.rooms().size());
        assertSame(entry, added.roomById("entry").orElseThrow());
        assertTrue(base.roomById("entry").isEmpty());
    }

    @Test
    void replaceRoomReturnsNewPlanAndKeepsOriginal() {
        RoomPlan entry = room("entry", RoomType.ENTRY_HALL, 3, 3, new RectInt(1, 4, 1, 4));
        FloorPlan base = new FloorPlan(0, 64, FOOTPRINT, List.of(entry), EMPTY);
        RoomPlan larger = room("entry", RoomType.ENTRY_HALL, 4, 4, new RectInt(1, 5, 1, 5));

        FloorPlan replaced = base.replaceRoom(larger);

        assertNotSame(base, replaced);
        assertEquals(9, base.roomById("entry").orElseThrow().area());
        assertEquals(16, replaced.roomById("entry").orElseThrow().area());
        assertEquals(1, replaced.rooms().size());
    }

    @Test
    void envelopeIsFourNeighbourDilationNotBoundingBoxFill() {
        RoomPlan room = room("cell", RoomType.STORAGE, 1, 1, new RectInt(2, 3, 2, 3));
        FloorPlan plan = new FloorPlan(0, 64, FOOTPRINT, List.of(room), EMPTY);

        CellSet envelope = room.envelopeCells();

        assertEquals(5, envelope.size());
        assertTrue(envelope.contains(2, 2));
        assertTrue(envelope.contains(2, 3));
        assertTrue(envelope.contains(1, 2));
        assertTrue(envelope.contains(3, 2));
        assertTrue(envelope.contains(2, 1));
        assertFalse(envelope.contains(1, 1));
        assertFalse(envelope.contains(3, 3));
        assertEquals(5, plan.structuralCells().size());
        assertEquals(1, plan.floorCells().size());
        assertEquals(4, plan.wallCells().size());
    }

    @Test
    void separatedRoomsProduceWallGapAsStructuralComplement() {
        RoomPlan left = room("left", RoomType.STORAGE, 2, 2, new RectInt(1, 3, 1, 3));
        RoomPlan right = room("right", RoomType.STORAGE, 2, 2, new RectInt(4, 6, 1, 3));
        FloorPlan plan = new FloorPlan(0, 64, FOOTPRINT, List.of(left, right), EMPTY);

        CellSet structural = plan.structuralCells();
        CellSet floor = plan.floorCells();
        CellSet wall = plan.wallCells();

        assertEquals(8, floor.size());
        assertEquals(22, structural.size());
        assertEquals(14, wall.size());
        assertEquals(structural.difference(floor), wall);
        assertTrue(structural.contains(0, 1));
        assertTrue(structural.contains(6, 1));
        assertTrue(wall.contains(3, 1));
        assertTrue(wall.contains(3, 2));
        assertTrue(floor.contains(2, 1));
        assertFalse(wall.contains(2, 1));
    }

    @Test
    void protectedCellsRejectClearCellsButAllowWallBand() {
        RoomPlan storage = room("storage", RoomType.STORAGE, 2, 2, new RectInt(1, 3, 1, 3));
        CellSet clearProtected = CellSet.of(new RectInt(1, 2, 1, 2));
        assertThrows(IllegalArgumentException.class,
                () -> new FloorPlan(0, 64, FOOTPRINT, List.of(storage), clearProtected));

        CellSet wallProtected = CellSet.of(new RectInt(0, 1, 1, 2));
        FloorPlan plan = new FloorPlan(0, 64, FOOTPRINT, List.of(storage), wallProtected);
        assertEquals(wallProtected, plan.protectedCells());
        assertTrue(plan.wallCells().contains(0, 1));
        assertFalse(plan.floorCells().contains(0, 1));
    }

    @Test
    void constructorRejectsOverlapButAllowsWallBandOutsideFootprint() {
        RoomPlan living = room("living", RoomType.LIVING, 3, 3, new RectInt(1, 4, 1, 4));
        RoomPlan bedroom = room("bed", RoomType.BEDROOM, 2, 2, new RectInt(3, 5, 3, 5));
        assertThrows(IllegalArgumentException.class,
                () -> new FloorPlan(0, 64, FOOTPRINT, List.of(living, bedroom), EMPTY));

        CellSet smallSite = CellSet.of(new RectInt(0, 5, 0, 5));
        RoomPlan edge = room("edge", RoomType.STORAGE, 2, 2, new RectInt(0, 2, 0, 2));
        FloorPlan edgePlan = new FloorPlan(0, 64, smallSite, List.of(edge), EMPTY);
        assertTrue(edgePlan.structuralCells().contains(-1, 0));
    }

    @Test
    void publicSpaceRoomsShareAnEdgeWithoutWallAutomatically() {
        RoomPlan living = room("living", RoomType.LIVING, 2, 2, new RectInt(1, 3, 1, 3));
        RoomPlan corridor = room("corridor", RoomType.CORRIDOR, 2, 2, new RectInt(3, 5, 1, 3));
        FloorPlan plan = new FloorPlan(0, 64, FOOTPRINT, List.of(living, corridor), EMPTY);

        assertTrue(plan.roomById("living").orElseThrow()
                .openRoomIds().contains("corridor"));
        assertTrue(plan.roomById("corridor").orElseThrow()
                .openRoomIds().contains("living"));
    }

    @Test
    void privateRoomCannotShareAWallFreeEdgeWithPublicSpace() {
        RoomPlan living = room("living", RoomType.LIVING, 2, 2, new RectInt(1, 3, 1, 3));
        RoomPlan bedroom = room("bedroom", RoomType.BEDROOM, 2, 2, new RectInt(3, 5, 1, 3));
        assertThrows(IllegalArgumentException.class,
                () -> new FloorPlan(0, 64, FOOTPRINT, List.of(living, bedroom), EMPTY));

        RoomPlan separated = room("bedroom", RoomType.BEDROOM, 2, 2, new RectInt(4, 6, 1, 3));
        FloorPlan plan = new FloorPlan(0, 64, FOOTPRINT, List.of(living, separated), EMPTY);
        assertTrue(plan.wallCells().contains(3, 1),
                "a private room touching public space keeps a normal internal wall");
    }

    private static RoomPlan room(
            String id, RoomType type, int minWidth, int minHeight, RectInt cells) {
        return new RoomPlan(id, new RoomSpec(type, minWidth, minHeight), true,
                CellSet.of(cells), EMPTY, Set.of());
    }
}
