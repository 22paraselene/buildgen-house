package com.buildgen.config;

import com.buildgen.style.MaterialSlot;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;

/**
 * Layer-table profile of one component, loaded from JSON.
 *
 * <p>A component has width variants; each variant lists sections in priority
 * order. A section is a token grid plus one or more vertical anchors and an
 * offset origin. Grid rows are depth steps and columns follow the placement's
 * tangent; the placement defines what the back, anchor and inward rows
 * represent. Earlier sections claim their cells first. {@code TOP} offsets count
 * down from the storey's highest usable row so a table can hug the ceiling.</p>
 *
 * <p>Tokens resolve in three ways: an explicit mapping in {@code tokens}; the
 * built-in direction glyphs below; or {@code '.'} meaning "claim but write
 * nothing". Glyph directions are in the component frame supplied by the
 * placement; the block facing is the opposite of the glyph direction.
 * A hollow glyph is an upside-down (top-half) block: △▽▷◁. {@code ■} is a bottom
 * slab and {@code □} a top slab. The stair/slab material slots come from
 * {@code glyphSlots} (default STAIRS/SLAB).</p>
 */
public record ComponentProfile(
        String id,
        Map<Character, TokenAction> tokens,
        Map<TokenKind, MaterialSlot> glyphSlots,
        List<WidthProfile> widths,
        Integer wallLine,
        Map<Character, Integer> replaceModes,
        Integer originRow,
        Integer originColumn) {

    public ComponentProfile(
            String id,
            Map<Character, TokenAction> tokens,
            Map<TokenKind, MaterialSlot> glyphSlots,
            List<WidthProfile> widths) {
        this(id, tokens, glyphSlots, widths, null, Map.of(), null, null);
    }

    public ComponentProfile(
            String id,
            Map<Character, TokenAction> tokens,
            Map<TokenKind, MaterialSlot> glyphSlots,
            List<WidthProfile> widths,
            Integer wallLine,
            Map<Character, Integer> replaceModes) {
        this(id, tokens, glyphSlots, widths, wallLine, replaceModes, null, null);
    }

    public enum Anchor {
        /** Rows in the first storey, addressed by the section offset. */
        STOREY_1,
        /** Rows in the second storey, addressed by the section offset. */
        STOREY_2,
        /** Rows relative to the roof in this component's footprint. */
        ROOF,
        /** Zero is the surface row; positive offsets extend above it. */
        ROOF_PLUS
    }

    public enum RoofHeightMode {
        PER_COLUMN,
        FOOTPRINT_MAX
    }

    /** Which end of the active vertical band an offset counts from. */
    public enum OffsetFrom {
        /** Offset 0 is the band's lowest valid row. */
        FLOOR,
        /** Offset 0 is the band's highest valid row; offsets count downward. */
        TOP
    }

    public enum TokenKind {
        MATERIAL,
        AIR,
        NONE,
        STAIR,
        SLAB,
        /** A two-block-high door; facing comes from the placement, half/hinge from the token. */
        DOOR
    }

    /**
     * {@code facing} is in the component frame; null for non-directional tokens.
     * {@code properties} are extra explicit block-state values; {@code facing}
     * and {@code half} stay on the typed fields so the renderer can rotate them.
     */
    public record TokenAction(
            TokenKind kind,
            MaterialSlot slot,
            Direction facing,
            boolean top,
            Map<String, String> properties) {
        public TokenAction(TokenKind kind, MaterialSlot slot, Direction facing, boolean top) {
            this(kind, slot, facing, top, Map.of());
        }

        public TokenAction {
            properties = Map.copyOf(properties == null ? Map.of() : properties);
            if (kind == TokenKind.MATERIAL || kind == TokenKind.STAIR
                    || kind == TokenKind.SLAB || kind == TokenKind.DOOR) {
                if (slot == null) {
                    throw new ConfigException("token kind " + kind + " needs a material slot");
                }
            }
            if ((kind == TokenKind.STAIR || kind == TokenKind.SLAB)
                    && properties.containsKey("facing")) {
                throw new ConfigException("facing must use the token facing field, not properties");
            }
            if ((kind == TokenKind.STAIR || kind == TokenKind.SLAB)
                    && properties.containsKey("half")) {
                throw new ConfigException("half must use the token half field, not properties");
            }
            if (kind == TokenKind.DOOR) {
                if (facing != null) {
                    throw new ConfigException(
                            "DOOR facing follows the placement; do not author a facing field");
                }
                String half = properties.getOrDefault("half", "lower");
                if (!half.equals("lower") && !half.equals("upper")) {
                    throw new ConfigException(
                            "DOOR half must be lower or upper: " + half);
                }
                String hinge = properties.getOrDefault("hinge", "left");
                if (!hinge.equals("left") && !hinge.equals("right")) {
                    throw new ConfigException(
                            "DOOR hinge must be left or right: " + hinge);
                }
            }
            if (properties.containsKey("waterlogged")
                    && !properties.get("waterlogged").equals("true")
                    && !properties.get("waterlogged").equals("false")) {
                throw new ConfigException(
                        "waterlogged must be true or false: " + properties.get("waterlogged"));
            }
        }

        public static TokenAction material(MaterialSlot slot) {
            return new TokenAction(TokenKind.MATERIAL, slot, null, false, Map.of());
        }

        public static TokenAction material(MaterialSlot slot, Map<String, String> properties) {
            return new TokenAction(TokenKind.MATERIAL, slot, null, false, properties);
        }

        public static TokenAction air() {
            return new TokenAction(TokenKind.AIR, null, null, false, Map.of());
        }

        public static TokenAction none() {
            return new TokenAction(TokenKind.NONE, null, null, false, Map.of());
        }
    }

    public record SectionSpec(
            List<Anchor> anchors,
            int offset,
            RoofHeightMode roofHeight,
            OffsetFrom from,
            List<String> grid) {
        public SectionSpec(Anchor anchor, int offset, List<String> grid) {
            this(List.of(anchor), offset, RoofHeightMode.PER_COLUMN, OffsetFrom.FLOOR, grid);
        }

        public SectionSpec(
                List<Anchor> anchors, int offset, RoofHeightMode roofHeight, List<String> grid) {
            this(anchors, offset, roofHeight, OffsetFrom.FLOOR, grid);
        }

        public SectionSpec {
            anchors = List.copyOf(anchors);
            grid = List.copyOf(grid);
            if (anchors.isEmpty()) {
                throw new ConfigException("a section needs at least one anchor");
            }
            if (offset < 0) {
                throw new ConfigException("section offset must be >= 0");
            }
            if (roofHeight == null) {
                throw new ConfigException("section roof height must not be null");
            }
            if (from == null) {
                throw new ConfigException("section offset origin must not be null");
            }
            if (from == OffsetFrom.TOP) {
                for (Anchor anchor : anchors) {
                    if (anchor != Anchor.STOREY_1 && anchor != Anchor.STOREY_2) {
                        throw new ConfigException(
                                "TOP offset origin is only valid for STOREY_1/STOREY_2 anchors");
                    }
                }
            }
        }
    }

    public record WidthProfile(int width, List<SectionSpec> sections) {
    }

    public ComponentProfile {
        if (id == null || id.isBlank()) {
            throw new ConfigException("component profile id must not be blank");
        }
        tokens = Map.copyOf(new LinkedHashMap<>(tokens));
        java.util.EnumMap<TokenKind, MaterialSlot> resolvedGlyphSlots =
                new java.util.EnumMap<>(TokenKind.class);
        resolvedGlyphSlots.putAll(glyphSlots);
        glyphSlots = Map.copyOf(resolvedGlyphSlots);
        widths = List.copyOf(widths);
        replaceModes = Map.copyOf(new LinkedHashMap<>(
                replaceModes == null ? Map.of() : replaceModes));
        if (widths.isEmpty()) {
            throw new ConfigException("component " + id + " needs at least one width variant");
        }
        boolean[] seen = new boolean[16];
        for (WidthProfile variant : widths) {
            if (variant.width() < 3 || variant.width() > 15) {
                throw new ConfigException("component width must be 3..15: "
                        + variant.width());
            }
            if (seen[variant.width()]) {
                throw new ConfigException("duplicate width variant: " + variant.width());
            }
            seen[variant.width()] = true;
            if (variant.sections().isEmpty()) {
                throw new ConfigException("width " + variant.width() + " has no sections");
            }
            for (SectionSpec section : variant.sections()) {
                if (section.grid().isEmpty()) {
                    throw new ConfigException("a section needs at least one grid row");
                }
            }
        }
        if (wallLine != null && wallLine < 0) {
            throw new ConfigException("component wallLine must be >= 0: " + wallLine);
        }
        if (wallLine != null && wallLine > 0) {
            for (WidthProfile variant : widths) {
                int maxRows = 0;
                for (SectionSpec section : variant.sections()) {
                    maxRows = Math.max(maxRows, section.grid().size());
                }
                if (maxRows < wallLine) {
                    throw new ConfigException("component " + id + " wallLine " + wallLine
                            + " exceeds grid depth " + maxRows + " for width " + variant.width());
                }
            }
        }
        if ((originRow == null) != (originColumn == null)) {
            throw new ConfigException("component " + id
                    + " origin needs both row and col");
        }
        if (originRow != null) {
            if (originRow < 0 || originColumn < 0) {
                throw new ConfigException("component " + id
                        + " origin row/col must be >= 0");
            }
            for (WidthProfile variant : widths) {
                int maxRows = 0;
                int maxColumns = 0;
                for (SectionSpec section : variant.sections()) {
                    maxRows = Math.max(maxRows, section.grid().size());
                    for (String row : section.grid()) {
                        maxColumns = Math.max(maxColumns, row.length());
                    }
                }
                if (originRow >= maxRows || originColumn >= maxColumns) {
                    throw new ConfigException("component " + id + " origin ["
                            + originRow + "," + originColumn + "] exceeds grid "
                            + maxRows + "x" + maxColumns);
                }
            }
        }
        for (Map.Entry<Character, Integer> entry : replaceModes.entrySet()) {
            Character token = entry.getKey();
            Integer mode = entry.getValue();
            if (token == null) {
                throw new ConfigException("replaceModes key must not be null");
            }
            if (mode == null || (mode != 1 && mode != 2)) {
                throw new ConfigException(
                        "replaceModes value must be 1 or 2: " + token + "=" + mode);
            }
            TokenAction action = resolveAction(id, token, tokens, glyphSlots);
            if (action.kind() == TokenKind.NONE || action.kind() == TokenKind.AIR) {
                throw new ConfigException(
                        "replaceModes cannot target NONE/AIR token '" + token + "'");
            }
        }
    }

    /** True when this profile declares which depth row is the wall plane. */
    public boolean hasWallLine() {
        return wallLine != null;
    }

    /** The declared wall line index, or an exception when this component is not wall-anchored. */
    public int requireWallLine() {
        if (wallLine == null) {
            throw new ConfigException("component " + id + " has no wallLine");
        }
        return wallLine;
    }

    /** Per-token replacement mode; omitted tokens use mode 1. */
    public int replaceMode(char token) {
        return replaceModes.getOrDefault(token, 1);
    }

    /** The character at a grid position; '.' when the grid is too short there. */
    public static char tokenAt(List<String> grid, int depthRow, int column) {
        if (depthRow < 0 || depthRow >= grid.size()) {
            return '.';
        }
        String row = grid.get(depthRow);
        if (column < 0 || column >= row.length()) {
            return '.';
        }
        return row.charAt(column);
    }

    /**
     * Resolves a grid character: explicit tokens first, then the built-in
     * direction glyphs, then '.' as "leave untouched"; anything else is an error.
     */
    public TokenAction actionAt(char token) {
        return resolveAction(id, token, tokens, glyphSlots);
    }

    private static TokenAction resolveAction(
            String componentId,
            char token,
            Map<Character, TokenAction> tokens,
            Map<TokenKind, MaterialSlot> glyphSlots) {
        TokenAction action = tokens.get(token);
        if (action != null) {
            return action;
        }
        TokenAction glyph = glyph(token, glyphSlots);
        if (glyph != null) {
            return glyph;
        }
        if (token == '.') {
            return TokenAction.none();
        }
        throw new ConfigException("component " + componentId
                + " has no mapping for token '" + token + "'");
    }

    private static TokenAction glyph(
            char token, Map<TokenKind, MaterialSlot> glyphSlots) {
        MaterialSlot stair = glyphSlots.getOrDefault(TokenKind.STAIR, MaterialSlot.STAIRS);
        MaterialSlot slab = glyphSlots.getOrDefault(TokenKind.SLAB, MaterialSlot.SLAB);
        return switch (token) {
            case '▲' -> stair(Direction.NORTH, false, stair);
            case '▼' -> stair(Direction.SOUTH, false, stair);
            case '▶' -> stair(Direction.EAST, false, stair);
            case '◀' -> stair(Direction.WEST, false, stair);
            case '△' -> stair(Direction.NORTH, true, stair);
            case '▽' -> stair(Direction.SOUTH, true, stair);
            case '▷' -> stair(Direction.EAST, true, stair);
            case '◁' -> stair(Direction.WEST, true, stair);
            case '■' -> new TokenAction(TokenKind.SLAB, slab, null, false);
            case '□' -> new TokenAction(TokenKind.SLAB, slab, null, true);
            default -> null;
        };
    }

    private static TokenAction stair(Direction facing, boolean top, MaterialSlot slot) {
        return new TokenAction(TokenKind.STAIR, slot, facing, top);
    }
}
