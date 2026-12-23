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
    private final List<String> allowedStones;
    private final int maxColors;
    private final int maxWoods;
    private final int maxStones;
    private final List<String> selectedWoods;
    private final List<String> selectedStones;
    private final Map<MaterialSlot, String> slotWoods;
    private final Map<MaterialSlot, String> slotStones;

    private record PaletteSlots(Map<MaterialSlot, String> woods,
            Map<MaterialSlot, String> stones) {
    }

    private MaterialRules(Map<MaterialSlot, SlotRule> bySlot,
            Map<MaterialSlot, SlotRule> explicit, MaterialFamilies.Catalog catalog,
            Map<String, String> roles, List<String> allowedWoods, String defaultWood,
            List<String> allowedColors, List<String> allowedStones,
            int maxColors, int maxWoods, int maxStones,
            List<String> selectedWoods, List<String> selectedStones,
            Map<MaterialSlot, String> slotWoods, Map<MaterialSlot, String> slotStones) {
        this.bySlot = Collections.unmodifiableMap(new LinkedHashMap<>(bySlot));
        this.explicit = Collections.unmodifiableMap(new LinkedHashMap<>(explicit));
        this.catalog = catalog;
        this.roles = Map.copyOf(roles);
        this.allowedWoods = List.copyOf(allowedWoods);
        this.defaultWood = defaultWood;
        this.allowedColors = List.copyOf(allowedColors);
        this.allowedStones = List.copyOf(allowedStones);
        this.maxColors = maxColors;
        this.maxWoods = maxWoods;
        this.maxStones = maxStones;
        this.selectedWoods = List.copyOf(selectedWoods);
        this.selectedStones = List.copyOf(selectedStones);
        this.slotWoods = Map.copyOf(slotWoods);
        this.slotStones = Map.copyOf(slotStones);
    }

    /** Legacy/programmatic concrete rules, with no shared catalog. */
    public static MaterialRules of(Map<MaterialSlot, SlotRule> rules) {
        Objects.requireNonNull(rules, "rules");
        if (rules.isEmpty()) {
            throw new IllegalArgumentException("material rules must not be empty");
        }
        return new MaterialRules(rules, rules, MaterialFamilies.Catalog.EMPTY,
                Map.of(), WoodTypes.DEFAULT_WOODS, "oak", List.of(), List.of(),
                3, 1, 1, List.of(), List.of(), Map.of(), Map.of());
    }

    /** Style material-role bindings before a house wood or building override is applied. */
    public Map<String, String> roleBindings() {
        return roles;
    }

    /** Merges shared templates with complete style overrides and validates the final slots. */
    public static MaterialRules merged(Map<MaterialSlot, SlotRule> styleSlots,
            MaterialFamilies.Catalog catalog, Map<String, String> roles,
            List<String> allowedWoods, String defaultWood, List<String> allowedColors) {
        return merged(styleSlots, catalog, roles, allowedWoods, defaultWood,
                allowedColors, List.of(), 3, 1, 1);
    }

    /** Full merge with independent stone whitelist and color/wood/stone match counts. */
    public static MaterialRules merged(Map<MaterialSlot, SlotRule> styleSlots,
            MaterialFamilies.Catalog catalog, Map<String, String> roles,
            List<String> allowedWoods, String defaultWood, List<String> allowedColors,
            List<String> allowedStones, int maxColors, int maxWoods, int maxStones) {
        Objects.requireNonNull(styleSlots, "style slots");
        Objects.requireNonNull(catalog, "catalog");
        List<String> woods = allowedWoods == null || allowedWoods.isEmpty()
                ? List.of(defaultWood) : List.copyOf(allowedWoods);
        if (maxColors < 1 || maxWoods < 1 || maxStones < 1) {
            throw new ConfigException("style material match counts must be >= 1");
        }
        String defaultWoodValue = defaultWood == null || defaultWood.isBlank()
                ? woods.get(0) : defaultWood;
        if (!woods.contains(defaultWoodValue)) {
            throw new ConfigException("style default wood '" + defaultWoodValue
                    + "' is not in the wood whitelist");
        }
        MaterialFamilies.Family stoneFamily = catalog.families().get("stone");
        List<String> allStones = stoneFamily == null
                ? List.of() : List.copyOf(stoneFamily.variants().keySet());
        List<String> stones = allowedStones == null || allowedStones.isEmpty()
                ? allStones : List.copyOf(allowedStones);
        for (String stone : stones) {
            if (stoneFamily == null || !stoneFamily.variants().containsKey(stone)) {
                throw new ConfigException("style stone whitelist lists unknown stone type '"
                        + stone + "'; allowed stones " + allStones);
            }
        }
        MaterialRules rules = new MaterialRules(Map.of(), styleSlots, catalog, roles,
                woods, defaultWoodValue, allowedColors == null ? List.of() : allowedColors,
                stones, maxColors, maxWoods, maxStones, List.of(), List.of(),
                Map.of(), Map.of());
        rules.validateRoles(roles, "style");
        Map<String, String> bound = new LinkedHashMap<>(roles);
        List<String> selectedWood = List.of(defaultWoodValue);
        List<String> selectedStone = stones.isEmpty() ? List.of() : List.of(stones.get(0));
        PaletteSlots assignments = rules.assignSlots(bound, selectedWood, selectedStone);
        Map<MaterialSlot, SlotRule> expanded = rules.expand(
                defaultWoodValue, bound, assignments);
        return new MaterialRules(expanded, styleSlots, catalog, bound, woods,
                defaultWoodValue, allowedColors == null ? List.of() : allowedColors,
                stones, maxColors, maxWoods, maxStones, selectedWood, selectedStone,
                assignments.woods(), assignments.stones());
    }

    private void validateRoles(Map<String, String> values, String where) {
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (!allowedWoods.contains(entry.getValue())
                    && !allowedStones.contains(entry.getValue())) {
                throw new ConfigException(where + " wood role '" + entry.getKey()
                        + "' uses unknown material type '" + entry.getValue()
                        + "'; allowed woods " + allowedWoods
                        + ", allowed stones " + allowedStones);
            }
        }
    }

    /** Resolves role bindings for one house and validates building overrides. */
    public MaterialRules forWood(String selectedWood, Map<String, String> overrides) {
        List<String> stones = allowedStones.isEmpty()
                ? List.of() : List.of(allowedStones.get(0));
        return forBuilding(List.of(selectedWood), stones, overrides);
    }

    /** Resolves role bindings for one house with selected wood/stone palettes and overrides. */
    public MaterialRules forBuilding(List<String> selectedWoodPalette,
            List<String> selectedStonePalette, Map<String, String> overrides) {
        if (catalog == MaterialFamilies.Catalog.EMPTY) {
            return this;
        }
        List<String> woods = selectedWoodPalette == null || selectedWoodPalette.isEmpty()
                ? List.of(defaultWood) : List.copyOf(selectedWoodPalette);
        for (String wood : woods) {
            if (wood == null || !allowedWoods.contains(wood)) {
                throw new ConfigException("selected wood '" + wood
                        + "' is outside style wood whitelist " + allowedWoods);
            }
        }
        List<String> stones = selectedStonePalette == null
                ? List.of() : List.copyOf(selectedStonePalette);
        for (String stone : stones) {
            if (!allowedStones.contains(stone)) {
                throw new ConfigException("selected stone '" + stone
                        + "' is outside style stone whitelist " + allowedStones);
            }
        }
        Map<String, String> safeOverrides = overrides == null ? Map.of() : overrides;
        validateRoles(safeOverrides, "building");
        Map<String, String> bound = new LinkedHashMap<>(roles);
        bound.putAll(safeOverrides);
        String selectedWood = woods.get(0);
        PaletteSlots assignments = assignSlots(bound, woods, stones);
        Map<MaterialSlot, SlotRule> expanded = expand(selectedWood, bound, assignments);
        return new MaterialRules(expanded, explicit, catalog, bound,
                allowedWoods, selectedWood, allowedColors, allowedStones,
                maxColors, maxWoods, maxStones, woods, stones,
                assignments.woods(), assignments.stones());
    }

    private Map<MaterialSlot, SlotRule> expand(String selectedWood,
            Map<String, String> bound, PaletteSlots assignments) {
        Map<MaterialSlot, SlotRule> out = new LinkedHashMap<>();
        List<MaterialSlot> ordered = orderedSlots();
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
                    variant = chooseWoodForRole(ref.role(), selectedWood, bound,
                            selectedWoods(), Map.of(), assignments.woods().get(slot));
                    if (!family.variants().containsKey(variant)) {
                        variant = family.complete();
                    }
                } else {
                    variant = chooseStoneForRole(ref.role(), bound,
                            assignments.stones().get(slot), family);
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
        if (slot.isSemanticRoofTile()) {
            return "roof";
        }
        MaterialFamilies.CommonSlot template = catalog.slots().get(slot);
        if (template != null && explicit.get(slot) == null) {
            return template.family() != null ? template.family().role() : template.role();
        }
        return null;
    }

    public String woodForRole(String role, String selectedWood, Map<String, String> overrides) {
        Map<String, String> safe = overrides == null ? Map.of() : overrides;
        validateRoles(safe, "building");
        return chooseWoodForRole(role, selectedWood, roles, selectedWoods, safe, null);
    }

    /** Wood for one concrete slot: explicit role/default first, then its palette assignment. */
    public String woodForSlot(MaterialSlot slot, String selectedWood) {
        return chooseWoodForRole(roleOf(slot), selectedWood, roles, selectedWoods,
                Map.of(), slotWoods.get(slot));
    }

    private String chooseWoodForRole(String role, String selectedWood,
            Map<String, String> boundRoles, List<String> selectedWoods,
            Map<String, String> safe, String assigned) {
        if (role != null) {
            if (safe.containsKey(role)) {
                return safe.get(role);
            }
            String bound = boundRoles.get(role);
            if (bound != null) {
                return bound;
            }
        }
        // Unspecified or unbound furniture follows the style default role;
        // the building-selected wood palette only fills roles when the style
        // has no default binding.
        if (safe.containsKey("default")) {
            return safe.get("default");
        }
        String defaultRole = boundRoles.get("default");
        if (defaultRole != null) {
            return defaultRole;
        }
        if (assigned != null) {
            return assigned;
        }
        if (selectedWoods != null && !selectedWoods.isEmpty()) {
            return palettePick(selectedWoods, role == null ? "default" : role);
        }
        return selectedWood;
    }

    private static String chooseStoneForRole(String role, Map<String, String> boundRoles,
            String assigned, MaterialFamilies.Family family) {
        String bound = role == null ? null : boundRoles.get(role);
        if (bound != null) {
            return bound;
        }
        if (assigned != null) {
            return assigned;
        }
        return family.complete();
    }

    private List<MaterialSlot> orderedSlots() {
        List<MaterialSlot> ordered = new ArrayList<>();
        for (MaterialSlot slot : MaterialSlot.values()) {
            ordered.add(slot);
        }
        for (MaterialSlot slot : catalog.slots().keySet()) {
            if (!ordered.contains(slot)) {
                ordered.add(slot);
            }
        }
        for (MaterialSlot slot : explicit.keySet()) {
            if (!ordered.contains(slot)) {
                ordered.add(slot);
            }
        }
        return ordered;
    }

    private PaletteSlots assignSlots(Map<String, String> bound,
            List<String> selectedWoods, List<String> selectedStones) {
        Map<MaterialSlot, String> woods = new LinkedHashMap<>();
        Map<MaterialSlot, String> stones = new LinkedHashMap<>();
        int woodCursor = 0;
        int stoneCursor = 0;
        for (MaterialSlot slot : orderedSlots()) {
            SlotRule explicitRule = explicit.get(slot);
            MaterialFamilies.CommonSlot template = catalog.slots().get(slot);
            boolean woodSlot = false;
            boolean stoneSlot = false;
            String role = null;
            if (explicitRule == null && template != null) {
                if (template.family() != null) {
                    MaterialFamilies.FamilyRef ref = template.family();
                    MaterialFamilies.Family family = catalog.families().get(ref.family());
                    if (family != null && "wood".equals(family.name())) {
                        woodSlot = true;
                        role = ref.role();
                    } else if (family != null) {
                        stoneSlot = true;
                        role = ref.role();
                    }
                } else if (template.rule() != null && template.rule().isTiered()) {
                    woodSlot = true;
                    role = template.role();
                }
            } else if (explicitRule != null && !explicitRule.isPinned()) {
                woodSlot = true;
                if (slot.isSemanticRoofTile()) {
                    role = "roof";
                }
            }
            if (woodSlot && !selectedWoods.isEmpty()
                    && !(role != null && bound.containsKey(role))
                    && !bound.containsKey("default")) {
                woods.put(slot, selectedWoods.get(woodCursor++ % selectedWoods.size()));
            }
            if (stoneSlot && !selectedStones.isEmpty()
                    && !(role != null && bound.containsKey(role))) {
                stones.put(slot, selectedStones.get(stoneCursor++ % selectedStones.size()));
            }
        }
        return new PaletteSlots(Map.copyOf(woods), Map.copyOf(stones));
    }

    private static String palettePick(List<String> palette, String key) {
        return palette.get(Math.floorMod(key == null ? "default".hashCode() : key.hashCode(),
                palette.size()));
    }

    public List<String> allowedWoods() {
        return allowedWoods;
    }

    public List<String> allowedStones() {
        return allowedStones;
    }

    public int maxColors() {
        return maxColors;
    }

    public int maxWoods() {
        return maxWoods;
    }

    public int maxStones() {
        return maxStones;
    }

    public List<String> selectedWoods() {
        return selectedWoods;
    }

    public List<String> selectedStones() {
        return selectedStones;
    }

    public List<String> allowedColors() {
        return allowedColors;
    }
}
