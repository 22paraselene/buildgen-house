package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RoomPlanTest {
    @Test
    void carveKeepsTheCreationCubePostsAndCeiling() {
        RectInt envelope = new RectInt(0, 10, 0, 10);
        CellSet cells = CellSet.of(envelope);
        RoomPlan room = new RoomPlan(
                "living", new RoomSpec(RoomType.LIVING, 4, 4), true,
                cells, CellSet.of(), Set.of(), RoomPlan.cornerCellsOf(cells),
                Set.of(), envelope);

        RoomPlan carved = room.withCells(CellSet.of(new RectInt(0, 10, 0, 5)));

        assertEquals(new RectInt(0, 10, 0, 5), carved.bounds().orElseThrow());
        // Design §2.2/§2.4: the projection stays the room's creation cube (a
        // rectangle, never the carved L), and the corner posts and ceiling are
        // the ones written at creation. Only a growth extends the cube.
        assertEquals(envelope, carved.envelopeBounds().orElseThrow());
        assertEquals(room.ceilingPlan(), carved.ceilingPlan());
        assertEquals(room.cornerPostCells(), carved.cornerPostCells());
    }
}