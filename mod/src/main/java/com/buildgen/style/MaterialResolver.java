package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Fills every material slot for one house attempt from ordered material tiers.
 * The first tier that yields at least one available, wood/color-compatible
 * candidate is the winning pool; lower tiers are never mixed into it and act
 * as successive replacements only when the earlier tiers are empty after
 * filtering. Style templates resolve before catalog lookup, so a vanilla block
 * participates in the same tier mechanism as a modded id or tag. If no tier is
 * usable the slot is absent; tokens that reference it are omitted, and required
 * tokens abandon placement.
 *
 * <p>The house draws one preferred block per tiered slot from its winning pool
 * using the {@code materials.<slot>.list} seed derivation. Sampling at the
 * component or cell scope uses the same pool with the scope-specific seed in
 * {@link com.buildgen.plan.TokenStateResolver}; the resolver never keeps a
 * separate fallback block.</p>
 *
 * <p>Roof region slots are optional: an unconfigured region slot inherits the
 * resolved block of its body slot through {@link MaterialSlot#inheritFrom()}.</p>
 */
public final class MaterialResolver {
    private MaterialResolver() {
    }

    public static MaterialPalette resolve(StyleProfile style, long seed) {
        Objects.requireNonNull(style, "style");
        return resolveStyle(style, VanillaMaterialTags.DEFAULT, seed, Map.of());
    }

    /** Resolves one palette against an explicit tag/block catalog source. */
    public static MaterialPalette resolve(StyleProfile style, MaterialTags tags, long seed) {
        Objects.requireNonNull(style, "style");
        return resolveStyle(style, tags, seed, Map.of());
    }

    /** Resolves a style with optional building-level material-role overrides. */
    public static MaterialPalette resolveStyle(StyleProfile style, MaterialTags tags,
            long seed, Map<String, String> roleOverrides) {
        MaterialRules base = style.materials();
        List<String> allowedWoods = base.catalog().families().isEmpty()
                ? style.woods() : base.allowedWoods();
        List<String> selectedWoods = chooseWoods(seed, allowedWoods, base.maxWoods());
        List<String> selectedStones = chooseStones(
                seed, base.allowedStones(), base.maxStones());
        MaterialRules effective = base.forBuilding(
                selectedWoods, selectedStones, roleOverrides);
        List<String> effectiveWoods = base.catalog().families().isEmpty()
                ? selectedWoods : effective.allowedWoods();
        return resolve(effective, tags, seed, effectiveWoods);
    }

    public static MaterialPalette resolve(MaterialRules rules, MaterialTags tags, long seed) {
        return resolve(rules, tags, seed, com.buildgen.config.WoodTypes.DEFAULT_WOODS);
    }

    /**
     * Resolves every slot for one house attempt. Wood candidates are filtered
     * per slot by the role binding from the building's selected wood palette;
     * colored slots cycle through the selected dye palette so the requested
     * count is not collapsed into one global color.
     */
    public static MaterialPalette resolve(
            MaterialRules rules, MaterialTags tags, long seed, List<String> woods) {
        Objects.requireNonNull(rules, "rules");
        Objects.requireNonNull(tags, "tags");
        String chosenWood = chooseWood(seed, woods);
        List<String> chosenColors = chooseColors(
                seed, rules.allowedColors(), rules.maxColors());
        List<MaterialSlot> colorSlots = new ArrayList<>(rules.catalog().styleColorSlots());
        Map<MaterialSlot, BlockSpec> resolved = new LinkedHashMap<>();
        Map<MaterialSlot, String> sources = new LinkedHashMap<>();
        Map<MaterialSlot, MaterialPalette.SlotPlan> plans = new LinkedHashMap<>();
        // Required slots first, so an omitted region slot can copy an already
        // resolved body slot of the same shape.
        String roofSeries = RoofSeries.choose(rules, tags, seed, chosenWood, chosenColors,
                colorSlots);
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.optional()) {
                continue;
            }
            resolveSlot(slot, rules.require(slot), rules, tags, seed, chosenWood,
                    colorForSlot(slot, colorSlots, chosenColors), resolved, sources, plans,
                    roofSeries);
        }
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (!slot.optional()) {
                continue;
            }
            if (rules.has(slot)) {
                resolveSlot(slot, rules.require(slot), rules, tags, seed, chosenWood,
                        colorForSlot(slot, colorSlots, chosenColors), resolved, sources, plans,
                        roofSeries);
                if (resolved.containsKey(slot)) {
                    continue;
                }
                plans.remove(slot);
            }
            MaterialSlot parent = slot.inheritFrom().orElseThrow();
            BlockSpec inherited = resolved.get(parent);
            if (inherited == null) {
                throw new IllegalStateException("inherited roof slot " + parent
                        + " is not resolved before " + slot);
            }
            resolved.put(slot, inherited);
            sources.put(slot, "inherit:" + parent.name());
        }
        for (Map.Entry<MaterialSlot, SlotRule> entry : rules.rules().entrySet()) {
            if (entry.getKey().isStandard()) {
                continue;
            }
            resolveSlot(entry.getKey(), entry.getValue(), rules, tags, seed, chosenWood,
                    colorForSlot(entry.getKey(), colorSlots, chosenColors),
                    resolved, sources, plans, null);
        }
        return new MaterialPalette(resolved, sources, plans);
    }

    /** One wood type for the whole building from the style whitelist. */
    public static String chooseWood(long seed, List<String> woods) {
        List<String> allowed = new ArrayList<>();
        if (woods != null) {
            for (String wood : woods) {
                if (wood == null) {
                    continue;
                }
                String key = wood.trim().toLowerCase(Locale.ROOT);
                if (com.buildgen.config.WoodTypes.isVanillaWood(key)
                        && !allowed.contains(key)) {
                    allowed.add(key);
                }
            }
        }
        if (allowed.isEmpty()) {
            allowed.add("oak");
        }
        if (allowed.size() == 1) {
            return allowed.get(0);
        }
        long derived = SeedResolver.derive(seed, "materials.wood");
        return allowed.get((int) Math.floorMod(derived, allowed.size()));
    }

    /** Distinct wood palette of the requested size (capped by the whitelist). */
    public static List<String> chooseWoods(long seed, List<String> woods, int count) {
        List<String> allowed = normalizeWoods(woods);
        int size = Math.min(Math.max(1, count), allowed.size());
        if (size == 1) {
            return List.of(chooseWood(seed, allowed));
        }
        List<String> remaining = new ArrayList<>(allowed);
        List<String> selected = new ArrayList<>();
        selected.add(chooseWood(seed, allowed));
        remaining.remove(selected.get(0));
        for (int i = 1; i < size; i++) {
            long derived = SeedResolver.derive(seed, "materials.wood." + i);
            String pick = remaining.remove((int) Math.floorMod(derived, remaining.size()));
            selected.add(pick);
        }
        return List.copyOf(selected);
    }

    private static List<String> normalizeWoods(List<String> woods) {
        List<String> allowed = new ArrayList<>();
        if (woods != null) {
            for (String wood : woods) {
                if (wood == null) {
                    continue;
                }
                String key = wood.trim().toLowerCase(Locale.ROOT);
                if (com.buildgen.config.WoodTypes.isVanillaWood(key)
                        && !allowed.contains(key)) {
                    allowed.add(key);
                }
            }
        }
        if (allowed.isEmpty()) {
            allowed.add("oak");
        }
        return allowed;
    }

    /**
     * One dye color for the whole building. An empty style whitelist means all
     * sixteen vanilla dye colors are eligible.
     */
    public static String chooseColor(long seed, List<String> colors) {
        return chooseColors(seed, colors, 1).get(0);
    }

    /** Distinct dye palette of the requested size; empty whitelist means all 16. */
    public static List<String> chooseColors(long seed, List<String> colors, int count) {
        List<String> allowed = new ArrayList<>();
        if (colors != null) {
            for (String color : colors) {
                if (color != null) {
                    String key = color.trim().toLowerCase(Locale.ROOT);
                    if (com.buildgen.config.ColorTable.DYE_COLORS.contains(key)
                            && !allowed.contains(key)) {
                        allowed.add(key);
                    }
                }
            }
        }
        if (allowed.isEmpty()) {
            allowed.addAll(com.buildgen.config.ColorTable.DYE_COLORS);
        }
        return chooseFrom(seed, "materials.color", allowed, count);
    }

    /** Distinct stone palette of the requested size; an empty whitelist selects none. */
    public static List<String> chooseStones(long seed, List<String> stones, int count) {
        List<String> allowed = new ArrayList<>();
        if (stones != null) {
            for (String stone : stones) {
                if (stone == null) {
                    continue;
                }
                String key = stone.trim().toLowerCase(Locale.ROOT);
                if (!key.isEmpty() && !allowed.contains(key)) {
                    allowed.add(key);
                }
            }
        }
        if (allowed.isEmpty()) {
            return List.of();
        }
        return chooseFrom(seed, "materials.stone", allowed, count);
    }

    private static List<String> chooseFrom(long seed, String prefix,
            List<String> allowed, int count) {
        int size = Math.min(Math.max(1, count), allowed.size());
        List<String> remaining = new ArrayList<>(allowed);
        List<String> selected = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            String key = i == 0 ? prefix : prefix + "." + i;
            long derived = SeedResolver.derive(seed, key);
            selected.add(remaining.remove((int) Math.floorMod(derived, remaining.size())));
        }
        return List.copyOf(selected);
    }

    static String colorForSlot(MaterialSlot slot, List<MaterialSlot> colorSlots,
            List<String> chosenColors) {
        if (chosenColors.isEmpty()) {
            return null;
        }
        int index = colorSlots.indexOf(slot);
        if (index < 0) {
            return chosenColors.get(0);
        }
        return chosenColors.get(index % chosenColors.size());
    }

    static List<List<BlockSpec>> tierPools(MaterialSlot slot, SlotRule rule, MaterialRules rules,
            MaterialTags tags, long seed, String chosenWood, String chosenColor) {
        if (rule.isPinned()) {
            return List.of(List.of(rule.pinned()));
        }
        String slotWood = rules.woodForSlot(slot, chosenWood);
        List<List<BlockSpec>> pools = new ArrayList<>();
        for (SlotRule.ListRuleTier tier : rule.tiers()) {
            List<BlockSpec> pool = new ArrayList<>();
            for (String id : tier.ids()) {
                addAllAvailable(pool, tags.blockCandidates(id));
            }
            for (String tag : tier.tags()) {
                for (BlockSpec candidate : tags.candidates(tag)) {
                    if (candidate == null) {
                        continue;
                    }
                    if (tags instanceof BlockCatalog catalog && !catalog.available(candidate.id())) {
                        continue;
                    }
                    addAllAvailable(pool, List.of(candidate));
                }
            }
            for (MaterialTemplate template : tier.templates()) {
                BlockSpec expanded = template.resolve(slotWood, chosenColor);
                addAllAvailable(pool, tags.blockCandidates(expanded.id()));
            }
            pool.removeIf(candidate -> {
                String wood = com.buildgen.config.WoodTypes.woodOf(candidate.id());
                if (wood != null && !wood.equals(slotWood)) {
                    return true;
                }
                return !allowsStyleColor(rules, slot, candidate.id(), chosenColor);
            });
            pool.sort(Comparator.comparing(BlockSpec::id));
            pools.add(List.copyOf(pool));
        }
        return pools;
    }

    private static void resolveSlot(
            MaterialSlot slot, SlotRule rule, MaterialRules rules, MaterialTags tags, long seed,
            String chosenWood, String chosenColor, Map<MaterialSlot, BlockSpec> resolved,
            Map<MaterialSlot, String> sources,
            Map<MaterialSlot, MaterialPalette.SlotPlan> plans, String roofSeries) {
        if (rule.isPinned()) {
            resolved.put(slot, rule.pinned());
            sources.put(slot, "pinned");
            return;
        }
        String slotKey = slot.name().toLowerCase(Locale.ROOT);
        List<List<BlockSpec>> tierPools = new ArrayList<>(MaterialResolver.tierPools(slot, rule, rules, tags,
                seed, chosenWood, chosenColor));
        List<BlockSpec> winner = null;
        if (slot.isSemanticRoofTile()) {
            List<List<BlockSpec>> filteredTiers = new ArrayList<>(tierPools.size());
            for (List<BlockSpec> pool : tierPools) {
                List<BlockSpec> effective = roofSeries == null
                        ? pool.stream().filter(b -> RoofSeries.of(b.id()).isEmpty()).toList()
                        : pool.stream().filter(b -> roofSeries.equals(
                                RoofSeries.of(b.id()).orElse(null))).toList();
                if (!effective.isEmpty()) {
                    filteredTiers.add(effective);
                }
            }
            tierPools = filteredTiers;
            if (!tierPools.isEmpty()) {
                winner = tierPools.get(0);
            }
        } else {
            for (List<BlockSpec> pool : tierPools) {
                if (!pool.isEmpty()) {
                    winner = pool;
                    break;
                }
            }
        }
        plans.put(slot, new MaterialPalette.SlotPlan(tierPools, rule.scope()));
        if (winner == null) {
            return;
        }
        resolved.put(slot, MaterialSampler.pick(seed, winner, "materials." + slotKey + ".list"));
        sources.put(slot, "list");
    }

    private static void addAllAvailable(List<BlockSpec> pool, List<BlockSpec> candidates) {
        if (candidates == null) {
            return;
        }
        for (BlockSpec candidate : candidates) {
            if (candidate != null && pool.stream()
                    .noneMatch(existing -> existing.id().equals(candidate.id()))) {
                pool.add(candidate);
            }
        }
    }

    private static boolean allowsStyleColor(MaterialRules rules, MaterialSlot slot,
            String id, String chosenColor) {
        if (chosenColor == null || !rules.catalog().styleColorSlots().contains(slot)) {
            return true;
        }
        com.buildgen.config.ColorTable.Color color =
                com.buildgen.config.ColorTable.builtin().of(id);
        return color == null || !com.buildgen.config.ColorTable.DYE.equals(color.family())
                || chosenColor.equals(color.color());
    }
}
