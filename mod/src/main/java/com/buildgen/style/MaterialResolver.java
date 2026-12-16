package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import com.buildgen.seed.SeedResolver;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Fills every material slot for one house attempt. Resolution order per slot:
 * a pinned block wins outright; otherwise the tag chain is walked in order
 * (custom tag before vanilla tag) and the first non-empty tag supplies a
 * deterministic pick; only when every tag is empty does the vanilla fallback
 * apply.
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
        return resolve(style.materials(), VanillaMaterialTags.DEFAULT, seed);
    }

    public static MaterialPalette resolve(MaterialRules rules, MaterialTags tags, long seed) {
        Objects.requireNonNull(rules, "rules");
        Objects.requireNonNull(tags, "tags");
        Map<MaterialSlot, BlockSpec> resolved = new LinkedHashMap<>();
        Map<MaterialSlot, String> sources = new LinkedHashMap<>();
        // Required slots first, so an omitted region slot can copy an already
        // resolved body slot of the same shape.
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (slot.optional()) {
                continue;
            }
            resolveSlot(slot, rules.require(slot), tags, seed, resolved, sources);
        }
        for (MaterialSlot slot : MaterialSlot.values()) {
            if (!slot.optional()) {
                continue;
            }
            if (rules.has(slot)) {
                resolveSlot(slot, rules.require(slot), tags, seed, resolved, sources);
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
            resolveSlot(entry.getKey(), entry.getValue(), tags, seed, resolved, sources);
        }
        return new MaterialPalette(resolved, sources);
    }

    private static void resolveSlot(
            MaterialSlot slot, SlotRule rule, MaterialTags tags, long seed,
            Map<MaterialSlot, BlockSpec> resolved, Map<MaterialSlot, String> sources) {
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
        String source = null;
        for (String tag : rule.tags()) {
            var candidates = tags.candidates(tag);
            if (candidates.isEmpty()) {
                continue;
            }
            long derived = rule.family() != null
                    ? SeedResolver.derive(seed, "materials.family." + rule.family() + "." + tag)
                    : SeedResolver.derive(seed, "materials."
                            + slot.name().toLowerCase(Locale.ROOT) + "." + tag);
            pick = candidates.get((int) Math.floorMod(derived, candidates.size()));
            source = "tag:" + tag;
            break;
        }
        if (pick == null) {
            pick = rule.fallback();
            source = "fallback";
        }
        resolved.put(slot, pick);
        sources.put(slot, source);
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
