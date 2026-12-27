package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;

/** Ground-level outdoor tables. The first grid row faces the same street as the house. */
final class SideYardComponent extends ProfiledHouseComponent {
    private final String id;

    SideYardComponent(String id) {
        this.id = id;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public Phase phase() {
        return Phase.AFTER_OPENINGS;
    }

    @Override
    protected ComponentProfile profile(ComponentContext context) {
        return context.style().component(id);
    }

    @Override
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        var rule = context.rule(id, 1);
        StableRandom random = new StableRandom(SeedResolver.derive(context.seed(), "components." + id));
        if (!rule.enabled() || !ComponentRuleResolver.roll(rule.chance(), random)) {
            return List.of();
        }
        int count = ComponentRuleResolver.chooseCount(rule.count(), random);
        ComponentProfile profile = profile(context);
        // Include eaves, chimney and upper overhangs. Keep a walkable lane on either side.
        var occupied = world.owners().keySet().stream().mapToInt(GridPos::x).summaryStatistics();
        int left = occupied.getMin() - 1;
        int right = occupied.getMax() + 2;
        var span = new ComponentPlacement.StoreySpan(ComponentProfile.Anchor.STOREY_1,
                context.floorY(), context.twoStorey() ? context.upperY() : context.roofY());
        if (!Integer.valueOf(0).equals(profile.originRow())
                || !Integer.valueOf(0).equals(profile.originColumn())) {
            throw new IllegalArgumentException("Side yard " + id + " requires origin [0,0]");
        }
        int front = context.groundShell().structuralCells().bounds().orElseThrow().z0();
        List<ComponentPlacement> placements = new ArrayList<>();
        boolean east = random.nextInt(2) == 0;
        for (int copy = 0; copy < count; copy++) {
            int width = profile.widths().get(random.nextInt(profile.widths().size())).width();
            var sections = profile.widthVariant(width).sections();
            int depth = sections.stream().mapToInt(s -> s.grid().size()).max().orElseThrow();
            if (sections.stream().flatMap(s -> s.grid().stream()).anyMatch(row -> row.length() != width)) {
                throw new IllegalArgumentException("Side yard " + id + " has inconsistent grid width");
            }
            RectInt yard = null;
            for (boolean onRight : new boolean[] {east, !east}) {
                int start = onRight ? right : left - width;
                RectInt candidate = new RectInt(start, start + width, front, front + depth);
                if (CellSet.of(candidate).difference(HouseGenerator.SITE).isEmpty()) {
                    yard = candidate;
                    break;
                }
            }
            if (yard == null) {
                GenerationReport.add("场地不足，已跳过侧院 " + id);
                break;
            }
            placements.add(new ComponentPlacement(null, yard.x0(), yard.z0(),
                    Direction.SOUTH, Direction.NORTH, width, List.of(span), false));
            left = Math.min(left, yard.x0() - 1);
            right = Math.max(right, yard.x1() + 1);
            east = !east;
        }
        return placements;
    }
}
