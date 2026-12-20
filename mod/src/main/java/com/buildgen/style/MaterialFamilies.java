package com.buildgen.style;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Shared material families and the slots that use them, independent of a style. */
public final class MaterialFamilies {
    private MaterialFamilies() {
    }

    public record Family(String name, String complete,
            Map<String, Map<String, String>> variants) {
        public Family {
            Objects.requireNonNull(name, "family name");
            Objects.requireNonNull(complete, "complete variant");
            Map<String, Map<String, String>> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Map<String, String>> entry : variants.entrySet()) {
                copy.put(entry.getKey(), Map.copyOf(entry.getValue()));
            }
            variants = java.util.Collections.unmodifiableMap(copy);
            if (!variants.containsKey(complete)) {
                throw new IllegalArgumentException("family " + name + " complete variant '"
                        + complete + "' is missing");
            }
        }

        public String resolve(String variant, String shape, String role) {
            Map<String, String> selected = variants.get(variant);
            if (selected != null && selected.containsKey(shape)) {
                return selected.get(shape);
            }
            String fallback = variants.get(complete).get(shape);
            if (fallback == null) {
                throw new IllegalArgumentException("family " + name + " has no shape '" + shape
                        + "' even in complete variant '" + complete + "' for role " + role);
            }
            return fallback;
        }
    }

    public record FamilyRef(String family, String shape, String role) {
    }

    public record CommonSlot(SlotRule rule, FamilyRef family, String role) {
        public CommonSlot {
            if ((rule == null) == (family == null)) {
                throw new IllegalArgumentException("common slot needs one rule or family reference");
            }
        }
    }

    public record Catalog(
            Map<String, Family> families,
            Map<MaterialSlot, CommonSlot> slots,
            java.util.Set<MaterialSlot> styleColorSlots) {
        public static final Catalog EMPTY = new Catalog(Map.of(), Map.of(), java.util.Set.of());

        public Catalog(Map<String, Family> families, Map<MaterialSlot, CommonSlot> slots) {
            this(families, slots, java.util.Set.of());
        }

        public Catalog {
            families = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(families));
            slots = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(slots));
            styleColorSlots = java.util.Collections.unmodifiableSet(
                    new java.util.LinkedHashSet<>(styleColorSlots));
        }
    }
}
