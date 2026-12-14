package com.buildgen.config;

import java.util.List;

/**
 * Fixed special-room template. Batch A loads the identity/size/wall metadata;
 * the stair-room handler consumes it in batch D.
 */
public record SpecialRoomTemplate(
        String id,
        String kind,
        int width,
        int depth,
        boolean optional,
        boolean joinable,
        String joinSide,
        boolean mergeIntoHost,
        String defaultWallSlot,
        List<WallSection> sections) {

    public record WallSection(String side, List<String> grid) {
        public WallSection {
            if (side == null || side.isBlank()) {
                throw new ConfigException("special room wall section needs a side");
            }
            if (grid == null || grid.isEmpty()) {
                throw new ConfigException("special room wall section needs a grid");
            }
            grid = List.copyOf(grid);
        }
    }

    public SpecialRoomTemplate {
        if (id == null || id.isBlank()) {
            throw new ConfigException("special room template id must not be blank");
        }
        if (kind == null || kind.isBlank()) {
            throw new ConfigException("special room template kind must not be blank");
        }
        if (width < 1 || depth < 1) {
            throw new ConfigException("special room template size must be positive");
        }
        if (joinable && (joinSide == null || joinSide.isBlank())) {
            throw new ConfigException("joinable special room needs a join side");
        }
        if (defaultWallSlot == null || defaultWallSlot.isBlank()) {
            throw new ConfigException("special room template needs a wall slot");
        }
        sections = List.copyOf(sections == null ? List.of() : sections);
    }
}
