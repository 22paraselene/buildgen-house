package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.Direction;

/**
 * Rectangular annex whose usable part is {@code rectangle \ host structure}:
 * the host bites into one full rectangle instead of the shed inventing a
 * stepped footprint. Roof and eave follow the rectangle perimeter; columns
 * already occupied by the host / 2F projection are simply left out.
 */
record ShackPlan(
        Side entranceSide,
        Direction outward,
        Direction along,
        int floorY,
        RectInt rectangle,
        List<ShackFurniturePacker.Placement> placements,
        CellSet floor,
        CellSet bodies,
        CellSet clearances,
        CellSet reserved,
        List<CellSet.Cell> posts,
        CellSet roofMain,
        CellSet eaveLip) {

    ShackPlan {
        Objects.requireNonNull(entranceSide, "entranceSide");
        Objects.requireNonNull(outward, "outward");
        Objects.requireNonNull(along, "along");
        Objects.requireNonNull(rectangle, "rectangle");
        Objects.requireNonNull(placements, "placements");
        Objects.requireNonNull(floor, "floor");
        Objects.requireNonNull(bodies, "bodies");
        Objects.requireNonNull(clearances, "clearances");
        Objects.requireNonNull(reserved, "reserved");
        Objects.requireNonNull(posts, "posts");
        Objects.requireNonNull(roofMain, "roofMain");
        Objects.requireNonNull(eaveLip, "eaveLip");
        placements = List.copyOf(placements);
        posts = List.copyOf(posts);
    }

    static boolean supported(CellSet roof, CellSet posts, CellSet host) {
        if (roof.isEmpty()) return false;
        for (var panel : roof.components4()) {
            if (panel.intersection(posts).isEmpty() && panel.dilate4().intersection(host).isEmpty()) return false;
        }
        return true;
    }

    java.util.Optional<ShackFurniturePacker.Placement> placement(String id) {
        return placements.stream().filter(p -> p.piece().id().equals(id)).findFirst();
    }

    /** Inclusive cell rectangle of the full candidate, including bitten cells. */
    RectInt interior() {
        return rectangle;
    }
}
