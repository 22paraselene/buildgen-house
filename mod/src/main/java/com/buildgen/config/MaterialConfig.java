package com.buildgen.config;

import com.buildgen.style.MaterialRules;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.SlotRule;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A material/style package loaded from JSON: the slot rules of one style plus
 * the biome tags that may select it. This is the data form of
 * {@link com.buildgen.style.StyleProfile}; the runtime style simply wraps it.
 *
 * <p>A prototype package is pinned and cannot be selected by biome tags; a
 * biome package has tags and no prototype flag.</p>
 */
public record MaterialConfig(
        String id,
        boolean prototype,
        Map<MaterialSlot, SlotRule> slots,
        Set<String> biomes,
        MaterialRules rules) {

    public MaterialConfig(
            String id, boolean prototype,
            Map<MaterialSlot, SlotRule> slots, Set<String> biomes) {
        this(id, prototype, slots, biomes, null);
    }

    public MaterialConfig {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(slots, "slots");
        Objects.requireNonNull(biomes, "biomes");
        if (id.isBlank()) {
            throw new ConfigException("material config id must not be blank");
        }
        Map<MaterialSlot, SlotRule> copy = new LinkedHashMap<>();
        for (Map.Entry<MaterialSlot, SlotRule> entry : slots.entrySet()) {
            copy.put(Objects.requireNonNull(entry.getKey(), "slot"),
                    Objects.requireNonNull(entry.getValue(), "slot rule"));
        }
        for (MaterialSlot slot : MaterialSlot.values()) {
            // Roof region slots are optional: a style that does not configure
            // them inherits the body roof slot of the same shape.
            if (slot.optional()) {
                continue;
            }
            if (!copy.containsKey(slot)) {
                throw new ConfigException(
                        "material config '" + id + "' has no rule for slot " + slot);
            }
        }
        slots = Collections.unmodifiableMap(copy);
        Set<String> biomeCopy = new LinkedHashSet<>(biomes);
        for (String biome : biomeCopy) {
            if (biome == null || biome.isBlank()) {
                throw new ConfigException("biome tag must not be blank");
            }
        }
        biomes = Collections.unmodifiableSet(biomeCopy);
        if (prototype && !biomes.isEmpty()) {
            throw new ConfigException(
                    "prototype material config '" + id + "' cannot carry biome tags");
        }
        // Slots sharing a family must offer the same tag chain, or the shared
        // pick index would mean different candidate lists.
        Map<String, List<String>> familyTags = new java.util.HashMap<>();
        for (Map.Entry<MaterialSlot, SlotRule> entry : slots.entrySet()) {
            SlotRule rule = entry.getValue();
            if (rule.family() == null) {
                continue;
            }
            List<String> previous = familyTags.putIfAbsent(rule.family(), rule.tags());
            if (previous != null && !previous.equals(rule.tags())) {
                throw new ConfigException("family '" + rule.family()
                        + "' is used with different tag chains: " + previous + " vs "
                        + rule.tags());
            }
        }
    }

    public MaterialRules rules() {
        return rules != null ? rules : MaterialRules.of(slots);
    }
}
