package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import java.util.ArrayList;
import java.util.List;

/** A component whose code selects sites and whose shared renderer writes its profile. */
public abstract class ProfiledHouseComponent implements HouseComponent {
    /** One scheduled render: placement plus optional per-placement context/gate override. */
    protected record RenderTask(
            ComponentPlacement placement,
            ComponentContext context,
            ComponentProfileRenderer.Gate gate) {
    }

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

    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        return List.of();
    }

    /**
     * Plans placements with optional per-placement context or cell gate.
     * Components with ordinary placements only override {@link #planPlacements}.
     */
    protected List<RenderTask> planRenders(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        List<ComponentPlacement> placements = planPlacements(context, setting, world);
        List<RenderTask> tasks = new ArrayList<>(placements.size());
        for (ComponentPlacement placement : placements) {
            tasks.add(new RenderTask(placement, context, null));
        }
        return tasks;
    }

    @Override
    public void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out) {
        attach(context, setting, out, ComponentWorld.of(out, context.floorY()));
    }

    final void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out,
            ComponentWorld world) {
        for (RenderTask task : planRenders(context, setting, world)) {
            ComponentPlacement placement = task.placement();
            ComponentProfileRenderer.render(
                    task.context(), profileFor(task.context(), placement), placement,
                    ownerFor(placement), world, out, task.gate());
        }
    }
}
