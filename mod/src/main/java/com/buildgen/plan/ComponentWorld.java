package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Priority-resolved block view shared by component placement and rendering. */
final class ComponentWorld {
    private final Map<LocalPos, BlockIntent> byPosition = new HashMap<>();
    private final Map<GridPos, String> owners = new HashMap<>();
    private final int floorY;

    private ComponentWorld(int floorY) {
        this.floorY = floorY;
    }

    static ComponentWorld of(Iterable<BlockIntent> intents, int floorY) {
        ComponentWorld world = new ComponentWorld(floorY);
        for (BlockIntent intent : intents) {
            world.put(intent);
        }
        return world;
    }

    BlockIntent get(LocalPos pos) {
        return byPosition.get(pos);
    }

    Collection<BlockIntent> values() {
        return byPosition.values();
    }

    Map<GridPos, String> owners() {
        return owners;
    }

    void put(BlockIntent candidate) {
        BlockIntent existing = byPosition.get(candidate.pos());
        if (existing != null && !existing.state().equals(candidate.state())
                && existing.priority() == candidate.priority()) {
            throw new PlanValidationException("conflict",
                    "组件位置 " + candidate.pos() + " 同时要求 " + existing.state().id()
                            + "（" + existing.owner() + "）与 " + candidate.state().id()
                            + "（" + candidate.owner() + "）");
        }
        if (existing == null || candidate.priority() >= existing.priority()) {
            byPosition.put(candidate.pos(), candidate);
            owners.put(new GridPos(candidate.pos().right(), candidate.pos().y() + floorY,
                    candidate.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET), candidate.owner());
        }
    }

    /** Door columns on one actual storey; other floors do not constrain it. */
    CellSet doorColumns(int storeyFloorY, int ceilingY) {
        CellSet.Builder doors = CellSet.builder();
        for (BlockIntent intent : byPosition.values()) {
            int planY = intent.pos().y() + floorY;
            if (!intent.owner().startsWith("door.")
                    || intent.state().property("hinge").isEmpty()
                    || planY < storeyFloorY || planY >= ceilingY) {
                continue;
            }
            int x = intent.pos().right();
            int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
            doors.add(new RectInt(x, x + 1, z, z + 1));
        }
        return doors.build();
    }
}
