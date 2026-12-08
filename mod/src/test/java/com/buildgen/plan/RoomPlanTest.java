package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RoomPlanTest {
    @Test
    void envelopeStaysAtTheCreationRectangleAfterCarve() {
        RectInt envelope = new RectInt(0, 10, 0, 10);
        CellSet cells = CellSet.of(envelope);
        RoomPlan room = new RoomPlan(
                "living", new RoomSpec(RoomType.LIVING, 4, 4), true,
                cells, CellSet.of(), Set.of(), RoomPlan.cornerCellsOf(cells),
                Set.of(), envelope);

        RoomPlan carved = room.withCells(CellSet.of(new RectInt(0, 10, 0, 5)));

        assertEquals(new RectInt(0, 10, 0, 5), carved.bounds().orElseThrow());
        assertEquals(envelope, carved.envelopeBounds().orElseThrow());
    }
}
