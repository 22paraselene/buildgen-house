package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import java.util.ArrayList;
import java.util.List;

/**
 * The single door component path. Door graph selection decides the wall cells
 * and leaf count; this component owns every block through the registered layer tables:
 * entry and room door profiles. A door block's facing is derived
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
    protected List<RenderTask> planRenders(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        List<RenderTask> result = new ArrayList<>();
        for (DoorSite site : context.doorSites()) {
            boolean vestibule = context.config().rules().layout().entry() != null && site.room() != null
                    && site.room().configRoomId().equals(context.config().rules().layout().entry());
            int height = vestibule ? context.topRoof().authoredPieces().stream().filter(piece -> piece.rooms().contains(site.room()))
                    .mapToInt(piece -> piece.baseY() - context.floorY()).findFirst().orElse(context.storey()) : context.storey();
            var placement = site.placement(context.style().component(site.profileId()), height);
            if (!vestibule || !site.owner().equals("door.entry")) {
                result.add(new RenderTask(placement, context, null));
                continue;
            }
            // The vestibule owns the canopy; keep the sill and every planned door leaf.
            var leaves = site.layout().leaves();
            result.add(new RenderTask(placement, context, (cell, y, token) ->
                    y >= context.floorY() && y <= context.floorY() + 2 && leaves.stream()
                            .anyMatch(leaf -> cell[0] == leaf.cell().x() && cell[1] == leaf.cell().z())));
        }
        return List.copyOf(result);
    }
}
