package com.buildgen.style;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.MaterialConfig;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.config.RoofFoliageProfile;
import com.buildgen.config.SpecialRoomTemplate;
import com.buildgen.plan.DoorProfile;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One folder-backed style package: materials, component layer tables, room
 * structure profiles and special-room templates. Generation reads this package
 * through ComponentContext instead of static per-component resources.
 */
public interface StylePack extends StyleProfile {
    /** Default whole-house color cap when a style does not set {@code maxColors}. */
    int DEFAULT_MAX_COLORS = 3;

    MaterialConfig material();

    default Set<String> biomes() { return material().biomes(); }

    default Set<String> structureTags() { return Set.of(); }

    Map<String, ComponentProfile> components();

    Map<String, RoomStructureProfile> roomStructures();

    Map<String, SpecialRoomTemplate> specialRooms();

    /** Room templates keyed by component/template id (same format as components). */
    default Map<String, ComponentProfile> furnitureTemplates() {
        return Map.of();
    }

    /** Cabinet templates keyed by id ({@code styles/<style>/cabinets/}); same profile model as furniture. */
    default Map<String, ComponentProfile> cabinetTemplates() {
        return Map.of();
    }

    /**
     * Shack-only furniture templates keyed by id
     * ({@code styles/<style>/annex_templates/<type>/}); kept separate from
     * ordinary room furniture so room planners never treat these pieces as room templates.
     */
    default Map<String, ComponentProfile> shackFurnitureTemplates() {
        return Map.of();
    }

    /** Algorithmic decoration profiles keyed by component id. */
    default Map<String, RoofFoliageProfile> decorations() {
        return Map.of();
    }

    /**
     * Loot table mapping for room furniture and cabinet templates: template id
     * to a loot table resource location. Empty when the style declares no
     * {@code loot} object, so those styles keep generating containers without
     * loot.
     */
    default Map<String, String> lootTables() {
        return Map.of();
    }

    /**
     * Allowed color keys for this style (dye colors and wood tones); an empty
     * list means every color in the color table is allowed.
     */
    default List<String> colors() {
        return List.of();
    }

    /** Maximum number of distinct color keys used by one building (default 3). */
    default int maxColors() {
        return DEFAULT_MAX_COLORS;
    }

    /**
     * Door component profiles by id. The registered layer tables are the door
     * contract; the metadata table only says which group and leaf count each id
     * has, so a pack never carries a second door-file source.
     */
    default Map<String, DoorProfile> doors() {
        Map<String, DoorProfile> doors = new LinkedHashMap<>();
        for (String id : components().keySet()) {
            DoorProfile.find(id).ifPresent(profile -> doors.put(id, profile));
        }
        return Map.copyOf(doors);
    }

    default ComponentProfile component(String id) {
        ComponentProfile profile = components().get(id);
        if (profile == null) {
            throw new IllegalArgumentException(
                    "style '" + id() + "' has no component profile '" + id + "'");
        }
        return profile;
    }

    default RoofFoliageProfile decoration(String id) {
        RoofFoliageProfile profile = decorations().get(id);
        if (profile == null) {
            throw new IllegalArgumentException(
                    "style '" + id() + "' has no decoration profile '" + id + "'");
        }
        return profile;
    }

    default RoomStructureProfile roomStructure(String id) {
        RoomStructureProfile profile = roomStructures().get(id);
        if (profile == null) {
            throw new IllegalArgumentException(
                    "style '" + id() + "' has no room structure profile '" + id + "'");
        }
        return profile;
    }

    default DoorProfile door(String id) {
        DoorProfile profile = doors().get(id);
        if (profile == null) {
            throw new IllegalArgumentException(
                    "style '" + id() + "' has no door profile '" + id + "'");
        }
        return profile;
    }
}
