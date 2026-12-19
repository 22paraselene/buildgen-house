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
        String selected = chooseWood(seed, base.catalog().families().isEmpty()
                ? style.woods() : base.allowedWoods());
        MaterialRules effective = base.forWood(selected, roleOverrides);
        return resolve(effective, tags, seed, effective.allowedWoods());
    }

    public static MaterialPalette resolve(MaterialRules rules, MaterialTags tags, long seed) {
        return resolve(rules, tags, seed, com.buildgen.config.WoodTypes.DEFAULT_WOODS);
    }

    /**
     * Resolves every slot for one house attempt. {@code woods} is the style's
     * wood whitelist (empty/omitted means oak): one wood type is chosen for the
     * building and tier candidates of other wood types are filtered out.
     */
    public static MaterialPalette resolve(
            MaterialRules rules, MaterialTags tags, long seed, List<String> woods) {
        Objects.requireNonNull(rules, "rules");
        Objects.requireNonNull(tags, "tags");
        String chosenWood = chooseWood(seed, woods);
        String chosenColor = chooseColor(seed, rules.allowedColors());
        Map<MaterialSlot, BlockSpec> resolved = new LinkedHashMap<>();
        Map<MaterialSlot, String> sources = new LinkedHashMap<>();
        Map<MaterialSlot, MaterialPalette.SlotPlan> plans = new LinkedHashMap<>();
        // Required slots first, so an omitted region slot can copy an already
        // resolved body slot of the same shape.
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.optional()) {
                continue;
            }
            resolveSlot(slot, rules.require(slot), rules, tags, seed, chosenWood,
                    chosenColor, resolved, sources, plans);
        }
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (!slot.optional()) {
                continue;
            }
            if (rules.has(slot)) {
                resolveSlot(slot, rules.require(slot), rules, tags, seed, chosenWood,
                        chosenColor, resolved, sources, plans);
                continue;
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
                    chosenColor, resolved, sources, plans);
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

    /**
     * One dye color for the whole building. An empty style whitelist means all
     * sixteen vanilla dye colors are eligible.
     */
    public static String chooseColor(long seed, List<String> colors) {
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
        long derived = SeedResolver.derive(seed, "materials.color");
        return allowed.get((int) Math.floorMod(derived, allowed.size()));
    }

    private static void resolveSlot(
            MaterialSlot slot, SlotRule rule, MaterialRules rules, MaterialTags tags, long seed,
            String chosenWood, String chosenColor, Map<MaterialSlot, BlockSpec> resolved,
            Map<MaterialSlot, String> sources,
            Map<MaterialSlot, MaterialPalette.SlotPlan> plans) {
        if (rule.isPinned()) {
            resolved.put(slot, rule.pinned());
            sources.put(slot, "pinned");
            return;
        }
        String slotKey = slot.name().toLowerCase(Locale.ROOT);
        String slotWood = rules.woodForRole(rules.roleOf(slot), chosenWood, Map.of());
        List<List<BlockSpec>> tierPools = new ArrayList<>();
        List<BlockSpec> winner = null;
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
            List<BlockSpec> frozen = List.copyOf(pool);
            tierPools.add(frozen);
            if (winner == null && !frozen.isEmpty()) {
                winner = frozen;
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
