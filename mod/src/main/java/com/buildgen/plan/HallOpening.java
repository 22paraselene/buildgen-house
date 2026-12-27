package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;

/** One traversable graph edge with a whole, contiguous wall opening rather than a door leaf. */
public record HallOpening(String roomA, String roomB, Side normal, CellSet columns, boolean entry) {
    public HallOpening {
        if (columns.isEmpty() || !columns.isConnected() || entry != Door.OUTSIDE.equals(roomB)) {
            throw new IllegalArgumentException("hall opening needs one contiguous wall segment");
        }
    }

    CellSet approaches(RoomPlan room) {
        if (!room.id().equals(roomA) && !room.id().equals(roomB)) return CellSet.of();
        var access = CellSet.builder();
        for (CellSet.Cell col : columns) {
            for (int sign : new int[]{-1, 1}) {
                int x = col.x() + sign * normal.dx(), z = col.z() + sign * normal.dz();
                if (room.cells().contains(x, z)) access.add(new RectInt(x, x + 1, z, z + 1));
            }
        }
        return access.build();
    }
}
