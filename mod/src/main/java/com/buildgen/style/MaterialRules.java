package com.buildgen.style;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The complete slot rules of one style. A style must answer every
 * {@link MaterialSlot}; a missing slot is a style bug and the resolver reports
 * it instead of silently substituting something.
 */
public final class MaterialRules {
    private final Map<MaterialSlot, SlotRule> bySlot;

    private MaterialRules(Map<MaterialSlot, SlotRule> bySlot) {
        this.bySlot = Collections.unmodifiableMap(new LinkedHashMap<>(bySlot));
    }

    public static MaterialRules of(Map<MaterialSlot, SlotRule> rules) {
        Objects.requireNonNull(rules, "rules");
        if (rules.isEmpty()) {
            throw new IllegalArgumentException("material rules must not be empty");
        }
        return new MaterialRules(rules);
    }

    /** Rules in slot declaration order; a style can add slots over time. */
    public Map<MaterialSlot, SlotRule> rules() {
        Map<MaterialSlot, SlotRule> ordered = new LinkedHashMap<>();
        ordered.putAll(bySlot);
        return Collections.unmodifiableMap(ordered);
    }

    public boolean has(MaterialSlot slot) {
        return bySlot.containsKey(slot);
    }

    public SlotRule require(MaterialSlot slot) {
        Objects.requireNonNull(slot, "slot");
        SlotRule rule = bySlot.get(slot);
        if (rule == null) {
            throw new IllegalArgumentException("style has no rule for material slot " + slot);
        }
        return rule;
    }
}
