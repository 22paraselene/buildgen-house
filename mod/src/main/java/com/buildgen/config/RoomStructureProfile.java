package com.buildgen.config;

import com.buildgen.style.MaterialSlot;
import com.buildgen.style.MaterialSampler;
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
        Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots,
        List<Slice> slices,
        boolean centerWorldTiled,
        Map<Character, Texture> textures) implements TokenTable {

    public RoomStructureProfile(String id, MaterialSlot base,
            Map<Character, ComponentProfile.TokenAction> tokens,
            Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots,
            List<Slice> slices, boolean centerWorldTiled) {
        this(id, base, tokens, glyphSlots, slices, centerWorldTiled, Map.of());
    }

    public RoomStructureProfile(String id) {
        this(id, MaterialSlot.WALL, Map.of(), Map.of(), List.of(), false);
    }

    public RoomStructureProfile(
            String id,
            MaterialSlot base,
            Map<Character, ComponentProfile.TokenAction> tokens,
            Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots,
            List<Slice> slices) {
        this(id, base, tokens, glyphSlots, slices, false);
    }

    public RoomStructureProfile {
        if (id == null || id.isBlank()) {
            throw new ConfigException("room structure profile id must not be blank");
        }
        base = base == null ? MaterialSlot.WALL : base;
        tokens = Map.copyOf(tokens);
        glyphSlots = Map.copyOf(glyphSlots);
        textures = Map.copyOf(textures);
        for (var entry : textures.entrySet()) {
            char key = entry.getKey();
            if (key == '.' || tokens.containsKey(key) || ComponentProfile.glyphAction(key, glyphSlots) != null) {
                throw new ConfigException("texture conflicts with token '" + key + "' in " + id);
            }
            for (String row : entry.getValue().tile().grid()) {
                for (int i = 0; i < row.length(); i++) {
                    char symbol = row.charAt(i);
                    if (textures.containsKey(symbol)) throw new ConfigException("nested texture: " + symbol);
                    TokenTable.resolveAction("room texture", id, symbol, tokens, glyphSlots);
                }
            }
        }
        slices = List.copyOf(slices);
        for (Slice slice : slices) {
            Objects.requireNonNull(slice, "room structure slice");
            boolean surface = slice.region() == Region.ROOM && slice.offset() == 0;
            if (slice.innerCorner() != null && !surface) {
                throw new ConfigException("innerCorner requires a room floor or ceiling slice");
            }
            if (textures.isEmpty() && slice.innerCorner() == null) continue;
            for (Tile tile : new Tile[]{slice.corner(), slice.edge(), slice.center(), slice.innerCorner()}) {
                if (tile == null) continue;
                for (String row : tile.grid()) {
                    for (int i = 0; i < row.length(); i++) {
                        char symbol = row.charAt(i);
                        if (!textures.containsKey(symbol)) {
                            TokenTable.resolveAction("room structure", id, symbol, tokens, glyphSlots);
                        } else if (!surface) {
                            throw new ConfigException("texture requires a room floor or ceiling slice: " + symbol);
                        }
                    }
                }
            }
        }
    }

    /** A random pool stores one symbol per row; duplicates retain their weight. */
    public record Texture(Tile tile, boolean random) {
        public Texture {
            if (random && tile.width() != 1) throw new ConfigException("random entries must be single symbols");
        }

        public char sample(long seed, char symbol, int x, int z) {
            if (random) {
                return MaterialSampler.pick(seed, tile.grid(), "surface." + symbol + "." + x + "." + z).charAt(0);
            }
            return tile.grid().get(Math.floorMod(z, tile.height())).charAt(Math.floorMod(x, tile.width()));
        }
    }

    /**
     * Selects which annex region a slice writes when rendered through the
     * shared annex path. Normal room slices use ROOM (the default).
     */
    public enum Region {
        ROOM,
        FLOOR,
        POSTS,
        ROOF_MAIN,
        EAVE_LIP
    }

    /** One Y-slice definition; rows from FLOOR 0=floor, TOP 0=ceiling row. */
    public record Slice(
            List<ComponentProfile.Anchor> anchors,
            int offset,
            ComponentProfile.OffsetFrom from,
            Tile corner,
            Tile edge,
            Tile center,
            Region region,
            Tile innerCorner) {

        public Slice(List<ComponentProfile.Anchor> anchors, int offset,
                ComponentProfile.OffsetFrom from, Tile corner, Tile edge, Tile center, Region region) {
            this(anchors, offset, from, corner, edge, center, region, null);
        }

        public Slice(List<ComponentProfile.Anchor> anchors, int offset,
                ComponentProfile.OffsetFrom from, Tile corner, Tile edge, Tile center) {
            this(anchors, offset, from, corner, edge, center, Region.ROOM);
        }

        public Slice {
            anchors = List.copyOf(anchors);
            region = region == null ? Region.ROOM : region;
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

    /** One rectangular token grid; every row must have the same width. */
    public record Tile(List<String> grid) {
        public Tile {
            grid = List.copyOf(grid);
            if (grid.isEmpty()) {
                throw new ConfigException("room structure tile needs at least one row");
            }
            int width = grid.get(0).length();
            if (width < 1) {
                throw new ConfigException("room structure tile needs at least one column");
            }
            for (String row : grid) {
                if (row == null || row.length() != width) {
                    throw new ConfigException("room structure tile rows must have equal width");
                }
            }
        }

        /** Number of rows (depth/height axis). */
        public int size() {
            return grid.size();
        }

        public int height() {
            return grid.size();
        }

        public int width() {
            return grid.get(0).length();
        }
    }

    /** Resolves one character through explicit tokens, built-in glyphs, or '.' NONE. */
    @Override
    public ComponentProfile.TokenAction actionAt(char token) {
        return TokenTable.resolveAction("room structure", id, token, tokens, glyphSlots);
    }

    /** Reserve geometry for corner treatments without assuming a full-height post. */
    public boolean hasCornerPosts() {
        for (Slice slice : slices) {
            for (String row : slice.corner().grid()) {
                for (int i = 0; i < row.length(); i++) {
                    char symbol = row.charAt(i);
                    Texture texture = textures.get(symbol);
                    if (texture == null) {
                        if (solid(symbol)) return true;
                    } else if (texture.tile().grid().stream().flatMapToInt(String::chars)
                            .anyMatch(c -> solid((char) c))) return true;
                }
            }
        }
        return false;
    }

    private boolean solid(char symbol) {
        var kind = actionAt(symbol).kind();
        return kind != ComponentProfile.TokenKind.NONE && kind != ComponentProfile.TokenKind.AIR;
    }
}
