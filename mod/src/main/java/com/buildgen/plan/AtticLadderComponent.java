package com.buildgen.plan;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.ConfigLoader;
import com.buildgen.plan.ComponentPlacement.StoreySpan;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;

/** Chooses attic-ladder sites after openings and delegates all layer-table writes to the renderer. */
public final class AtticLadderComponent extends ProfiledHouseComponent {
    public static final String ID = "attic_ladder";
    private static final int WIDTH = 3;
    private static final ComponentProfile PROFILE = ConfigLoader.loadBundledComponentProfile(ID);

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
        return PROFILE;
    }

    @Override
    protected List<ComponentPlacement> planPlacements(
            ComponentContext context, ComponentSetting setting, ComponentWorld world) {
        return placements(context, world);
    }

    /** Package-private entry so tests can drive the same placement path with a custom profile. */
    static void attachWithProfile(
            ComponentContext context, ComponentProfile profile, List<BlockIntent> out) {
        ComponentWorld world = ComponentWorld.of(out, context.floorY());
        for (ComponentPlacement placement : placements(context, world)) {
            ComponentProfileRenderer.render(
                    context, profile, placement, "component." + ID, world, out);
        }
    }

    private static List<ComponentPlacement> placements(ComponentContext context, ComponentWorld world) {
        int storeyNumber = context.twoStorey() ? 2 : 1;
        ComponentRuleResolver.ResolvedRule rule = context.rule(ID, storeyNumber);
        if (!rule.enabled() || rule.chance() <= 0) {
            return List.of();
        }
        StableRandom random = new StableRandom(
                SeedResolver.derive(context.seed(), "components.attic_ladder"));
        if (!ComponentRuleResolver.roll(rule.chance(), random)) {
            return List.of();
        }
        int wanted = rule.count().max();
        if (wanted <= 0) {
            return List.of();
        }
        int storeyFloor = context.twoStorey() ? context.upperY() : context.floorY();
        int ceiling = context.roofY();
        List<RoomPlan> rooms = context.twoStorey()
                ? context.upper().orElseThrow().rooms().rooms()
                : context.ground().floor().rooms();
        java.util.Set<String> eligible = new java.util.HashSet<>();
        for (RoomPlan room : rooms) {
            ComponentRuleResolver.ResolvedRule roomRule = context.rule(room, ID, storeyNumber);
            if (roomRule.enabled() && roomRule.chance() > 0) {
                eligible.add(room.id());
            }
        }
        if (eligible.isEmpty()) {
            return List.of();
        }
        AtticLadderPlanner.LadderPlan plan = AtticLadderPlanner.plan(
                rooms, context.topRoof(), world.owners(),
                world.doorColumns(storeyFloor, ceiling), storeyFloor, ceiling, context.seed(),
                eligible, wanted, rule.secondChance());
        ComponentProfile.Anchor level = context.twoStorey()
                ? ComponentProfile.Anchor.STOREY_2 : ComponentProfile.Anchor.STOREY_1;
        List<ComponentPlacement> out = new ArrayList<>();
        for (AtticLadderPlanner.Ladder ladder : plan.ladders()) {
            RoomPlan room = roomById(rooms, ladder.roomId());
            if (room == null) {
                continue;
            }
            Direction inward = ladder.wall().getOpposite();
            out.add(new ComponentPlacement(room, ladder.x(), ladder.z(), inward, inward, WIDTH,
                    List.of(new StoreySpan(level, storeyFloor, ceiling)), true));
        }
        return List.copyOf(out);
    }

    private static RoomPlan roomById(List<RoomPlan> rooms, String id) {
        for (RoomPlan room : rooms) {
            if (room.id().equals(id)) {
                return room;
            }
        }
        return null;
    }
}
