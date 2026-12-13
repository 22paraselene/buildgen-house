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
 * order. A section is a token grid plus a vertical anchor: the grid is drawn at
 * that anchor's row(s), every grid row is one depth step (row 0 = one cell
 * outside, row 1 = the wall cell, rows 2+ = inside the room), and every column is
 * one cell along the wall. Earlier sections claim their cells first.</p>
 *
 * <p>Tokens resolve in three ways: an explicit mapping in {@code tokens}; the
 * built-in direction glyphs below; or {@code '.'} meaning "claim but write
 * nothing". Glyph directions are in the component frame: ▲ = toward the outside
 * row, ▼ = toward the room, ▶ = along the wall to the right, ◀ = to the left.
 * A hollow glyph is an upside-down (top-half) block: △▽▷◁. {@code ▁} is a bottom
 * slab and {@code ▔} a top slab. The stair/slab material slots come from
 * {@code glyphSlots} (default STAIRS/SLAB).</p>
 */
public record ComponentProfile(
        String id,
        Map<Character, TokenAction> tokens,
        Map<TokenKind, MaterialSlot> glyphSlots,
        List<WidthProfile> widths) {

    public enum Anchor {
        /** A single row; {@code offset} shifts it from the floor row. */
        FLOOR,
        /** Every clear 1F row above the floor. */
        STOREY_1,
        /** The 1F ceiling row (2F floor in a two-storey house). */
        CEILING_1,
        /** Every clear 2F row. */
        STOREY_2,
        /** The 2F ceiling row (attic floor of the roof). */
        CEILING_2,
        /** Every roof row in this component's footprint. */
        ROOF,
        /** A single row above the per-column roof top; {@code offset} shifts it. */
        ROOF_PLUS
    }

    public enum TokenKind {
        MATERIAL,
        AIR,
        NONE,
        STAIR,
        SLAB
    }

    /** {@code facing} is in the component frame; null for non-directional tokens. */
    public record TokenAction(
            TokenKind kind, MaterialSlot slot, Direction facing, boolean top) {
        public static TokenAction material(MaterialSlot slot) {
            return new TokenAction(TokenKind.MATERIAL, slot, null, false);
        }

        public static TokenAction air() {
            return new TokenAction(TokenKind.AIR, null, null, false);
        }

        public static TokenAction none() {
            return new TokenAction(TokenKind.NONE, null, null, false);
        }
    }

    public record SectionSpec(Anchor anchor, int offset, List<String> grid) {
    }

    public record WidthProfile(int width, List<SectionSpec> sections) {
    }

    public ComponentProfile {
        if (id == null || id.isBlank()) {
            throw new ConfigException("component profile id must not be blank");
        }
        tokens = Map.copyOf(new LinkedHashMap<>(tokens));
        glyphSlots = Map.copyOf(new java.util.EnumMap<>(glyphSlots));
        widths = List.copyOf(widths);
        if (widths.isEmpty()) {
            throw new ConfigException("component " + id + " needs at least one width variant");
        }
        boolean[] seen = new boolean[16];
        for (WidthProfile variant : widths) {
            if (variant.width() < 3 || variant.width() > 15 || variant.width() % 2 == 0) {
                throw new ConfigException("component width must be odd 3..15: "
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
        TokenAction action = tokens.get(token);
        if (action != null) {
            return action;
        }
        TokenAction glyph = glyph(token);
        if (glyph != null) {
            return glyph;
        }
        if (token == '.') {
            return TokenAction.none();
        }
        throw new ConfigException("component " + id + " has no mapping for token '" + token + "'");
    }

    private TokenAction glyph(char token) {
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
            case '▁' -> new TokenAction(TokenKind.SLAB, slab, null, false);
            case '▔' -> new TokenAction(TokenKind.SLAB, slab, null, true);
            default -> null;
        };
    }

    private static TokenAction stair(Direction facing, boolean top, MaterialSlot slot) {
        return new TokenAction(TokenKind.STAIR, slot, facing, top);
    }
}
