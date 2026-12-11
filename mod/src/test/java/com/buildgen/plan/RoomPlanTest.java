package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RoomPlanTest {
    @Test
    void envelopeFollowsTheCarvedCellsAndCeilingMovesWithIt() {
        RectInt envelope = new RectInt(0, 10, 0, 10);
        CellSet cells = CellSet.of(envelope);
        RoomPlan room = new RoomPlan(
                "living", new RoomSpec(RoomType.LIVING, 4, 4), true,
                cells, CellSet.of(), Set.of(), RoomPlan.cornerCellsOf(cells),
                Set.of(), envelope);

        RoomPlan carved = room.withCells(CellSet.of(new RectInt(0, 10, 0, 5)));

        assertEquals(new RectInt(0, 10, 0, 5), carved.bounds().orElseThrow());
        // A carve moves the room's edges: the projection rectangle and the
        // ceiling must follow, otherwise the lower roof covers phantom columns
        // and the beams hang over the old wall line.
        assertEquals(new RectInt(0, 10, 0, 5), carved.envelopeBounds().orElseThrow());
        assertEquals(RoomCeilingPlan.of(carved.cells()), carved.ceilingPlan());
        assertEquals(RoomPlan.cornerCellsOf(carved.cells()), carved.cornerPostCells());
    }
}
