package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RoomPlanTest {
    @Test
    void carveMovesProjectionPostsAndCeilingWithTheRoom() {
        CellSet cells = CellSet.of(new RectInt(0, 10, 0, 10));
        RoomPlan room = new RoomPlan(
                "living", new RoomSpec(RoomType.LIVING, 4, 4), true,
                cells, CellSet.of(), Set.of(), RoomPlan.cornerCellsOf(cells), Set.of());

        RoomPlan carved = room.withCells(CellSet.of(new RectInt(0, 10, 0, 5)));

        assertRoomUsesCurrentCube(carved, new RectInt(0, 10, 0, 5));
    }

    @Test
    void wholeRoomMoveDropsThePreviousProjectionColumn() {
        CellSet cells = CellSet.of(new RectInt(0, 5, 11, 16));
        RoomPlan room = new RoomPlan(
                "study", new RoomSpec(RoomType.STUDY, 5, 5), true,
                cells, CellSet.of(), Set.of());

        RoomPlan moved = room.withCells(CellSet.of(new RectInt(1, 6, 11, 16)));

        assertRoomUsesCurrentCube(moved, new RectInt(1, 6, 11, 16));
    }

    private static void assertRoomUsesCurrentCube(RoomPlan room, RectInt clearBounds) {
        assertEquals(clearBounds, room.bounds().orElseThrow());
        assertEquals(clearBounds.expand(1), room.projectionCube());
        assertEquals(RoomPlan.cornerCellsOf(room.cells()), room.cornerPostCells());
        assertEquals(RoomCeilingPlan.of(room.cells()), room.ceilingPlan());
    }
}
