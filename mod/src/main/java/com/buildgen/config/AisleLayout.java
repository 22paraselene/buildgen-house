package com.buildgen.config;

import java.util.LinkedHashSet;
import java.util.List;
import com.buildgen.plan.RoomType;

/** Optional one-room bands selected relative to each committed host's own roof axis. */
public record AisleLayout(List<Host> hosts, List<Integer> bays, List<Integer> lengths, List<Width> widths,
        BayLayout arcade, List<String> outer, String profile, int baseY, RoomType type, String structure,
        int minBays, boolean fullLength) {
    public record Host(String room, int chance, int mirrorChance, boolean axialLight, List<String> axialGrid, Integer axialY) {
        public Host(String room, int chance, int mirrorChance) { this(room, chance, mirrorChance, false, List.of(), null); }
        public Host {
            axialGrid = List.copyOf(axialGrid);
            if (room.isBlank() || chance < 0 || chance > 100 || mirrorChance < 0 || mirrorChance > 100) {
                throw new ConfigException("layout.aisles host requires a room and chances from 0 to 100");
            }
            if (!axialLight && (!axialGrid.isEmpty() || axialY != null)) throw new ConfigException("layout.aisles axialGrid/axialY requires axialLight");
        }

        public BayLayout lighting(BayLayout shared) {
            return axialGrid.isEmpty() && axialY == null ? shared : new BayLayout(shared.host(), shared.step(), shared.sides(), shared.openHeight(),
                    shared.wall(), axialY == null ? shared.lightY() : axialY,
                    axialGrid.isEmpty() ? shared.light() : axialGrid, shared.tokens(), shared.glyphSlots());
        }
    }
    public record Width(int width, int weight) {
        public Width {
            if (width < 1 || weight < 1) throw new ConfigException("layout.aisles width and weight must be positive");
        }
    }

    public AisleLayout {
        hosts = List.copyOf(hosts);
        bays = List.copyOf(bays);
        lengths = List.copyOf(lengths);
        widths = List.copyOf(widths);
        outer = List.copyOf(outer);
        if (hosts.isEmpty() || hosts.stream().map(Host::room).distinct().count() != hosts.size()
                || !bays.isEmpty() && !lengths.isEmpty() || bays.isEmpty() && lengths.isEmpty() && !fullLength
                || minBays < 1 || bays.stream().anyMatch(count -> count < 1)
                || lengths.stream().anyMatch(length -> length <= arcade.step())
                || lengths.stream().distinct().count() != lengths.size() || bays.stream().distinct().count() != bays.size()
                || widths.isEmpty() || widths.stream().map(Width::width).distinct().count() != widths.size()
                || profile.isBlank() || baseY < 3 || !type.isProgramRoom() || type == RoomType.LIVING
                || type.isAnnex() || outer.stream().anyMatch(row -> row.length() != arcade.step())) {
            throw new ConfigException("layout.aisles needs distinct hosts, positive bays/widths, a lower roof and outer rows of step width");
        }
        if (structure != null && structure.isBlank()) throw new ConfigException("layout.aisles structure must be named");
        for (Host host : hosts) if (host.axialLight()) {
            var light = host.lighting(arcade);
            if (light.light().isEmpty() || light.lightY() < 3
                    || light.actionAt(light.light().getFirst().charAt(0)).kind() != ComponentProfile.TokenKind.MATERIAL) {
                throw new ConfigException("layout.aisles axialLight needs a light grid with a solid pillar token at top-left");
            }
        }
        for (String line : outer) for (int i = 0; i < line.length(); i++) arcade.actionAt(line.charAt(i));
    }

    public List<Long> projectedLengths(int hostNetLength) {
        long full = hostNetLength + 2L, minimum = (long) minBays * arcade.step() + 1;
        var configured = lengths.isEmpty() ? bays.stream().map(bay -> (long) bay * arcade.step() + 1).toList()
                : lengths.stream().map(Integer::longValue).toList();
        var candidates = new LinkedHashSet<>(configured);
        if (fullLength) candidates.add(full);
        return candidates.stream().filter(length -> length >= minimum && length <= full).toList();
    }
}
