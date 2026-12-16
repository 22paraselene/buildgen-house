package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.UpperSupportConfig;
import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.Direction;

/**
 * 2F overhang support columns. The geometry planner still chooses the convex
 * overhang corners and brace sites; this component owns every block through
 * the style pack's {@code support_posts} layer table.
 */
public final class SupportPostComponent extends ProfiledHouseComponent {
    public static final String ID = "support_posts";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Phase phase() {
        return Phase.BEFORE_OPENINGS;
    }

    @Override
    protected ComponentProfile profile(ComponentContext context) {
        return context.style().component("support_posts");
    }

    @Override
    protected String ownerFor(ComponentPlacement placement) {
        return "component.support_posts";
    }

    @Override
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        Geometry geometry = geometry(context);
        return geometry == null ? List.of() : placements(context, geometry);
    }

    @Override
    public void attach(ComponentContext context, ComponentSetting setting, List<BlockIntent> out) {
        Geometry geometry = geometry(context);
        if (geometry == null) {
            return;
        }
        ComponentWorld world = ComponentWorld.of(out, context.floorY());
        ComponentProfile profile = profile(context);
        boolean allowOutside = context.rule(ID, 1).allowOutsideProjection();
        for (ComponentPlacement placement : placements(context, geometry)) {
            ComponentProfileRenderer.render(
                    context, profile, placement, ownerFor(placement), world, out,
                    (cell, y, token) -> allows(
                            geometry, profile, allowOutside, cell, y, token));
        }
    }

    private List<ComponentPlacement> placements(
            ComponentContext context, Geometry geometry) {
        ComponentProfile profile = profile(context);
        int width = chooseWidth(context, profile);
        ComponentProfile.WidthProfile variant = variant(profile, width);
        List<ComponentPlacement> placements = new ArrayList<>();
        for (OverhangSupport.Anchor anchor : geometry.anchors()) {
            List<ComponentPlacement.StoreySpan> spans = spans(context, variant);
            placements.add(new ComponentPlacement(
                    null, anchor.cell().x(), anchor.cell().z(),
                    anchor.inward(), anchor.tangent(), anchor.inward().getOpposite(),
                    width, spans, false));
        }
        return List.copyOf(placements);
    }

    private static ComponentProfile.WidthProfile variant(
            ComponentProfile profile, int width) {
        for (ComponentProfile.WidthProfile candidate : profile.widths()) {
            if (candidate.width() == width) {
                return candidate;
            }
        }
        throw new IllegalStateException("missing support_posts width " + width);
    }

    private static List<ComponentPlacement.StoreySpan> spans(
            ComponentContext context, ComponentProfile.WidthProfile variant) {
        List<ComponentPlacement.StoreySpan> spans = new ArrayList<>();
        int base1 = context.floorY() - 1;
        int height1 = context.upperY() - base1;
        int required1 = requiredHeight(variant, ComponentProfile.Anchor.STOREY_1);
        spans.add(new ComponentPlacement.StoreySpan(
                ComponentProfile.Anchor.STOREY_1, base1,
                base1 + Math.max(height1, required1)));
        int required2 = requiredHeight(variant, ComponentProfile.Anchor.STOREY_2);
        if (required2 > 0) {
            spans.add(new ComponentPlacement.StoreySpan(
                    ComponentProfile.Anchor.STOREY_2, context.upperY(),
                    context.upperY() + required2));
        }
        return List.copyOf(spans);
    }

    private static int requiredHeight(
            ComponentProfile.WidthProfile variant, ComponentProfile.Anchor anchor) {
        int height = 0;
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            if (section.anchors().contains(anchor)) {
                height = Math.max(height, section.offset() + 1);
            }
        }
        return height;
    }

    private static int chooseWidth(ComponentContext context, ComponentProfile profile) {
        List<Integer> priority = context.rule(ID, 1).widthPriority();
        for (int width : priority) {
            for (ComponentProfile.WidthProfile variant : profile.widths()) {
                if (variant.width() == width) {
                    return width;
                }
            }
        }
        return profile.widths().get(0).width();
    }

    private static boolean allows(
            Geometry geometry, ComponentProfile profile, boolean allowOutside,
            int[] cell, int y, char token) {
        if (!allowOutside && !geometry.overhang().contains(cell[0], cell[1])) {
            return false;
        }
        if (y != geometry.topY()) {
            return true;
        }
        ComponentProfile.TokenAction action = profile.actionAt(token);
        return allowOutside || action.kind() != ComponentProfile.TokenKind.STAIR
                || geometry.braces().containsKey(new CellSet.Cell(cell[0], cell[1]));
    }

    private static Geometry geometry(ComponentContext context) {
        if (!context.twoStorey()) {
            return null;
        }
        UpperSupportConfig support = context.config().rules().upperSupport();
        if (!support.enabled() || !context.rule(ID, 1).enabled()) {
            return null;
        }
        Optional<UpperFloorPlan> upper = context.upper();
        if (upper.isEmpty() || context.floorY() - 1 >= context.upperY()) {
            return null;
        }
        CellSet upperSolid = CsgBuilding.ofUpper(upper.get()).solidXZ();
        OverhangSupport.Plan plan = OverhangSupport.plan(
                context.groundShell().structuralCells(), upperSolid,
                support.reach(), support.braces());
        if (plan.anchors().isEmpty()) {
            return null;
        }
        return new Geometry(plan.overhang(), plan.braces(), plan.anchors(),
                context.upperY() - 1);
    }

    private record Geometry(
            CellSet overhang,
            Map<CellSet.Cell, Direction> braces,
            List<OverhangSupport.Anchor> anchors,
            int topY) {
    }
}
