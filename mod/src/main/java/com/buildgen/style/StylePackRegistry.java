package com.buildgen.style;

import com.buildgen.config.ConfigLoader;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Once-loaded style packages; folder id is the package id. */
public final class StylePackRegistry {
    private static final Map<String, StylePack> PACKS = new LinkedHashMap<>();

    static {
        register(new PlainsStyleProfile());
    }

    private StylePackRegistry() {
    }

    public static void register(StylePack pack) {
        if (PACKS.putIfAbsent(pack.id(), pack) != null) {
            throw new IllegalStateException("duplicate style pack: " + pack.id());
        }
    }

    public static StylePack defaultPack() {
        return PACKS.get("plains");
    }

    public static Optional<StylePack> find(String id) {
        return Optional.ofNullable(PACKS.get(id));
    }

    public static java.util.List<String> ids() {
        return java.util.List.copyOf(PACKS.keySet());
    }
}
