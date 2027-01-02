package com.buildgen.style;

import com.buildgen.config.ConfigLoader;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Once-loaded style packages; folder id is the package id. */
public final class StylePackRegistry {
    private static final class Bundled {
        private static final Map<String,StylePack> PACKS=load();
        private static Map<String,StylePack> load() {
            var packs=new LinkedHashMap<String,StylePack>();
            packs.put(PlainsStyleProfile.ID,new PlainsStyleProfile());
            for (var id:ConfigLoader.bundledStyleIds()) {
                if (!packs.containsKey(id)) packs.put(id,ConfigLoader.loadBundledStylePack(id));
            }
            return packs;
        }
    }

    private StylePackRegistry() {
    }

    public static synchronized void register(StylePack pack) {
        if (Bundled.PACKS.putIfAbsent(pack.id(), pack) != null) {
            throw new IllegalStateException("duplicate style pack: " + pack.id());
        }
    }

    public static synchronized StylePack defaultPack() {
        return Bundled.PACKS.get(PlainsStyleProfile.ID);
    }

    public static synchronized Optional<StylePack> find(String id) {
        return Optional.ofNullable(Bundled.PACKS.get(id));
    }

    public static synchronized java.util.List<String> ids() {
        return java.util.List.copyOf(Bundled.PACKS.keySet());
    }

    public static synchronized java.util.List<StylePack> packs() { return java.util.List.copyOf(Bundled.PACKS.values()); }
}
