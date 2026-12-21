package com.buildgen.plan;

import java.util.List;

/**
 * Furniture-only pass for the formal shack annex. The annex room, its site
 * masks and furniture placement were committed to {@link FloorPlan} before the
 * house block pass; this pass only materialises the furniture tokens after
 * doors and before windows, so window clearance still sees them. It never
 * writes structure and never selects the annex site.
 */
public final class ShackFurnitureComponent implements HouseComponent {
    @Override
    public String id() {
        return ShackComponent.ID;
    }

    @Override
    public Phase phase() {
        return Phase.AFTER_OPENINGS;
    }

    @Override
    public void attach(ComponentContext context, ComponentSetting setting,
            List<BlockIntent> out) {
        for (AnnexPlan annex : context.ground().floor().annexPlans()) {
            if (annex.room().spec().type() == RoomType.SHACK) {
                out.addAll(ShackComponent.renderFurniture(context, annex.shack()));
                return;
            }
        }
    }
}