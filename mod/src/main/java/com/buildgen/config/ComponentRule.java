package com.buildgen.config;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One component rule. Absent scalars are deliberately nullable: the resolver
 * distinguishes "not written" from an explicit {@code false}/{@code 0} so room
 * overrides can replace a whole rule while untouched storeys keep inheriting.
 *
 * <p>Only top-level rules may carry component-specific fields; storey rules are
 * limited to enabled/chance/count.</p>
 */
public record ComponentRule(
        Boolean enabled,
        Integer chance,
        CountSpec count,
        Map<Integer, ComponentRule> storeys,
        List<Integer> widthPriority,
        Integer storeyLimit,
        Boolean fallbackOne,
        Integer secondChance,
        Boolean allowOutsideProjection,
        Boolean required,
        Priority priority) {

    public enum Priority { REQUIRED, PREFERRED, NORMAL }

    public ComponentRule {
        if (priority != null && required != null) {
            throw new ConfigException("component rule cannot specify both priority and required");
        }
        if (enabled != null && Boolean.FALSE.equals(enabled) && chance != null && chance > 0) {
            // The disabled flag wins on purpose; the number is ignored later.
        }
        if (chance != null && (chance < 0 || chance > 100)) {
            throw new ConfigException("component chance must be 0..100: " + chance);
        }
        if (widthPriority != null) {
            widthPriority = List.copyOf(widthPriority);
            if (widthPriority.isEmpty()) {
                throw new ConfigException("widthPriority must not be empty");
            }
            for (int width : widthPriority) {
                if (width < 1 || width > 15) {
                    throw new ConfigException("widthPriority value must be 1..15: " + width);
                }
            }
        }
        if (storeyLimit != null && storeyLimit < 0) {
            throw new ConfigException("storeyLimit must be >= 0: " + storeyLimit);
        }
        if (secondChance != null && (secondChance < 0 || secondChance > 100)) {
            throw new ConfigException("secondChance must be 0..100: " + secondChance);
        }
        Map<Integer, ComponentRule> copies = new LinkedHashMap<>();
        if (storeys != null) {
            for (Map.Entry<Integer, ComponentRule> entry : storeys.entrySet()) {
                Integer storey = Objects.requireNonNull(entry.getKey(), "storey");
                if (storey < 1 || storey > com.buildgen.plan.RoomProgram.MAX_FLOORS) {
                    throw new ConfigException("component storey must be 1.."
                            + com.buildgen.plan.RoomProgram.MAX_FLOORS + ": " + storey);
                }
                ComponentRule rule = Objects.requireNonNull(entry.getValue(), "storey rule");
                if (rule.storeys != null && !rule.storeys.isEmpty()) {
                    throw new ConfigException("nested component storeys are not supported");
                }
                if (rule.widthPriority != null || rule.storeyLimit != null
                        || rule.fallbackOne != null || rule.secondChance != null
                        || rule.allowOutsideProjection != null || rule.required != null
                        || rule.priority != null) {
                    throw new ConfigException(
                            "component-specific fields belong on the top-level rule, not a storey");
                }
                copies.put(storey, rule);
            }
        }
        storeys = Collections.unmodifiableMap(copies);
    }

    public static ComponentRule defaults() {
        return new ComponentRule(true, 100, CountSpec.ONE, Map.of(),
                null, null, null, null, null, null, null);
    }

    public static ComponentRule disabled() {
        return new ComponentRule(false, 0, CountSpec.of(0), Map.of(),
                null, null, null, null, null, null, null);
    }

    /** True when this rule says something at all beyond an empty object. */
    public boolean hasExplicitTopLevel() {
        return enabled != null || chance != null || count != null
                || widthPriority != null || storeyLimit != null
                || fallbackOne != null || secondChance != null
                || allowOutsideProjection != null || required != null || priority != null;
    }

    public boolean requiresPlacement() {
        return priority == Priority.REQUIRED || Boolean.TRUE.equals(required);
    }

    public ComponentRule storey(int storey) {
        return storeys.get(storey);
    }
}
