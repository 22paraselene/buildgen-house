package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import java.util.Optional;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class StairReservationTest {
    @Test
    void validStraightRoomNeedsFiveToSixTreadsAndMirroredDoors() {
        StairReservation stair = TestPlans.straight(12L, 5).stair().orElseThrow();
        assertEquals(StairKind.STRAIGHT, stair.kind());
        assertEquals(5, stair.treadCount());
        assertEquals(stair.entryDoorEdge().side(), stair.upperDoorEdge().side());
    }

    @Test
    void wrongRoomLengthIsRejected() {
        StairReservation valid = TestPlans.straight(12L, 5).stair().orElseThrow();
        CellSet tooShort = CellSet.of(new RectInt(0, 5, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> new StairReservation(
                StairKind.STRAIGHT,
                valid.hostRoomId(),
                tooShort,
                new BoundaryEdge(0, 0, Side.NORTH),
                new BoundaryEdge(4, 0, Side.NORTH),
                Optional.empty(),
                Optional.of(Orientation.of(Direction.EAST)),
                5));
    }

    @Test
    void doorsOnOppositeLongSidesAreRejected() {
        StairReservation valid = TestPlans.straight(12L, 5).stair().orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> new StairReservation(
                StairKind.STRAIGHT,
                valid.hostRoomId(),
                valid.cells(),
                new BoundaryEdge(0, 0, Side.NORTH),
                new BoundaryEdge(6, 1, Side.SOUTH),
                Optional.empty(),
                Optional.of(Orientation.of(Direction.EAST)),
                5));
    }

    @Test
    void ascentMustRunAwayFromTheEntry() {
        StairReservation valid = TestPlans.straight(12L, 5).stair().orElseThrow();
        Orientation ascent = valid.ascentFacing().orElseThrow();
        Orientation wrongWay = Orientation.of(ascent.facing().getOpposite());
        assertThrows(IllegalArgumentException.class, () -> new StairReservation(
                StairKind.STRAIGHT,
                valid.hostRoomId(),
                valid.cells(),
                valid.entryDoorEdge(),
                valid.upperDoorEdge(),
                Optional.empty(),
                Optional.of(wrongWay),
                5));
    }

    @Test
    void straightRoomRejectsMoreTreadsThanTheTallestStoreyAllows() {
        StairReservation valid = TestPlans.straight(12L, 6).stair().orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> new StairReservation(
                StairKind.STRAIGHT,
                valid.hostRoomId(),
                CellSet.of(new RectInt(0, 10, 0, 2)),
                new BoundaryEdge(0, 0, Side.NORTH),
                new BoundaryEdge(9, 0, Side.NORTH),
                Optional.empty(),
                Optional.of(Orientation.of(Direction.EAST)),
                8));
    }

    @Test
    void spiralRoomNeedsTwoTreadsPerStoreyAndItsComputedExit() {
        StairReservation valid = TestPlans.spiral(2L).stair().orElseThrow();
        assertEquals(10, valid.treadCount());
        assertThrows(IllegalArgumentException.class, () -> new StairReservation(
                StairKind.SPIRAL,
                valid.hostRoomId(),
                valid.cells(),
                valid.entryDoorEdge(),
                valid.upperDoorEdge(),
                valid.turnDirection(),
                valid.ascentFacing(),
                5));
    }
}