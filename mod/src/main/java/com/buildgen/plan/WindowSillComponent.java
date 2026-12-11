package com.buildgen.plan;

import com.buildgen.geom.Side;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Window sill: a bottom slab on the outside face of every window column, at the
 * window's bottom row. It is the first real component consumer — purely
 * additive, so it proves the component seam without touching layout, walls or
 * roofs.
 */
public final class WindowSillComponent implements HouseComponent {
    public static final String ID = "window_sill";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out) {
        Set<Long> placed = new HashSet<>();
        for (PlacedWindow window : context.groundWindows()) {
            addSill(context, context.groundShell(), window, placed, out);
        }
        if (context.twoStorey() && context.upperShell().isPresent()) {
            for (PlacedWindow window : context.upperWindows()) {
                addSill(context, context.upperShell().orElseThrow(), window, placed, out);
            }
        }
    }

    private static void addSill(
            ComponentContext context,
            BuildingShell shell,
            PlacedWindow window,
            Set<Long> placed,
            List<BlockIntent> out) {
        if (!placed.add(((long) window.x() << 32) ^ (window.z() & 0xFFFFFFFFL))) {
            return;
        }
        Side outside = outsideSide(shell, window.x(), window.z());
        if (outside == null) {
            return;
        }
        int x = window.x() + outside.dx();
        int z = window.z() + outside.dz();
        out.add(new BlockIntent(
                new LocalPos(x, window.bottomY() - context.floorY(),
                        z + HouseBlockPlanner.FORWARD_OFFSET),
                BlockSpec.slab(context.materials().slab().id(), false),
                "component.window_sill",
                HouseBlockPlanner.OPENING_PRIORITY));
    }

    /** The first horizontal side of a window wall cell that is open air on this shell. */
    private static Side outsideSide(BuildingShell shell, int x, int z) {
        for (Side side : Side.values()) {
            int nx = x + side.dx();
            int nz = z + side.dz();
            if (!shell.floorCells().contains(nx, nz) && !shell.wallCells().contains(nx, nz)) {
                return side;
            }
        }
        return null;
    }
}