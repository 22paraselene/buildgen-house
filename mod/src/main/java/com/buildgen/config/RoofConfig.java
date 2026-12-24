package com.buildgen.config;

import java.util.List;
import java.util.Objects;

/** Roof implementation id plus its gable-window policy. */
public record RoofConfig(String kind, GableWindowRule gableWindows, List<AtticRoom> atticRooms) {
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
        this(kind, windows, List.of());
    }

    public RoofConfig {
        if (kind == null || kind.isBlank()) {
            throw new ConfigException("roof kind must not be blank");
        }
        Objects.requireNonNull(gableWindows, "gableWindows");
        atticRooms = List.copyOf(atticRooms);
        if (atticRooms.stream().map(AtticRoom::template).distinct().count() != atticRooms.size()) {
            throw new ConfigException("roof.atticRooms needs distinct nonblank furniture ids");
        }
    }

    public static RoofConfig defaults() {
        return new RoofConfig("default", GableWindowRule.disabled());
    }
}
