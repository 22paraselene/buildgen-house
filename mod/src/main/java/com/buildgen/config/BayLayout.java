package com.buildgen.config;

import com.buildgen.style.MaterialSlot;
import java.util.List;
import java.util.Map;

/** One longitudinal module shared by the wall, light brackets and roof sequence. */
public record BayLayout(String host, int step, List<String> sides, int openHeight,
        List<String> wall, int lightY, List<String> light,
        Map<Character, ComponentProfile.TokenAction> tokens,
        Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots) implements TokenTable {
    public BayLayout {
        sides = List.copyOf(sides);
        wall = List.copyOf(wall);
        light = List.copyOf(light);
        tokens = Map.copyOf(tokens);
        glyphSlots = Map.copyOf(glyphSlots);
        if (host.isBlank() || step < 3 || sides.isEmpty() || sides.contains(host)
                || sides.stream().anyMatch(String::isBlank) || sides.stream().distinct().count() != sides.size()
                || openHeight < 2 || !wall.isEmpty() && openHeight >= wall.size() || wall.stream().anyMatch(row -> row.length() != step)) {
            throw new ConfigException("layout.bays needs a host, distinct side rooms, step >= 3 and a wall grid of that width above the opening");
        }
        for (int row = 0; row < wall.size(); row++) {
            String line = wall.get(row);
            int y = wall.size() - row;
            for (int col = 0; col < step; col++) {
                var action = action(line.charAt(col), tokens, glyphSlots);
                if (y <= openHeight && ((col == 0) != isSolid(action))) {
                    throw new ConfigException("layout.bays wall at y=" + y + " column " + col
                            + " must keep its first column solid and the passage clear");
                }
                if ((row == 0 || col == 0) && !isSolid(action)) {
                    throw new ConfigException("layout.bays needs a continuous top row and pillar, y=" + y + " column " + col);
                }
            }
        }
        if (!light.isEmpty()) {
            int width = light.getFirst().length();
            if (lightY < 3 || width < 1 || light.stream().anyMatch(row -> row.length() != width)) {
                throw new ConfigException("layout.bays light grid must be rectangular and start at y >= 3");
            }
            for (String row : light) for (int i = 0; i < width; i++) action(row.charAt(i), tokens, glyphSlots);
        }
    }

    public static BayLayout geometry(String id, int step, int openHeight) {
        return new BayLayout(id, step, List.of("side"), openHeight, List.of(), 0, List.of(), Map.of(), Map.of());
    }

    private static ComponentProfile.TokenAction action(char glyph, Map<Character, ComponentProfile.TokenAction> tokens,
            Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots) {
        var action = TokenTable.resolveAction("bay layout", "wall/light", glyph, tokens, glyphSlots);
        if (action.kind() != ComponentProfile.TokenKind.NONE && (!isSolid(action) || action.slot() == null
                || action.chance() != 100)) {
            throw new ConfigException("layout.bays glyph '" + glyph + "' needs an unconditional material slot, slab or stair");
        }
        return action;
    }

    private static boolean isSolid(ComponentProfile.TokenAction action) {
        return switch (action.kind()) {
            case MATERIAL, STAIR, SLAB -> true;
            default -> false;
        };
    }

    public String lengthGap(long length) {
        return length > 1 && (length - 1) % step == 0 ? null
                : "wall-frame length " + length + " must have complete " + step + "-cell bays plus a terminal axis";
    }

    @Override public String id() { return "bay_layout." + host; }
    @Override public ComponentProfile.TokenAction actionAt(char token) { return action(token, tokens, glyphSlots); }
}
