package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class OrientationTest {
    private static final GridPos ORIGIN = new GridPos(0, 64, 0);

    @Test
    void fourClockwiseRotationsRestoreFacing() {
        Orientation orientation = Orientation.of(Direction.NORTH);
        for (int i = 0; i < 4; i++) {
            orientation = orientation.next();
        }
        assertEquals(Direction.NORTH, orientation.facing());
    }

    @Test
    void doorPositionAndOutwardNormalForAllFacings() {
        Map<Direction, GridPos> doorPositions = Map.of(
                Direction.NORTH, new GridPos(0, 64, -1),
                Direction.EAST, new GridPos(1, 64, 0),
                Direction.SOUTH, new GridPos(0, 64, 1),
                Direction.WEST, new GridPos(-1, 64, 0));

        for (Direction facing : doorPositions.keySet()) {
            Orientation orientation = Orientation.of(facing);
            assertEquals(doorPositions.get(facing), orientation.toWorld(ORIGIN, new LocalPos(0, 0, 1)),
                    "door position for " + facing);
            assertEquals(facing.getOpposite(), orientation.outwardNormal(),
                    "door normal must face the player for " + facing);
        }
    }

    @Test
    void localOriginMapsToWorldOrigin() {
        for (Direction facing : new Direction[] {
                Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST }) {
            assertEquals(ORIGIN, Orientation.of(facing).toWorld(ORIGIN, new LocalPos(0, 0, 0)),
                    "local origin for " + facing);
        }
    }

    @Test
    void rightAxisFollowsPlayerRightHand() {
        assertEquals(new GridPos(1, 64, 0), Orientation.of(Direction.NORTH)
                .toWorld(ORIGIN, new LocalPos(1, 0, 0)));
        assertEquals(new GridPos(0, 64, 1), Orientation.of(Direction.EAST)
                .toWorld(ORIGIN, new LocalPos(1, 0, 0)));
    }
}