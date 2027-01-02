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
    protected List<RenderTask> planRenders(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        Geometry geometry = geometry(context);
        if (geometry == null) {
            return List.of();
        }
        ComponentProfile profile = profile(context);
        boolean allowOutside = context.rule(ID, 1).allowOutsideProjection();
        ComponentProfileRenderer.Gate gate = (cell, y, token) -> allows(
                geometry, profile, allowOutside, cell, y, token);
        List<RenderTask> tasks = new ArrayList<>();
        for (ComponentPlacement placement : placements(context, geometry)) {
            tasks.add(new RenderTask(placement, context, gate));
        }
        return List.copyOf(tasks);
    }

    private List<ComponentPlacement> placements(
            ComponentContext context, Geometry geometry) {
        ComponentProfile profile = profile(context);
        int width = chooseWidth(context, profile);
        ComponentProfile.WidthProfile variant = profile.widthVariant(width);
        if (variant == null) {
            throw new IllegalStateException("missing support_posts width " + width);
        }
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

    private static List<ComponentPlacement.StoreySpan> spans(
            ComponentContext context, ComponentProfile.WidthProfile variant) {
        List<ComponentPlacement.StoreySpan> spans = new ArrayList<>();
        int firstUpperY = context.upperFloors().getFirst().floorY();
        int base1 = context.floorY() - 1;
        int height1 = firstUpperY - base1;
        int required1 = requiredHeight(variant, ComponentProfile.Anchor.STOREY_1);
        spans.add(new ComponentPlacement.StoreySpan(
                ComponentProfile.Anchor.STOREY_1, base1,
                base1 + Math.max(height1, required1)));
        int required2 = requiredHeight(variant, ComponentProfile.Anchor.STOREY_2);
        if (required2 > 0) {
            spans.add(new ComponentPlacement.StoreySpan(
                    ComponentProfile.Anchor.STOREY_2, firstUpperY,
                    firstUpperY + required2));
        }
        return List.copyOf(spans);
    }

    private static int requiredHeight(
            ComponentProfile.WidthProfile variant, ComponentProfile.Anchor anchor) {
        int height = 0;
        for (ComponentProfile.SectionSpec section : variant.sections()) {
            if (section.appliesTo(anchor)) {
                height = Math.max(height, section.offset() + 1);
            }
        }
        return height;
    }

    private static int chooseWidth(ComponentContext context, ComponentProfile profile) {
        return profile.orderedWidths(context.rule(ID, 1).widthPriority()).get(0);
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
        if (context.upperFloors().isEmpty()) {
            return null;
        }
        UpperFloorPlan firstUpper = context.upperFloors().getFirst();
        int firstUpperY = firstUpper.floorY();
        if (context.floorY() - 1 >= firstUpperY) {
            return null;
        }
        CellSet upperSolid = CsgBuilding.ofUpper(firstUpper).solidXZ();
        OverhangSupport.Plan plan = OverhangSupport.plan(
                context.groundShell().structuralCells(), upperSolid,
                support.reach(), support.braces());
        if (plan.anchors().isEmpty()) {
            return null;
        }
        return new Geometry(plan.overhang(), plan.braces(), plan.anchors(),
                firstUpperY - 1);
    }

    private record Geometry(
            CellSet overhang,
            Map<CellSet.Cell, Direction> braces,
            List<OverhangSupport.Anchor> anchors,
            int topY) {
    }
}
