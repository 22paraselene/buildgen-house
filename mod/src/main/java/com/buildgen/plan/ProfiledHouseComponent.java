package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import java.util.List;

/** A component whose code selects sites and whose shared renderer writes its profile. */
public abstract class ProfiledHouseComponent implements HouseComponent {
    protected abstract ComponentProfile profile(ComponentContext context);

    /** The profile used for one placement; a component may own several tables. */
    protected ComponentProfile profileFor(
            ComponentContext context, ComponentPlacement placement) {
        return profile(context);
    }

    /** Owner prefix for the blocks this placement writes. */
    protected String ownerFor(ComponentPlacement placement) {
        return "component." + id();
    }

    protected abstract List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world);

    @Override
    public final void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out) {
        ComponentWorld world = ComponentWorld.of(out, context.floorY());
        for (ComponentPlacement placement : planPlacements(context, setting, world)) {
            ComponentProfileRenderer.render(
                    context, profileFor(context, placement), placement, ownerFor(placement),
                    world, out);
        }
    }
}
