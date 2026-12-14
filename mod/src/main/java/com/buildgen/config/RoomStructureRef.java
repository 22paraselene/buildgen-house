package com.buildgen.config;

import com.buildgen.style.StylePack;
import java.util.Objects;

/** Points at a room-structure profile owned by the building's style package. */
public record RoomStructureRef(String kind, String profile) {
    public static final RoomStructureRef DEFAULT =
            new RoomStructureRef("rectangle", "default");

    public RoomStructureRef {
        if (kind == null || kind.isBlank()) {
            throw new ConfigException("roomStructure kind must not be blank");
        }
        if (profile == null || profile.isBlank()) {
            throw new ConfigException("roomStructure profile must not be blank");
        }
    }

    /** The structure profile in the given package; unknown ids are load errors. */
    public RoomStructureProfile resolve(StylePack style) {
        Objects.requireNonNull(style, "style");
        if (!kind.equals("rectangle")) {
            throw new ConfigException("unknown roomStructure kind '" + kind
                    + "'; supported: rectangle");
        }
        RoomStructureProfile resolved = style.roomStructures().get(profile);
        if (resolved == null) {
            throw new ConfigException("style '" + style.id()
                    + "' has no room structure profile '" + profile + "'");
        }
        return resolved;
    }
}
