package com.buildgen.style;

import com.buildgen.config.ConfigException;
import com.buildgen.config.WoodTypes;
import com.buildgen.plan.BlockSpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Material rules of one style. Bundled styles carry the shared catalog plus only
 * their explicit overrides; legacy/programmatic rules have an empty catalog.
 */
public final class MaterialRules {
    private final Map<MaterialSlot, SlotRule> bySlot;
    private final Map<MaterialSlot, SlotRule> explicit;
    private final MaterialFamilies.Catalog catalog;
    private final Map<String, String> roles;
    private final List<String> allowedWoods;
    private final String defaultWood;
    private final List<String> allowedColors;

    private MaterialRules(Map<MaterialSlot, SlotRule> bySlot,
            Map<MaterialSlot, SlotRule> explicit, MaterialFamilies.Catalog catalog,
            Map<String, String> roles, List<String> allowedWoods, String defaultWood,
            List<String> allowedColors) {
        this.bySlot = Collections.unmodifiableMap(new LinkedHashMap<>(bySlot));
        this.explicit = Collections.unmodifiableMap(new LinkedHashMap<>(explicit));
        this.catalog = catalog;
        this.roles = Map.copyOf(roles);
        this.allowedWoods = List.copyOf(allowedWoods);
        this.defaultWood = defaultWood;
        this.allowedColors = List.copyOf(allowedColors);
    }

    /** Legacy/programmatic concrete rules, with no shared catalog. */
    public static MaterialRules of(Map<MaterialSlot, SlotRule> rules) {
        Objects.requireNonNull(rules, "rules");
        if (rules.isEmpty()) {
            throw new IllegalArgumentException("material rules must not be empty");
        }
        return new MaterialRules(rules, rules, MaterialFamilies.Catalog.EMPTY,
                Map.of(), WoodTypes.DEFAULT_WOODS, "oak", List.of());
    }

    /** Style material-role bindings before a house wood or building override is applied. */
    public Map<String, String> roleBindings() {
        return roles;
    }

    /** Merges shared templates with complete style overrides and validates the final slots. */
    public static MaterialRules merged(Map<MaterialSlot, SlotRule> styleSlots,
            MaterialFamilies.Catalog catalog, Map<String, String> roles,
            List<String> allowedWoods, String defaultWood, List<String> allowedColors) {
        Objects.requireNonNull(styleSlots, "style slots");
        Objects.requireNonNull(catalog, "catalog");
        List<String> woods = allowedWoods == null || allowedWoods.isEmpty()
                ? List.of(defaultWood) : List.copyOf(allowedWoods);
        String selected = defaultWood == null || defaultWood.isBlank()
                ? woods.get(0) : defaultWood;
        if (!woods.contains(selected)) {
            throw new ConfigException("style default wood '" + selected
                    + "' is not in the wood whitelist");
        }
        MaterialRules rules = new MaterialRules(Map.of(), styleSlots, catalog, roles,
                woods, selected, allowedColors == null ? List.of() : allowedColors);
        rules.validateRoles(roles, "style");
        Map<MaterialSlot, SlotRule> expanded = rules.expand(selected, Map.of());
        return new MaterialRules(expanded, styleSlots, catalog, roles, woods, selected,
                allowedColors == null ? List.of() : allowedColors);
    }

    private void validateRoles(Map<String, String> values, String where) {
        for (Map.Entry<String, String> entry : values.entrySet()) {
            boolean stoneChoice = catalog.families().values().stream()
                    .anyMatch(family -> !"wood".equals(family.name())
                            && family.variants().containsKey(entry.getValue()));
            if (!allowedWoods.contains(entry.getValue()) && !stoneChoice) {
                throw new ConfigException(where + " wood role '" + entry.getKey()
                        + "' uses unknown material type '" + entry.getValue()
                        + "'; allowed woods " + allowedWoods);
            }
        }
    }

    /** Resolves role bindings for one house and validates building overrides. */
    public MaterialRules forWood(String selectedWood, Map<String, String> overrides) {
        if (catalog == MaterialFamilies.Catalog.EMPTY) {
            return this;
        }
        if (selectedWood == null || !allowedWoods.contains(selectedWood)) {
            throw new ConfigException("selected wood '" + selectedWood
                    + "' is outside style wood whitelist " + allowedWoods);
        }
        Map<String, String> safeOverrides = overrides == null ? Map.of() : overrides;
        validateRoles(safeOverrides, "building");
        Map<MaterialSlot, SlotRule> expanded = expand(selectedWood, safeOverrides);
        Map<String, String> bound = new LinkedHashMap<>(roles);
        bound.putAll(safeOverrides);
        return new MaterialRules(expanded, explicit, catalog, bound,
                allowedWoods, selectedWood, allowedColors);
    }

    private Map<MaterialSlot, SlotRule> expand(String selectedWood,
            Map<String, String> overrides) {
        Map<MaterialSlot, SlotRule> out = new LinkedHashMap<>();
        List<MaterialSlot> ordered = new ArrayList<>();
        for (MaterialSlot slot : MaterialSlot.values()) {
            ordered.add(slot);
        }
        for (Map.Entry<MaterialSlot, MaterialFamilies.CommonSlot> entry
                : catalog.slots().entrySet()) {
            if (!ordered.contains(entry.getKey())) {
                ordered.add(entry.getKey());
            }
        }
        for (MaterialSlot slot : explicit.keySet()) {
            if (!ordered.contains(slot)) {
                ordered.add(slot);
            }
        }
        for (MaterialSlot slot : ordered) {
            SlotRule explicitRule = explicit.get(slot);
            if (explicitRule != null) {
                out.put(slot, explicitRule);
                continue;
            }
            MaterialFamilies.CommonSlot template = catalog.slots().get(slot);
            if (template == null) {
                if (slot.optional()) {
                    continue;
                }
                throw new ConfigException("material config has no common or style rule for slot "
                        + slot);
            }
            if (template.family() != null) {
                MaterialFamilies.FamilyRef ref = template.family();
                MaterialFamilies.Family family = catalog.families().get(ref.family());
                if (family == null) {
                    throw new ConfigException("slot " + slot + " references unknown family "
                            + ref.family());
                }
                String variant;
                if ("wood".equals(family.name())) {
                    variant = woodForRole(ref.role(), selectedWood, overrides);
                    if (!family.variants().containsKey(variant)) {
                        variant = family.complete();
                    }
                } else {
                    variant = overrides.getOrDefault(ref.role(),
                            roles.getOrDefault(ref.role(), family.complete()));
                    if (!family.variants().containsKey(variant)) {
                        throw new ConfigException("slot " + slot + " role '" + ref.role()
                                + "' selects '" + variant + "' outside family " + family.name());
                    }
                }
                try {
                    out.put(slot, SlotRule.pinned(BlockSpec.of(
                            family.resolve(variant, ref.shape(), ref.role()))));
                } catch (IllegalArgumentException failure) {
                    throw new ConfigException(failure.getMessage() + " (slot " + slot + ")");
                }
            } else {
                out.put(slot, template.rule());
            }
        }
        return out;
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

    public MaterialFamilies.Catalog catalog() {
        return catalog;
    }

    public Map<MaterialSlot, SlotRule> explicitSlots() {
        return explicit;
    }

    /** Role for a common list rule's wood filter/fallback; explicit style slots use global. */
    public String roleOf(MaterialSlot slot) {
        MaterialFamilies.CommonSlot template = catalog.slots().get(slot);
        if (template != null && explicit.get(slot) == null) {
            return template.family() != null ? template.family().role() : template.role();
        }
        return null;
    }

    public String woodForRole(String role, String selectedWood, Map<String, String> overrides) {
        if (role == null) {
            return selectedWood;
        }
        Map<String, String> safe = overrides == null ? Map.of() : overrides;
        validateRoles(safe, "building");
        return safe.getOrDefault(role, roles.getOrDefault(role, selectedWood));
    }

    public List<String> allowedWoods() {
        return allowedWoods;
    }

    public List<String> allowedColors() {
        return allowedColors;
    }
}
