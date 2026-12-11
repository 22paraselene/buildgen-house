package com.buildgen.style;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Style lookup. New styles register here; the generator never checks style ids.
 *
 * <p>The registry keeps the prototype style separate from biome styles. The
 * prototype (the fixed sample house) is available for explicit commands and
 * tests, but biome-driven selection only ever looks at {@link #biomeStyles()},
 * so the sample never leaks into generated worlds by accident.</p>
 */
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

    /** Any registered style by id, prototype included (explicit command use). */
    public static synchronized Optional<StyleProfile> find(String id) {
        return Optional.ofNullable(STYLES.get(id));
    }

    public static synchronized List<StyleProfile> prototypes() {
        return STYLES.values().stream().filter(StyleProfile::prototype).toList();
    }

    /** Biome-selectable styles only; the prototype sample is never in this list. */
    public static synchronized List<StyleProfile> biomeStyles() {
        return STYLES.values().stream().filter(style -> !style.prototype()).toList();
    }

    public static synchronized Optional<StyleProfile> findPrototype(String id) {
        return prototypes().stream().filter(style -> style.id().equals(id)).findFirst();
    }

    public static synchronized Optional<StyleProfile> findBiome(String id) {
        return biomeStyles().stream().filter(style -> style.id().equals(id)).findFirst();
    }

    public static synchronized List<String> ids() {
        return List.copyOf(STYLES.keySet());
    }

    /** Prototype ids, for help text that wants to separate sample from content. */
    public static synchronized List<String> prototypeIds() {
        List<String> ids = new ArrayList<>();
        for (StyleProfile style : prototypes()) {
            ids.add(style.id());
        }
        return List.copyOf(ids);
    }
}