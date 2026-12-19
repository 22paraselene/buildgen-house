package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import com.buildgen.seed.SeedResolver;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Fills every material slot for one house attempt. Resolution order per slot:
 * a pinned block wins outright; otherwise the explicit id list supplies the
 * available candidates (one seed pick for the whole building), then the tag
 * chain is walked in order (custom tag before vanilla tag) and the first
 * non-empty tag supplies a deterministic pick; only when every candidate source
 * is empty does the optional fallback apply. A custom slot without a fallback is
 * simply absent when nothing is available, and tokens that reference it are
 * skipped.
 *
 * <p>The seed drives tag picks only, so a prototype style whose slots are all
 * pinned resolves to the exact same blocks regardless of seed — the shipped
 * sample houses stay reproducible.</p>
 *
 * <p>Roof region slots are optional: an unconfigured region slot inherits the
 * resolved block of its body slot (see {@link MaterialSlot#inheritFrom()}), so
 * the highest-priority override is the region slot itself and the fallback is
 * the roof body.</p>
 */
public final class MaterialResolver {
    private MaterialResolver() {
    }

    public static MaterialPalette resolve(StyleProfile style, long seed) {
        Objects.requireNonNull(style, "style");
        return resolveStyle(style, VanillaMaterialTags.DEFAULT, seed, java.util.Map.of());
    }

    /** Resolves one palette against an explicit tag/block catalog source. */
    public static MaterialPalette resolve(StyleProfile style, MaterialTags tags, long seed) {
        Objects.requireNonNull(style, "style");
        return resolveStyle(style, tags, seed, java.util.Map.of());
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
     * building and list-slot candidates of other wood types are filtered out.
     * The chosen wood and the style's dye color fill {@link FallbackTemplate}
     * fallbacks; a literal fallback id is kept exactly as configured. Pinned,
     * tag, family and weighted rules (structural material slots) are unchanged.
     */
    public static MaterialPalette resolve(
            MaterialRules rules, MaterialTags tags, long seed, java.util.List<String> woods) {
        Objects.requireNonNull(rules, "rules");
        Objects.requireNonNull(tags, "tags");
        String chosenWood = chooseWood(seed, woods);
        String chosenColor = chooseColor(seed, rules.allowedColors());
        Map<MaterialSlot, BlockSpec> resolved = new LinkedHashMap<>();
        Map<MaterialSlot, String> sources = new LinkedHashMap<>();
        Map<MaterialSlot, java.util.List<BlockSpec>> pools = new LinkedHashMap<>();
        Map<MaterialSlot, BlockSpec> fallbacks = new LinkedHashMap<>();
        // Required slots first, so an omitted region slot can copy an already
        // resolved body slot of the same shape.
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.optional()) {
                continue;
            }
            resolveSlot(slot, rules.require(slot), rules, tags, seed, chosenWood,
                    chosenColor, resolved, sources,
                    pools, fallbacks);
        }
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (!slot.optional()) {
                continue;
            }
            if (rules.has(slot)) {
                resolveSlot(slot, rules.require(slot), rules, tags, seed, chosenWood,
                        chosenColor, resolved,
                        sources, pools, fallbacks);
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
                    chosenColor,
                    resolved, sources, pools, fallbacks);
        }
        return new MaterialPalette(resolved, sources, pools, fallbacks);
    }

    /** One wood type for the whole building from the style whitelist. */
    public static String chooseWood(long seed, java.util.List<String> woods) {
        java.util.List<String> allowed = new java.util.ArrayList<>();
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
    public static String chooseColor(long seed, java.util.List<String> colors) {
        java.util.List<String> allowed = new java.util.ArrayList<>();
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
            Map<MaterialSlot, java.util.List<BlockSpec>> pools,
            Map<MaterialSlot, BlockSpec> fallbacks) {
        if (rule.isPinned()) {
            resolved.put(slot, rule.pinned());
            sources.put(slot, "pinned");
            return;
        }
        if (rule.isWeighted()) {
            resolved.put(slot, weightedPick(seed, slot, rule.weights()));
            sources.put(slot, "weights");
            return;
        }
        BlockSpec pick = null;
        BlockSpec fallback = null;
        if (rule.fallbackTemplate() != null) {
            String slotWood = rules.woodForRole(rules.roleOf(slot), chosenWood, Map.of());
            fallback = rule.fallbackTemplate().resolve(slotWood, chosenColor);
        } else if (rule.fallback() != null) {
            fallback = rule.fallback();
        }
        if (fallback != null) {
            fallbacks.put(slot, fallback);
        }
        String source = null;
        String slotKey = slot.name().toLowerCase(Locale.ROOT);
        String slotWood = rules.woodForRole(rules.roleOf(slot), chosenWood, Map.of());
        // A list rule aggregates every available id and every listed tag's
        // candidates into one pool, then picks exactly one block for the whole
        // building. Wood-bearing candidates must match the building's chosen
        // wood type; non-wood candidates are always eligible. A tag/family rule
        // keeps the ordered tag chain below and is not wood-filtered.
        if (rule.list()) {
            java.util.List<BlockSpec> pool = new java.util.ArrayList<>();
            for (String id : rule.ids()) {
                for (BlockSpec candidate : tags.blockCandidates(id)) {
                    if (!pool.contains(candidate)) {
                        pool.add(candidate);
                    }
                }
            }
            for (String tag : rule.tags()) {
                for (BlockSpec candidate : tags.candidates(tag)) {
                    if (!pool.contains(candidate)) {
                        pool.add(candidate);
                    }
                }
            }
            pool.removeIf(candidate -> {
                String wood = com.buildgen.config.WoodTypes.woodOf(candidate.id());
                if (wood != null && !wood.equals(slotWood)) {
                    return true;
                }
                return !allowsStyleColor(rules, slot, candidate.id(), chosenColor);
            });
            if (!pool.isEmpty()) {
                pool.sort(java.util.Comparator.comparing(BlockSpec::id));
                // Cabinets sample this pool independently per cell; ordinary
                // templates still use the unified building-wide pick below.
                pools.put(slot, java.util.List.copyOf(pool));
                long derived = SeedResolver.derive(seed, "materials." + slotKey + ".list");
                pick = pool.get((int) Math.floorMod(derived, pool.size()));
                source = "list";
            }
        }
        // A list rule owns its whole candidate pool: when that pool is empty
        // (for example every candidate of another wood type was filtered out)
        // it goes straight to the fallback and must not fall back to the
        // unfiltered ordered tag chain. Only tag/family rules walk the chain.
        if (pick == null && !rule.list()) {
            for (String tag : rule.tags()) {
                var candidates = tags.candidates(tag);
                if (candidates.isEmpty()) {
                    continue;
                }
                long derived = rule.family() != null
                        ? SeedResolver.derive(seed,
                                "materials.family." + rule.family() + "." + tag)
                        : SeedResolver.derive(seed, "materials." + slotKey + "." + tag);
                pick = candidates.get((int) Math.floorMod(derived, candidates.size()));
                source = "tag:" + tag;
                break;
            }
        }
        if (pick == null) {
            if (fallback != null) {
                // Fallback ids were already expanded from their templates (or
                // kept literal); a literal never changes namespace, wood
                // family or dye color.
                pick = fallback;
                source = "fallback";
            }
        }
        if (rule.list() && !pools.containsKey(slot)) {
            // The filtered list pool was empty: the per-position random
            // candidates degrade to the resolved fallback, or to nothing when
            // the slot is absent.
            pools.put(slot, pick == null
                    ? java.util.List.of() : java.util.List.of(pick));
        }
        if (pick == null) {
            // Optional slot without a fallback: absent when no candidate is
            // available (for example curtains without Another Furniture).
            return;
        }
        resolved.put(slot, pick);
        sources.put(slot, source);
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

    private static BlockSpec weightedPick(
            long seed, MaterialSlot slot, Map<BlockSpec, Integer> weights) {
        int total = weights.values().stream().mapToInt(Integer::intValue).sum();
        int roll = (int) Math.floorMod(
                SeedResolver.derive(seed,
                        "materials." + slot.name().toLowerCase(Locale.ROOT) + ".weights"),
                total);
        int cumulative = 0;
        for (Map.Entry<BlockSpec, Integer> entry : weights.entrySet()) {
            cumulative += entry.getValue();
            if (roll < cumulative) {
                return entry.getKey();
            }
        }
        throw new IllegalStateException("palette weights do not cover roll " + roll);
    }
}
