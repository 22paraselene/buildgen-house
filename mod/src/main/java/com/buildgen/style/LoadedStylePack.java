package com.buildgen.style;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.MaterialConfig;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.config.SpecialRoomTemplate;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Immutable result of loading one {@code styles/<id>} folder. */
public record LoadedStylePack(
        String id,
        boolean prototype,
        Set<String> biomes,
        MaterialConfig material,
        Map<String, ComponentProfile> components,
        Map<String, RoomStructureProfile> roomStructures,
        Map<String, SpecialRoomTemplate> specialRooms) implements StylePack {

    public LoadedStylePack {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(material, "material");
        Objects.requireNonNull(biomes, "biomes");
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(roomStructures, "roomStructures");
        Objects.requireNonNull(specialRooms, "specialRooms");
        biomes = Set.copyOf(biomes);
        components = Map.copyOf(components);
        roomStructures = Map.copyOf(roomStructures);
        specialRooms = Map.copyOf(specialRooms);
    }

    @Override
    public MaterialRules materials() {
        return material.rules();
    }
}
