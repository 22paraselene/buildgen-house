package com.buildgen.style;

import java.util.List;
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
    private StyleRegistry() {
    }

    public static synchronized void register(StylePack style) {
        StylePackRegistry.register(style);
    }

    /** Any registered style by id, prototype included (explicit command use). */
    public static synchronized Optional<StylePack> find(String id) {
        return StylePackRegistry.find(id);
    }

    public static synchronized List<StylePack> prototypes() {
        return StylePackRegistry.ids().stream()
                .map(StylePackRegistry::find)
                .flatMap(Optional::stream)
                .filter(StylePack::prototype)
                .toList();
    }

    /** Biome-selectable styles only; the prototype sample is never in this list. */
    public static synchronized List<StylePack> biomeStyles() {
        return StylePackRegistry.ids().stream()
                .map(StylePackRegistry::find)
                .flatMap(Optional::stream)
                .filter(style -> !style.prototype())
                .toList();
    }

    public static synchronized Optional<StylePack> findPrototype(String id) {
        return prototypes().stream().filter(style -> style.id().equals(id)).findFirst();
    }

    public static synchronized Optional<StylePack> findBiome(String id) {
        return biomeStyles().stream().filter(style -> style.id().equals(id)).findFirst();
    }

    public static synchronized List<String> ids() {
        return StylePackRegistry.ids();
    }

    /** Prototype ids, for help text that wants to separate sample from content. */
    public static synchronized List<String> prototypeIds() {
        return prototypes().stream().map(StylePack::id).toList();
    }
}
