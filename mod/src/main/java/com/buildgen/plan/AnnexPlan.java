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
        ShackPlan shack, java.util.Optional<DoorSite> workDoor,
        java.util.Optional<DoorSite> exteriorDoor) {
    AnnexPlan(RoomPlan room, RectInt rectangle, CellSet roofMain, CellSet eaveLip, ShackPlan shack) {
        this(room, rectangle, roofMain, eaveLip, shack, java.util.Optional.empty(),
                java.util.Optional.empty());
    }

    AnnexPlan(RoomPlan room, RectInt rectangle, CellSet roofMain, CellSet eaveLip,
            ShackPlan shack, java.util.Optional<DoorSite> workDoor) {
        this(room, rectangle, roofMain, eaveLip, shack, workDoor, java.util.Optional.empty());
    }

    AnnexPlan {
        Objects.requireNonNull(workDoor, "workDoor");
        Objects.requireNonNull(exteriorDoor, "exteriorDoor");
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
