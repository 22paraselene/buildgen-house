package com.buildgen.config;

import com.buildgen.style.MaterialSlot;
import com.buildgen.style.MaterialSampler;
import com.buildgen.geom.Side;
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
        Map<Character, Texture> textures, boolean fixedOuterPhase, boolean extendDown) implements TokenTable {

    public RoomStructureProfile(String id, MaterialSlot base,
            Map<Character, ComponentProfile.TokenAction> tokens,
            Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots, List<Slice> slices,
            boolean centerWorldTiled, Map<Character, Texture> textures, boolean fixedOuterPhase) {
        this(id, base, tokens, glyphSlots, slices, centerWorldTiled, textures, fixedOuterPhase, false);
    }

    public RoomStructureProfile(String id, MaterialSlot base,
            Map<Character, ComponentProfile.TokenAction> tokens,
            Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots,
            List<Slice> slices, boolean centerWorldTiled) {
        this(id, base, tokens, glyphSlots, slices, centerWorldTiled, Map.of(), false);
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
            for (Tile tile : slice.innerEdges().values()) for (String row : tile.grid()) {
                for (int i = 0; i < row.length(); i++) {
                    TokenTable.resolveAction("room structure innerEdge", id, row.charAt(i), tokens, glyphSlots);
                }
            }
            if (!(textures.isEmpty() && slice.innerCorner() == null)) {
                var tiles = new java.util.LinkedHashSet<Tile>();
                tiles.addAll(slice.cornerTiles());
                tiles.addAll(slice.edgeTiles());
                tiles.add(slice.center());
                if (slice.innerCorner() != null) {
                    tiles.add(slice.innerCorner());
                }
                for (Tile tile : tiles) {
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
            for (Tile tile : slice.outerTiles()) {
                for (String row : tile.grid()) {
                    for (int i = 0; i < row.length(); i++) {
                        char symbol = row.charAt(i);
                        if (textures.containsKey(symbol)) {
                            throw new ConfigException(
                                    "texture requires a room floor or ceiling slice, not an outer facade: " + symbol);
                        }
                        var action = TokenTable.resolveAction(
                                "room structure outer facade", id, symbol, tokens, glyphSlots);
                        if (action.kind() == ComponentProfile.TokenKind.AIR) {
                            throw new ConfigException(
                                    "outer facade tiles place blocks or NONE; AIR is not supported: " + symbol);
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
            Tile innerCorner,
            Map<Side, Tile> edgeFaces,
            Map<Corner, Tile> cornerFaces,
            Map<Side, Tile> outerEdges,
            Map<Corner, Tile> outerCorners, Map<Side, Tile> innerEdges) {

        /** Corners in the room's local frame: front is the entrance-facing north edge. */
        public enum Corner {
            FRONT_LEFT(true, true),
            FRONT_RIGHT(false, true),
            BACK_LEFT(true, false),
            BACK_RIGHT(false, false);

            private final boolean west;
            private final boolean north;

            Corner(boolean west, boolean north) {
                this.west = west;
                this.north = north;
            }

            public boolean west() {
                return west;
            }

            public boolean north() {
                return north;
            }
        }

        public Slice(List<ComponentProfile.Anchor> anchors, int offset,
                ComponentProfile.OffsetFrom from, Tile corner, Tile edge, Tile center,
                Region region, Tile innerCorner) {
            this(anchors, offset, from, corner, edge, center, region, innerCorner,
                    Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        }

        public Slice(List<ComponentProfile.Anchor> anchors, int offset,
                ComponentProfile.OffsetFrom from, Tile corner, Tile edge, Tile center, Region region) {
            this(anchors, offset, from, corner, edge, center, region, null,
                    Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        }

        public Slice(List<ComponentProfile.Anchor> anchors, int offset,
                ComponentProfile.OffsetFrom from, Tile corner, Tile edge, Tile center) {
            this(anchors, offset, from, corner, edge, center, Region.ROOM, null,
                    Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        }

        public Slice(List<ComponentProfile.Anchor> anchors, int offset, ComponentProfile.OffsetFrom from,
                Tile corner, Tile edge, Tile center, Region region, Tile innerCorner, Map<Side, Tile> edgeFaces,
                Map<Corner, Tile> cornerFaces, Map<Side, Tile> outerEdges, Map<Corner, Tile> outerCorners) {
            this(anchors, offset, from, corner, edge, center, region, innerCorner, edgeFaces, cornerFaces,
                    outerEdges, outerCorners, Map.of());
        }

        public Slice {
            anchors = List.copyOf(anchors);
            region = region == null ? Region.ROOM : region;
            edgeFaces = edgeFaces == null ? Map.of() : Map.copyOf(edgeFaces);
            cornerFaces = cornerFaces == null ? Map.of() : Map.copyOf(cornerFaces);
            outerEdges = outerEdges == null ? Map.of() : Map.copyOf(outerEdges);
            outerCorners = outerCorners == null ? Map.of() : Map.copyOf(outerCorners);
            innerEdges = innerEdges == null ? Map.of() : Map.copyOf(innerEdges);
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
            for (Tile face : edgeFaces.values()) {
                Objects.requireNonNull(face, "directional edge tile");
            }
            for (Tile face : cornerFaces.values()) {
                Objects.requireNonNull(face, "directional corner tile");
                if (face.width() != corner.width() || face.height() != corner.height()) {
                    throw new ConfigException(
                            "directional corner tiles in one slice must share their outer size");
                }
            }
            for (Tile face : outerEdges.values()) {
                Objects.requireNonNull(face, "outer edge tile");
            }
            for (Tile face : outerCorners.values()) {
                Objects.requireNonNull(face, "outer corner tile");
            }
        }

        /** The authored edge tile for one local face; legacy slices share one tile. */
        public Tile edge(Side side) {
            Objects.requireNonNull(side, "side");
            return edgeFaces.getOrDefault(side, edge);
        }

        /** The authored corner tile for one local corner; legacy slices share one tile. */
        public Tile corner(boolean west, boolean north) {
            Corner key = north
                    ? (west ? Corner.FRONT_LEFT : Corner.FRONT_RIGHT)
                    : (west ? Corner.BACK_LEFT : Corner.BACK_RIGHT);
            return cornerFaces.getOrDefault(key, corner);
        }

        public java.util.Collection<Tile> edgeTiles() {
            return edgeFaces.isEmpty() ? List.of(edge) : edgeFaces.values();
        }

        public java.util.Collection<Tile> cornerTiles() {
            return cornerFaces.isEmpty() ? List.of(corner) : cornerFaces.values();
        }

        public java.util.Collection<Tile> outerTiles() {
            var tiles = new java.util.ArrayList<Tile>();
            tiles.addAll(outerEdges.values());
            tiles.addAll(outerCorners.values());
            return tiles;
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
            for (Tile corner : slice.cornerTiles()) {
                for (String row : corner.grid()) {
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
        }
        return false;
    }

    private boolean solid(char symbol) {
        var kind = actionAt(symbol).kind();
        return kind != ComponentProfile.TokenKind.NONE && kind != ComponentProfile.TokenKind.AIR;
    }
}
