package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import java.util.HashMap;
import java.util.Map;

/** The actual wall rows reserved for hall openings, derived before structure is drawn. */
record HallClearance(int floorY, Map<Long, Integer> tops) {
    static final HallClearance NONE = new HallClearance(0, Map.of());

    static HallClearance of(DoorPlan doors, RoofPlan roof, int floorY) {
        if (doors.hallOpenings().isEmpty()) return NONE;
        Map<Long, Integer> tops = new HashMap<>();
        for (HallOpening opening : doors.hallOpenings()) {
            boolean vestibule = opening.entry() || doors.roomTypes().get(opening.roomA()) == RoomType.ENTRY_HALL
                    || doors.roomTypes().get(opening.roomB()) == RoomType.ENTRY_HALL;
            for (CellSet.Cell col : opening.columns()) {
                int ceiling = Integer.MAX_VALUE;
                for (RoofPlan.Authored piece : roof.authoredPieces()) {
                    for (RoomPlan room : piece.rooms()) {
                        int sign = room.id().equals(opening.roomA()) ? -1 : room.id().equals(opening.roomB()) ? 1 : 0;
                        if (sign == 0) continue;
                        // A lintel belongs below both rooms' wall tops, not in an adjacent slope or gable.
                        ceiling = Math.min(ceiling, piece.baseY());
                    }
                }
                if (ceiling == Integer.MAX_VALUE || ceiling - floorY < (vestibule ? 6 : 4)) {
                    throw new PlanValidationException("doors", "hall opening leaves no supported lintel at " + col);
                }
                tops.put(CellSet.columnKey(col.x(), col.z()), vestibule ? floorY + 4 : ceiling - 2);
            }
        }
        return new HallClearance(floorY, Map.copyOf(tops));
    }

    boolean contains(int x, int y, int z) {
        return y > floorY && y <= tops.getOrDefault(CellSet.columnKey(x, z), floorY);
    }

    void validate(ComponentContext context, java.util.List<BlockIntent> intents, DoorPlan doors) {
        if (tops.isEmpty()) return;
        var world = ComponentWorld.of(intents, floorY);
        for (HallOpening opening : doors.hallOpenings()) for (CellSet.Cell col : opening.columns()) {
            int top = tops.get(CellSet.columnKey(col.x(), col.z()));
            for (int y = floorY; y <= top + 1; y++) {
                BlockIntent block = world.get(context.toLocal(col.x(), y, col.z()));
                boolean air = block == null || block.state().equals(BlockSpec.AIR);
                if (air != (y > floorY && y <= top)) {
                    throw new PlanValidationException("doors", "hall opening blocked or missing floor/lintel at "
                            + new GridPos(col.x(), y, col.z()));
                }
            }
            for (int sign : new int[]{-1, 1}) {
                for (int y = 1; y <= 2; y++) {
                    int x = col.x() + sign * opening.normal().dx(), z = col.z() + sign * opening.normal().dz();
                    BlockIntent block = world.get(context.toLocal(x, floorY + y, z));
                    if (block != null && !block.state().equals(BlockSpec.AIR)) throw new PlanValidationException("doors",
                            "hall approach blocked by " + block.owner() + " at " + new GridPos(x, floorY + y, z));
                }
            }
        }
    }
}
