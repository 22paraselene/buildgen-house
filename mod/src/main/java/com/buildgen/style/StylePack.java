package com.buildgen.style;

import com.buildgen.config.ComponentProfile;
import com.buildgen.config.MaterialConfig;
import com.buildgen.config.RoomStructureProfile;
import com.buildgen.config.SpecialRoomTemplate;
import java.util.Map;

/**
 * One folder-backed style package: materials, component layer tables, room
 * structure profiles and special-room templates. Generation reads this package
 * through ComponentContext instead of static per-component resources.
 */
public interface StylePack extends StyleProfile {
    MaterialConfig material();

    Map<String, ComponentProfile> components();

    Map<String, RoomStructureProfile> roomStructures();

    Map<String, SpecialRoomTemplate> specialRooms();

    default ComponentProfile component(String id) {
        ComponentProfile profile = components().get(id);
        if (profile == null) {
            throw new IllegalArgumentException(
                    "style '" + id() + "' has no component profile '" + id + "'");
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
}
