package com.buildgen.plan;

import com.buildgen.geom.Side;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;

/**
 * Window sill with a width that follows the window: a bottom stair turns each
 * end of the run and bottom slabs continue the middle, so a 1-, 2- or 3-wide
 * window reads as one sill instead of isolated blocks.
 *
 * <p>Before placing, every outside cell of the run is checked: a wall face or a
 * higher-priority block there (window, door, roof, another component) rejects
 * the whole run, so a sill never floats partially or overwrites structure.</p>
 */
public final class WindowSillComponent implements HouseComponent {
    public static final String ID = "window_sill";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        return Phase.AFTER_OPENINGS;
    }

    @Override
    public void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out) {
        Map<LocalPos, Integer> occupied = new HashMap<>();
        for (BlockIntent intent : out) {
            occupied.merge(intent.pos(), intent.priority(), Math::max);
        }
        // A 1F sill would sit on the ground beside the wall, so only the upper
        // storey gets sills; the 1F faces stay clean.
        if (context.twoStorey() && context.upperShell().isPresent()) {
            for (PlacedWindowRun run : context.upperWindowRuns()) {
                attachRun(context.upperShell().orElseThrow(), context.materials(),
                        context.orientation(), context.floorY(), run, occupied, out);
            }
        }
    }

    static void attachRun(
            BuildingShell shell,
            com.buildgen.style.MaterialPalette materials,
            Orientation orientation,
            int floorY,
            PlacedWindowRun run,
            Map<LocalPos, Integer> occupied,
            List<BlockIntent> out) {
        Side outside = run.outside();
        List<LocalPos> targets = new java.util.ArrayList<>();
        for (int i = 0; i < run.width(); i++) {
            int x = run.columnX(i) + outside.dx();
            int z = run.columnZ(i) + outside.dz();
            if (shell.wallCells().contains(x, z)) {
                return;
            }
            // A sill sits one row below the window bottom, like a real sill course.
            LocalPos pos = new LocalPos(x, run.bottomY() - 1 - floorY,
                    z + HouseBlockPlanner.FORWARD_OFFSET);
            Integer priority = occupied.get(pos);
            if (priority != null && priority >= HouseBlockPlanner.OPENING_PRIORITY) {
                return;
            }
            targets.add(pos);
        }
        // Glyph-style arrows read as the viewer sees the stair; the block state
        // facing points the opposite way, so mirror it for the end stairs.
        Direction outward = orientation
                .toWorldDirection(directionOf(outside).getOpposite());
        for (int i = 0; i < targets.size(); i++) {
            boolean end = i == 0 || i == targets.size() - 1;
            BlockSpec state = end
                    ? BlockSpec.stair(materials.stairs().id(), outward, false)
                    : BlockSpec.slab(materials.slab().id(), false);
            out.add(new BlockIntent(targets.get(i), state, "component.window_sill",
                    HouseBlockPlanner.OPENING_PRIORITY));
        }
    }

    private static Direction directionOf(Side side) {
        return switch (side) {
            case NORTH -> Direction.NORTH;
            case EAST -> Direction.EAST;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
        };
    }
}