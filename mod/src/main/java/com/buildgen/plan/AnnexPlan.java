package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.Objects;

/**
 * One annex committed to a {@link FloorPlan}: the same {@link RoomPlan} model
 * as an ordinary room, plus the planner masks needed by its room-structure
 * profile ({@code ROOF_MAIN}/{@code EAVE_LIP}) and the specialist site/furniture
 * plan. Structure intents are produced by the main {@link RoomStructureRenderer}
 * floor pass, never by a component attach.
 */
record AnnexPlan(RoomPlan room, RectInt rectangle, CellSet roofMain, CellSet eaveLip,
        ShackPlan shack) {
    AnnexPlan {
        Objects.requireNonNull(room, "room");
        Objects.requireNonNull(rectangle, "rectangle");
        Objects.requireNonNull(roofMain, "roofMain");
        Objects.requireNonNull(eaveLip, "eaveLip");
        Objects.requireNonNull(shack, "shack");
        if (!room.spec().type().isAnnex()) {
            throw new IllegalArgumentException("annex room must use an annex RoomType: "
                    + room.spec().type());
        }
    }
}
