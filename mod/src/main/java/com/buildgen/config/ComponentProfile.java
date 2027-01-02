package com.buildgen.config;

import com.buildgen.style.MaterialSlot;
import com.buildgen.style.MaterialScope;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Collections;
import java.util.Set;

/**
 * Unified template of one building component or room-placed piece.
 *
 * <p>A template is a stack of grid layers ({@code widths[].sections[].grid}):
 * grid rows count depth steps away from the wall, columns run along the
 * placement tangent. Section anchors/offsets place each layer at a Y row of a
 * storey (or relative to the roof); room templates ({@code kind: FURNITURE})
 * use the same layers at the standing row or above it and are placed by the
 * strategy named in {@code placement}.</p>
 *
 * <p>Tokens resolve blocks through either a {@code slot} (the style's named
 * material) or a {@link BlockSelector} (weighted id/tag candidates with an
 * optional fallback). The token {@code kind} selects the default vanilla state
 * writer ({@code MATERIAL}, {@code STAIR}, {@code SLAB}, {@code DOOR}); a
 * {@link StateMappings} entry keyed by the chosen block id replaces that state
 * for mod blocks with different property names.</p>
 */
public record ComponentProfile(
        String id,
        TemplateKind kind,
        String placement,
        WallSpec wall,
        Map<Character, TokenAction> tokens,
        Map<GlyphFamily, MaterialSlot> glyphSlots,
        List<WidthProfile> widths,
        Map<Character, Integer> replaceModes,
        Integer originRow,
        Integer originColumn,
        int cabinetClearance,
        LengthRange length,
        boolean cornerTurn,
        Character cornerPlaceholder,
        boolean cornerFill,
        LightingSpec lighting,
        WindowPolicy windowPolicy, boolean extendDown, java.util.Set<Character> extendDownTokens) implements TokenTable {

    public ComponentProfile(String id, TemplateKind kind, String placement, WallSpec wall,
            Map<Character, TokenAction> tokens, Map<GlyphFamily, MaterialSlot> glyphSlots,
            List<WidthProfile> widths, Map<Character, Integer> replaceModes,
            Integer originRow, Integer originColumn, int cabinetClearance, LengthRange length,
            boolean cornerTurn, Character cornerPlaceholder, boolean cornerFill, LightingSpec lighting,
            WindowPolicy windowPolicy) {
        this(id, kind, placement, wall, tokens, glyphSlots, widths, replaceModes, originRow, originColumn,
                 cabinetClearance, length, cornerTurn, cornerPlaceholder, cornerFill, lighting, windowPolicy, false, java.util.Set.of());
    }

    /**
     * How a wall-anchored room furniture/cabinet template treats windows that
     * were selected earlier. ALLOW keeps the historical placement (furniture
     * may stand under/in front of a window); AVOID rejects candidates whose
     * wall column or own cells carry a selected window/curtain intent so the
     * planner tries another wall segment, width or fallback.
     */
    public enum WindowPolicy {
        ALLOW,
        AVOID
    }

    public enum TemplateKind {
        /** Placed by a registered building component (window, door, chimney, ...). */
        COMPONENT,
        /** Placed by a placement strategy named in {@code placement} (room templates). */
        FURNITURE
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
    DOOR,
    /**
     * One of several material slots/blocks chosen independently per cell in
     * row-scaled and modular cabinets. The choice is weighted and seeded
     * independently of the building-wide material pick.
     */
    RANDOM
}

/**
 * Glyph families that can be bound to a material slot through
 * {@code glyphSlots}: arrow/box stair-like pieces, slabs, and logs.
 */
public enum GlyphFamily {
    STAIR,
    SLAB,
    LOG
}

    /**
     * One choice of a {@code RANDOM} token: a material slot or a block selector
     * plus a relative weight (default 1). The chosen choice becomes a MATERIAL
     * action with the token's facing and properties.
     */
    public record RandomChoice(MaterialSlot slot, BlockSelector block, int weight) {
        public RandomChoice {
            if ((slot == null) == (block == null)) {
                throw new ConfigException("random choice needs exactly one of slot or block");
            }
            if (weight <= 0) {
                throw new ConfigException(
                        "random choice weight must be positive: " + weight);
            }
        }

        public static RandomChoice slot(MaterialSlot slot, int weight) {
            return new RandomChoice(slot, null, weight);
        }

        public static RandomChoice block(BlockSelector block, int weight) {
            return new RandomChoice(null, block, weight);
        }
    }

    /**
     * One token action. {@code facing} is relative to the placement frame; the
     * default vanilla state writer maps {@code STAIR}/{@code DOOR} facing to the
     * opposite direction and {@code MATERIAL} facing to the semantic direction.
     * {@code MATERIAL} defaults to {@code INTO_ROOM} unless it pins
     * {@code properties.facing}; explicit authored facing remains authoritative.
     * {@code half} is canonical {@code TOP}/{@code BOTTOM} (stair/slab/material)
     * or {@code LOWER}/{@code UPPER} (door). {@code block} and {@code slot} are
     * mutually exclusive; {@code required} aborts the whole placement when the
     * selector cannot resolve a block, otherwise the token is omitted.
     * {@code RANDOM} carries {@code choices} instead of slot/block and follows
     * {@code scope} (whole house, one component, or one cell) as MATERIAL.
     * {@code chance} is an optional 0..100 per-cell placement probability for
     * furniture/cabinet tokens; 100 always writes. A skipped token writes no
     * block and is not treated as furniture occupying the row.
     */
    public record TokenAction(
            TokenKind kind,
            MaterialSlot slot,
            BlockSelector block,
            TokenFacing facing,
            String half,
            String shape,
            TokenConnection connection,
            Map<String, String> properties,
            boolean required,
            List<RandomChoice> choices,
            int chance,
            MaterialScope scope) {

        public TokenAction(
                TokenKind kind, MaterialSlot slot, BlockSelector block, TokenFacing facing,
                String half, String shape, TokenConnection connection,
                Map<String, String> properties, boolean required,
                List<RandomChoice> choices, int chance) {
            this(kind, slot, block, facing, half, shape, connection, properties, required,
                    choices, chance, MaterialScope.HOUSE);
        }

        public TokenAction(
                TokenKind kind, MaterialSlot slot, BlockSelector block, TokenFacing facing,
                String half, String shape, TokenConnection connection,
                Map<String, String> properties, boolean required,
                List<RandomChoice> choices) {
            this(kind, slot, block, facing, half, shape, connection, properties, required,
                    choices, 100);
        }

        public TokenAction(
                TokenKind kind, MaterialSlot slot, BlockSelector block, TokenFacing facing,
                String half, String shape, TokenConnection connection,
                Map<String, String> properties, boolean required) {
            this(kind, slot, block, facing, half, shape, connection, properties, required,
                    List.of());
        }

        public TokenAction(
                TokenKind kind, MaterialSlot slot, TokenFacing facing, boolean top,
                Map<String, String> properties) {
            this(kind, slot, null, facing, top ? "TOP" : "BOTTOM", null, null,
                    properties, false);
        }

        public TokenAction(TokenKind kind, MaterialSlot slot, TokenFacing facing, boolean top) {
            this(kind, slot, facing, top, Map.of());
        }

        public TokenAction {
            properties = Map.copyOf(properties == null ? Map.of() : properties);
            choices = List.copyOf(choices == null ? List.of() : choices);
            if (kind == null) {
                throw new ConfigException("token kind must not be null");
            }
            scope = scope == null ? MaterialScope.HOUSE : scope;
            if (kind == TokenKind.MATERIAL && facing == null
                    && !properties.containsKey("facing")) {
                facing = TokenFacing.INTO_ROOM;
            }
            if (chance < 0 || chance > 100) {
                throw new ConfigException("token chance must be 0..100: " + chance);
            }
            if (half != null) {
                half = half.toUpperCase(java.util.Locale.ROOT);
                if (!half.equals("TOP") && !half.equals("BOTTOM")
                        && !half.equals("LOWER") && !half.equals("UPPER")) {
                    throw new ConfigException("token half must be TOP/BOTTOM or LOWER/UPPER: "
                            + half);
                }
            }
            if (kind == TokenKind.AIR || kind == TokenKind.NONE) {
                if (slot != null || block != null || facing != null || half != null
                        || shape != null || connection != null || !properties.isEmpty()
                        || required || !choices.isEmpty()) {
                    throw new ConfigException("token kind " + kind + " cannot carry block state");
                }
            } else if (kind == TokenKind.RANDOM) {
                if (slot != null || block != null) {
                    throw new ConfigException(
                            "RANDOM needs choices; slot and block belong to each choice");
                }
                if (choices.isEmpty()) {
                    throw new ConfigException("RANDOM token needs at least one choice");
                }
                if (half != null || shape != null || connection != null) {
                    throw new ConfigException(
                            "RANDOM only supports facing, properties and required");
                }
                if (properties.containsKey("hinge") || properties.containsKey("half")
                        || properties.containsKey("waterlogged")) {
                    throw new ConfigException(
                            "RANDOM properties belong to the chosen block, not hinge/half/waterlogged");
                }
                if (facing != null && properties.containsKey("facing")) {
                    throw new ConfigException(
                            "RANDOM cannot carry both a facing field and a facing property");
                }
            } else {
                if (scope != MaterialScope.HOUSE) {
                    throw new ConfigException("token scope applies only to RANDOM tokens");
                }
                if (!choices.isEmpty()) {
                    throw new ConfigException("choices are only valid on RANDOM tokens");
                }
                if ((slot == null) == (block == null)) {
                    throw new ConfigException("token kind " + kind
                            + " needs exactly one of slot or block");
                }
                if (kind == TokenKind.DOOR) {
                    if (facing != null) {
                        throw new ConfigException(
                                "DOOR facing follows the placement; do not author a facing field");
                    }
                    if (half != null && !half.equals("LOWER") && !half.equals("UPPER")) {
                        throw new ConfigException("DOOR half must be lower or upper: " + half);
                    }
                    String hinge = properties.getOrDefault("hinge", "left");
                    if (!hinge.equals("left") && !hinge.equals("right")) {
                        throw new ConfigException("DOOR hinge must be left or right: " + hinge);
                    }
                }
                if (kind == TokenKind.STAIR || kind == TokenKind.SLAB) {
                    if (properties.containsKey("facing")) {
                        throw new ConfigException(
                                "facing must use the token facing field, not properties");
                    }
                    if (properties.containsKey("half")) {
                        throw new ConfigException(
                                "half must use the token half field, not properties");
                    }
                }
                if (kind == TokenKind.MATERIAL && facing != null
                        && properties.containsKey("facing")) {
                    throw new ConfigException(
                            "MATERIAL cannot carry both a facing field and a facing property");
                }
                if (shape != null && shape.isBlank()) {
                    throw new ConfigException("token shape must not be blank");
                }
                if (properties.containsKey("waterlogged")
                        && !properties.get("waterlogged").equals("true")
                        && !properties.get("waterlogged").equals("false")) {
                    throw new ConfigException(
                            "waterlogged must be true or false: "
                                    + properties.get("waterlogged"));
                }
            }
        }

        public static TokenAction material(MaterialSlot slot) {
            return new TokenAction(TokenKind.MATERIAL, slot, null, null, null, null, null,
                    Map.of(), false);
        }

        public static TokenAction material(MaterialSlot slot, Map<String, String> properties) {
            return new TokenAction(TokenKind.MATERIAL, slot, null, null, null, null, null,
                    properties, false);
        }

        public static TokenAction material(BlockSelector block, TokenFacing facing,
                Map<String, String> properties) {
            return new TokenAction(TokenKind.MATERIAL, null, block, facing, null, null, null,
                    properties, false);
        }

        public static TokenAction air() {
            return new TokenAction(TokenKind.AIR, null, null, null, null, null, null,
                    Map.of(), false);
        }

        public static TokenAction none() {
            return new TokenAction(TokenKind.NONE, null, null, null, null, null, null,
                    Map.of(), false);
        }

        /** Canonical half is top; the helper predates the unified half field. */
        public boolean top() {
            return "TOP".equals(half);
        }

        public String halfLower() {
            return half == null ? null : half.toLowerCase(java.util.Locale.ROOT);
        }
    }

    public record SectionSpec(
            List<Anchor> anchors,
            int offset,
            RoofHeightMode roofHeight,
            OffsetFrom from,
            List<String> grid) {
        /**
         * Empty anchors is the default "every storey" scope, including future
         * ordinary storeys; roof layers must always be requested explicitly.
         */
        public boolean appliesTo(Anchor anchor) {
            return anchors.isEmpty()
                    ? anchor != Anchor.ROOF && anchor != Anchor.ROOF_PLUS
                    : anchors.contains(anchor);
        }

        public boolean defaultsToAllStoreys() {
            return anchors.isEmpty();
        }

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
            if (roofHeight == null) {
                throw new ConfigException("section roof height must not be null");
            }
            if (from == null) {
                throw new ConfigException("section offset origin must not be null");
            }
            if (offset < 0 && (from != OffsetFrom.TOP || offset < -1)) {
                throw new ConfigException("section offset must be >= 0; only a pendant ceiling "
                        + "canopy may use from TOP with offset -1");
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

    public enum LightingMode {
        /** Ceiling-mounted fixture: candidate sites are centres of visible ceiling cuts. */
        PENDANT,
        /** Wall-mounted supplement chosen from the remaining light field. */
        SUPPLEMENT
    }

    /**
     * Interior-lighting strategy parameters. The fixture's block/material
     * choices and shape stay in the ordinary tokens/sections of the same
     * component JSON; this record only says how candidate sites are judged.
     */
    public record LightingSpec(
            LightingMode mode,
            char lightToken,
            Character mountToken,
            int minExistingBrightness,
            int minSpacing,
            int brightnessWeight,
            int distanceWeight) {
        public LightingSpec {
            Objects.requireNonNull(mode, "lighting mode");
            if (minExistingBrightness < 0 || minExistingBrightness > 15) {
                throw new ConfigException(
                        "lighting minExistingBrightness must be within 0..15: "
                                + minExistingBrightness);
            }
            if (minSpacing < 0 || brightnessWeight < 0 || distanceWeight < 0) {
                throw new ConfigException("lighting spacing and weights must be >= 0");
            }
            if (mode == LightingMode.SUPPLEMENT
                    && (mountToken == null || minSpacing < 1
                            || brightnessWeight == 0 && distanceWeight == 0)) {
                throw new ConfigException("supplement lighting needs a mountToken, "
                        + "minSpacing >= 1 and a positive brightness/distance weight");
            }
        }
    }

    /** Repeat the top body token up to the available ceiling or the optional height cap. */
    public record CabinetStack(char token, Integer maxHeight) {
        public CabinetStack {
            if (maxHeight != null && maxHeight < 1) {
                throw new ConfigException("cabinet stack.maxHeight must be positive");
            }
        }
    }

    /** Inclusive length of a modular cabinet run, including any reserved corner. */
    public record LengthRange(int min, int max, boolean perpendicular, CabinetStack stack) {
        public LengthRange(int min, int max) {
            this(min, max, false, null);
        }

        public LengthRange {
            if (min < 1 || max < min) {
                throw new ConfigException(
                        "cabinet length must satisfy 1 <= min <= max: " + min + ".." + max);
            }
        }
    }

    /**
     * One size variant of a template. {@code widths} are tried in declaration
     * order, so a template can list a large combination first and smaller
     * fallbacks after it. The optional {@code minRoomArea}/{@code maxRoomArea}
     * gate the variant on the room's clean cell count: a large layout can be
     * restricted to large rooms and a small layout kept for the rest, while
     * overlapping ranges still leave the ordered fallback in place.
     */
    public record WidthProfile(
            int width,
            List<SectionSpec> sections,
            Integer minRoomArea,
            Integer maxRoomArea,
            int weight,
            boolean fallback) {
        public WidthProfile(int width, List<SectionSpec> sections) {
            this(width, sections, null, null, 1, false);
        }

        public WidthProfile(int width, List<SectionSpec> sections,
                Integer minRoomArea, Integer maxRoomArea) {
            this(width, sections, minRoomArea, maxRoomArea, 1, false);
        }

        public WidthProfile {
            sections = List.copyOf(Objects.requireNonNull(sections, "sections"));
            if (weight <= 0) {
                throw new ConfigException("template variant weight must be positive: " + weight);
            }
            if (minRoomArea != null && minRoomArea < 0) {
                throw new ConfigException("width variant roomArea.min must be >= 0: "
                        + minRoomArea);
            }
            if (maxRoomArea != null && maxRoomArea < 0) {
                throw new ConfigException("width variant roomArea.max must be >= 0: "
                        + maxRoomArea);
            }
            if (minRoomArea != null && maxRoomArea != null && minRoomArea > maxRoomArea) {
                throw new ConfigException("width variant roomArea.min " + minRoomArea
                        + " exceeds max " + maxRoomArea);
            }
        }

        /** True when this size variant should be considered for a room of this clean area. */
        public boolean acceptsArea(int area) {
            return (minRoomArea == null || area >= minRoomArea)
                    && (maxRoomArea == null || area <= maxRoomArea);
        }
    }

    /** Templates without a clearance rule keep the historical unconstrained placement. */
    public ComponentProfile(
            String id,
            TemplateKind kind,
            String placement,
            WallSpec wall,
            Map<Character, TokenAction> tokens,
            Map<GlyphFamily, MaterialSlot> glyphSlots,
            List<WidthProfile> widths,
            Map<Character, Integer> replaceModes,
            Integer originRow,
            Integer originColumn) {
        this(id, kind, placement, wall, tokens, glyphSlots, widths, replaceModes,
                originRow, originColumn, 0);
    }

    /** Templates without cabinet-run fields stay single-placement. */
    public ComponentProfile(
            String id, TemplateKind kind, String placement, WallSpec wall,
            Map<Character, TokenAction> tokens, Map<GlyphFamily, MaterialSlot> glyphSlots,
            List<WidthProfile> widths, Map<Character, Integer> replaceModes,
            Integer originRow, Integer originColumn, int cabinetClearance) {
        this(id, kind, placement, wall, tokens, glyphSlots, widths, replaceModes,
                originRow, originColumn, cabinetClearance, null, false, null, false, null, null);
    }

    public ComponentProfile {
        extendDownTokens = java.util.Set.copyOf(extendDownTokens);
        if (id == null || id.isBlank()) {
            throw new ConfigException("component profile id must not be blank");
        }
        if (cabinetClearance < 0) {
            throw new ConfigException("template " + id
                    + " cabinetClearance must be >= 0: " + cabinetClearance);
        }
        if (windowPolicy == null) {
            windowPolicy = WindowPolicy.ALLOW;
        }
        if (windowPolicy != WindowPolicy.ALLOW && kind != TemplateKind.FURNITURE) {
            throw new ConfigException("template " + id
                    + " windowPolicy is only valid for furniture/cabinet templates");
        }
        if (length != null && length.max() < length.min()) {
            throw new ConfigException("template " + id + " has an invalid cabinet length");
        }
        if (cornerPlaceholder != null && tokens != null
                && tokens.get(cornerPlaceholder) == null) {
            throw new ConfigException("template " + id + " cornerPlaceholder '"
                    + cornerPlaceholder + "' is not a declared token");
        }
        if (kind == null) {
            kind = TemplateKind.COMPONENT;
        }
        if((extendDown || !extendDownTokens.isEmpty()) && kind!=TemplateKind.COMPONENT)
            throw new ConfigException("extendDown is only valid for structural components: "+id);
        if(!extendDown && !extendDownTokens.isEmpty())throw new ConfigException("extendDownTokens requires extendDown: "+id);
        if (lighting != null) {
            if (kind != TemplateKind.COMPONENT) {
                throw new ConfigException("template " + id
                        + " lighting is only valid for building components");
            }
            if (tokens == null || tokens.get(lighting.lightToken()) == null) {
                throw new ConfigException("template " + id + " lighting lightToken '"
                        + lighting.lightToken() + "' is not a declared token");
            }
            if (lighting.mountToken() != null
                    && tokens.get(lighting.mountToken()) == null) {
                throw new ConfigException("template " + id + " lighting mountToken '"
                        + lighting.mountToken() + "' is not a declared token");
            }
            if (lighting.mountToken() != null
                    && lighting.mountToken() == lighting.lightToken()) {
                throw new ConfigException("template " + id
                        + " lighting lightToken and mountToken must differ");
            }
            if (lighting.mode() == LightingMode.PENDANT) {
                boolean roofSection = widths.stream().flatMap(width -> width.sections().stream())
                        .anyMatch(section -> section.anchors().contains(Anchor.ROOF)
                                || section.anchors().contains(Anchor.ROOF_PLUS));
                if (roofSection) {
                    throw new ConfigException("template " + id
                            + " pendant lighting attaches below the existing ceiling; "
                            + "remove ROOF/ROOF_PLUS fixture sections");
                }
            }
        }
        boolean ceilingCanopyRow = widths != null && widths.stream()
                .flatMap(width -> width.sections().stream())
                .anyMatch(section -> section.offset() < 0);
        if (ceilingCanopyRow && (kind != TemplateKind.COMPONENT || lighting == null
                || lighting.mode() != LightingMode.PENDANT)) {
            throw new ConfigException("template " + id + " TOP offset -1 is only valid for "
                    + "a pendant lighting ceiling canopy");
        }
        if (kind == TemplateKind.FURNITURE) {
            if (placement == null) {
                placement = "room";
            }
            if (placement.isBlank()) {
                throw new ConfigException("template " + id + " placement type must not be blank");
            }
            if (wall != null && wall.line() != null && wall.line() != 0) {
                throw new ConfigException("furniture template " + id
                        + " must use wall.line 0 (wall outside row 0): " + wall.line());
            }
        } else {
            if (placement != null) {
                throw new ConfigException("component template " + id
                        + " is placed by its registered component; placement is only for "
                        + "furniture templates");
            }
            if (wall != null && wall.anchored()) {
                throw new ConfigException("component template " + id
                        + " cannot use wall.distance/corner; only wall.line applies");
            }
        }
        if (kind == TemplateKind.FURNITURE && !"shack".equals(placement)) {
            tokens = new LinkedHashMap<>(tokens);
            for (WidthProfile variant : widths) {
                for (SectionSpec section : variant.sections()) {
                    for (String row : section.grid()) {
                        for (char marker : new char[]{'~', '@', '!'}) {
                            if (row.indexOf(marker) < 0) continue;
                            if (marker != '~' && section.offset() != 1) {
                                throw new ConfigException("furniture marker " + marker + " needs FLOOR+1 in " + id);
                            }
                            var prior = tokens.putIfAbsent(marker, TokenAction.air());
                            if (prior != null && prior.kind() != TokenKind.AIR) {
                                throw new ConfigException("reserved furniture marker " + marker + " in " + id);
                            }
                        }
                    }
                }
            }
        }
        tokens = Map.copyOf(tokens);
        java.util.EnumMap<GlyphFamily, MaterialSlot> resolvedGlyphSlots =
                new java.util.EnumMap<>(GlyphFamily.class);
        resolvedGlyphSlots.putAll(glyphSlots == null ? Map.of() : glyphSlots);
        glyphSlots = Map.copyOf(resolvedGlyphSlots);
        widths = List.copyOf(widths);
        replaceModes = Map.copyOf(new LinkedHashMap<>(
                replaceModes == null ? Map.of() : replaceModes));
        if (widths.isEmpty()) {
            throw new ConfigException("component " + id + " needs at least one width variant");
        }
        boolean furniture = kind == TemplateKind.FURNITURE;
        boolean cabinet = furniture && "cabinet".equals(placement);
        boolean[] seen = new boolean[16];
        for (WidthProfile variant : widths) {
            if (furniture) {
                if (variant.width() < 1) {
                    throw new ConfigException("furniture width must be positive: "
                            + variant.width());
                }
            } else {
                if (variant.width() < 3 || variant.width() > 15) {
                    throw new ConfigException("component width must be 3..15: "
                            + variant.width());
                }
                if (seen[variant.width()]) {
                    throw new ConfigException("duplicate width variant: " + variant.width());
                }
                seen[variant.width()] = true;
            }
            if (variant.sections().isEmpty()) {
                throw new ConfigException("width " + variant.width() + " has no sections");
            }
            for (SectionSpec section : variant.sections()) {
                if (section.grid().isEmpty()) {
                    throw new ConfigException("a section needs at least one grid row");
                }
                if (furniture) {
                    for (Anchor anchor : section.anchors()) {
                        if (anchor != Anchor.STOREY_1 && anchor != Anchor.STOREY_2) {
                            throw new ConfigException("furniture template " + id
                                    + " supports only STOREY_1/STOREY_2 anchors: " + anchor);
                        }
                    }
                    if (section.from() != OffsetFrom.FLOOR) {
                        throw new ConfigException("furniture template " + id
                                + " supports only FLOOR offset origin");
                    }
                    for (String row : section.grid()) {
                        if (row.length() != variant.width()) {
                            throw new ConfigException("furniture template " + id
                                    + " row length " + row.length()
                                    + " does not match width " + variant.width());
                        }
                    }
                }
            }
        }
        if (wall != null && wall.line() != null && wall.line() > 0) {
            for (WidthProfile variant : widths) {
                int maxRows = 0;
                for (SectionSpec section : variant.sections()) {
                    maxRows = Math.max(maxRows, section.grid().size());
                }
                if (maxRows < wall.line()) {
                    throw new ConfigException("component " + id + " wall.line " + wall.line()
                            + " exceeds grid depth " + maxRows + " for width " + variant.width());
                }
            }
        }
        if ((originRow == null) != (originColumn == null)) {
            throw new ConfigException("component " + id + " origin needs both row and col");
        }
        if (furniture && originRow != null && originRow != 0) {
            throw new ConfigException("furniture template " + id
                    + " origin row must be 0; wall.line defines the wall");
        }
        if (originRow != null) {
            if (originRow < 0 || originColumn < 0) {
                throw new ConfigException("component " + id
                        + " origin row/col must be >= 0");
            }
            if (furniture) {
                int widest = 0;
                for (WidthProfile variant : widths) {
                    widest = Math.max(widest, variant.width());
                }
                if (originColumn >= widest) {
                    throw new ConfigException("furniture template " + id + " origin col "
                            + originColumn + " exceeds every width (max " + widest + ")");
                }
            }
            for (WidthProfile variant : widths) {
                if (furniture) {
                    // A narrow fallback may be thinner than the origin column;
                    // the room planner clamps the origin to that variant's last
                    // column (origin [0,1] with a width-1 fallback anchors at 0).
                    continue;
                }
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
            if (mode == null || (mode != 1 && mode != 2 && mode != 3)) {
                throw new ConfigException(
                        "replaceModes value must be 1, 2 or 3: " + token + "=" + mode);
            }
            TokenAction action = TokenTable.resolveAction(
                    "component", id, token, tokens, glyphSlots);
            if (action.kind() == TokenKind.NONE
                    || action.kind() == TokenKind.AIR && mode != 3) {
                throw new ConfigException(
                        "replaceModes cannot target NONE or non-mode-3 AIR token '" + token + "'");
            }
        }
        if (furniture) {
            if (!replaceModes.isEmpty()) {
                throw new ConfigException("furniture template " + id
                        + " cannot use replaceModes; it is placed into empty cells");
            }
            for (TokenAction action : tokens.values()) {
                // Ordinary furniture AIR reserves clearance without writing; shack furniture
                // renders body-interior AIR as a carve in ShackComponent.renderFurniture.
                if (action.kind() == TokenKind.DOOR && !cabinet) {
                    throw new ConfigException("furniture template " + id
                            + " cannot use DOOR tokens");
                }
            }
        }
    }

    /** Compatibility overload: a component template with no wall declaration. */
    public ComponentProfile(
            String id, Map<Character, TokenAction> tokens,
            Map<GlyphFamily, MaterialSlot> glyphSlots, List<WidthProfile> widths) {
        this(id, TemplateKind.COMPONENT, null, null, tokens, glyphSlots, widths,
                Map.of(), null, null);
    }

    /** Compatibility overload: a component template with a wall line. */
    public ComponentProfile(
            String id, Map<Character, TokenAction> tokens,
            Map<GlyphFamily, MaterialSlot> glyphSlots, List<WidthProfile> widths,
            Integer wallLine, Map<Character, Integer> replaceModes) {
        this(id, TemplateKind.COMPONENT, null,
                wallLine == null ? null : WallSpec.line(wallLine),
                tokens, glyphSlots, widths, replaceModes, null, null);
    }

    /** Compatibility accessor for the old wallLine field. */
    public Integer wallLine() {
        return wall == null ? null : wall.line();
    }

    /** True when this profile declares which depth row is the wall plane. */
    public boolean hasWallLine() {
        return wall != null && wall.line() != null;
    }

    /** The declared wall line index, or an exception when this template is not wall-anchored. */
    public int requireWallLine() {
        if (wall == null || wall.line() == null) {
            throw new ConfigException("component " + id + " has no wall.line");
        }
        return wall.line();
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

    @Override
    public TemplateKind templateKind() {
        return kind;
    }

    /** Finds the width variant for {@code width}, or {@code null} when absent. */
    public WidthProfile widthVariant(int width) {
        for (WidthProfile variant : widths) {
            if (variant.width() == width) {
                return variant;
            }
        }
        return null;
    }

    /**
     * Returns priority widths present in this profile, falling back to all
     * declared widths when {@code priority} is null, empty or has no match.
     */
    public List<Integer> orderedWidths(List<Integer> priority) {
        List<Integer> available = new java.util.ArrayList<>(widths.size());
        for (WidthProfile variant : widths) {
            available.add(variant.width());
        }
        if (priority == null || priority.isEmpty()) {
            return available;
        }
        List<Integer> ordered = new java.util.ArrayList<>();
        for (int width : priority) {
            if (available.contains(width) && !ordered.contains(width)) {
                ordered.add(width);
            }
        }
        return ordered.isEmpty() ? available : ordered;
    }

    /**
     * Returns priority widths present in this profile followed by any remaining
     * declared widths in profile order.
     */
    public List<Integer> orderedWidthsWithFallback(List<Integer> priority) {
        List<Integer> available = new java.util.ArrayList<>(widths.size());
        for (WidthProfile variant : widths) {
            available.add(variant.width());
        }
        List<Integer> ordered = new java.util.ArrayList<>(available.size());
        if (priority != null) {
            for (int width : priority) {
                if (available.contains(width) && !ordered.contains(width)) {
                    ordered.add(width);
                }
            }
        }
        for (int width : available) {
            if (!ordered.contains(width)) {
                ordered.add(width);
            }
        }
        return ordered;
    }

    /**
     * Resolves a grid character: explicit tokens first, then the built-in
     * direction glyphs, then '.' as "leave untouched"; anything else is an error.
     */
    @Override
    public TokenAction actionAt(char token) {
        return TokenTable.resolveAction("component", id, token, tokens, glyphSlots);
    }

    /**
     * Built-in glyphs: arrows ({@code ↑↓←→} bottom point along the slope/front
     * direction; double-stroke {@code ⇓⇑⇒⇐} are on the opposite visual side for
     * top stairs while still resolving to the same semantic front), slabs
     * ({@code ■} bottom, {@code □} top),
     * logs ({@code ━} along the tangent, {@code ┃} along the inward axis,
     * {@code ●} Y axis), and box-drawing shape glyphs ({@code ┌┐└┘─│} outline /
     * straight, {@code ╔╗╚╝} outer corners). Without a neighbour grid the box
     * glyphs resolve as isolated pieces; the room planner resolves them with
     * {@link #resolveBoxShapes}.
     */
    public static TokenAction glyphAction(
            char token, Map<GlyphFamily, MaterialSlot> glyphSlots) {
        MaterialSlot stair = glyphSlots.getOrDefault(GlyphFamily.STAIR, MaterialSlot.STAIRS);
        MaterialSlot slab = glyphSlots.getOrDefault(GlyphFamily.SLAB, MaterialSlot.SLAB);
        MaterialSlot log = glyphSlots.getOrDefault(GlyphFamily.LOG, MaterialSlot.CORNER_POST);
        return switch (token) {
            case '↑' -> stair(TokenFacing.TOWARD_WALL, false, stair);
            case '↓' -> stair(TokenFacing.INTO_ROOM, false, stair);
            case '→' -> stair(TokenFacing.ALONG_TANGENT, false, stair);
            case '←' -> stair(TokenFacing.AGAINST_TANGENT, false, stair);
            case '⇑' -> stair(TokenFacing.INTO_ROOM, true, stair);
            case '⇓' -> stair(TokenFacing.TOWARD_WALL, true, stair);
            case '⇒' -> stair(TokenFacing.AGAINST_TANGENT, true, stair);
            case '⇐' -> stair(TokenFacing.ALONG_TANGENT, true, stair);
            case '■' -> new TokenAction(TokenKind.SLAB, slab, null,
                    TokenFacing.TOWARD_WALL, "BOTTOM", null, null, Map.of(), false);
            case '□' -> new TokenAction(TokenKind.SLAB, slab, null,
                    TokenFacing.TOWARD_WALL, "TOP", null, null, Map.of(), false);
            case '━' -> logAction(log, "x");
            case '┃' -> logAction(log, "z");
            case '●' -> logAction(log, "y");
            default -> isBoxGlyph(token)
                    ? boxAction(token, glyphSlots, isolatedBoxShape(token))
                    : null;
        };
    }

    private static TokenAction stair(TokenFacing facing, boolean top, MaterialSlot slot) {
        return new TokenAction(TokenKind.STAIR, slot, null, facing,
                top ? "TOP" : "BOTTOM", null, null, Map.of(), false);
    }

    private static TokenAction logAction(MaterialSlot slot, String axis) {
        return new TokenAction(TokenKind.MATERIAL, slot, null, null, null, null, null,
                Map.of("axis", axis), false);
    }

    /** Facing and connection of a box glyph inside one template grid. */
    public record BoxShape(TokenFacing facing, TokenConnection connection) {
    }

    /** True for the box-drawing shape glyphs that use neighbour auto-detection. */
    public static boolean isBoxGlyph(char token) {
        return switch (token) {
            case '┌', '┐', '└', '┘', '─', '│', '╔', '╗', '╚', '╝' -> true;
            default -> false;
        };
    }

    /** Grid step of a semantic facing in the template frame (row+, col+). */
    public static int[] glyphStep(TokenFacing facing) {
        return step(facing);
    }

    /** Neighbour side on the counter-clockwise side of a semantic facing. */
    public static TokenFacing glyphLeftOf(TokenFacing facing) {
        return leftOf(facing);
    }

    /** Neighbour side on the clockwise side of a semantic facing. */
    public static TokenFacing glyphRightOf(TokenFacing facing) {
        return rightOf(facing);
    }

    /** Grid cell key for box-glyph neighbour lookup: offset, row, column. */
    public static long boxCellKey(int offset, int row, int col) {
        return ((long) offset << 32) | ((row & 0xFFFFL) << 16) | (col & 0xFFFFL);
    }

    private static int boxOffset(long key) {
        return (int) (key >>> 32);
    }

    private static int boxRow(long key) {
        return (int) ((key >>> 16) & 0xFFFFL);
    }

    private static int boxCol(long key) {
        return (int) (key & 0xFFFFL);
    }

    /**
     * Resolves every box-glyph cell of one template grid (same y offset) using
     * its neighbours. Glyph = the sofa/back outline: {@code ┌───┐} top row with
     * {@code │} side column and {@code └} end. A corner glyph with a
     * perpendicular continuation is an inner/outer corner piece; without one it
     * is an armrest end (left/right); straight pieces become middle/left/right/
     * single from their neighbours. Outer glyphs {@code ╔╗╚╝} stay fixed outer
     * corners. Facing is written in the template (preferred) frame; the state
     * resolver swaps left/right for mirrored placements.
     */
    public static Map<Long, BoxShape> resolveBoxShapes(Map<Long, Character> cells) {
        java.util.Map<Long, TokenFacing> facings = new java.util.HashMap<>();
        for (Map.Entry<Long, Character> entry : cells.entrySet()) {
            long key = entry.getKey();
            int off = boxOffset(key);
            int row = boxRow(key);
            int col = boxCol(key);
            char token = entry.getValue();
            facings.put(key, boxFacingAt(cells, off, row, col, token));
        }
        Map<Long, BoxShape> out = new java.util.LinkedHashMap<>();
        for (Map.Entry<Long, Character> entry : cells.entrySet()) {
            long key = entry.getKey();
            char token = entry.getValue();
            TokenFacing facing = facings.get(key);
            TokenConnection outer = outerConnection(token);
            if (outer != null) {
                out.put(key, new BoxShape(facing, outer));
                continue;
            }
            out.put(key, new BoxShape(facing, boxConnection(cells, facings,
                    boxOffset(key), boxRow(key), boxCol(key), facing)));
        }
        return out;
    }

    /** Box glyph resolved with no neighbours (components, room structure tiles). */
    public static BoxShape isolatedBoxShape(char token) {
        TokenConnection outer = outerConnection(token);
        return new BoxShape(boxFacing(token, false, false, false, false),
                outer != null ? outer : TokenConnection.SINGLE);
    }

    /** Builds the STAIR-kind action of a box glyph with its resolved shape. */
    public static TokenAction boxAction(
            char token, Map<GlyphFamily, MaterialSlot> glyphSlots, BoxShape shape) {
        MaterialSlot stair = glyphSlots.getOrDefault(GlyphFamily.STAIR, MaterialSlot.STAIRS);
        BoxShape resolved = shape == null ? isolatedBoxShape(token) : shape;
        return new TokenAction(TokenKind.STAIR, stair, null, resolved.facing(), "BOTTOM",
                null, resolved.connection(), Map.of(), false);
    }

    /**
     * Facing of one box glyph. Corner glyphs follow their outline corner
     * (top corners face INTO_ROOM, bottom corners TOWARD_WALL, vertical ends
     * follow their column side); a straight {@code ─}/{@code │} inherits the
     * side of the corner glyph(s) its contiguous run connects to: a top row
     * faces INTO_ROOM, a bottom row TOWARD_WALL, a left column ALONG_TANGENT
     * and a right column AGAINST_TANGENT.
     */
    private static TokenFacing boxFacingAt(Map<Long, Character> cells,
            int off, int row, int col, char token) {
        if (token == '─') {
            boolean bottom = false;
            for (int dc : new int[] {-1, 1}) {
                int c = col + dc;
                Character next = cells.get(boxCellKey(off, row, c));
                while (next != null && next == '─') {
                    c += dc;
                    next = cells.get(boxCellKey(off, row, c));
                }
                if (next != null && (next == '└' || next == '┘')) {
                    bottom = true;
                }
            }
            return bottom ? TokenFacing.TOWARD_WALL : TokenFacing.INTO_ROOM;
        }
        if (token == '│') {
            boolean rightColumn = false;
            for (int dr : new int[] {-1, 1}) {
                int r = row + dr;
                Character next = cells.get(boxCellKey(off, r, col));
                while (next != null && next == '│') {
                    r += dr;
                    next = cells.get(boxCellKey(off, r, col));
                }
                if (next != null && (next == '┐' || next == '┘')) {
                    rightColumn = true;
                }
            }
            return rightColumn ? TokenFacing.AGAINST_TANGENT : TokenFacing.ALONG_TANGENT;
        }
        return boxFacing(token,
                cells.containsKey(boxCellKey(off, row - 1, col)),
                cells.containsKey(boxCellKey(off, row + 1, col)),
                cells.containsKey(boxCellKey(off, row, col - 1)),
                cells.containsKey(boxCellKey(off, row, col + 1)));
    }

    private static TokenFacing boxFacing(char token, boolean up, boolean down,
            boolean left, boolean right) {
        return switch (token) {
            case '─' -> TokenFacing.INTO_ROOM;
            case '│' -> TokenFacing.ALONG_TANGENT;
            case '┌' -> down && !right ? TokenFacing.ALONG_TANGENT : TokenFacing.INTO_ROOM;
            case '┐' -> down && !left ? TokenFacing.AGAINST_TANGENT : TokenFacing.INTO_ROOM;
            case '└' -> up && !right ? TokenFacing.ALONG_TANGENT : TokenFacing.TOWARD_WALL;
            case '┘' -> up && !left ? TokenFacing.AGAINST_TANGENT : TokenFacing.TOWARD_WALL;
            case '╔', '╗' -> TokenFacing.INTO_ROOM;
            case '╚', '╝' -> TokenFacing.TOWARD_WALL;
            default -> throw new ConfigException("unknown box glyph '" + token + "'");
        };
    }

    private static TokenConnection outerConnection(char token) {
        return switch (token) {
            case '╔' -> TokenConnection.OUTER_RIGHT;
            case '╗' -> TokenConnection.OUTER_LEFT;
            case '╚' -> TokenConnection.OUTER_LEFT;
            case '╝' -> TokenConnection.OUTER_RIGHT;
            default -> null;
        };
    }

    private static TokenConnection boxConnection(
            Map<Long, Character> cells, Map<Long, TokenFacing> facings,
            int off, int row, int col, TokenFacing facing) {
        int[] front = step(facing);
        long frontKey = boxCellKey(off, row + front[0], col + front[1]);
        if (cells.containsKey(frontKey)) {
            TokenFacing frontFacing = facings.get(frontKey);
            if (perpendicular(frontFacing, facing)
                    && differentOrientation(cells, facings, off, row, col, facing,
                            opposite(frontFacing))) {
                return frontFacing == leftOf(facing)
                        ? TokenConnection.INNER_LEFT : TokenConnection.INNER_RIGHT;
            }
        }
        int[] back = step(opposite(facing));
        long backKey = boxCellKey(off, row + back[0], col + back[1]);
        if (cells.containsKey(backKey)) {
            TokenFacing backFacing = facings.get(backKey);
            if (perpendicular(backFacing, facing)
                    && differentOrientation(cells, facings, off, row, col, facing,
                            backFacing)) {
                return backFacing == leftOf(facing)
                        ? TokenConnection.OUTER_LEFT : TokenConnection.OUTER_RIGHT;
            }
        }
        int[] left = step(leftOf(facing));
        int[] right = step(rightOf(facing));
        boolean hasLeft = cells.containsKey(boxCellKey(off, row + left[0], col + left[1]));
        boolean hasRight = cells.containsKey(boxCellKey(off, row + right[0], col + right[1]));
        if (hasLeft && hasRight) {
            return TokenConnection.MIDDLE;
        }
        if (hasLeft) {
            return TokenConnection.LEFT;
        }
        if (hasRight) {
            return TokenConnection.RIGHT;
        }
        return TokenConnection.SINGLE;
    }

    private static boolean differentOrientation(
            Map<Long, Character> cells, Map<Long, TokenFacing> facings,
            int off, int row, int col, TokenFacing facing, TokenFacing direction) {
        int[] s = step(direction);
        long key = boxCellKey(off, row + s[0], col + s[1]);
        return !cells.containsKey(key) || facings.get(key) != facing;
    }

    private static int[] step(TokenFacing facing) {
        return switch (facing) {
            case TOWARD_WALL -> new int[] {-1, 0};
            case INTO_ROOM -> new int[] {1, 0};
            case ALONG_TANGENT -> new int[] {0, 1};
            case AGAINST_TANGENT -> new int[] {0, -1};
        };
    }

    private static TokenFacing opposite(TokenFacing facing) {
        return switch (facing) {
            case TOWARD_WALL -> TokenFacing.INTO_ROOM;
            case INTO_ROOM -> TokenFacing.TOWARD_WALL;
            case ALONG_TANGENT -> TokenFacing.AGAINST_TANGENT;
            case AGAINST_TANGENT -> TokenFacing.ALONG_TANGENT;
        };
    }

    private static TokenFacing leftOf(TokenFacing facing) {
        return switch (facing) {
            case INTO_ROOM -> TokenFacing.AGAINST_TANGENT;
            case TOWARD_WALL -> TokenFacing.ALONG_TANGENT;
            case ALONG_TANGENT -> TokenFacing.INTO_ROOM;
            case AGAINST_TANGENT -> TokenFacing.TOWARD_WALL;
        };
    }

    private static TokenFacing rightOf(TokenFacing facing) {
        return opposite(leftOf(facing));
    }

    private static boolean perpendicular(TokenFacing a, TokenFacing b) {
        boolean aVertical = a == TokenFacing.TOWARD_WALL || a == TokenFacing.INTO_ROOM;
        boolean bVertical = b == TokenFacing.TOWARD_WALL || b == TokenFacing.INTO_ROOM;
        return aVertical != bVertical;
    }
}
