package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.Direction;

/**
 * Geometry of the L-shaped open blacksmith shack. The annex hugs real exterior
 * wall faces near the entrance: tall furnaces are backed by the host wall, and
 * the two low fixtures form the return edge far from the entrance. The floor
 * and roof are the union of the reserved footprints (body plus two clearance
 * rows each) and the entry passage, never a fixed square.
 */
record ShackPlan(
        Side entranceSide,
        Direction outward,
        Direction along,
        int sideSign,
        int floorY,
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
        if (sideSign != 1 && sideSign != -1) {
            throw new IllegalArgumentException("sideSign must be +1 or -1");
        }
    }

    Optional<ShackFurniturePacker.Placement> placement(String id) {
        return placements.stream().filter(p -> p.piece().id().equals(id)).findFirst();
    }

    /** Inclusive cell rectangle of the actual floor outline. */
    RectInt interior() {
        return floor.bounds().orElseThrow();
    }

    int sideAlong() {
        return sideSign;
    }
}