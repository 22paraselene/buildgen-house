package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigException;
import com.buildgen.geom.CellSet;
import java.util.List;
import net.minecraft.core.Direction;

/** One hanging block per eligible region. Never target the support or replace an occupied cell. */
final class AtticLantern {
    private static final String ID = "attic_lantern";

    private AtticLantern() {}

    static void place(ComponentContext context, AtticSpace attic, ComponentWorld world,
            List<BlockIntent> out, CellSet exits) {
        ComponentProfile profile = context.style().components().get(ID);
        if (profile == null) return;
        if (profile.widthVariant(3) == null) {
            throw new ConfigException("attic_lantern requires a width 3 variant");
        }
        var anchor = context.twoStorey() ? ComponentProfile.Anchor.STOREY_2 : ComponentProfile.Anchor.STOREY_1;
        int floor = context.roofY();
        for (CellSet region : attic.regions()) {
            var bounds = region.bounds().orElseThrow();
            int bestDistance = Integer.MAX_VALUE;
            GridPos chosen = null;
            for (var cell : region) {
                int x = cell.x(), z = cell.z();
                var column = attic.columns().get(new RoofPlan.Column(x, z));
                if (column.step() || column.clearance() < 3 || exits.contains(x, z)) continue;
                int y = floor + column.clearance();
                int distance = Math.abs(2 * x - bounds.x0() - bounds.x1() + 1)
                        + Math.abs(2 * z - bounds.z0() - bounds.z1() + 1);
                if (distance >= bestDistance || world.get(context.toLocal(x, y, z)) != null
                        || world.reserved(x, y, z)) continue;
                BlockIntent support = world.get(context.toLocal(x, y + 1, z));
                if (support == null || !(support.owner().equals("roof") || support.owner().equals("roof.upper"))
                        || !context.runtime().blocks().supportsHangingLantern(support.state())) continue;
                chosen = new GridPos(x, y, z);
                bestDistance = distance;
            }
            if (chosen == null) continue;
            int lampY = chosen.y();
            ComponentPlacement site = new ComponentPlacement(null, chosen.x(), chosen.z(),
                    Direction.SOUTH, Direction.NORTH, 3,
                    List.of(new ComponentPlacement.StoreySpan(anchor, lampY - 1, lampY + 1)), false);
            // Even a wider edited template cannot touch the roof or adjacent columns.
            ComponentProfileRenderer.render(context, profile, site, "component." + ID, world, out,
                    (pos, y, token) -> y == lampY && pos[0] == site.x() && pos[1] == site.z()
                            && world.get(context.toLocal(pos[0], y, pos[1])) == null);
        }
    }
}
