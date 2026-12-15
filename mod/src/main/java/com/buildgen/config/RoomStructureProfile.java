package com.buildgen.config;

import com.buildgen.style.MaterialSlot;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A room's structural cube definition: a base material plus Y-axis slices whose
 * corner/edge/center tiles are mirrored and scaled over the room cube.
 */
public record RoomStructureProfile(
        String id,
        MaterialSlot base,
        Map<Character, ComponentProfile.TokenAction> tokens,
        Map<ComponentProfile.TokenKind, MaterialSlot> glyphSlots,
        List<Slice> slices) {

    public RoomStructureProfile(String id) {
        this(id, MaterialSlot.WALL, Map.of(), Map.of(), List.of());
    }

    public RoomStructureProfile {
        if (id == null || id.isBlank()) {
            throw new ConfigException("room structure profile id must not be blank");
        }
        base = base == null ? MaterialSlot.WALL : base;
        tokens = Map.copyOf(tokens);
        glyphSlots = Map.copyOf(glyphSlots);
        slices = List.copyOf(slices);
        for (Slice slice : slices) {
            Objects.requireNonNull(slice, "room structure slice");
            if (slice.corner().size() < 1) {
                throw new ConfigException("room structure corner tile must be at least 1x1");
            }
            int edge = slice.edge().size();
            int center = slice.center().size();
            if (edge < 1 || edge > 7 || edge % 2 == 0) {
                throw new ConfigException("room structure edge tile must be an odd square 1,3,5,7");
            }
            if (center < 1 || center > 7 || center % 2 == 0) {
                throw new ConfigException("room structure center tile must be an odd square 1,3,5,7");
            }
        }
    }

    /** One Y-slice definition; rows from FLOOR 0=floor, TOP 0=ceiling row. */
    public record Slice(
            List<ComponentProfile.Anchor> anchors,
            int offset,
            ComponentProfile.OffsetFrom from,
            Tile corner,
            Tile edge,
            Tile center) {

        public Slice {
            anchors = List.copyOf(anchors);
            if (anchors.isEmpty()) {
                throw new ConfigException("room structure slice needs at least one anchor");
            }
            for (ComponentProfile.Anchor anchor : anchors) {
                if (anchor != ComponentProfile.Anchor.STOREY_1
                        && anchor != ComponentProfile.Anchor.STOREY_2) {
                    throw new ConfigException(
                            "room structure slice only supports STOREY_1/STOREY_2: " + anchor);
                }
            }
            if (offset < 0) {
                throw new ConfigException("room structure slice offset must be >= 0");
            }
            if (from == null) {
                throw new ConfigException("room structure slice from must not be null");
            }
            Objects.requireNonNull(corner, "corner");
            Objects.requireNonNull(edge, "edge");
            Objects.requireNonNull(center, "center");
        }
    }

    /** One square token grid; corner can be any square, edge/center odd. */
    public record Tile(List<String> grid) {
        public Tile {
            grid = List.copyOf(grid);
            if (grid.isEmpty()) {
                throw new ConfigException("room structure tile needs at least one row");
            }
            int size = grid.size();
            for (String row : grid) {
                if (row == null || row.length() != size) {
                    throw new ConfigException(
                            "room structure tile must be a square of token rows");
                }
            }
        }

        public int size() {
            return grid.size();
        }
    }

    /** Resolves one character through explicit tokens, glyphs, or '.' NONE. */
    public ComponentProfile.TokenAction actionAt(char token) {
        ComponentProfile.TokenAction explicit = tokens.get(token);
        if (explicit != null) {
            return explicit;
        }
        MaterialSlot stair = glyphSlots.getOrDefault(
                ComponentProfile.TokenKind.STAIR, MaterialSlot.STAIRS);
        MaterialSlot slab = glyphSlots.getOrDefault(
                ComponentProfile.TokenKind.SLAB, MaterialSlot.SLAB);
        ComponentProfile.TokenAction glyph = switch (token) {
            case '▲' -> new ComponentProfile.TokenAction(
                    ComponentProfile.TokenKind.STAIR, stair, net.minecraft.core.Direction.NORTH, false);
            case '▼' -> new ComponentProfile.TokenAction(
                    ComponentProfile.TokenKind.STAIR, stair, net.minecraft.core.Direction.SOUTH, false);
            case '▶' -> new ComponentProfile.TokenAction(
                    ComponentProfile.TokenKind.STAIR, stair, net.minecraft.core.Direction.EAST, false);
            case '◀' -> new ComponentProfile.TokenAction(
                    ComponentProfile.TokenKind.STAIR, stair, net.minecraft.core.Direction.WEST, false);
            case '△' -> new ComponentProfile.TokenAction(
                    ComponentProfile.TokenKind.STAIR, stair, net.minecraft.core.Direction.NORTH, true);
            case '▽' -> new ComponentProfile.TokenAction(
                    ComponentProfile.TokenKind.STAIR, stair, net.minecraft.core.Direction.SOUTH, true);
            case '▷' -> new ComponentProfile.TokenAction(
                    ComponentProfile.TokenKind.STAIR, stair, net.minecraft.core.Direction.EAST, true);
            case '◁' -> new ComponentProfile.TokenAction(
                    ComponentProfile.TokenKind.STAIR, stair, net.minecraft.core.Direction.WEST, true);
            case '■' -> new ComponentProfile.TokenAction(
                    ComponentProfile.TokenKind.SLAB, slab, null, false);
            case '□' -> new ComponentProfile.TokenAction(
                    ComponentProfile.TokenKind.SLAB, slab, null, true);
            default -> null;
        };
        if (glyph != null) {
            return glyph;
        }
        if (token == '.') {
            return ComponentProfile.TokenAction.none();
        }
        throw new ConfigException("room structure " + id
                + " has no mapping for token '" + token + "'");
    }

    /** True when any slice's corner tile writes a non-empty corner structure. */
    public boolean hasCornerPosts() {
        for (Slice slice : slices) {
            for (String row : slice.corner().grid()) {
                for (int i = 0; i < row.length(); i++) {
                    ComponentProfile.TokenAction action = actionAt(row.charAt(i));
                    if (action.kind() != ComponentProfile.TokenKind.NONE
                            && action.kind() != ComponentProfile.TokenKind.AIR) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
