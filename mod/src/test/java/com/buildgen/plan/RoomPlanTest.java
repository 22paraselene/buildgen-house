package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RoomPlanTest {
    @Test
    void carveKeepsTheCubeButMovesPostsAndCeilingWithTheRoom() {
        RectInt envelope = new RectInt(0, 10, 0, 10);
        CellSet cells = CellSet.of(envelope);
        RoomPlan room = new RoomPlan(
                "living", new RoomSpec(RoomType.LIVING, 4, 4), true,
                cells, CellSet.of(), Set.of(), RoomPlan.cornerCellsOf(cells),
                Set.of(), envelope);

        RoomPlan carved = room.withCells(CellSet.of(new RectInt(0, 10, 0, 5)));

        assertEquals(new RectInt(0, 10, 0, 5), carved.bounds().orElseThrow());
        // Design §2.4: the projection stays the room's cube, never the carved L.
        assertEquals(envelope, carved.envelopeBounds().orElseThrow());
        // Design §2.2: posts and ceiling sit on the walls that exist now, so a
        // carve moves them with the room instead of leaving them outside it.
        assertEquals(RoomPlan.cornerCellsOf(carved.cells()), carved.cornerPostCells());
        assertEquals(RoomCeilingPlan.of(carved.cells()), carved.ceilingPlan());
    }
}