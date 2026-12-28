package com.buildgen.config;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Roof implementation id, gable-window policy and optional linear-shape parameters. */
public record RoofConfig(
        String kind,
        GableWindowRule gableWindows,
        List<AtticRoom> atticRooms,
        RidgeAxis ridgeAxis,
        RoofSectionProfile section,
        Map<String, RoomRoofProfile> rooms,
        Map<String, RoomRoofProfile> profiles,
        Map<String, RoomPiece> pieces,
        RoomRoofProfile stairAnnex,
        com.buildgen.style.MaterialSlot lowerGableTrim) {

    /** Optional main-piece ridge override; null keeps the automatic long-axis choice. */
    public enum RidgeAxis { X, Z }
    public enum Part { FULL, LEFT, RIGHT }

    public record RoomPiece(List<String> rooms, String profile, Part part, int baseY,
            String abut, RoomRoofProfile.Sequence sequence) {
        public RoomPiece {
            rooms = List.copyOf(rooms);
            if (rooms.isEmpty() || rooms.stream().anyMatch(String::isBlank)
                    || rooms.stream().distinct().count() != rooms.size() || profile.isBlank()) {
                throw new ConfigException("roof piece needs a profile and distinct room ids");
            }
            Objects.requireNonNull(part, "part");
            if (baseY > 0 || baseY <= -(1 << net.minecraft.core.BlockPos.PACKED_Y_LENGTH)) {
                throw new ConfigException("roof piece baseY must be a non-positive offset within the packed Y range");
            }
            if (abut != null && abut.isBlank()) {
                throw new ConfigException("roof piece abut needs a named adjoining piece");
            }
        }
    }

    /** A successful base layout enables the optional furniture in declaration order. */
    public record AtticRoom(String template, List<Extra> furniture) {
        public AtticRoom {
            if (template.isBlank()) throw new ConfigException("roof.atticRooms needs a template");
            furniture = List.copyOf(furniture);
        }

        public List<String> templates() {
            return java.util.stream.Stream.concat(java.util.stream.Stream.of(template),
                    furniture.stream().map(Extra::template)).toList();
        }
    }

    public record Extra(String template, int chance, int count, int areaPerCopy, boolean allowLow) {
        public Extra {
            CountSpec.of(count);
            if (template.isBlank() || chance < 0 || chance > 100 || areaPerCopy < 1) {
                throw new ConfigException("invalid attic furniture rule for " + template);
            }
        }
    }

    public List<String> atticTemplates() {
        return atticRooms.stream().flatMap(room -> room.templates().stream()).distinct().toList();
    }

    public RoofConfig(String kind, GableWindowRule windows) {
        this(kind, windows, List.of(), null, null);
    }

    public RoofConfig(String kind, GableWindowRule windows, List<AtticRoom> atticRooms) {
        this(kind, windows, atticRooms, null, null);
    }

    public RoofConfig(String kind, GableWindowRule windows, List<AtticRoom> atticRooms,
            RidgeAxis ridgeAxis) {
        this(kind, windows, atticRooms, ridgeAxis, null);
    }

    public RoofConfig(String kind, GableWindowRule windows, List<AtticRoom> atticRooms,
            RidgeAxis ridgeAxis, RoofSectionProfile section) {
        this(kind, windows, atticRooms, ridgeAxis, section, Map.of());
    }

    public RoofConfig(String kind, GableWindowRule windows, List<AtticRoom> atticRooms,
            RidgeAxis ridgeAxis, RoofSectionProfile section, Map<String, RoomRoofProfile> rooms) {
        this(kind, windows, atticRooms, ridgeAxis, section, rooms, Map.of(), Map.of(), null, null);
    }

    public RoofConfig {
        if (kind == null || kind.isBlank()) {
            throw new ConfigException("roof kind must not be blank");
        }
        Objects.requireNonNull(gableWindows, "gableWindows");
        if (stairAnnex != null && (!"rooms".equals(kind) || stairAnnex.overhang().left() != 0 || stairAnnex.overhang().right() != 0)) {
            throw new ConfigException("roof.stairAnnex requires rooms and a section without side overhang");
        }
        atticRooms = List.copyOf(atticRooms);
        if (com.buildgen.plan.RoofCatalog.NONE.equals(kind)
                && (gableWindows.enabled() || !atticRooms.isEmpty() || ridgeAxis != null || lowerGableTrim != null)) {
            throw new ConfigException("roof kind 'none' does not accept roof details");
        }
        if (atticRooms.stream().map(AtticRoom::template).distinct().count() != atticRooms.size()) {
            throw new ConfigException("roof.atticRooms needs distinct nonblank furniture ids");
        }
        if ("section".equals(kind) != (section != null)) {
            throw new ConfigException("roof kind 'section' requires roof.section, and other kinds must omit it");
        }
        if (section != null && ridgeAxis == null) {
            throw new ConfigException("roof kind 'section' requires roof.ridgeAxis X or Z");
        }
        rooms = Map.copyOf(rooms);
        profiles = Map.copyOf(profiles);
        pieces = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(pieces));
        if ("rooms".equals(kind)) {
            if ((rooms.isEmpty() && pieces.isEmpty()) || rooms.keySet().stream().anyMatch(String::isBlank)
                    || pieces.keySet().stream().anyMatch(String::isBlank) || profiles.keySet().stream().anyMatch(String::isBlank)) {
                throw new ConfigException("roof rooms mode requires named room bindings or pieces");
            }
            if (ridgeAxis != null || gableWindows.enabled() || !atticRooms.isEmpty()) {
                throw new ConfigException("roof kind 'rooms' uses its own ridgeAxis and authored cells,"
                        + " not automatic gable windows or attic rooms");
            }
            var assigned = new java.util.HashSet<>(rooms.keySet());
            if (profiles.keySet().stream().anyMatch(rooms::containsKey)) {
                throw new ConfigException("roof profile names cannot duplicate inline room profile ids");
            }
            for (var entry : pieces.entrySet()) {
                String name = entry.getKey();
                RoomPiece piece = entry.getValue();
                if (rooms.containsKey(name) || piece.rooms().stream().anyMatch(room -> !assigned.add(room))) {
                    throw new ConfigException("roof piece '" + name + "' repeats a roof id or room binding");
                }
                RoomRoofProfile profile = profiles.getOrDefault(piece.profile(), rooms.get(piece.profile()));
                if (profile == null) throw new ConfigException("roof piece '" + name + "' unknown profile '" + piece.profile() + "'");
                if (piece.part() != Part.FULL && profile.ridge() == null) {
                    throw new ConfigException("roof piece '" + name + "' needs an explicit profile ridge range for a half face");
                }
                if (piece.abut() != null && !piece.abut().equals("@host") && (name.equals(piece.abut())
                        || !rooms.containsKey(piece.abut()) && !pieces.containsKey(piece.abut()))) {
                    throw new ConfigException("roof piece '" + name + "' has unknown adjoining piece '" + piece.abut() + "'");
                }
                if (piece.sequence() != null) profile.validateSequence(piece.sequence());
            }
        } else if (!rooms.isEmpty() || !pieces.isEmpty() || !profiles.isEmpty()) {
            throw new ConfigException("roof rooms, profiles and pieces require roof kind 'rooms'");
        }
    }

    public RoomRoofProfile profile(String id) {
        return profiles.getOrDefault(id, rooms.get(id));
    }

    public static RoofConfig defaults() {
        return new RoofConfig("default", GableWindowRule.disabled());
    }
}
