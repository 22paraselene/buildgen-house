package com.buildgen.style;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Style lookup. New styles register here; the generator never checks style ids. */
public final class StyleRegistry {
    private static final Map<String, StyleProfile> STYLES = new LinkedHashMap<>();

    static {
        register(new PlainsStyleProfile());
    }

    private StyleRegistry() {
    }

    public static synchronized void register(StyleProfile style) {
        String id = style.id();
        StyleProfile previous = STYLES.putIfAbsent(id, style);
        if (previous != null) {
            throw new IllegalStateException("duplicate style id: " + id);
        }
    }

    public static synchronized Optional<StyleProfile> find(String id) {
        return Optional.ofNullable(STYLES.get(id));
    }

    public static synchronized List<String> ids() {
        return List.copyOf(STYLES.keySet());
    }
}