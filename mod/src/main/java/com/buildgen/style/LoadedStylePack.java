package com.buildgen.style;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.MaterialConfig;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.config.RoofFoliageProfile;
import com.buildgen.config.SpecialRoomTemplate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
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
        Map<String, SpecialRoomTemplate> specialRooms,
        Map<String, ComponentProfile> furnitureTemplates,
        Map<String, ComponentProfile> cabinetTemplates,
        Map<String, ComponentProfile> shackFurnitureTemplates,
        List<String> colors,
        int maxColors,
        List<String> woods,
        Map<String, RoofFoliageProfile> decorations) implements StylePack {

    /** Compatibility constructor for packs without furniture templates. */
    public LoadedStylePack(
            String id,
            boolean prototype,
            Set<String> biomes,
            MaterialConfig material,
            Map<String, ComponentProfile> components,
            Map<String, RoomStructureProfile> roomStructures,
            Map<String, SpecialRoomTemplate> specialRooms) {
        this(id, prototype, biomes, material, components, roomStructures,
                specialRooms, Map.of(), Map.of(), Map.of(), List.of(), DEFAULT_MAX_COLORS,
                com.buildgen.config.WoodTypes.DEFAULT_WOODS);
    }

    /** Compatibility constructor for packs with room templates and default colors. */
    public LoadedStylePack(
            String id,
            boolean prototype,
            Set<String> biomes,
            MaterialConfig material,
            Map<String, ComponentProfile> components,
            Map<String, RoomStructureProfile> roomStructures,
            Map<String, SpecialRoomTemplate> specialRooms,
            Map<String, ComponentProfile> furnitureTemplates) {
        this(id, prototype, biomes, material, components, roomStructures,
                specialRooms, furnitureTemplates, Map.of(), Map.of(), List.of(), DEFAULT_MAX_COLORS,
                com.buildgen.config.WoodTypes.DEFAULT_WOODS);
    }

    /** Compatibility constructor for packs without cabinet templates or wood list. */
    public LoadedStylePack(
            String id,
            boolean prototype,
            Set<String> biomes,
            MaterialConfig material,
            Map<String, ComponentProfile> components,
            Map<String, RoomStructureProfile> roomStructures,
            Map<String, SpecialRoomTemplate> specialRooms,
            Map<String, ComponentProfile> furnitureTemplates,
            List<String> colors,
            int maxColors) {
        this(id, prototype, biomes, material, components, roomStructures,
                specialRooms, furnitureTemplates, Map.of(), Map.of(), colors, maxColors,
                com.buildgen.config.WoodTypes.DEFAULT_WOODS);
    }

    public LoadedStylePack {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(material, "material");
        Objects.requireNonNull(biomes, "biomes");
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(roomStructures, "roomStructures");
        Objects.requireNonNull(specialRooms, "specialRooms");
        Objects.requireNonNull(furnitureTemplates, "furnitureTemplates");
        Objects.requireNonNull(cabinetTemplates, "cabinetTemplates");
        Objects.requireNonNull(shackFurnitureTemplates, "shackFurnitureTemplates");
        Objects.requireNonNull(decorations, "decorations");
        Objects.requireNonNull(colors, "colors");
        if (maxColors < 1) {
            throw new IllegalArgumentException("maxColors must be >= 1: " + maxColors);
        }
        if (woods == null || woods.isEmpty()) {
            woods = com.buildgen.config.WoodTypes.DEFAULT_WOODS;
        } else {
            for (String wood : woods) {
                if (!com.buildgen.config.WoodTypes.isVanillaWood(wood)) {
                    throw new IllegalArgumentException(
                            "style wood may only list vanilla wood types: " + wood);
                }
            }
        }
        biomes = Set.copyOf(biomes);
        components = Map.copyOf(components);
        roomStructures = Map.copyOf(roomStructures);
        // Special-room fallback order follows pack.json; Map.copyOf does not
        // preserve that iteration contract across JVMs.
        specialRooms = Collections.unmodifiableMap(new LinkedHashMap<>(specialRooms));
        furnitureTemplates = Map.copyOf(furnitureTemplates);
        cabinetTemplates = Map.copyOf(cabinetTemplates);
        shackFurnitureTemplates = Map.copyOf(shackFurnitureTemplates);
        decorations = Map.copyOf(decorations);
        colors = List.copyOf(colors);
        woods = List.copyOf(woods);
    }

    /** Compatibility signature for packs without algorithmic decorations. */
    public LoadedStylePack(
            String id,
            boolean prototype,
            Set<String> biomes,
            MaterialConfig material,
            Map<String, ComponentProfile> components,
            Map<String, RoomStructureProfile> roomStructures,
            Map<String, SpecialRoomTemplate> specialRooms,
            Map<String, ComponentProfile> furnitureTemplates,
            Map<String, ComponentProfile> cabinetTemplates,
            Map<String, ComponentProfile> shackFurnitureTemplates,
            List<String> colors,
            int maxColors,
            List<String> woods) {
        this(id, prototype, biomes, material, components, roomStructures, specialRooms,
                furnitureTemplates, cabinetTemplates, shackFurnitureTemplates,
                colors, maxColors, woods, Map.of());
    }

    @Override
    public MaterialRules materials() {
        return material.rules();
    }
}
