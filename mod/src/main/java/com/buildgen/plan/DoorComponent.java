package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import java.util.ArrayList;
import java.util.List;

/**
 * The single door component path. Door graph selection decides the wall cells
 * and leaf count; this component owns every block through the four layer tables:
 * entry single/double and room single/double. A door block's facing is derived
 * from the placement, and every authored direction property is rotated by the
 * shared renderer, so no door state is written directly by the planner.
 */
public final class DoorComponent extends ProfiledHouseComponent {
    public static final String ID = "doors";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        return Phase.AFTER_OPENINGS;
    }

    @Override
    protected ComponentProfile profile(ComponentContext context) {
        return context.style().component("entry_door_single");
    }

    @Override
    protected ComponentProfile profileFor(
            ComponentContext context, ComponentPlacement placement) {
        return context.style().component(placement.profileVariant());
    }

    @Override
    protected String ownerFor(ComponentPlacement placement) {
        return placement.owner().isBlank() ? "component.doors" : placement.owner();
    }

    @Override
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        List<ComponentPlacement> placements = new ArrayList<>();
        for (DoorSite site : context.doorSites()) {
            placements.add(site.placement(context.style().component(site.profileId())));
        }
        return List.copyOf(placements);
    }
}
