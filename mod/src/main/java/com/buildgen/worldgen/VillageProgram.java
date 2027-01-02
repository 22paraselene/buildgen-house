package com.buildgen.worldgen;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.worldgen.VillageSkeleton.Request;
import com.buildgen.worldgen.VillageSkeleton.Role;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class VillageProgram {
    private VillageProgram() {}

    static Program bundled(String style) { return new Program(style); }

    // Only accepted when the entire saved worldgen signature matches, including order and seed.
    static List<Request> previousPlains(List<Request> current) {
        var old = new ArrayList<>(current);
        for (int i = 0; i < old.size(); i++) if (old.get(i).id().equals("residence")) {
            old.add(i, new Request("house", Role.HOUSE, false, false, -1));
            return List.copyOf(old);
        }
        return List.of();
    }

    private record Recipe(List<Request> requests, Map<String, BuildingConfig> courts, String signature) {}

    static final class Program extends AbstractList<Request> {
        private final String style;
        private Recipe loaded;

        private Program(String style) { this.style = style; }

        private synchronized Recipe recipe() {
            if (loaded == null) {
                loaded = load(ConfigLoader.loadBundledVillageRecipe(style), "styles/" + style + "/village.json", style);
            }
            return loaded;
        }

        @Override public Request get(int index) { return recipe().requests().get(index); }
        @Override public int size() { return recipe().requests().size(); }
        Map<String, BuildingConfig> singleRoomPublic() { return recipe().courts(); }
        String courtSignature() { return recipe().signature(); }
    }

    static List<Request> parse(String json) {
        return load(ConfigLoader.parseVillageRecipe(json, "village program"), "village program", "plains").requests();
    }

    private static Recipe load(ConfigLoader.VillageRecipe recipe, String source, String style) {
        var requests = expand(recipe.entries(), source);
        var courts = new TreeMap<String, BuildingConfig>();
        var selected = new TreeMap<>(recipe.singleRoomPublic());
        for (var entry : selected.entrySet()) {
            var config = BuildingBlueprintRegistry.configFor(entry.getKey());
            courts.put(entry.getKey(), style.equals(config.styleId())
                    ? ConfigLoader.loadBundledSingleRoomCourt(config, entry.getValue())
                    : ConfigLoader.loadBundledSingleRoomCourt(config, entry.getValue(), style));
        }
        return new Recipe(requests, Map.copyOf(courts), selected.toString());
    }

    private static List<Request> expand(List<ConfigLoader.VillageEntry> entries, String source) {
        record Row(ConfigLoader.VillageEntry entry, Role role) {}
        var rows = new ArrayList<Row>();
        boolean center = false;
        long total = 0;
        for (var entry : entries) {
            if (!BuildingBlueprintRegistry.blueprintIds().contains(entry.id())) {
                throw new ConfigException(source + ": unknown building id '" + entry.id() + "'");
            }
            Role role;
            try {
                role = Role.valueOf(entry.role());
            } catch (IllegalArgumentException failure) {
                throw new ConfigException(source + ": unknown plot role '" + entry.role() + "'", failure);
            }
            if (role == Role.JUNCTION) {
                throw new ConfigException(source + ": JUNCTION is not a building role");
            }
            if (entry.highland() && role != Role.LANDMARK && role != Role.HOUSE) {
                throw new ConfigException(source + ": highland entries require role LANDMARK or HOUSE");
            }
            if (role == Role.CENTER) {
                if (center || entry.min() != 1 || entry.target() != 1) {
                    throw new ConfigException(source + ": exactly one CENTER building is required");
                }
                center = true;
            }
            rows.add(new Row(entry, role));
            total += entry.target();
        }
        if (!center) throw new ConfigException(source + ": exactly one CENTER building is required");
        if (total > Integer.MAX_VALUE) throw new ConfigException(source + ": total building count is too large");
        var requests = new ArrayList<Request>((int) total);
        for (var row : rows) {
            var entry = row.entry();
            if (entry.min() > 0) {
                requests.addAll(Collections.nCopies(entry.min(), new Request(entry.id(), row.role())));
            }
            int extra = entry.target() - entry.min();
            if (extra > 0) {
                requests.addAll(Collections.nCopies(extra,
                        new Request(entry.id(), row.role(), false, entry.highland(), entry.flatFallbackAfter())));
            }
        }
        return List.copyOf(requests);
    }
}
