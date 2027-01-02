package com.buildgen.plan;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentRule;
import com.buildgen.config.CountSpec;
import java.util.List;
import java.util.Map;

/**
 * Resolves one component rule for one actual room and storey.
 *
 * <p>Resolution order is house default, house storey, room rule, room storey.
 * A more specific rule replaces enabled/chance/count wholesale; component-wide
 * parameters such as width priority stay on the top-level rule. An unwritten
 * storey keeps inheriting, while {@code enabled=false} on a room rule blocks
 * the house default for every storey of that room.</p>
 */
public final class ComponentRuleResolver {
    private ComponentRuleResolver() {
    }

    /** Fully defaulted rule; {@code priorityExplicit} records only the new priority field. */
    public record ResolvedRule(
            boolean enabled,
            int chance,
            CountSpec count,
            List<Integer> widthPriority,
            int storeyLimit,
            boolean fallbackOne,
            int secondChance,
            boolean allowOutsideProjection,
            boolean required,
            boolean preferred,
            boolean priorityExplicit) {
    }

    public static ResolvedRule resolve(
            BuildingConfig config,
            String componentId,
            String configRoomId,
            int copyIndex,
            int storey) {
        ComponentRule house = config.components().get(componentId);
        Map<String, ComponentRule> roomRules = configRoomId == null
                ? null : config.roomRules(configRoomId);
        ComponentRule room = roomRules == null ? null : roomRules.get(componentId);
        if (room != null) {
            ComponentRule roomStorey = room.storey(storey);
            if (roomStorey == null && storey > 2) {
                roomStorey = room.storey(2);
            }
            if (roomStorey != null) {
                return effective(roomStorey, room, house, componentId);
            }
            if (room.hasExplicitTopLevel()) {
                return effective(room, room, house, componentId);
            }
            // A room rule with only other-storey entries keeps inheriting.
        }
        if (house == null) {
            return disabled(componentId);
        }
        ComponentRule houseStorey = house.storey(storey);
        if (houseStorey == null && storey > 2) {
            houseStorey = house.storey(2);
        }
        return effective(houseStorey, house, house, componentId);
    }

    /** House-level rule, used for components that are not room-attached. */
    public static ResolvedRule resolve(
            BuildingConfig config, String componentId, int storey) {
        return resolve(config, componentId, null, 0, storey);
    }

    private static ResolvedRule effective(
            ComponentRule storeyRule, ComponentRule top, ComponentRule fallbackTop, String componentId) {
        ComponentRule specific = storeyRule == null ? top : storeyRule;
        boolean enabled = specific.enabled() != null
                ? specific.enabled()
                : top.enabled() != null ? top.enabled() : true;
        int chance = specific.chance() != null
                ? specific.chance()
                : top.chance() != null ? top.chance() : 100;
        CountSpec count = specific.count() != null
                ? specific.count()
                : top.count() != null ? top.count() : CountSpec.ONE;
        List<Integer> widths = top.widthPriority() != null
                ? top.widthPriority()
                : (fallbackTop != null && fallbackTop.widthPriority() != null
                        ? fallbackTop.widthPriority() : defaultWidths(componentId));
        int limit = top.storeyLimit() != null
                ? top.storeyLimit()
                : (fallbackTop != null && fallbackTop.storeyLimit() != null
                        ? fallbackTop.storeyLimit() : 0);
        boolean fallback = top.fallbackOne() != null
                ? top.fallbackOne()
                : (fallbackTop != null && Boolean.TRUE.equals(fallbackTop.fallbackOne()));
        int second = top.secondChance() != null
                ? top.secondChance()
                : (fallbackTop != null && fallbackTop.secondChance() != null
                        ? fallbackTop.secondChance() : 0);
        ComponentRule.Priority prio = top.priority() != null
                ? top.priority()
                : (fallbackTop != null ? fallbackTop.priority() : null);
        boolean preferred = prio == ComponentRule.Priority.PREFERRED;
        boolean priorityExplicit = prio != null;
        if (!enabled) {
            return new ResolvedRule(false, 0, CountSpec.of(0), widths, limit, false, 0,
                    false, false, preferred, priorityExplicit);
        }
        boolean outside = top.allowOutsideProjection() != null
                ? top.allowOutsideProjection()
                : (fallbackTop != null && Boolean.TRUE.equals(fallbackTop.allowOutsideProjection()));
        boolean required = top.requiresPlacement()
                || (fallbackTop != null && fallbackTop.requiresPlacement());
        return new ResolvedRule(true, chance, count, widths, limit, fallback, second,
                outside, required, preferred, priorityExplicit);
    }

    private static ResolvedRule disabled(String componentId) {
        return new ResolvedRule(false, 0, CountSpec.of(0), defaultWidths(componentId),
                0, false, 0, false, false, false, false);
    }

    private static List<Integer> defaultWidths(String componentId) {
        return switch (componentId) {
            case "windows" -> List.of(3, 2, 1);
            case "dormer" -> List.of(5);
            case "exterior_wall_light", "terrace_railing_light" -> List.of(3);
            case "ceiling_light" -> List.of(5, 3);
            case "wall_light" -> List.of(3);
            default -> List.of();
        };
    }

    /** Uniform inclusive count from a resolved rule. */
    public static int chooseCount(CountSpec spec, StableRandom random) {
        if (spec.max() <= spec.min()) {
            return spec.min();
        }
        return spec.min() + random.nextInt(spec.max() - spec.min() + 1);
    }

    /** True when a percent roll succeeds; chance 100 always succeeds. */
    public static boolean roll(int chance, StableRandom random) {
        return chance >= 100 || (chance > 0 && random.nextInt(100) < chance);
    }
}
