package com.buildgen.style;

import com.buildgen.plan.BlockSpec;
import com.buildgen.seed.SeedResolver;
import java.util.EnumMap;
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
        Map<MaterialSlot, BlockSpec> resolved = new EnumMap<>(MaterialSlot.class);
        Map<MaterialSlot, String> sources = new EnumMap<>(MaterialSlot.class);
        for (MaterialSlot slot : MaterialSlot.values()) {
            SlotRule rule = rules.require(slot);
            if (rule.isPinned()) {
                resolved.put(slot, rule.pinned());
                sources.put(slot, "pinned");
                continue;
            }
            BlockSpec pick = null;
            String source = null;
            for (String tag : rule.tags()) {
                var candidates = tags.candidates(tag);
                if (candidates.isEmpty()) {
                    continue;
                }
                int index = pickIndex(seed, slot, tag, candidates.size());
                pick = candidates.get(index);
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
        return new MaterialPalette(resolved, sources);
    }

    private static int pickIndex(long seed, MaterialSlot slot, String tag, int size) {
        long derived = SeedResolver.derive(seed,
                "materials." + slot.name().toLowerCase(Locale.ROOT) + "." + tag);
        return (int) Math.floorMod(derived, size);
    }
}