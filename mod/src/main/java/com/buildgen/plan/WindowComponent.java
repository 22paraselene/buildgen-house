package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.plan.ComponentPlacement.StoreySpan;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;

/**
 * Owns every window block: wall windows selected by the facade pass and gable
 * windows selected by the roof plan. The five layer tables are the wall widths
 * 3/4/5 (one wall column on each side of the glass) and the gable frames 3/4.
 */
public final class WindowComponent extends ProfiledHouseComponent {
    public static final String ID = "windows";
    private static final String GABLE_PROFILE = "gable";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        // Runs right after the shack (which lands before ordinary furniture):
        // WindowPlanner.componentRing reads component.shack* from the world, so
        // wall windows still avoid shed posts/furniture hugging the facade, while
        // cabinets/room furniture planned afterwards see the selected windows
        // (wardrobe windowPolicy=avoid). Gable selection is unchanged.
        return Phase.AFTER_OPENINGS;
    }

    @Override
    protected ComponentProfile profile(ComponentContext context) {
        return context.style().component("window_wall_1");
    }

    @Override
    protected ComponentProfile profileFor(
            ComponentContext context, ComponentPlacement placement) {
        if (GABLE_PROFILE.equals(placement.profileVariant())) {
            return gableProfile(context, placement.width());
        }
        return wallProfile(context, placement.width());
    }

    private static ComponentProfile wallProfile(ComponentContext context, int width) {
        return switch (width) {
            case 3 -> context.style().component("window_wall_1");
            case 4 -> context.style().component("window_wall_2");
            case 5 -> context.style().component("window_wall_3");
            default -> throw new IllegalArgumentException(
                    "unsupported wall window width: " + width);
        };
    }

    private static ComponentProfile gableProfile(ComponentContext context, int width) {
        return context.style().component(
                width == 3 ? "window_gable_1" : "window_gable_2");
    }

    @Override
    protected String ownerFor(ComponentPlacement placement) {
        // Wall and gable windows share one component but stay distinguishable in
        // audits: only the wall owner counts as a wall opening.
        return GABLE_PROFILE.equals(placement.profileVariant())
                ? "component.windows.gable" : "component.windows";
    }

    @Override
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        List<ComponentPlacement> placements = new ArrayList<>();
        for (WindowSite site : WindowPlanner.plan(context, world)) {
            ComponentProfile profile = wallProfile(context, site.componentWidth());
            placements.add(ComponentPlacement.atWall(
                    site.room(), site.x(), site.z(), site.inward(), site.tangent(),
                    site.glyphNorth(), site.componentWidth(),
                    List.of(new StoreySpan(site.anchor(), site.floorY(), site.ceilingY())),
                    false, ComponentPlacement.DEFAULT_PROFILE, "", profile));
        }
        for (RoofPlan.GableWindow window : context.topRoof().windows()) {
            ComponentPlacement placement = gablePlacement(context, window);
            if (placement != null) {
                placements.add(placement);
            }
        }
        return List.copyOf(placements);
    }

    /**
     * Turns one roof-selected gable window into a local wall-plane placement.
     * The span is the two window rows; TOP sections address them from the top.
     */
    private static ComponentPlacement gablePlacement(
            ComponentContext context, RoofPlan.GableWindow window) {
        RoofPlan roof = context.topRoof();
        List<RoofPlan.Column> cells = window.cells();
        int glassWidth = cells.size();
        int componentWidth = glassWidth + 2;
        RoofPlan.Column first = cells.get(0);
        Direction tangent = gableTangent(window, first);
        Direction inward = inward(roof, window, first);
        if (tangent == null || inward == null) {
            return null;
        }
        ComponentProfile profile = gableProfile(context, componentWidth);
        return ComponentPlacement.atWall(
                null, first.x(), first.z(), inward, tangent,
                inward.getOpposite(), componentWidth,
                List.of(new StoreySpan(ComponentProfile.Anchor.STOREY_1,
                        window.fromY(), window.fromY() + window.height())),
                false, GABLE_PROFILE, "", profile);
    }

    private static Direction gableTangent(RoofPlan.GableWindow window, RoofPlan.Column first) {
        List<RoofPlan.Column> cells = window.cells();
        if (cells.size() == 2) {
            RoofPlan.Column second = cells.get(1);
            if (window.wallAxis() == RoofPlan.RidgeAxis.X) {
                return second.z() > first.z() ? Direction.SOUTH : Direction.NORTH;
            }
            return second.x() > first.x() ? Direction.EAST : Direction.WEST;
        }
        return window.wallAxis() == RoofPlan.RidgeAxis.X ? Direction.SOUTH : Direction.EAST;
    }

    /** The wall normal that points from the gable plane into the attic. */
    private static Direction inward(
            RoofPlan roof, RoofPlan.GableWindow window, RoofPlan.Column first) {
        for (RoofPlan.Piece piece : roof.pieces()) {
            if (!piece.rect().contains(first.x(), first.z())) {
                continue;
            }
            if (window.wallAxis() == RoofPlan.RidgeAxis.X) {
                double middle = (piece.rect().x0() + piece.rect().x1() - 1) / 2.0;
                return first.x() <= middle ? Direction.EAST : Direction.WEST;
            }
            double middle = (piece.rect().z0() + piece.rect().z1() - 1) / 2.0;
            return first.z() <= middle ? Direction.SOUTH : Direction.NORTH;
        }
        return null;
    }
}
