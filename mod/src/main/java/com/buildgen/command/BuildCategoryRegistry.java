package com.buildgen.command;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Category lookup. The command never hardcodes a category id. */
public final class BuildCategoryRegistry {
    private static final Map<String, BuildCategory> CATEGORIES = new LinkedHashMap<>();

    static {
        register(new ResidentialCategory());
    }

    private BuildCategoryRegistry() {
    }

    public static synchronized void register(BuildCategory category) {
        String id = category.id();
        BuildCategory previous = CATEGORIES.putIfAbsent(id, category);
        if (previous != null) {
            throw new IllegalStateException("duplicate category id: " + id);
        }
    }

    public static synchronized Optional<BuildCategory> find(String id) {
        return Optional.ofNullable(CATEGORIES.get(id));
    }

    public static synchronized List<String> ids() {
        return List.copyOf(CATEGORIES.keySet());
    }
}