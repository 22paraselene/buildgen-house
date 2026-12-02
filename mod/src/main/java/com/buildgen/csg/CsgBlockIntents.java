package com.buildgen.csg;

import com.buildgen.plan.BlockIntent;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.LocalPos;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Writes a finished {@link CsgBuilding} to {@link BlockIntent}s by walking the
 * two final, disjoint volumes once: the solid gets wall/floor/ceiling states and
 * the air gets {@link BlockSpec#AIR}. There is no fill-then-carve pass — a cell
 * belongs to exactly one of the two volumes — so every position appears exactly
 * once.
 *
 * <p>The emitted {@link LocalPos} uses plan {@code (x, z)} and a
 * floor-relative {@code y}; the prototype does not apply the production
 * forward offset. Air priority is lower than every solid priority, matching the
 * "air is the baseline, solid overwrites it" ordering used elsewhere.</p>
 */
public final class CsgBlockIntents {
    public static final int AIR_PRIORITY = 0;
    public static final int FLOOR_PRIORITY = 10;
    public static final int CEILING_PRIORITY = 10;
    public static final int WALL_PRIORITY = 20;

    private CsgBlockIntents() {
    }

    public static List<BlockIntent> write(
            CsgBuilding building,
            BlockSpec wall,
            BlockSpec floor,
            BlockSpec ceiling) {
        Objects.requireNonNull(building, "building");
        Objects.requireNonNull(wall, "wall");
        Objects.requireNonNull(floor, "floor");
        Objects.requireNonNull(ceiling, "ceiling");

        List<BlockIntent> out = new ArrayList<>(building.solid().size() + building.air().size());
        Set<LocalPos> seen = new HashSet<>();
        for (CsgCell cell : building.solid()) {
            BlockSpec state;
            String owner;
            int priority;
            if (cell.y() == building.floorY()) {
                state = floor;
                owner = "csg.floor";
                priority = FLOOR_PRIORITY;
            } else if (cell.y() == building.ceilingY()) {
                state = ceiling;
                owner = "csg.ceiling";
                priority = CEILING_PRIORITY;
            } else {
                state = wall;
                owner = "csg.wall";
                priority = WALL_PRIORITY;
            }
            add(out, seen, cell, state, owner, priority, building.floorY());
        }
        for (CsgCell cell : building.air()) {
            add(out, seen, cell, BlockSpec.AIR, "csg.air", AIR_PRIORITY, building.floorY());
        }
        return List.copyOf(out);
    }

    private static void add(
            List<BlockIntent> out,
            Set<LocalPos> seen,
            CsgCell cell,
            BlockSpec state,
            String owner,
            int priority,
            int floorY) {
        LocalPos pos = new LocalPos(cell.x(), cell.y() - floorY, cell.z());
        if (!seen.add(pos)) {
            throw new IllegalStateException(
                    "two intents for one position: " + pos);
        }
        out.add(new BlockIntent(pos, state, owner, priority));
    }
}