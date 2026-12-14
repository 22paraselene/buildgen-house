package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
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

    private static final ComponentProfile WALL_1 =
            ConfigLoader.loadBundledComponentProfile("window_wall_1");
    private static final ComponentProfile WALL_2 =
            ConfigLoader.loadBundledComponentProfile("window_wall_2");
    private static final ComponentProfile WALL_3 =
            ConfigLoader.loadBundledComponentProfile("window_wall_3");
    private static final ComponentProfile GABLE_1 =
            ConfigLoader.loadBundledComponentProfile("window_gable_1");
    private static final ComponentProfile GABLE_2 =
            ConfigLoader.loadBundledComponentProfile("window_gable_2");

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        return Phase.AFTER_OPENINGS;
    }

    @Override
    protected ComponentProfile profile() {
        return WALL_1;
    }

    @Override
    protected ComponentProfile profileFor(ComponentPlacement placement) {
        if (GABLE_PROFILE.equals(placement.profileVariant())) {
            return placement.width() == 3 ? GABLE_1 : GABLE_2;
        }
        return switch (placement.width()) {
            case 3 -> WALL_1;
            case 4 -> WALL_2;
            case 5 -> WALL_3;
            default -> throw new IllegalArgumentException(
                    "unsupported wall window width: " + placement.width());
        };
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
            placements.add(new ComponentPlacement(
                    site.room(), site.x(), site.z(), site.inward(), site.tangent(),
                    site.glyphNorth(), site.componentWidth(),
                    List.of(new StoreySpan(site.anchor(), site.floorY(), site.ceilingY())),
                    false));
        }
        for (RoofPlan.GableWindow window : context.topRoof().windows()) {
            ComponentPlacement placement = gablePlacement(context.topRoof(), window);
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
            RoofPlan roof, RoofPlan.GableWindow window) {
        List<RoofPlan.Column> cells = window.cells();
        int glassWidth = cells.size();
        int componentWidth = glassWidth + 2;
        RoofPlan.Column first = cells.get(0);
        Direction tangent = gableTangent(window, first);
        Direction inward = inward(roof, window, first);
        if (tangent == null || inward == null) {
            return null;
        }
        return new ComponentPlacement(
                null, first.x(), first.z(), inward, tangent, tangent, componentWidth,
                List.of(new StoreySpan(ComponentProfile.Anchor.STOREY_1,
                        window.fromY(), window.fromY() + window.height())),
                false, GABLE_PROFILE);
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
